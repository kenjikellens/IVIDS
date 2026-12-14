/**
 * TizenBridge - Conditionally injects the Samsung Tizen Web Device API script only on Tizen runtimes.
 * Avoids synchronous blocking 404 script lookups during startup on Android TV, Mobile, and Electron Desktop.
 */
export class TizenBridge {
    static _loadPromise = null;

    /**
     * Detects whether the active browser or WebView environment is a Samsung Tizen TV.
     * Inspects window.tizen and navigator.userAgent without mutating global state.
     * @returns {boolean} True when running inside a Tizen WebView runtime.
     */
    static isTizenRuntime() {
        if (typeof window !== 'undefined' && typeof window.tizen !== 'undefined') {
            return true;
        }
        const ua = typeof navigator !== 'undefined' ? (navigator.userAgent || '') : '';
        return /Tizen/i.test(ua);
    }

    /**
     * Dynamically injects $WEBAPIS/webapis/webapis.js when running on Tizen and deduplicates repeat calls.
     * Appends the Tizen script to document.head only when isTizenRuntime() is true.
     * @returns {Promise<boolean>} Resolves true if loaded on Tizen, or false on non-Tizen/error.
     */
    static ensureLoaded() {
        if (!this.isTizenRuntime() || typeof document === 'undefined') {
            return Promise.resolve(false);
        }
        if (typeof window !== 'undefined' && typeof window.webapis !== 'undefined') {
            return Promise.resolve(true);
        }
        if (this._loadPromise) {
            return this._loadPromise;
        }

        this._loadPromise = new Promise((resolve) => {
            const script = document.createElement('script');
            script.src = '$WEBAPIS/webapis/webapis.js';
            script.async = true;
            script.onload = () => resolve(true);
            script.onerror = () => {
                this._loadPromise = null;
                resolve(false);
            };
            document.head.appendChild(script);
        });

        return this._loadPromise;
    }
}
