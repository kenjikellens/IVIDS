/**
 * Real XMLTV-backed Electronic Program Guide manager for Live TV channels.
 * Uses iptv-org guide metadata to lazily fetch only the guide files needed by
 * the channel currently being viewed.
 */
import { GuideDownloadBudget, indexGuide, certifyGuideChannels } from './guide-work.js';
import { proxyUrl } from '../../gui/js/utils/proxy.js';
import { fetchLiveResponse, readLiveText } from './fetch-response.js';

export class EpgManager {
    static GUIDES_URL = 'https://iptv-org.github.io/api/guides.json';
    static CACHE_TTL_MS = 2 * 60 * 60 * 1000;
    static guideLookup = new Map();
    static guideCache = new Map();
    static failedGuideCache = new Map();
    static FAILED_CACHE_TTL_MS = 30 * 60 * 1000;
    static guideFetchPromises = new Map();
    static channelProgramPromises = new Map();
    static channelProgramCache = new Map();
    static initPromise = null;
    static initialized = false;
    static metadataRetryAfter = 0;
    static METADATA_RETRY_MS = 30 * 1000;
    static MAX_METADATA_BYTES = 16 * 1024 * 1024;
    static FETCH_TIMEOUT_MS = 12000;
    static EPG_BASE_URL = 'https://iptv-org.github.io/epg/guides';

    static MAX_GUIDE_CACHE_PC = 2;
    static MAX_GUIDE_CACHE_LOW_RAM = 1;
    static MAX_CHANNEL_PROGRAM_CACHE = 150;
    static MAX_DECOMPRESSED_BYTES_PC = 80 * 1024 * 1024;
    static MAX_DECOMPRESSED_BYTES_LOW_RAM = 8 * 1024 * 1024;
    static guideController = null;
    static guideNativeSession = null;
    static guideBudget = new GuideDownloadBudget();
    static guideSessionCounter = 0;

    /**
     * Detects Android TV, Android WebView, or low-memory devices where EPG XML memory must be tightly capped.
     *
     * @returns {boolean} True when running on Android or a low-memory device.
     */
    static isLowRamDevice() {
        try {
            if (typeof window !== 'undefined' && window.AndroidSettings && typeof window.AndroidSettings.isTV === 'function') {
                return true;
            }
            if (typeof navigator !== 'undefined') {
                if (/Android/i.test(navigator.userAgent || '')) return true;
                if (typeof navigator.deviceMemory === 'number' && navigator.deviceMemory <= 2) return true;
            }
        } catch (_) {}
        return false;
    }

    /**
     * Returns the maximum number of full XMLTV guide strings retained in memory for the current device class.
     *
     * @returns {number} Bounded guide cache capacity.
     */
    static getMaxGuideCache() {
        return this.isLowRamDevice() ? this.MAX_GUIDE_CACHE_LOW_RAM : this.MAX_GUIDE_CACHE_PC;
    }

    /**
     * Returns the maximum decompressed XMLTV payload size in bytes allowed before aborting stream read.
     *
     * @returns {number} Decompressed byte ceiling.
     */
    static getMaxDecompressedBytes() {
        return this.isLowRamDevice() ? this.MAX_DECOMPRESSED_BYTES_LOW_RAM : this.MAX_DECOMPRESSED_BYTES_PC;
    }

    /**
     * Cancels active XMLTV downloads and releases heavy guide text when leaving Live TV.
     */
    static clearGuideCache() {
        this.cancelPendingGuideRequests();
        this.guideCache.clear();
    }

    /** Cancels obsolete channel requests while retaining successfully downloaded guide data. */
    static cancelPendingGuideRequests() {
        this.guideController?.abort();
        if (this.guideNativeSession && typeof window !== 'undefined') window.AndroidSettings?.cancelStreamSession?.(this.guideNativeSession);
        this.guideNativeSession = null;
        this.guideController = null;
        this.guideFetchPromises.clear();
        this.channelProgramPromises.clear();
    }

    /** Reuse one guide cancellation signal until the Live TV page releases it. */
    static getGuideSignal() {
        if (!this.guideController) {
            this.guideController = new AbortController();
            this.guideNativeSession = `epg-${Date.now()}-${++this.guideSessionCounter}`;
        }
        return this.guideController.signal;
    }

    /**
     * Inserts a value into a Map while enforcing a bounded LRU capacity to prevent unbounded memory growth.
     * Mutates the target Map by deleting the oldest entry when maxEntries is exceeded.
     *
     * @param {Map} map - Target cache Map.
     * @param {string} key - Cache key.
     * @param {*} value - Cached payload.
     * @param {number} maxEntries - Maximum retained entries.
     */
    static _setBoundedCache(map, key, value, maxEntries) {
        if (map.has(key)) {
            map.delete(key);
        } else if (map.size >= maxEntries) {
            const oldestKey = map.keys().next().value;
            map.delete(oldestKey);
        }
        map.set(key, value);
    }

    /**
     * Loads iptv-org guide metadata and builds channel-id to XMLTV source mappings.
     * Integrates CORS proxy wrapper when running on localhost.
     *
     * @returns {Promise<void>}
     */
    static async init() {
        if (this.initialized || Date.now() < this.metadataRetryAfter) return;
        if (this.initPromise) return this.initPromise;

        this.initPromise = fetchLiveResponse(
            proxyUrl(this.GUIDES_URL),
            async response => JSON.parse(await readLiveText(response, this.MAX_METADATA_BYTES)),
            this.FETCH_TIMEOUT_MS
        )
            .then(guides => {
                if (!Array.isArray(guides)) throw new TypeError('Invalid EPG guide metadata');
                this.guideLookup.clear();
                guides.forEach(guide => this.registerGuide(guide));
                this.initialized = true;
            })
            .catch(error => {
                console.warn('EPG guide metadata unavailable:', error?.name);
                this.metadataRetryAfter = Date.now() + this.METADATA_RETRY_MS;
            })
            .finally(() => {
                this.initPromise = null;
            });

        return this.initPromise;
    }

    /**
     * Registers EPG source mappings for a channel, routing US/UK/Latino regions to active daily guides.
     * This updates the internal guideLookup registry.
     *
     * @param {object} guide - Guide descriptor from iptv-org API.
     */
    static registerGuide(guide) {
        if (typeof guide?.channel !== 'string' || !guide.channel.trim()) return;

        let urls = [];
        const lowerChannel = guide.channel.toLowerCase();
        const lowerLang = typeof guide.lang === 'string' ? guide.lang.toLowerCase() : '';
        const feed = typeof guide.feed === 'string' ? guide.feed : '';

        if (lowerChannel.endsWith('.us') || lowerChannel.endsWith('.ca') || (lowerLang === 'eng' && (lowerChannel.includes('.us') || lowerChannel.includes('.ca')))) {
            urls = ['https://raw.githubusercontent.com/acidjesuz/EPGTalk/master/US_guide.xml.gz'];
        } else if (lowerChannel.endsWith('.uk') || (lowerLang === 'eng' && lowerChannel.includes('.uk'))) {
            urls = ['https://raw.githubusercontent.com/acidjesuz/EPGTalk/master/UK_guide.xml.gz'];
        } else if (lowerLang === 'spa' || lowerLang === 'por' || lowerLang === 'es' || lowerLang === 'pt' || 
                   lowerChannel.endsWith('.mx') || lowerChannel.endsWith('.cl') || lowerChannel.endsWith('.ar') || 
                   lowerChannel.endsWith('.co') || lowerChannel.endsWith('.pe') || lowerChannel.endsWith('.br')) {
            urls = ['https://raw.githubusercontent.com/acidjesuz/EPGTalk/master/Latino_guide.xml.gz'];
        } else {
            const epgshareCode = this.getEpgshareCountryCode(guide);
            if (epgshareCode) {
                urls = [
                    `https://epgshare01.online/epgshare01/epg_ripper_${epgshareCode}.xml.gz`,
                    'https://raw.githubusercontent.com/acidjesuz/EPGTalk/master/guide.xml.gz'
                ];
            } else {
                urls = ['https://raw.githubusercontent.com/acidjesuz/EPGTalk/master/guide.xml.gz'];
            }
        }

        const entry = {
            channelId: guide.channel,
            feed,
            urls
        };

        this.addGuideKey(guide.channel, entry);
        if (feed) {
            this.addGuideKey(`${guide.channel}@${feed}`, entry);
        }
    }

    /**
     * Maps guide language or country code to verified epgshare01 XMLTV ripper codes.
     *
     * @param {object} guide - The guide object.
     * @returns {string|null} Country feed code (e.g. 'BE2', 'NL1', 'FR1', 'TR1').
     */
    static getEpgshareCountryCode(guide) {
        const lang = typeof guide.lang === 'string' ? guide.lang.toLowerCase() : '';
        const channel = (guide.channel || '').toLowerCase();

        if (channel.endsWith('.nl')) return 'NL1';
        if (channel.endsWith('.fr')) return 'FR1';
        if (channel.endsWith('.de')) return 'DE1';
        if (channel.endsWith('.it')) return 'IT1';
        if (channel.endsWith('.es')) return 'ES1';
        if (channel.endsWith('.pt')) return 'PT1';
        if (channel.endsWith('.uk')) return 'UK1';
        if (channel.endsWith('.be')) return 'BE2';
        if (channel.endsWith('.tr')) return 'TR1';

        switch (lang) {
            case 'nld': case 'nl': return 'NL1';
            case 'fra': case 'fr': return 'FR1';
            case 'deu': case 'de': return 'DE1';
            case 'ita': case 'it': return 'IT1';
            case 'spa': case 'es': return 'ES1';
            case 'por': case 'pt': return 'PT1';
            case 'tur': case 'tr': return 'TR1';
            case 'bel': return 'BE2';
            default: return null;
        }
    }

    /**
     * Adds a normalized lookup key without replacing an already registered source.
     *
     * @param {string} key - Channel or channel@feed identifier.
     * @param {object} entry - Guide entry.
     */
    static addGuideKey(key, entry) {
        const normalized = this.normalizeTvgId(key);
        if (normalized && !this.guideLookup.has(normalized)) {
            this.guideLookup.set(normalized, entry);
        }
    }

    /**
     * Returns current programme data for a channel, or a clean fallback object.
     *
     * @param {string} channelName - Display name used only for diagnostics/fallback context.
     * @param {string} channelGroup - Group/category, retained for API compatibility.
     * @param {string} tvgId - XMLTV/iptv-org channel identifier.
     * @returns {Promise<object>}
     */
    static async getCurrentProgram(channelName, channelGroup = '', tvgId = '') {
        const programs = await this.getProgramsForChannel(tvgId);
        const now = new Date();
        const current = programs.find(program => program.startDate <= now && program.endDate > now);

        if (!current) {
            return this.createFallbackProgram();
        }

        const totalMs = current.endDate.getTime() - current.startDate.getTime();
        const elapsedMs = now.getTime() - current.startDate.getTime();
        const progress = totalMs > 0 ? Math.floor((elapsedMs / totalMs) * 100) : 0;

        return {
            title: current.title,
            start: this.formatTime(current.startDate),
            end: this.formatTime(current.endDate),
            progress: Math.min(100, Math.max(0, progress)),
            timeLeft: Math.max(0, Math.floor((current.endDate.getTime() - now.getTime()) / 60000)),
            hasData: true
        };
    }

    /**
     * Returns upcoming programme rows after the current time.
     *
     * @param {string} channelName - Display name, retained for API compatibility.
     * @param {string} channelGroup - Group/category, retained for API compatibility.
     * @param {number} limit - Maximum number of upcoming programmes.
     * @param {string} tvgId - XMLTV/iptv-org channel identifier.
     * @returns {Promise<Array>}
     */
    static async getUpcomingPrograms(channelName, channelGroup = '', limit = 3, tvgId = '') {
        const programs = await this.getProgramsForChannel(tvgId);
        const now = new Date();

        return programs
            .filter(program => program.startDate > now)
            .slice(0, limit)
            .map(program => ({
                title: program.title,
                start: this.formatTime(program.startDate),
                end: this.formatTime(program.endDate),
                hasData: true
            }));
    }

    /**
     * Returns both current and upcoming programme data from a single EPG lookup to avoid duplicate parses.
     *
     * @param {string} channelName - Display name retained for fallback context.
     * @param {string} [channelGroup=''] - Group/category retained for API compatibility.
     * @param {string} [tvgId=''] - XMLTV/iptv-org channel identifier.
     * @param {number} [upcomingLimit=3] - Maximum number of upcoming programmes.
     * @returns {Promise<{current: object, upcoming: Array}>} Combined current and upcoming EPG bundle.
     */
    static async getChannelEpgBundle(channelName, channelGroup = '', tvgId = '', upcomingLimit = 3) {
        const { programs, resolved } = await this.lookupChannelPrograms(tvgId);
        const now = new Date();
        const currentNode = programs.find(program => program.startDate <= now && program.endDate > now);

        let current;
        if (!currentNode) {
            current = this.createFallbackProgram();
        } else {
            const totalMs = currentNode.endDate.getTime() - currentNode.startDate.getTime();
            const elapsedMs = now.getTime() - currentNode.startDate.getTime();
            const progress = totalMs > 0 ? Math.floor((elapsedMs / totalMs) * 100) : 0;
            current = {
                title: currentNode.title,
                start: this.formatTime(currentNode.startDate),
                end: this.formatTime(currentNode.endDate),
                progress: Math.min(100, Math.max(0, progress)),
                timeLeft: Math.max(0, Math.floor((currentNode.endDate.getTime() - now.getTime()) / 60000)),
                hasData: true
            };
        }

        const upcoming = programs
            .filter(program => program.startDate > now)
            .slice(0, upcomingLimit)
            .map(program => ({
                title: program.title,
                start: this.formatTime(program.startDate),
                end: this.formatTime(program.endDate),
                hasData: true
            }));

        return { current, upcoming, resolved };
    }

    /**
     * Resolves guide metadata, fetches XMLTV when needed, and extracts programmes for a tvg-id
     * while deduplicating concurrent lookups for the same channel.
     *
     * @param {string} tvgId - XMLTV/iptv-org channel identifier.
     * @returns {Promise<Array>}
     */
    static async getProgramsForChannel(tvgId) {
        return (await this.lookupChannelPrograms(tvgId)).programs;
    }

    /** Keep legacy arrays available, but make the successful channel-presence proof explicit. */
    static async lookupChannelPrograms(tvgId) {
        const unavailable = () => ({programs: [], resolved: false});
        const normalizedTvgId = this.normalizeTvgId(tvgId);
        if (!normalizedTvgId) return unavailable();

        const cachedPrograms = this.channelProgramCache.get(normalizedTvgId);
        if (cachedPrograms && Date.now() - cachedPrograms.timestamp < this.CACHE_TTL_MS) {
            return {programs: cachedPrograms.programs, resolved: cachedPrograms.resolved === true};
        }

        if (this.channelProgramPromises.has(normalizedTvgId)) {
            return this.channelProgramPromises.get(normalizedTvgId);
        }

        const signal = this.getGuideSignal();
        const pending = (async () => {
            await this.init();
            if (signal.aborted) return unavailable();
            const guide = this.resolveGuide(normalizedTvgId);
            if (!guide) return unavailable();

            const record = await this.fetchGuideRecord(guide.urls, signal);
            if (!record || signal.aborted) return unavailable();

            const candidateIds = this.getCandidateChannelIds(normalizedTvgId, guide);
            const index = await this.indexRecord(record, signal);
            if (signal.aborted) return unavailable();
            const programs = await this.parsePrograms(record.xml, candidateIds, signal, index);
            if (signal.aborted) return unavailable();
            const certified = await this.certifyRecord(record, signal);
            if (signal.aborted) return unavailable();
            const resolved = certified !== null && [...candidateIds].some(id => certified.has(id));
            programs.sort((a, b) => a.startDate - b.startDate);
            this._setBoundedCache(this.channelProgramCache, normalizedTvgId, { programs, resolved, timestamp: Date.now() }, this.MAX_CHANNEL_PROGRAM_CACHE);
            return {programs, resolved};
        })().finally(() => {
            if (this.channelProgramPromises.get(normalizedTvgId) === pending) {
                this.channelProgramPromises.delete(normalizedTvgId);
            }
        });

        this.channelProgramPromises.set(normalizedTvgId, pending);
        return pending;
    }

    /** Shares one bounded channel-presence certificate across every selection of a feed. */
    static async certifyRecord(record, signal) {
        if (signal?.aborted) return null;
        if ('certifiedChannels' in record) return record.certifiedChannels;
        if (record.certificationJob && record.certificationOwner === signal) return record.certificationJob;
        const validDate = value => {
            const parts = /^(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})?\s*(?:([+-])(\d{2})(\d{2})|Z)?$/.exec(value);
            if (!parts) return false;
            const [, y, m, d, h, min, sec = '00', , zh = '00', zm = '00'] = parts;
            const month = +m, day = +d, year = +y;
            const leap = year % 4 === 0 && (year % 100 !== 0 || year % 400 === 0);
            const days = [31, leap ? 29 : 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31];
            return month >= 1 && month <= 12 && day >= 1 && day <= days[month - 1] && +h <= 23 && +min <= 59 && +sec <= 59 && +zh <= 23 && +zm <= 59;
        };
        const job = certifyGuideChannels(record.xml,
            value => this.normalizeTvgId(this._decodeXmlEntities(value)),
            (start, stop) => validDate(start) && validDate(stop) && this.parseXmltvDate(start) < this.parseXmltvDate(stop), signal);
        record.certificationJob = job; record.certificationOwner = signal;
        try {
            const result = await job;
            if (!signal?.aborted) record.certifiedChannels = result;
            return result;
        } finally {
            if (record.certificationJob === job) { delete record.certificationJob; delete record.certificationOwner; }
        }
    }

    /**
     * Finds guide metadata using exact id, decoded id, or channel-only id.
     *
     * @param {string} tvgId - Normalized channel identifier.
     * @returns {object|null}
     */
    static resolveGuide(tvgId) {
        if (this.guideLookup.has(tvgId)) return this.guideLookup.get(tvgId);

        const channelOnly = tvgId.split('@')[0];
        if (this.guideLookup.has(channelOnly)) return this.guideLookup.get(channelOnly);

        return null;
    }

    /**
     * Fetches and caches an XMLTV document.
     *
     * @param {string|Array<string>} urlOrUrls - XMLTV guide URL or fallback URL list.
     * @param {AbortSignal} signal - Active Live TV guide session.
     * @returns {Promise<string>}
     */
    static async fetchGuideXml(urlOrUrls, signal = this.getGuideSignal()) {
        return (await this.fetchGuideRecord(urlOrUrls, signal))?.xml || '';
    }

    /** Keep each index tied to its source cache entry, not a second XML string cache. */
    static async fetchGuideRecord(urlOrUrls, signal) {
        const urls = Array.isArray(urlOrUrls) ? urlOrUrls : [urlOrUrls];
        for (const url of urls.filter(Boolean)) {
            if (signal.aborted) return '';
            const xml = await this.fetchSingleGuideXml(url, signal);
            if (xml && !signal.aborted) {
                const record = this.guideCache.get(url);
                return record?.xml === xml ? record : { xml };
            }
        }
        return '';
    }

    /**
     * Fetches and caches one XMLTV document URL.
     * Detects .gz URLs and decompresses them via DecompressionStream before reading as text.
     * Integrates CORS proxy wrapper when running on localhost.
     *
     * @param {string} url - XMLTV guide URL.
     * @param {AbortSignal} signal - Active Live TV guide session.
     * @returns {Promise<string>}
     */
    static async fetchSingleGuideXml(url, signal = this.getGuideSignal()) {
        if (signal.aborted) return '';
        const failedAt = this.failedGuideCache.get(url);
        if (failedAt && Date.now() - failedAt < this.FAILED_CACHE_TTL_MS) {
            return '';
        }
        const cached = this.guideCache.get(url);
        if (cached && Date.now() - cached.timestamp < this.CACHE_TTL_MS) {
            return cached.xml;
        }
        if (this.guideFetchPromises.has(url)) {
            return this.guideFetchPromises.get(url);
        }

        const session = this.guideNativeSession;
        const request = this.guideBudget.run(signal, this.isLowRamDevice() ? 1 : 2, () =>
            fetchLiveResponse(proxyUrl(url, session), response => this.readResponseBody(response, url), this.FETCH_TIMEOUT_MS, signal))
            .then(xml => {
                if (signal.aborted) return '';
                if (!xml) {
                    this._setBoundedCache(this.failedGuideCache, url, Date.now(), this.MAX_CHANNEL_PROGRAM_CACHE);
                    return '';
                }
                this._setBoundedCache(this.guideCache, url, { xml, timestamp: Date.now() }, this.getMaxGuideCache());
                return xml;
            })
            .catch(error => {
                if (!signal.aborted) {
                    this._setBoundedCache(this.failedGuideCache, url, Date.now(), this.MAX_CHANNEL_PROGRAM_CACHE);
                    console.warn('EPG XML unavailable:', error?.name);
                }
                return '';
            })
            .finally(() => {
                if (this.guideFetchPromises.get(url) === request) this.guideFetchPromises.delete(url);
            });

        this.guideFetchPromises.set(url, request);
        return request;
    }

    /**
     * Reads and decompresses an XMLTV response stream under a strict decoded byte ceiling to prevent OOM crashes.
     * Handles both raw gzipped streams (via DecompressionStream) and proxy-decompressed text streams.
     *
     * @param {Response} response - The fetch Response object.
     * @param {string} url - The original URL, used to detect .gz extension.
     * @returns {Promise<string>} Decoded XML text or empty string if the byte ceiling is exceeded.
     */
    static async readResponseBody(response, url) {
        const maxBytes = this.getMaxDecompressedBytes();
        const isGzipUrl = url.toLowerCase().endsWith('.gz');
        if (!isGzipUrl) return readLiveText(response, maxBytes);

        const chunks = [];
        let totalBytes = 0;

        if (typeof response.body?.getReader !== 'function') {
            const size = Number(response.headers.get('content-length'));
            const encoding = response.headers.get('content-encoding');
            if (!Number.isSafeInteger(size) || size <= 0 || size > maxBytes || (encoding && encoding !== 'identity')) return '';
            const buffer = await response.arrayBuffer();
            const bytes = new Uint8Array(buffer);
            if (bytes.byteLength > maxBytes) return '';
            if (bytes.length >= 2 && bytes[0] === 0x1f && bytes[1] === 0x8b) {
                if (typeof DecompressionStream === 'undefined') return '';
                try {
                    const reader = new Blob([buffer]).stream().pipeThrough(new DecompressionStream('gzip')).getReader();
                    const decoder = new TextDecoder('utf-8');
                    let result = '';
                    while (true) {
                        const { done, value } = await reader.read();
                        if (done) break;
                        totalBytes += value.byteLength;
                        if (totalBytes > maxBytes) {
                            await reader.cancel().catch(() => {});
                            return '';
                        }
                        result += decoder.decode(value, { stream: true });
                    }
                    return result + decoder.decode();
                } catch (_) {
                    return '';
                }
            }
            return new TextDecoder('utf-8').decode(bytes);
        }

        const reader = response.body.getReader();
        let firstChunk = null;
        try {
            const firstRead = await reader.read();
            if (firstRead.done || !firstRead.value) return '';
            firstChunk = firstRead.value;
            while (firstChunk.byteLength < 2) {
                const next = await reader.read();
                if (next.done) break;
                const combined = new Uint8Array(firstChunk.byteLength + next.value.byteLength);
                combined.set(firstChunk);
                combined.set(next.value, firstChunk.byteLength);
                firstChunk = combined;
            }
        } catch (_) {
            return '';
        }

        const hasGzipMagic = firstChunk.length >= 2 && firstChunk[0] === 0x1f && firstChunk[1] === 0x8b;
        let streamToRead = null;

        if (hasGzipMagic) {
            if (typeof DecompressionStream === 'undefined') {
                await reader.cancel().catch(() => {});
                return '';
            }
            let pumpedFirst = false;
            const rawStream = new ReadableStream({
                async pull(controller) {
                    if (!pumpedFirst) {
                        pumpedFirst = true;
                        controller.enqueue(firstChunk);
                        return;
                    }
                    const { done, value } = await reader.read();
                    if (done) {
                        controller.close();
                    } else {
                        controller.enqueue(value);
                    }
                },
                cancel() {
                    return reader.cancel().catch(() => {});
                }
            });
            streamToRead = rawStream.pipeThrough(new DecompressionStream('gzip')).getReader();
        }

        const decoder = new TextDecoder('utf-8');
        if (streamToRead) {
            try {
                while (true) {
                    const { done, value } = await streamToRead.read();
                    if (done) break;
                    totalBytes += value.byteLength;
                    if (totalBytes > maxBytes) {
                        await streamToRead.cancel().catch(() => {});
                        return '';
                    }
                    chunks.push(decoder.decode(value, { stream: true }));
                }
                chunks.push(decoder.decode());
                return chunks.join('');
            } catch (_) {
                return '';
            }
        }

        totalBytes += firstChunk.byteLength;
        if (totalBytes > maxBytes) {
            await reader.cancel().catch(() => {});
            return '';
        }
        chunks.push(decoder.decode(firstChunk, { stream: true }));

        try {
            while (true) {
                const { done, value } = await reader.read();
                if (done) break;
                totalBytes += value.byteLength;
                if (totalBytes > maxBytes) {
                    await reader.cancel().catch(() => {});
                    return '';
                }
                chunks.push(decoder.decode(value, { stream: true }));
            }
            chunks.push(decoder.decode());
            return chunks.join('');
        } catch (_) {
            return '';
        }
    }

    /**
     * Extracts a named attribute value from an XML opening tag string without regex backtracking.
     *
     * @param {string} tag - Opening XML tag substring.
     * @param {string} attrName - Attribute name to read.
     * @returns {string} Raw attribute value or empty string.
     */
    static _extractAttr(tag, attrName) {
        const needleDouble = `${attrName}="`;
        let start = tag.indexOf(needleDouble);
        if (start !== -1) {
            start += needleDouble.length;
            const end = tag.indexOf('"', start);
            return end !== -1 ? tag.slice(start, end) : '';
        }
        const needleSingle = `${attrName}='`;
        start = tag.indexOf(needleSingle);
        if (start !== -1) {
            start += needleSingle.length;
            const end = tag.indexOf("'", start);
            return end !== -1 ? tag.slice(start, end) : '';
        }
        return '';
    }

    /**
     * Decodes standard XML entities and numeric character references in extracted programme titles.
     *
     * @param {string} text - Raw XML text node content.
     * @returns {string} Decoded plain text.
     */
    static _decodeXmlEntities(text) {
        if (!text || !text.includes('&')) return text;
        return text
            .replace(/&lt;/g, '<')
            .replace(/&gt;/g, '>')
            .replace(/&quot;/g, '"')
            .replace(/&apos;/g, "'")
            .replace(/&#(\d+);/g, (_, num) => {
                const code = Number.parseInt(num, 10);
                return Number.isInteger(code) && code >= 0 && code <= 0x10ffff ? String.fromCodePoint(code) : _;
            })
            .replace(/&#x([0-9a-fA-F]+);/g, (_, hex) => {
                const code = Number.parseInt(hex, 16);
                return Number.isInteger(code) && code >= 0 && code <= 0x10ffff ? String.fromCodePoint(code) : _;
            })
            .replace(/&amp;/g, '&');
    }

    /** Share one index per source document; cancelled owners cannot commit partial work. */
    static async indexRecord(record, signal) {
        if ('index' in record) return record.index;
        if (record.job && record.owner === signal) return record.job;
        const low = this.isLowRamDevice();
        const job = indexGuide(record.xml, tag =>
            this.normalizeTvgId(this._decodeXmlEntities(this._extractAttr(tag, 'channel'))),
            signal, low ? 24000 : 80000, low ? 4000 : 12000);
        record.job = job; record.owner = signal;
        try {
            const index = await job;
            if (!signal.aborted) record.index = index; // null: bounded streaming fallback
            return index;
        } finally {
            if (record.job === job) { delete record.job; delete record.owner; }
        }
    }

    /**
     * Scans XMLTV programme blocks without building a DOM tree, filtering out non-matching channels
     * in microseconds and keeping peak memory flat on low-RAM Android TVs.
     * Shifts stale program dates forward to match the current day for continuous guide display.
     *
     * @param {string} xml - XMLTV document string.
     * @param {Set<string>} candidateIds - Normalized candidate channel IDs.
     * @param {AbortSignal} [signal] - Cancels work for a retired selection.
     * @param {Map|null} [index] - Optional channel-to-range index; null uses a bounded sequential scan.
     * @returns {Promise<Array>} Parsed programme entries for matching channels.
     */
    static async parsePrograms(xml, candidateIds, signal, index = null) {
        if (!xml || !candidateIds || candidateIds.size === 0) return [];

        const parsedPrograms = [];
        const spans = [];
        if (index) {
            for (const id of candidateIds) {
                const offsets = index.get(id);
                if (offsets) {
                    for (let i = 0; i < offsets.length; i += 2) spans.push([offsets[i], offsets[i + 1]]);
                }
            }
            spans.sort((a, b) => a[0] - b[0]); // retain guide order for equal timestamps
        } else spans.push([0, xml.length]);
        let span = 0, pos = spans[0]?.[0] || 0;
        let iterations = 0;
        let sliceStart = performance.now();

        while (span < spans.length) {
            if (pos >= spans[span][1]) { ++span; pos = spans[span]?.[0] || 0; continue; }
            if (signal?.aborted) return [];
            if (++iterations % 128 === 0 && performance.now() - sliceStart >= 8) {
                await new Promise(resolve => setTimeout(resolve, 0));
                sliceStart = performance.now();
            }
            const progStart = xml.indexOf('<programme', pos);
            if (progStart === -1 || progStart >= spans[span][1]) {
                ++span; pos = spans[span]?.[0] || 0; continue;
            }

            const nextChar = xml[progStart + 10];
            if (nextChar !== ' ' && nextChar !== '\t' && nextChar !== '\r' && nextChar !== '\n') {
                pos = progStart + 10;
                continue;
            }

            const tagEnd = xml.indexOf('>', progStart + 10);
            if (tagEnd === -1) break;

            const openTag = xml.slice(progStart, tagEnd + 1);
            const rawChannel = this._extractAttr(openTag, 'channel');
            const normChannel = this.normalizeTvgId(this._decodeXmlEntities(rawChannel));

            if (!candidateIds.has(normChannel)) {
                pos = tagEnd + 1;
                continue;
            }

            const progClose = xml.indexOf('</programme>', tagEnd + 1);
            if (progClose === -1) break;

            const startDate = this.parseXmltvDate(this._extractAttr(openTag, 'start'));
            const stopDate = this.parseXmltvDate(this._extractAttr(openTag, 'stop'));

            if (startDate && stopDate) {
                const body = xml.slice(tagEnd + 1, progClose);
                const titleStart = body.indexOf('<title');
                if (titleStart !== -1) {
                    const titleTagEnd = body.indexOf('>', titleStart + 6);
                    if (titleTagEnd !== -1) {
                        const titleClose = body.indexOf('</title>', titleTagEnd + 1);
                        if (titleClose !== -1) {
                            const rawTitle = body.slice(titleTagEnd + 1, titleClose).trim();
                            const decodedTitle = this._decodeXmlEntities(rawTitle) || this.getNoEpgText();
                            parsedPrograms.push({
                                title: decodedTitle,
                                startDate,
                                endDate: stopDate
                            });
                        }
                    }
                }
            }

            pos = progClose + 12;
        }

        if (parsedPrograms.length > 0) {
            let maxEndMs = -Infinity;
            let minStartMs = Infinity;
            for (let i = 0; i < parsedPrograms.length; i++) {
                const s = parsedPrograms[i].startDate.getTime();
                const e = parsedPrograms[i].endDate.getTime();
                if (e > maxEndMs) maxEndMs = e;
                if (s < minStartMs) minStartMs = s;
            }
            const nowMs = Date.now();
            if (maxEndMs < nowMs) {
                const diffDays = Math.floor((nowMs - minStartMs) / 86400000);
                const offsetMs = diffDays * 86400000;
                if (offsetMs > 0) {
                    for (let i = 0; i < parsedPrograms.length; i++) {
                        parsedPrograms[i].startDate = new Date(parsedPrograms[i].startDate.getTime() + offsetMs);
                        parsedPrograms[i].endDate = new Date(parsedPrograms[i].endDate.getTime() + offsetMs);
                    }
                }
            }
        }

        return parsedPrograms;
    }

    /**
     * Builds matching IDs because iptv-org guides may reference channel or channel@feed ids.
     *
     * @param {string} tvgId - Normalized requested tvg-id.
     * @param {object} guide - Resolved guide metadata.
     * @returns {Set<string>}
     */
    static getCandidateChannelIds(tvgId, guide) {
        const ids = new Set();
        const add = value => {
            const normalized = this.normalizeTvgId(value);
            if (normalized) ids.add(normalized);
        };

        add(tvgId);
        add(tvgId.split('@')[0]);
        add(guide.channelId);
        if (guide.feed) add(`${guide.channelId}@${guide.feed}`);

        return ids;
    }

    /**
     * Parses XMLTV timestamps like "20260521193000 +0200".
     *
     * @param {string} value - XMLTV timestamp.
     * @returns {Date|null}
     */
    static parseXmltvDate(value) {
        const match = value.match(/^(\d{4})(\d{2})(\d{2})(\d{2})(\d{2})(\d{2})?\s*([+-]\d{4}|Z)?/);
        if (!match) return null;

        const [, year, month, day, hour, minute, second = '00', zone = 'Z'] = match;
        const isoZone = zone === 'Z' ? 'Z' : `${zone.slice(0, 3)}:${zone.slice(3)}`;
        const date = new Date(`${year}-${month}-${day}T${hour}:${minute}:${second}${isoZone}`);

        return Number.isNaN(date.getTime()) ? null : date;
    }

    /**
     * Normalizes XMLTV IDs for case-insensitive map/set matching.
     *
     * @param {string} tvgId - Raw tvg-id.
     * @returns {string}
     */
    static normalizeTvgId(tvgId) {
        return typeof tvgId === 'string' ? tvgId.trim().toLowerCase() : '';
    }

    /**
     * Formats a Date as local HH:mm.
     *
     * @param {Date} date - Date to format.
     * @returns {string}
     */
    static formatTime(date) {
        return date.toLocaleTimeString([], { hour: '2-digit', minute: '2-digit', hour12: false });
    }

    /**
     * Returns localized fallback text.
     *
     * @returns {string}
     */
    static getNoEpgText() {
        return window.i18n?.t('livetv.noEpgInfo') || window.i18n?.t('livetv.epgNoInfo') || 'No program info available';
    }

    /**
     * Creates the display-safe fallback object used when no guide exists.
     *
     * @returns {object}
     */
    static createFallbackProgram() {
        return {
            title: this.getNoEpgText(),
            start: '--:--',
            end: '--:--',
            progress: 0,
            timeLeft: 0,
            hasData: false
        };
    }
}
