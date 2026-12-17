const DEFAULT_RETRY_SECONDS = 60;

/** Tracks temporary source limits and reports playback failures without logging signed media URLs. */
export class PlaybackDiagnostics {
    static rateLimitedHosts = new Map();

    /** Identify the actual stream host, including URLs passed through the application's proxy. */
    static getHost(rawUrl) {
        try {
            const value = typeof rawUrl === 'string' ? rawUrl : rawUrl?.href;
            if (!value || (!/^https?:\/\//i.test(value) && !value.startsWith('/proxy?'))) return '';
            const base = typeof window !== 'undefined' ? window.location.href : 'http://localhost/';
            let url = new URL(value, base);
            const isProxyHost = url.origin === new URL(base).origin || ['localhost', '127.0.0.1', 'appassets.androidplatform.net'].includes(url.hostname);
            if (isProxyHost && url.pathname === '/proxy' && url.searchParams.has('url')) {
                url = new URL(url.searchParams.get('url'));
            }
            return ['http:', 'https:'].includes(url.protocol) ? url.host.toLowerCase() : '';
        } catch {
            return '';
        }
    }

    /** Return the time specified by Retry-After, using a conservative default if it is missing. */
    static retrySeconds(retryAfter, now = Date.now()) {
        const value = typeof retryAfter === 'string' ? retryAfter.trim() : '';
        if (!value) return DEFAULT_RETRY_SECONDS;
        const seconds = /^\d+$/.test(value) ? Number(value) : Math.ceil((Date.parse(value) - now) / 1000);
        return Number.isSafeInteger(seconds) && seconds >= 0 ? Math.max(1, seconds) : DEFAULT_RETRY_SECONDS;
    }

    /** Return the remaining cooldown in seconds and discard expired entries. */
    static getCooldown(rawUrl) {
        const now = Date.now();
        for (const [host, until] of this.rateLimitedHosts) {
            if (until <= now) this.rateLimitedHosts.delete(host);
        }
        const until = this.rateLimitedHosts.get(this.getHost(rawUrl)) || 0;
        return Math.max(0, Math.ceil((until - now) / 1000));
    }

    /** Register a 429 response so subsequent automatic and manual attempts respect the cooldown. */
    static recordRateLimit(rawUrl, retryAfter) {
        const host = this.getHost(rawUrl);
        const seconds = Math.max(this.getCooldown(rawUrl), this.retrySeconds(retryAfter));
        if (host) this.rateLimitedHosts.set(host, Date.now() + seconds * 1000);
        console.warn('[IVIDS Player] Source rate limit', { host: host || 'unknown', status: 429, retryAfterSeconds: seconds });
        return seconds;
    }

    /** Report a stable failure reason and host so diagnostics remain safe to share. */
    static reportFailure(rawUrl, reason, status = null) {
        console.warn('[IVIDS Player] Playback failed', { host: this.getHost(rawUrl) || 'unknown', reason, status });
    }
}
