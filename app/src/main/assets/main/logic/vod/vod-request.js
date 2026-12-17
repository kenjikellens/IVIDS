import { PlaybackDiagnostics } from './playback-diagnostics.js';

/** Fetch and parse a provider response within the player's lifetime and a 15-second deadline. */
export async function fetchVodJson(url, options = {}, signal) {
    if (signal?.aborted || PlaybackDiagnostics.getCooldown(url)) return null;
    const controller = new AbortController();
    const cancel = () => controller.abort();
    const timer = setTimeout(cancel, 15000);
    signal?.addEventListener('abort', cancel, { once: true });
    try {
        const response = await fetch(url, { ...options, signal: controller.signal });
        if (response.status === 429) PlaybackDiagnostics.recordRateLimit(url, response.headers.get('Retry-After'));
        if (!response.ok) return null;
        if (response.status === 204) return {};
        return await response.json();
    } finally {
        clearTimeout(timer);
        signal?.removeEventListener('abort', cancel);
        controller.abort();
    }
}
