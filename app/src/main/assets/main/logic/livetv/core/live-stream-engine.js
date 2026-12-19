/**
 * LiveStreamEngine
 * ================
 * Unified Object-Oriented HLS & Native Live Video Stream Engine for both the Live TV
 * 16:9 preview card and the fullscreen TV Player across PC Browser, Windows .exe, and Android .apk.
 *
 * Features:
 * 1. Multi-Stage Smart Connection Pipeline:
 *    - Stage 1: Optimal primary route (Proxy-first for plain HTTP / raw IP / custom-header streams
 *      to prevent browser CORS blocks; Direct-first for public HTTPS CDN streams).
 *    - Stage 2: Automatic seamless route flip (Direct <-> Local/Android Proxy) on CORS, 403/502,
 *      network error, or manifest watchdog timeout.
 *    - Stage 3: Automatic media error recovery (`recoverMediaError()`) and `fallbackUrls` chain.
 *    - Stage 4: Non-destructive offline state notification (never deletes channels).
 * 2. Adaptive quality:
 *    - Uses measured bandwidth and player size to select a level while keeping manual quality selection.
 * 3. Race-Condition Safe Lifecycle:
 *    - Uses a monotonically increasing `generationId` token so rapid channel scrolling
 *      cancels stale playback attempts cleanly.
 */

import { StreamOptimizer } from './stream-optimizer.js';
import { HlsLoader } from '../../../gui/js/hls-loader.js';
import { UrlSecurityPolicy } from '../../../gui/js/utils/url-security-policy.js';
import { isSafeMediaUrl } from '../../../gui/js/utils/sanitize.js';

const DEAD_HOST_TTL_MS = 30 * 1000;
const MAX_DEAD_HOSTS = 256;

export class LiveStreamEngine {
    static _sessionCounter = 0;
    static _successfulCandidates = new Map();
    /**
     * Checks whether a host is temporarily quarantined after a gateway/DNS failure.
     * Purges expired entries automatically so shared CDNs recover cleanly.
     *
     * @param {string} host - Lowercase hostname.
     * @returns {boolean} True while within the temporary quarantine window.
     */
    static _isHostDead(host) {
        if (!host) return false;
        const expiry = LiveStreamEngine._deadHosts.get(host);
        if (!expiry) return false;
        if (Date.now() > expiry) {
            LiveStreamEngine._deadHosts.delete(host);
            return false;
        }
        return true;
    }

    /**
     * Marks an upstream host as temporarily unreachable for 30 seconds after 502/504 errors.
     *
     * @param {string} host - Lowercase hostname.
     */
    static _markHostDead(host) {
        if (!host) return;
        LiveStreamEngine._deadHosts.delete(host);
        if (LiveStreamEngine._deadHosts.size >= MAX_DEAD_HOSTS) {
            LiveStreamEngine._deadHosts.delete(LiveStreamEngine._deadHosts.keys().next().value);
        }
        LiveStreamEngine._deadHosts.set(host, Date.now() + DEAD_HOST_TTL_MS);
    }
    /**
     * Initializes a new LiveStreamEngine bound to a target HTMLVideoElement.
     *
     * @param {HTMLVideoElement} videoElement - Target video DOM element.
     * @param {Object} [callbacks] - Lifecycle event callbacks.
     * @param {Function} [callbacks.onLoading] - Invoked when stream connection starts (`(channel) => void`).
     * @param {Function} [callbacks.onPlaying] - Invoked when video frames start rendering (`(channel, qualityLabel) => void`).
     * @param {Function} [callbacks.onOffline] - Invoked only after all stages and fallback URLs fail (`(channel, errorInfo) => void`).
     * @param {boolean} [callbacks.isPreview=false] - Whether this engine drives the compact preview player.
     */
    constructor(videoElement, callbacks = {}) {
        this.video = videoElement;
        this.onLoading = typeof callbacks.onLoading === 'function' ? callbacks.onLoading : null;
        this.onPlaying = typeof callbacks.onPlaying === 'function' ? callbacks.onPlaying : null;
        this.onOffline = typeof callbacks.onOffline === 'function' ? callbacks.onOffline : null;
        this.onTracksUpdated = typeof callbacks.onTracksUpdated === 'function' ? callbacks.onTracksUpdated : null;
        this.isPreview = Boolean(callbacks.isPreview);

        this.hls = null;
        this.generationId = 0;
        this.watchdogTimer = null;
        this.activeChannel = null;
        this._cancelActiveAttempt = null;
        this._activeAttemptCleanup = null;
        this._nativeStreamSession = null;
    }

    /**
     * Extracts the upstream hostname from either a direct stream URL or a local `/proxy?url=...` path.
     * Used to identify dead DNS hosts across stream stages without mutating channel data.
     *
     * @param {string} targetUrl - Direct or proxied stream URL.
     * @returns {string} Lowercase hostname or empty string when unparseable.
     */
    static _extractUpstreamHost(targetUrl) {
        try {
            let candidate = String(targetUrl || '').trim();
            if (candidate.includes('/proxy?')) {
                const parsedProxy = new URL(candidate, 'http://localhost');
                candidate = parsedProxy.searchParams.get('url') || candidate;
            }
            return (new URL(candidate).hostname || '').toLowerCase();
        } catch {
            return '';
        }
    }

    /**
     * Loads and plays a channel using the Multi-Stage Smart Connection Pipeline.
     * Skips unreachable hosts during previews and stops redundant direct fallbacks after gateway failures.
     *
     * @param {Object|string} channelOrUrl - Channel instance/object or raw stream URL.
     * @param {Object} [customHeaders] - Optional custom HTTP headers.
     * @returns {Promise<boolean>} Resolves true if playback started, false if all stages failed.
     */
    async loadChannel(channelOrUrl, customHeaders = null) {
        const genId = ++this.generationId;
        const startupDeadline = Date.now() + (this.isPreview ? 6500 : 16000);
        this.cancelNativeStreamSession();
        this._nativeStreamSession = `live-${Date.now()}-${++LiveStreamEngine._sessionCounter}`;
        this._cleanupCurrentAttempt();
        this.activeChannel = null;

        if (!this.video || !channelOrUrl) return false;

        const channel = typeof channelOrUrl === 'string'
            ? { url: channelOrUrl, name: 'Live Stream', headers: customHeaders || {}, fallbackUrls: [] }
            : channelOrUrl;

        this.activeChannel = channel;
        if (this.onLoading) {
            this.onLoading(channel);
        }

        try {
            await HlsLoader.ensureLoaded();
        } catch (error) {
            console.warn('[LiveStreamEngine] HLS initialization failed:', error?.name);
        }
        if (genId !== this.generationId) return false;
        if (typeof window === 'undefined' || typeof window.Hls === 'undefined') {
            console.warn(`[LiveStreamEngine] Hls.js unavailable for "${channel.name || 'stream'}"; using native video fallback only.`);
        }

        const rawUrl = typeof channel.url === 'string' ? channel.url.trim() : '';
        const primaryUrl = StreamOptimizer.optimizeStreamUrl(rawUrl);
        /** Accept only HTTP(S) media URLs before constructing internal proxy paths. */
        const isStreamUrl = url => /^https?:\/\//i.test(url) && isSafeMediaUrl(url);
        if (!isStreamUrl(primaryUrl)) {
            console.warn(`[LiveStreamEngine] Missing stream URL for "${channel.name || 'unknown'}"`);
            if (this.onOffline) this.onOffline(channel, 'Missing stream URL');
            return false;
        }

        const fallbackUrls = Array.isArray(channel.fallbackUrls) ? channel.fallbackUrls : [];
        const candidateUrls = [...new Set([rawUrl, ...fallbackUrls].flatMap(url => (
            typeof url === 'string' ? [StreamOptimizer.optimizeStreamUrl(url), url.trim()] : []
        )).filter(isStreamUrl))];

        const orderedCandidates = candidateUrls.filter(u => !LiveStreamEngine._isHostDead(LiveStreamEngine._extractUpstreamHost(u)));
        let effectiveCandidates = orderedCandidates.length > 0
            ? orderedCandidates
            : (this.isPreview ? [] : candidateUrls);
        const channelKey = channel.id || primaryUrl;
        const previousCandidate = LiveStreamEngine._successfulCandidates.get(channelKey);
        if (previousCandidate && effectiveCandidates.includes(previousCandidate)) {
            effectiveCandidates = [previousCandidate, ...effectiveCandidates.filter(url => url !== previousCandidate)];
        }

        // Cap preview to primary + 1 backup mirror so focus opens streams reliably without long fallback chains
        if (this.isPreview && effectiveCandidates.length > 2) {
            effectiveCandidates = effectiveCandidates.slice(0, 2);
        }
        console.log(`[LiveStreamEngine] Loading "${channel.name || 'stream'}" (${effectiveCandidates.length}/${candidateUrls.length} candidates, preview: ${this.isPreview})`);

        for (let i = 0; i < effectiveCandidates.length && Date.now() < startupDeadline; i++) {
            if (genId !== this.generationId) return false;
            const candidateUrl = effectiveCandidates[i];
            const headers = {
                ...(StreamOptimizer.getRequiredHeaders(candidateUrl) || {}),
                ...(channel.headers || {}),
                ...(customHeaders || {})
            };
            const routeOrder = this._buildRouteOrder(candidateUrl, headers);

            for (let r = 0; r < routeOrder.length && Date.now() < startupDeadline; r++) {
                if (genId !== this.generationId) return false;
                const endpointUrl = routeOrder[r];
                let attempt;
                try {
                    attempt = await this._attemptSingleEndpoint(endpointUrl, channel, headers, genId, startupDeadline);
                } catch (error) {
                    if (genId !== this.generationId) return false;
                    this._cleanupCurrentAttempt();
                    console.warn('[LiveStreamEngine] Could not initialize playback:', error?.name);
                    continue;
                }
                if (genId !== this.generationId) return false;
                if (attempt.ok) {
                    LiveStreamEngine._successfulCandidates.delete(channelKey);
                    LiveStreamEngine._successfulCandidates.set(channelKey, candidateUrl);
                    if (LiveStreamEngine._successfulCandidates.size > 128) LiveStreamEngine._successfulCandidates.delete(LiveStreamEngine._successfulCandidates.keys().next().value);
                    return true;
                }
                if (attempt.skipDirectFallback) {
                    break;
                }
            }
        }

        if (genId === this.generationId) {
            this._cleanupCurrentAttempt();
            console.warn(`[LiveStreamEngine] All playback routes exhausted for "${channel.name || 'stream'}" (${UrlSecurityPolicy.redactUrlSecrets(primaryUrl)})`);
            if (this.onOffline) {
                this.onOffline(channel, 'All playback routes exhausted');
            }
        }
        return false;
    }

    /**
     * Determines the ordered list of stream URLs to attempt (Direct vs Local/Android Proxy).
     * - Plain HTTP streams or raw IP/Astra IPTV servers on localhost route exclusivamente via Proxy
     *   so Chrome never logs CORS policy blocks on raw IP servers.
     * - Streams requiring custom Referer/Origin/User-Agent try Proxy first, then Direct.
     * - Standard public HTTPS streams try Direct first, then fallback to Proxy on CORS/403.
     *
     * @param {string} rawUrl - Optimized stream URL.
     * @param {Object} headers - Associated HTTP headers.
     * @returns {Array<string>} Ordered list of endpoint URLs to attempt.
     */
    _buildRouteOrder(rawUrl, headers = {}) {
        if (!StreamOptimizer.canUseProxy()) {
            return [rawUrl];
        }

        const proxied = StreamOptimizer.getProxiedStreamUrl(rawUrl, headers, this._nativeStreamSession);
        if (proxied === rawUrl) {
            return [rawUrl];
        }
        if (StreamOptimizer.isAndroidWebView() || (typeof window !== 'undefined' && window.location.protocol === 'ivids:')) return [proxied];

        const isPlainHttpOrRawIp = /^http:\/\/|^https?:\/\/\d+\.\d+\.\d+\.\d+|:(?:8008|8080|8880|25461|1935)\/|\/play\/[a-z0-9]+/i.test(rawUrl);
        const hasCustomHeaders = Boolean(
            headers && (
                headers.Referer || headers.referer ||
                headers.Origin || headers.origin ||
                headers['User-Agent'] || headers['user-agent']
            )
        );

        if (StreamOptimizer.isLocalhost()) {
            // On localhost, proxy-first prevents browser CORS policy blocks from external origins
            return isPlainHttpOrRawIp ? [proxied] : [proxied, rawUrl];
        }

        if (hasCustomHeaders || isPlainHttpOrRawIp) {
            return [proxied, rawUrl];
        }

        return [rawUrl, proxied];
    }

    /**
     * Attempts playback of a single resolved endpoint URL with a watchdog timeout and automatic media error recovery.
     * Records dead upstream DNS hosts on 502 responses so subsequent direct-fallback attempts can be skipped cleanly.
     *
     * @param {string} endpointUrl - Direct or proxied URL to load.
     * @param {Object} channel - Channel metadata object.
     * @param {Object} headers - Effective stream request headers.
     * @param {number} genId - Active generation token.
     * @returns {Promise<{ok: boolean, skipDirectFallback: boolean}>} Attempt status object.
     */
    _attemptSingleEndpoint(endpointUrl, channel, headers, genId, startupDeadline = Infinity) {
        return new Promise((resolve) => {
            if (genId !== this.generationId || !this.video) {
                resolve({ ok: false, skipDirectFallback: false });
                return;
            }

            this._cleanupCurrentAttempt();

            let settled = false;
            let started = false;
            let mediaRecoveryAttempted = false;
            const timeoutMs = Math.max(1, Math.min(this.isPreview ? 5000 : 7000, startupDeadline - Date.now()));

            /** Resolve a startup cancelled by stop, navigation, or a new channel. */
            const cancel = () => {
                settled = true;
                started = false;
                resolve({ ok: false, skipDirectFallback: true });
            };
            this._cancelActiveAttempt = cancel;

            /** Complete startup once, retaining listeners needed while streaming. */
            const finish = (success, qualityLabel = 'HD', skipDirectFallback = false) => {
                if (settled || this._cancelActiveAttempt !== cancel) return;
                settled = true;
                started = success;
                this._clearWatchdog();
                resolve({ ok: success, skipDirectFallback });
                if (success && this.onPlaying) {
                    this.onPlaying(channel, qualityLabel);
                }
            };

            /** Fail startup or surface an unrecoverable error on an already-playing stream. */
            const fail = (reason, skipDirectFallback = false) => {
                if (this._cancelActiveAttempt !== cancel) return;
                const wasPlaying = started;
                finish(false, 'HD', skipDirectFallback);
                this._cleanupCurrentAttempt();
                if (wasPlaying && this.onOffline) this.onOffline(channel, reason);
            };

            this.watchdogTimer = setTimeout(() => {
                console.warn(`[LiveStreamEngine] Timeout (${timeoutMs}ms) loading ${UrlSecurityPolicy.redactUrlSecrets(endpointUrl)}`);
                fail('Playback timed out');
            }, timeoutMs);

            const video = this.video;

            if (window.Hls?.isSupported?.()) {
                const isAndroid = typeof navigator !== 'undefined' && /Android/i.test(navigator.userAgent || '');
                const channelHeaders = headers;
                const useElectronHeaderBridge = !StreamOptimizer.canUseProxy()
                    && Boolean(channelHeaders['User-Agent'] || channelHeaders['Referer'] || channelHeaders['Origin']);

                const hls = new window.Hls({
                    enableWorker: typeof Worker !== 'undefined',
                    lowLatencyMode: !this.isPreview,
                    backBufferLength: this.isPreview ? 2 : (isAndroid ? 8 : 30),
                    maxBufferLength: this.isPreview ? 3 : (isAndroid ? 10 : 14),
                    maxMaxBufferLength: this.isPreview ? 6 : (isAndroid ? 15 : 28),
                    liveSyncDurationCount: this.isPreview ? 1 : 2,
                    initialLiveManifestSize: 1,
                    manifestLoadingTimeOut: this.isPreview ? 3500 : 5500,
                    manifestLoadingMaxRetry: 0,
                    levelLoadingTimeOut: this.isPreview ? 3500 : 5500,
                    levelLoadingMaxRetry: 0,
                    fragLoadingTimeOut: 5500,
                    fragLoadingMaxRetry: 1,
                    startLevel: this.isPreview ? 0 : -1,
                    capLevelToPlayerSize: true,
                    ...(useElectronHeaderBridge ? {
                        xhrSetup: (xhr) => {
                            if (channelHeaders['User-Agent']) xhr.setRequestHeader('X-IVIDS-User-Agent', channelHeaders['User-Agent']);
                            if (channelHeaders['Referer']) xhr.setRequestHeader('X-IVIDS-Referer', channelHeaders['Referer']);
                            if (channelHeaders['Origin']) xhr.setRequestHeader('X-IVIDS-Origin', channelHeaders['Origin']);
                        }
                    } : {})
                });

                this.hls = hls;

                /** Report the quality of the first frame from the current HLS attempt. */
                const onVideoPlaying = () => {
                    video.removeEventListener('playing', onVideoPlaying);
                    if (this._cancelActiveAttempt !== cancel || this.hls !== hls) return;
                    let detectedQuality = channel.quality || (this.isPreview ? 'SD' : 'HD');
                    if (video.videoHeight >= 2160) detectedQuality = '4K UHD';
                    else if (video.videoHeight >= 1080) detectedQuality = 'FHD 1080p';
                    else if (video.videoHeight >= 720) detectedQuality = 'HD 720p';
                    finish(true, detectedQuality);
                };
                this._activeAttemptCleanup = () => video.removeEventListener('playing', onVideoPlaying);
                video.addEventListener('playing', onVideoPlaying);

                hls.on(window.Hls.Events.MANIFEST_PARSED, () => {
                    if (this._cancelActiveAttempt !== cancel || this.hls !== hls) return;
                    if (this.onTracksUpdated) this.onTracksUpdated(this.getStreamOptions());
                    Promise.resolve().then(() => {
                        if (this.hls === hls) return video.play();
                    }).catch((err) => {
                        if (this.hls !== hls || err?.name === 'AbortError') return;
                        fail('Video playback could not start');
                    });
                });

                hls.on(window.Hls.Events.AUDIO_TRACKS_UPDATED, () => {
                    if (this.hls === hls && this.onTracksUpdated) {
                        this.onTracksUpdated(this.getStreamOptions());
                    }
                });

                hls.on(window.Hls.Events.SUBTITLE_TRACKS_UPDATED, () => {
                    if (this.hls === hls && this.onTracksUpdated) {
                        this.onTracksUpdated(this.getStreamOptions());
                    }
                });

                hls.on(window.Hls.Events.ERROR, (event, data) => {
                    if (this._cancelActiveAttempt !== cancel || this.hls !== hls) return;
                    if (!data.fatal) return;

                    if (data.type === window.Hls.ErrorTypes.MEDIA_ERROR && !mediaRecoveryAttempted) {
                        mediaRecoveryAttempted = true;
                        try {
                            hls.recoverMediaError();
                            return;
                        } catch (recErr) {
                            // Fall through to fail this stage
                        }
                    }

                    // Fall back to native <video> for direct MP4/MP3/AAC/Shoutcast streams that fail HLS manifest parsing
                    if (!settled && data.details === window.Hls.ErrorDetails?.MANIFEST_PARSING_ERROR) {
                        video.removeEventListener('playing', onVideoPlaying);
                        this.hls = null;
                        try {
                            hls.stopLoad();
                            hls.detachMedia();
                            hls.destroy();
                        } catch (_) {}
                        this._startNativePlayback(video, endpointUrl, channel.quality || 'HD', cancel, finish, fail);
                        return;
                    }

                    const statusCode = data?.response?.code;
                    console.warn(`[LiveStreamEngine] Fatal HLS error (${data.type}/${data.details}, status=${statusCode || 'n/a'}) on ${UrlSecurityPolicy.redactUrlSecrets(endpointUrl)}`);
                    const isProxied = endpointUrl.includes('/proxy?');
                    const skipFallback = isProxied && (statusCode === 502 || statusCode === 504);
                    if (isProxied && (statusCode === 502 || statusCode === 504)) {
                        const deadHost = LiveStreamEngine._extractUpstreamHost(endpointUrl);
                        if (deadHost) LiveStreamEngine._markHostDead(deadHost);
                    }

                    fail('Stream playback failed', skipFallback);
                });

                hls.loadSource(endpointUrl);
                hls.attachMedia(video);
            } else {
                this._startNativePlayback(video, endpointUrl, channel.quality || 'HD', cancel, finish, fail);
            }
        });
    }

    /**
     * Attempts native HTMLVideoElement playback for Safari HLS or direct non-HLS media streams (MP4/MP3/AAC).
     *
     * @param {HTMLVideoElement} video - Target video DOM element.
     * @param {string} endpointUrl - Stream URL to load.
     * @param {string} qualityLabel - Quality badge label.
     * @param {Function} cancel - Identity of the active stream attempt.
     * @param {Function} finish - Completion callback `(success, qualityLabel) => void`.
     * @param {Function} fail - Reports native loading or playback failure.
     */
    _startNativePlayback(video, endpointUrl, qualityLabel, cancel, finish, fail) {
        if (this._cancelActiveAttempt !== cancel) return;

        /** Notify callers after the native player renders. */
        const onPlaying = () => {
            video.removeEventListener('playing', onPlaying);
            finish(true, qualityLabel);
        };
        /** Send startup and midstream errors through the same active-attempt handler. */
        const onError = () => {
            console.warn(`[LiveStreamEngine] Native video error (code=${video.error?.code || 'unknown'}) on ${UrlSecurityPolicy.redactUrlSecrets(endpointUrl)}`);
            fail('Native video playback failed');
        };
        /** Detach all listeners from this native source before replacing it. */
        const cleanupNativeListeners = () => {
            video.removeEventListener('playing', onPlaying);
            video.removeEventListener('error', onError);
        };
        this._activeAttemptCleanup = cleanupNativeListeners;

        video.addEventListener('playing', onPlaying);
        video.addEventListener('error', onError);
        video.src = endpointUrl;
        Promise.resolve().then(() => {
            if (this._cancelActiveAttempt === cancel) return video.play();
        }).catch((err) => {
            if (err?.name === 'AbortError') return;
            fail('Video playback could not start');
        });
    }

    /**
     * Clears the startup watchdog timer.
     */
    _clearWatchdog() {
        if (this.watchdogTimer) {
            clearTimeout(this.watchdogTimer);
            this.watchdogTimer = null;
        }
    }

    /**
     * Settles pending startup, detaches listeners, and resets the active media source.
     */
    _cleanupCurrentAttempt() {
        this._clearWatchdog();
        if (this._cancelActiveAttempt) {
            const cancel = this._cancelActiveAttempt;
            this._cancelActiveAttempt = null;
            cancel();
        }
        if (this._activeAttemptCleanup) {
            const cleanupFn = this._activeAttemptCleanup;
            this._activeAttemptCleanup = null;
            try { cleanupFn(); } catch (_) {}
        }
        if (this.hls) {
            const hls = this.hls;
            this.hls = null;
            try {
                hls.destroy();
            } catch (e) {
                // Ignore destroy errors
            }
        }
        if (this.video) {
            try {
                this.video.pause();
                if (this.video.hasAttribute('src') || this.video.src) {
                    this.video.removeAttribute('src');
                    this.video.load();
                }
            } catch (e) {
                // Ignore media reset errors
            }
        }
    }

    /**
     * Stops playback immediately when active and invalidates any in-flight stream load attempts.
     */
    stop() {
        this.cancelNativeStreamSession();
        if (!this.hls && !this.activeChannel && !this.watchdogTimer) {
            return;
        }
        this.generationId++;
        this._cleanupCurrentAttempt();
        this.activeChannel = null;
    }

    /** Cancels pending Android upstream connections and segment requests for this engine generation. */
    cancelNativeStreamSession() {
        if (this._nativeStreamSession && typeof window !== 'undefined') {
            window.AndroidSettings?.cancelStreamSession?.(this._nativeStreamSession);
        }
        this._nativeStreamSession = null;
    }

    /**
     * Returns available quality levels, audio tracks, and subtitle tracks for the active stream.
     *
     * @returns {{qualities: Array, currentQuality: number, audioTracks: Array, currentAudioTrack: number, subtitleTracks: Array, currentSubtitleTrack: number}}
     */
    getStreamOptions() {
        const result = {
            qualities: [],
            currentQuality: -1,
            audioTracks: [],
            currentAudioTrack: -1,
            subtitleTracks: [],
            currentSubtitleTrack: -1
        };

        if (this.hls) {
            if (Array.isArray(this.hls.levels) && this.hls.levels.length > 1) {
                result.qualities = this.hls.levels.map((lvl, idx) => ({
                    index: idx,
                    label: lvl.height ? `${lvl.height}p` : `${Math.max(1, Math.round((lvl.bitrate || 0) / 1000))} kbps`
                }));
                result.currentQuality = this.hls.autoLevelEnabled ? -1 : this.hls.currentLevel;
            }
            if (Array.isArray(this.hls.audioTracks) && this.hls.audioTracks.length > 1) {
                result.audioTracks = this.hls.audioTracks.map((t, idx) => ({
                    index: idx,
                    label: t.name || '',
                    lang: t.lang || '',
                    fallbackKind: 'audio',
                    trackNumber: idx + 1
                }));
                result.currentAudioTrack = typeof this.hls.audioTrack === 'number' ? this.hls.audioTrack : 0;
            }
            if (Array.isArray(this.hls.subtitleTracks) && this.hls.subtitleTracks.length > 0) {
                result.subtitleTracks = this.hls.subtitleTracks.map((t, idx) => ({
                    index: idx,
                    label: t.name || '',
                    lang: t.lang || '',
                    fallbackKind: 'subtitle',
                    trackNumber: idx + 1
                }));
                result.currentSubtitleTrack = typeof this.hls.subtitleTrack === 'number' ? this.hls.subtitleTrack : -1;
            }
        } else if (this.video && this.video.textTracks && this.video.textTracks.length > 0) {
            const tracks = Array.from(this.video.textTracks);
            result.subtitleTracks = tracks.map((t, idx) => ({
                index: idx,
                label: t.label || '',
                lang: t.language || '',
                fallbackKind: 'subtitle',
                trackNumber: idx + 1
            }));
            result.currentSubtitleTrack = tracks.findIndex(t => t.mode === 'showing');
        }

        return result;
    }

    /**
     * Switches HLS video quality level (-1 restores automatic adaptive selection).
     *
     * @param {number} levelIndex - Target HLS level index or -1 for Auto.
     */
    setQualityLevel(levelIndex) {
        if (!this.hls) return;
        this.hls.currentLevel = levelIndex;
        this.hls.nextLevel = levelIndex;
    }

    /**
     * Switches the active HLS audio track by index.
     *
     * @param {number} trackIndex - Target audio track index.
     */
    setAudioTrack(trackIndex) {
        if (!this.hls || trackIndex < 0) return;
        this.hls.audioTrack = trackIndex;
    }

    /**
     * Switches the active subtitle track (-1 disables subtitles).
     *
     * @param {number} trackIndex - Target subtitle track index or -1 to disable.
     */
    setSubtitleTrack(trackIndex) {
        if (this.hls) {
            this.hls.subtitleTrack = trackIndex;
            this.hls.subtitleDisplay = trackIndex >= 0;
        }
        if (this.video && this.video.textTracks) {
            Array.from(this.video.textTracks).forEach((track, idx) => {
                track.mode = idx === trackIndex ? 'showing' : 'disabled';
            });
        }
    }

    /**
     * Destroys the engine and releases all media resources.
     */
    destroy() {
        this.stop();
        this.video = null;
    }
}

/** Session map of upstream hostnames temporarily quarantined (30s TTL) after 502/504 failures. */
LiveStreamEngine._deadHosts = new Map();
