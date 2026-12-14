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
     * Loads js/hls.min.js asynchronously once and deduplicates concurrent callers.
     * Appends a script tag to document.head on first HLS playback demand and resolves window.Hls or null.
     * @returns {Promise<Function|null>} Resolves to the window.Hls constructor or null if loading failed.
     */
    static ensureLoaded() {
        if (this.isReady()) {
            return Promise.resolve(window.Hls);
        }
        if (typeof document === 'undefined') {
            return Promise.resolve(null);
        }
        if (this._loadPromise) {
            return this._loadPromise;
        }

        this._loadPromise = new Promise((resolve) => {
            const existing = document.querySelector('script[data-ivids-hls="true"]');
            if (existing) {
                existing.addEventListener('load', () => resolve(this.isReady() ? window.Hls : null), { once: true });
                existing.addEventListener('error', () => {
                    this._loadPromise = null;
                    resolve(null);
                }, { once: true });
                return;
            }

            const script = document.createElement('script');
            script.src = 'js/hls.min.js';
            script.async = true;
            script.dataset.ividsHls = 'true';
            script.onload = () => {
                const ready = this.isReady();
                if (!ready) {
                    console.warn('[HlsLoader] js/hls.min.js loaded but window.Hls is unavailable.');
                }
                resolve(ready ? window.Hls : null);
            };
            script.onerror = (err) => {
                console.warn('[HlsLoader] Failed to load js/hls.min.js:', err?.message || 'network/script error');
                this._loadPromise = null;
                script.remove();
                resolve(null);
            };
            document.head.appendChild(script);
        });

        return this._loadPromise;
    }
}
