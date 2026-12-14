/**
 * FlagEmojiPolyfill - Defers loading the external Twemoji country-flag font polyfill until language pickers open.
 * Prevents downloading an external webfont CDN payload during initial app startup.
 */
export class FlagEmojiPolyfill {
    static _loaded = false;
    static _loadPromise = null;

    /**
     * Imports the country-flag-emoji-polyfill ESM bundle once and activates font rendering on demand.
     * Mutates document styles via the third-party polyfill only when language selection UI needs flag glyphs.
     * @returns {Promise<boolean>} Resolves true when polyfill succeeded, or false on network/runtime failure.
     */
    static ensureLoaded() {
        if (this._loaded) {
            return Promise.resolve(true);
        }
        if (this._loadPromise) {
            return this._loadPromise;
        }

        this._loadPromise = import('https://cdn.jsdelivr.net/npm/country-flag-emoji-polyfill@0.1.7/+esm')
            .then(async ({ polyfillCountryFlagEmojis }) => {
                try {
                    polyfillCountryFlagEmojis();
                    if (typeof document !== 'undefined' && document.fonts && typeof document.fonts.load === 'function') {
                        await document.fonts.load('1em "Twemoji Country Flags"').catch(() => {});
                    }
                    this._loaded = true;
                    return true;
                } catch (err) {
                    console.warn('FlagEmojiPolyfill: Activation failed:', err);
                    return false;
                }
            })
            .catch((err) => {
                console.warn('FlagEmojiPolyfill: Failed to load polyfill script:', err);
                this._loadPromise = null;
                return false;
            });

        return this._loadPromise;
    }
}
