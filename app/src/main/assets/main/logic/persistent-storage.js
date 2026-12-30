/**
 * PersistentStorage provides a unified storage interface that automatically chooses between
 * Android's native SharedPreferences (via the window.AndroidSettings bridge) and standard
 * Web localStorage.
 *
 * It uses a dual-write approach on Android: writing to both SharedPreferences and localStorage.
 * When reading on Android, if a key exists in SharedPreferences but is missing from localStorage
 * (e.g. after an app update where WebView data was cleared), it automatically restores the value
 * to localStorage.
 */
class PersistentStorage {
    /** Static in-memory read-through cache to avoid repeated synchronous Android bridge calls */
    static _memCache = new Map();
    static _writeObservers = new Set();

    /** Optional local observers see only key names, never protected values. */
    static subscribeWrites(observer) {
        this._writeObservers.add(observer);
        return () => this._writeObservers.delete(observer);
    }

    static notifyWrite(key) {
        for (const observer of this._writeObservers) {
            try { observer(key); } catch { /* Optional observers cannot prevent persistence. */ }
        }
    }

    /** Identifies settings and cloud-session keys containing provider credentials or personal data. */
    static isProtectedKey(key) {
        return key === 'ivids-settings' || key === 'ivids-cloud-session' || /^ivids-.*-settings$/.test(key);
    }

    /** Returns the native storage implementation, if available for this key. */
    static nativeStorage(key) {
        if (window.AndroidSettings?.getString) return window.AndroidSettings;
        if (this.isProtectedKey(key) && window.ElectronAPI?.getStoredPreference) {
            return {
                getString: window.ElectronAPI.getStoredPreference,
                setString: window.ElectronAPI.setStoredPreference,
                remove: window.ElectronAPI.removeStoredPreference
            };
        }
        return null;
    }

    /**
     * Retrieves an item from storage.
     * Checks in-memory cache first, then on Android checks SharedPreferences. If found in SharedPreferences
     * but not in localStorage, it restores it to localStorage. If not found, it falls back to localStorage.
     *
     * @param {string} key - The key of the item to retrieve.
     * @returns {string|null} The stored value, or null if not found.
     */
    static getItem(key) {
        if (PersistentStorage._memCache.has(key)) {
            return PersistentStorage._memCache.get(key);
        }

        let result = null;
        const native = PersistentStorage.nativeStorage(key);
        const protectedKey = PersistentStorage.isProtectedKey(key);

        if (native) {
            try {
                const nativeValue = native.getString(key);
                if (nativeValue !== null && nativeValue !== undefined && nativeValue !== 'null' && nativeValue !== 'undefined') {
                    // Check if it's missing in localStorage and restore it if needed
                    const localValue = localStorage.getItem(key);
                    if (protectedKey) {
                        localStorage.removeItem(key);
                    } else if (localValue === null || localValue === 'null' || localValue === 'undefined') {
                        console.log(`PersistentStorage: Restoring key "${key}" from SharedPreferences to localStorage`);
                        localStorage.setItem(key, nativeValue);
                    }
                    result = nativeValue;
                }
            } catch (e) {
                console.error(`PersistentStorage: Error reading "${key}" from AndroidSettings`, e);
            }
        }

        if (result === null) {
            const localValue = localStorage.getItem(key);
            if (localValue !== 'null' && localValue !== 'undefined' && localValue !== null) {
                result = localValue;
                try {
                    if (protectedKey && native?.setString(key, localValue) === true) localStorage.removeItem(key);
                    if (key === 'ivids-cloud-session' && native) localStorage.removeItem(key);
                } catch (error) {
                    console.warn('PersistentStorage: Could not migrate preference to native storage', error.name);
                }
            }
        }

        PersistentStorage._memCache.set(key, result);
        return result;
    }

    /**
     * Stores an item in storage.
     * On Android, it writes to both SharedPreferences and localStorage.
     * On other platforms, it writes only to localStorage.
     *
     * @param {string} key - The key of the item to store.
     * @param {string} value - The value to store.
     */
    static setItem(key, value) {
        // Normalize value to a string
        const stringValue = typeof value === 'string' ? value : String(value);
        
        PersistentStorage._memCache.set(key, stringValue);

        const native = PersistentStorage.nativeStorage(key);
        if (native) {
            try {
                const saved = native.setString(key, stringValue);
                if (PersistentStorage.isProtectedKey(key) && saved === true) {
                    localStorage.removeItem(key);
                    PersistentStorage.notifyWrite(key);
                    return;
                }
            } catch (e) {
                console.error(`PersistentStorage: Error writing "${key}" to AndroidSettings`, e);
            }
        }
        // An unavailable native keystore must not silently persist a refresh token in plaintext.
        if (key === 'ivids-cloud-session' && native) {
            try { native.remove(key); } catch { /* Continue with the in-memory session. */ }
            localStorage.removeItem(key);
            PersistentStorage.notifyWrite(key);
            return;
        }
        localStorage.setItem(key, stringValue);
        PersistentStorage.notifyWrite(key);
    }

    /**
     * Removes an item from storage.
     * On Android, it removes from both SharedPreferences and localStorage.
     *
     * @param {string} key - The key of the item to remove.
     */
    static removeItem(key) {
        PersistentStorage._memCache.delete(key);

        const native = PersistentStorage.nativeStorage(key);
        if (native) {
            try {
                native.remove(key);
            } catch (e) {
                console.error(`PersistentStorage: Error removing "${key}" from AndroidSettings`, e);
            }
        }
        localStorage.removeItem(key);
        PersistentStorage.notifyWrite(key);
    }

    /**
     * Clears the in-memory read-through cache.
     */
    static clearMemCache() {
        PersistentStorage._memCache.clear();
    }
}

export { PersistentStorage };
