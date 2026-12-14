/**
 * M3uProvider Strategy
 * ====================
 * Concrete provider that fetches and parses standard M3U/M3U8 playlists
 * from remote HTTP/HTTPS URLs (including GitHub Free-TV, regional lists, and custom user M3U URLs).
 */

import { BaseStreamProvider } from './base-provider.js';
import { M3UParser } from '../../m3u-parser.js';
import { proxyUrl } from '../../../gui/js/utils/proxy.js';
import { StreamOptimizer } from '../core/stream-optimizer.js';

export class M3uProvider extends BaseStreamProvider {
    /**
     * Initializes an M3U playlist provider.
     * 
     * @param {string} id - Unique source identifier.
     * @param {string} name - Source name.
     * @param {string} url - Remote M3U playlist URL.
     * @param {Object} [options] - Optional category, priority, and country tags.
     */
    constructor(id, name, url, options = {}) {
        super(id, name, options);
        this.url = (url || '').trim();
        this.countryTag = options.country ? options.country.toLowerCase().trim() : '';
    }

    /**
     * Unwraps accidental /proxy?url= wrappers when a proxy server rewrites playlist entries.
     * Ensures stored Channel URLs always hold direct upstream HTTP/HTTPS endpoints.
     *
     * @param {string} rawUrl - Parsed entry URL from M3U text.
     * @returns {string} Unwrapped upstream HTTP/HTTPS URL or original string.
     */
    _unwrapProxyEntryUrl(rawUrl) {
        if (!rawUrl || !rawUrl.includes('/proxy?url=')) return rawUrl;
        try {
            const parsed = new URL(rawUrl, 'http://localhost');
            const unwrapped = parsed.searchParams.get('url');
            return unwrapped || rawUrl;
        } catch (_) {
            return rawUrl;
        }
    }

    /**
     * Fetches the playlist content (using direct CORS first for public GitHub/iptv-org playlists,
     * falling back to the local proxy with raw=1) and returns normalized Channel instances with explicit country metadata.
     *
     * @returns {Promise<Array<Channel>>} Parsed channels.
     */
    async fetchChannels() {
        if (!this.url || !this.enabled) return [];

        try {
            const optimizedPlaylistUrl = StreamOptimizer.optimizePlaylistUrl(this.url);
            let response = null;

            // Public GitHub/iptv-org playlists support direct CORS and fetch 10x faster directly
            const isCorsSafePublic = /^https:\/\/(raw\.githubusercontent\.com|iptv-org\.github\.io)\//i.test(optimizedPlaylistUrl);
            if (isCorsSafePublic) {
                try {
                    response = await this.fetchWithTimeout(optimizedPlaylistUrl);
                } catch (directErr) {
                    console.warn(`[M3uProvider] Direct CORS fetch failed for ${this.name}; retrying via proxy:`, directErr?.message || directErr);
                    response = null;
                }
            }

            if (!response || !response.ok) {
                const proxiedUrl = proxyUrl(optimizedPlaylistUrl);
                const rawTargetUrl = proxiedUrl.includes('/proxy?') && !proxiedUrl.includes('&raw=')
                    ? `${proxiedUrl}&raw=1`
                    : proxiedUrl;
                response = await this.fetchWithTimeout(rawTargetUrl);
            }

            if (!response.ok) {
                console.warn(`[M3uProvider] HTTP error ${response.status} for ${this.name} (${this.url})`);
                return [];
            }

            const rawText = await response.text();
            const parsedItems = M3UParser.parse(rawText);

            const normalizedChannels = parsedItems
                .map(item => ({ ...item, url: this._unwrapProxyEntryUrl((item.url || '').trim()) }))
                .filter(item => {
                    const rawName = (item.name || '').toLowerCase();
                    const rawUrl = (item.url || '').toLowerCase();
                    if (!rawUrl.startsWith('http://') && !rawUrl.startsWith('https://')) return false;
                    // Skip only explicitly DRM-encrypted streams
                    if (/\[drm\]/i.test(rawName)) {
                        return false;
                    }
                    return true;
                })
                .map(item => {
                    const cleanName = (item.name || '').replace(/\s*\[geo-?blocked\]\s*/gi, ' ').trim();
                    const group = item.group || this.category;
                    const extraTags = this.countryTag ? [this.countryTag] : [];
                    const reqHeaders = StreamOptimizer.getRequiredHeaders(item.url);
                    const mergedHeaders = { ...reqHeaders, ...(item.headers || {}) };
                    return this.createChannel({
                        name: cleanName || item.name,
                        url: item.url,
                        logo: item.logo || '',
                        group: group,
                        groupTags: extraTags,
                        country: this.countryTag,
                        tvgId: item.tvgId || '',
                        headers: mergedHeaders
                    });
                });

            if (parsedItems.length > 0 && normalizedChannels.length === 0) {
                console.warn(`[M3uProvider] All ${parsedItems.length} parsed entries were filtered out for ${this.name}`);
            }
            return normalizedChannels;
        } catch (error) {
            console.warn(`[M3uProvider] Failed to load ${this.name} (${this.url}):`, error?.name || '', error?.message || error);
            return [];
        }
    }
}
