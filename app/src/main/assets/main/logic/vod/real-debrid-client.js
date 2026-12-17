/**
 * RealDebridClient
 * ================
 * Handles Real-Debrid credential detection (Settings token or PC local .env backup)
 * and resolves direct links or cached torrent hashes into playable HTTPS media URLs.
 */
import { isLocalhost as isLocalhostEnv } from '../../gui/js/utils/proxy.js';
import { fetchVodJson } from './vod-request.js';

export class RealDebridClient {
    /**
     * Initializes a RealDebridClient instance.
     *
     * @param {string} [userApiKey=''] - Optional user-supplied Real-Debrid API token from Settings.
     */
    constructor(userApiKey = '') {
        this.userApiKey = (userApiKey || '').trim();
        this._envStatusCache = null;
    }

    /**
     * Checks whether the local PC dev server exposes a .env Real-Debrid backup token
     * and whether the active credential has an active Real-Debrid Premium subscription.
     *
     * @returns {Promise<{envConfigured: boolean, hasPremium: boolean}>} Debrid credential status.
     */
    async getStatus(signal) {
        if (this._envStatusCache !== null) return this._envStatusCache;
        if (isLocalhostEnv()) {
            try {
                const headers = this.userApiKey ? { 'X-RD-Token': this.userApiKey } : {};
                const data = await fetchVodJson('/api/debrid/status', { headers }, signal);
                if (data) {
                    this._envStatusCache = {
                        envConfigured: Boolean(data?.envConfigured),
                        hasPremium: Boolean(data?.hasPremium)
                    };
                    return this._envStatusCache;
                }
            } catch {
                // Fall through to unconfigured status
            }
            return { envConfigured: false, hasPremium: false };
        }

        if (!this.userApiKey) {
            this._envStatusCache = { envConfigured: false, hasPremium: false };
            return this._envStatusCache;
        }

        try {
            const data = await fetchVodJson('https://api.real-debrid.com/rest/1.0/user', {
                headers: { Authorization: `Bearer ${this.userApiKey}` }
            }, signal);
            if (data) {
                const isPrem = Boolean(data?.type === 'premium' || Number(data?.premium || 0) > 0);
                this._envStatusCache = { envConfigured: false, hasPremium: isPrem };
                return this._envStatusCache;
            }
        } catch {
            // Network/API check failed cleanly
        }
        return { envConfigured: false, hasPremium: false };
    }

    /**
     * Checks whether the local PC dev server exposes a .env Real-Debrid backup token.
     *
     * @returns {Promise<boolean>} True if /api/debrid/status confirms a local backup token exists.
     */
    async isEnvBackupAvailable(signal) {
        const status = await this.getStatus(signal);
        return status.envConfigured;
    }

    /**
     * Checks whether the active Real-Debrid token belongs to a paid Premium account.
     *
     * @returns {Promise<boolean>} True when the token has active Premium days remaining.
     */
    async isPremiumActive(signal) {
        const status = await this.getStatus(signal);
        return status.hasPremium;
    }

    /**
     * Determines whether either a Settings API token or a local PC .env backup is available.
     *
     * @returns {Promise<boolean>} True when Debrid API requests can be authenticated.
     */
    async hasCredentials(signal) {
        if (this.userApiKey) return true;
        return this.isEnvBackupAvailable(signal);
    }

    /**
     * Resolves a Stremio stream entry (direct URL, hoster link, or cached infoHash)
     * into a browser/WebView playable stream URL.
     *
     * @param {Object} stream - Normalized Stremio stream descriptor.
     * @returns {Promise<string|null>} Direct or proxied HTTPS stream URL, or null on failure.
     */
    async resolveStreamUrl(stream, signal) {
        if (!stream || signal?.aborted) return null;

        if (stream.url && /^https?:\/\//i.test(stream.url)) {
            return stream.url;
        }

        if (!stream.infoHash) return null;
        if (!(await this.hasCredentials(signal)) || signal?.aborted) return null;

        if (isLocalhostEnv()) {
            return this._resolveMagnetViaLocalServer(stream.infoHash, stream.fileIdx, signal);
        }

        return this._resolveMagnetDirectly(stream.infoHash, stream.fileIdx, signal);
    }

    /**
     * Delegates magnet resolution to the local Python bridge (using UI key or .env backup).
     *
     * @param {string} infoHash - Lowercase 40-char BitTorrent SHA1 infoHash.
     * @param {number|undefined} fileIdx - Preferred file index within torrent.
     * @returns {Promise<string|null>} Resolved direct stream URL or null.
     */
    async _resolveMagnetViaLocalServer(infoHash, fileIdx, signal) {
        try {
            const data = await fetchVodJson('/api/debrid/resolve', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({
                    action: 'magnet',
                    infoHash,
                    fileIdx,
                    token: this.userApiKey
                })
            }, signal);
            return (data && data.status === 'success' && data.url) ? data.url : null;
        } catch {
            return null;
        }
    }

    /**
     * Resolves a cached torrent hash directly via api.real-debrid.com on Android WebView.
     *
     * @param {string} infoHash - Lowercase 40-char BitTorrent SHA1 infoHash.
     * @param {number|undefined} fileIdx - Preferred file index within torrent.
     * @returns {Promise<string|null>} Resolved direct HTTPS media URL or null.
     */
    async _resolveMagnetDirectly(infoHash, fileIdx, signal) {
        if (!this.userApiKey) return null;
        const base = 'https://api.real-debrid.com/rest/1.0';
        const authHeaders = { Authorization: `Bearer ${this.userApiKey}` };

        try {
            const addBody = new URLSearchParams({ magnet: `magnet:?xt=urn:btih:${infoHash}` });
            const added = await fetchVodJson(`${base}/torrents/addMagnet`, { method: 'POST', headers: authHeaders, body: addBody }, signal);
            if (!added?.id) return null;

            const info = await fetchVodJson(`${base}/torrents/info/${added.id}`, { headers: authHeaders }, signal);
            if (!info) return null;
            const files = Array.isArray(info?.files) ? info.files : [];

            let selectedId = null;
            if (typeof fileIdx === 'number' && fileIdx >= 0 && fileIdx < files.length) {
                selectedId = files[fileIdx].id;
            }
            if (!selectedId && files.length > 0) {
                const videoFiles = files.filter(f => /\.(mp4|mkv|webm|avi|mov|m4v)$/i.test(f.path || ''));
                const pool = videoFiles.length > 0 ? videoFiles : files;
                const largest = pool.reduce((best, cur) => ((cur.bytes || 0) > (best.bytes || 0) ? cur : best), pool[0]);
                selectedId = largest?.id;
            }
            if (!selectedId) return null;

            const selected = await fetchVodJson(`${base}/torrents/selectFiles/${added.id}`, {
                method: 'POST',
                headers: authHeaders,
                body: new URLSearchParams({ files: String(selectedId) })
            }, signal);
            if (!selected) return null;

            const afterInfo = await fetchVodJson(`${base}/torrents/info/${added.id}`, { headers: authHeaders }, signal);
            const firstLink = Array.isArray(afterInfo?.links) ? afterInfo.links[0] : null;
            if (!firstLink) return null;

            const unrestricted = await fetchVodJson(`${base}/unrestrict/link`, {
                method: 'POST',
                headers: authHeaders,
                body: new URLSearchParams({ link: firstLink })
            }, signal);
            return unrestricted?.download || null;
        } catch {
            return null;
        }
    }
}
