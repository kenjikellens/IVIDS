/** Windows JavaFX has proven progressive decoding; preserve the existing browser path for all other queues. */
export class DesktopVodEligibility {
    static progressive(rawUrl) {
        if (typeof rawUrl !== 'string' || !/^https?:\/\//i.test(rawUrl) || rawUrl.trim() !== rawUrl) return false;
        try {
            const url = new URL(rawUrl);
            return (url.protocol === 'https:' || url.protocol === 'http:') && !url.username && !url.password &&
                /\.(?:mp4|m4v)$/i.test(url.pathname);
        } catch { return false; }
    }

    /** The entire original ordered queue must be native-compatible. Never filter, sort or rewrite it. */
    static allows(queue, selected) {
        if (!Array.isArray(queue) || !queue.length || !queue.includes(selected)) return false;
        for (const url of queue) if (!this.progressive(url)) return false;
        return true;
    }
}

/** Resolves a native manual receipt back to an exact raw source already owned by the web renderer. */
export class DesktopVodDirectReceipt {
    static async find(streams, digest, isCurrent, subtle = globalThis.crypto?.subtle) {
        if (!/^[a-f0-9]{64}$/.test(digest) || !subtle || !isCurrent()) return null;
        try {
            for (let i = 0; i < streams.length; i++) {
                const stream = streams[i];
                const raw = stream?.rawUrl;
                if (typeof raw !== 'string') continue;
                const bytes = new Uint8Array(await subtle.digest('SHA-256', new TextEncoder().encode(raw)));
                if (!isCurrent()) return null;
                const actual = Array.from(bytes, value => value.toString(16).padStart(2, '0')).join('');
                // The descriptor may have changed while awaiting the digest; no stale row may commit.
                if (actual === digest && streams[i] === stream && stream.rawUrl === raw) return { index: i, stream, raw };
            }
        } catch { /* No authorization or hashing ambiguity can select another stream. */ }
        return null;
    }
}
