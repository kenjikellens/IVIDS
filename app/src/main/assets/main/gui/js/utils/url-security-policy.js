const ALLOWED_RELEASE_PATH_PREFIX = '/kenjikellens/ivids/';
const ALLOWED_GITHUB_ASSET_HOSTS = new Set([
    'objects.githubusercontent.com',
    'release-assets.githubusercontent.com'
]);
const XTREAM_LIVE_CREDENTIALS = /(\/live\/)[^/]+\/[^/]+(?=\/[^/]+\/?$)/i;

/**
 * UrlSecurityPolicy
 * =================
 * Centralizes URL protocol/origin allowlist checks and credential redaction across
 * release downloads, third-party video embeds, and diagnostic logs.
 */
export class UrlSecurityPolicy {
    /**
     * Validates that an external release or installer link targets official IVIDS GitHub repositories over HTTPS.
     * Rejects non-HTTPS schemes, embedded credentials, path traversal segments, and unknown third-party hosts.
     *
     * @param {string} rawUrl - Candidate external release or download URL.
     * @returns {boolean} True if safe to open externally or route to update downloaders.
     */
    static isAllowedReleaseUrl(rawUrl) {
        if (typeof rawUrl !== 'string' || !rawUrl.trim()) return false;
        try {
            const parsed = new URL(rawUrl.trim());
            if (parsed.protocol !== 'https:' || parsed.username || parsed.password) {
                return false;
            }
            const host = parsed.hostname.toLowerCase();
            if (host === 'github.com') {
                return parsed.pathname.toLowerCase().startsWith(ALLOWED_RELEASE_PATH_PREFIX)
                    && !parsed.pathname.includes('..');
            }
            return ALLOWED_GITHUB_ASSET_HOSTS.has(host);
        } catch {
            return false;
        }
    }

    /**
     * Validates that a third-party embed player URL uses http(s) and does not point to local/loopback origins.
     * Prevents javascript:, data:, file:, or internal local-network targets from loading inside player iframes.
     *
     * @param {string} rawUrl - Candidate iframe embed URL.
     * @returns {boolean} True when safe to assign as player iframe source.
     */
    static isSafeEmbedUrl(rawUrl) {
        if (typeof rawUrl !== 'string' || !rawUrl.trim()) return false;
        try {
            const parsed = new URL(rawUrl.trim());
            if (parsed.protocol !== 'https:' && parsed.protocol !== 'http:') {
                return false;
            }
            if (parsed.username || parsed.password) {
                return false;
            }
            const host = parsed.hostname.toLowerCase().replace(/^\[|\]$/g, '');
            if (host === 'localhost' || host === 'metadata' || host.endsWith('.localhost') || host.endsWith('.local') || host === 'metadata.google.internal') return false;
            if (host.includes(':')) return /^[23][0-9a-f]{3}:/i.test(host) && !/^(?:2001:db8|2001:0:|2002:)/i.test(host);
            const parts = host.split('.').map(Number);
            if (parts.length === 4 && parts.every(part => Number.isInteger(part) && part >= 0 && part <= 255)) {
                const [a, b] = parts;
                if (a === 0 || a === 10 || a === 127 || a >= 224 || a === 169 && b === 254 || a === 172 && b >= 16 && b <= 31 || a === 192 && b === 168 || a === 100 && b >= 64 && b <= 127 || a === 198 && (b === 18 || b === 19)) return false;
            }
            return true;
        } catch {
            return false;
        }
    }

    /**
     * Keeps the host and route visible in logs while hiding query values, fragments and stream credentials.
     * Shows the redacted upstream URL for one layer of the local stream proxy.
     *
     * @param {string} rawUrl - URL string that may contain query tokens or credentials.
     * @param {boolean} [includeProxyTarget=true] - Whether to include the redacted proxy target.
     * @returns {string} Sanitized URL string safe for console diagnostics.
     */
    static redactUrlSecrets(rawUrl, includeProxyTarget = true) {
        if (typeof rawUrl !== 'string' || !rawUrl.trim()) return '';
        try {
            const trimmed = rawUrl.trim();
            const isRelative = trimmed.startsWith('/') && !trimmed.startsWith('//');
            const parsed = isRelative ? new URL(trimmed, 'http://localhost') : new URL(trimmed);
            if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') return '[invalid-url]';
            if (parsed.username) parsed.username = '***';
            if (parsed.password) parsed.password = '***';
            parsed.pathname = parsed.pathname.replace(XTREAM_LIVE_CREDENTIALS, '$1***/***');
            parsed.hash = '';
            for (const key of new Set(parsed.searchParams.keys())) {
                const upstream = includeProxyTarget && parsed.pathname === '/proxy' && key.toLowerCase() === 'url'
                    ? parsed.searchParams.get(key)
                    : null;
                parsed.searchParams.set(key, upstream ? UrlSecurityPolicy.redactUrlSecrets(upstream, false) : '***');
            }
            return isRelative ? `${parsed.pathname}${parsed.search}` : parsed.toString();
        } catch {
            return '[invalid-url]';
        }
    }
}
