const SCRIPT_LOAD_TIMEOUT_MS = 10000;

/**
 * HlsLoader - Lazily injects and caches the Hls.js decoder bundle on demand.
 * Eliminates the 412 KB Hls.js parse/compile overhead from cold startup when only browsing VOD/UI views.
 */
export class HlsLoader {
    static _loadPromise = null;

    /**
     * Checks whether the global Hls constructor is already loaded and available on window.
     * Uses window.Hls without mutating DOM or storage state.
     * @returns {boolean} True when Hls.js is loaded in the active window.
     */
    static isReady() {
        return Boolean(typeof window !== 'undefined' && typeof window.Hls === 'function');
    }

    /**
     * Shares one pending HLS load across playback requests and releases it after completion.
     * @returns {Promise<Function|null>} Resolves to the window.Hls constructor or null if loading failed.
     */
    static ensureLoaded() {
        if (this.isReady()) {
            return Promise.resolve(window.Hls);
        }
        if (typeof document === 'undefined' || !document.head) {
            return Promise.resolve(null);
        }
        if (!this._loadPromise) {
            this._loadPromise = this.loadScript().finally(() => {
                this._loadPromise = null;
            });
        }
        return this._loadPromise;
    }

    /** Load the bundled decoder and allow the next playback request to retry a failed load. */
    static loadScript() {
        return new Promise(resolve => {
            const script = document.createElement('script');
            script.src = new URL('./hls.min.js', import.meta.url).href;
            script.async = true;

            /** Release the event handlers and discard the script if the decoder is unavailable. */
            const finish = () => {
                clearTimeout(timeout);
                script.onload = null;
                script.onerror = null;
                const hls = this.isReady() ? window.Hls : null;
                if (!hls) {
                    script.remove();
                    console.warn('[HlsLoader] The bundled HLS decoder could not be loaded.');
                }
                resolve(hls);
            };
            const timeout = setTimeout(finish, SCRIPT_LOAD_TIMEOUT_MS);
            script.onload = finish;
            script.onerror = finish;
            try {
                document.head.appendChild(script);
            } catch {
                finish();
            }
        });
    }
}
