/**
 * CacheManager - Simple TTL-based cache for API responses.
 * Uses a hybrid approach: In-memory (fast) and SessionStorage (survives page refreshes but not app restart).
 * Runs a periodic cleanup sweep every 5 minutes to prevent storage quota pressure.
 */
class CacheManager {
    constructor() {
        this.memoryCache = new Map();
        this.PREFIX = 'ivids_api_cache_';
        this.MAX_MEMORY_ITEMS = 50; // Prevent unbounded memory growth
        this.MAX_SESSION_ENTRY_BYTES = 48 * 1024;
        this._pendingStorageWrites = new Map();
        this._flushTimer = null;
        this._startPeriodicCleanup();
    }

    /**
     * Checks if a key exists in cache and is not expired, without deserializing the value.
     * Useful for quick existence checks before committing to a full get().
     */
    has(key) {
        if (this.memoryCache.has(key)) {
            const memItem = this.memoryCache.get(key);
            if (Date.now() < memItem.expiry) return true;
            this.memoryCache.delete(key);
        }
        if (this._pendingStorageWrites.has(key)) {
            const pending = this._pendingStorageWrites.get(key);
            if (Date.now() < pending.expiry) return true;
            this._pendingStorageWrites.delete(key);
        }
        try {
            const stored = sessionStorage.getItem(this.PREFIX + key);
            if (stored) {
                const { expiry } = JSON.parse(stored);
                if (Date.now() < expiry) return true;
                sessionStorage.removeItem(this.PREFIX + key);
            }
        } catch (e) { /* ignore */ }
        return false;
    }

    /**
     * Gets a cached item by key if it exists and has not expired.
     * Checks in-memory first, then falls back to SessionStorage with memory backfill.
     */
    get(key) {
        // 1. Check Memory
        if (this.memoryCache.has(key)) {
            const memItem = this.memoryCache.get(key);
            if (Date.now() < memItem.expiry) {
                // Refresh position in Map (LRU)
                this.memoryCache.delete(key);
                this.memoryCache.set(key, memItem);
                return memItem.value;
            }
            this.memoryCache.delete(key);
        }

        if (this._pendingStorageWrites.has(key)) {
            const pending = this._pendingStorageWrites.get(key);
            if (Date.now() < pending.expiry) {
                this.setMemoryCache(key, pending);
                return pending.value;
            }
            this._pendingStorageWrites.delete(key);
        }

        // 2. Check Session Storage
        if (this._pendingStorageWrites.has(key)) {
            const pending = this._pendingStorageWrites.get(key);
            if (Date.now() < pending.expiry) return true;
            this._pendingStorageWrites.delete(key);
        }
        try {
            const stored = sessionStorage.getItem(this.PREFIX + key);
            if (stored) {
                const parsed = JSON.parse(stored);
                if (Date.now() < parsed.expiry) {
                    // Backfill memory directly with the parsed object (avoids extra allocation)
                    this.setMemoryCache(key, parsed);
                    return parsed.value;
                }
                sessionStorage.removeItem(this.PREFIX + key);
            }
        } catch (e) {
            console.warn('CacheManager: Storage error', e);
        }

        return null;
    }

    /**
     * Caches a value in LRU memory immediately and schedules non-blocking sessionStorage persistence.
     * Skips oversized serialized entries to prevent quota stalls on Android WebView.
     * @param {string} key - Cache entry key.
     * @param {any} value - Payload to cache.
     * @param {number} [ttlMinutes=10] - Entry lifetime in minutes.
     */
    set(key, value, ttlMinutes = 10) {
        const expiry = Date.now() + (ttlMinutes * 60 * 1000);
        const item = { value, expiry };

        // Save to memory
        this.setMemoryCache(key, item);
        this._pendingStorageWrites.set(key, item);
        this._scheduleStorageFlush();
    }

    /**
     * Defers JSON serialization and sessionStorage writes to idle time so scroll and render stay smooth.
     */
    _scheduleStorageFlush() {
        if (this._flushTimer !== null) return;
        const runFlush = () => {
            this._flushTimer = null;
            this._flushPendingWrites();
        };
        if (typeof window !== 'undefined' && typeof window.requestIdleCallback === 'function') {
            this._flushTimer = window.requestIdleCallback(runFlush, { timeout: 1500 });
        } else {
            this._flushTimer = setTimeout(runFlush, 100);
        }
    }

    /**
     * Flushes queued cache entries to sessionStorage while skipping payloads larger than MAX_SESSION_ENTRY_BYTES.
     */
    _flushPendingWrites() {
        if (this._pendingStorageWrites.size === 0) return;
        const entries = Array.from(this._pendingStorageWrites.entries());
        this._pendingStorageWrites.clear();
        for (const [key, item] of entries) {
            try {
                const serialized = JSON.stringify(item);
                if (serialized.length > this.MAX_SESSION_ENTRY_BYTES) continue;
                sessionStorage.setItem(this.PREFIX + key, serialized);
            } catch (e) {
                if (e.name === 'QuotaExceededError') {
                    console.warn('CacheManager: SessionStorage quota exceeded, clearing old items');
                    this.clearExpiredStorage();
                    break;
                }
            }
        }
    }

    /**
     * Helper to set memory cache with LRU eviction.
     */
    setMemoryCache(key, item) {
        if (this.memoryCache.has(key)) {
            this.memoryCache.delete(key);
        } else if (this.memoryCache.size >= this.MAX_MEMORY_ITEMS) {
            // Remove oldest item (first key in Map)
            const firstKey = this.memoryCache.keys().next().value;
            this.memoryCache.delete(firstKey);
        }
        this.memoryCache.set(key, item);
    }

    /**
     * Clears in-memory cache, cancels pending deferred storage writes, and removes cached sessionStorage entries.
     */
    clear() {
        this.memoryCache.clear();
        this._pendingStorageWrites.clear();
        if (this._flushTimer !== null) {
            if (typeof window !== 'undefined' && typeof window.cancelIdleCallback === 'function') {
                try { window.cancelIdleCallback(this._flushTimer); } catch (_) { clearTimeout(this._flushTimer); }
            } else {
                clearTimeout(this._flushTimer);
            }
            this._flushTimer = null;
        }
        try {
            const keysToRemove = [];
            for (let i = 0; i < sessionStorage.length; i++) {
                const key = sessionStorage.key(i);
                if (key && key.startsWith(this.PREFIX)) keysToRemove.push(key);
            }
            keysToRemove.forEach(k => sessionStorage.removeItem(k));
        } catch (e) { }
    }

    /**
     * Sweeps expired items from sessionStorage to reclaim quota.
     * Called reactively on QuotaExceededError and periodically via background timer.
     */
    clearExpiredStorage() {
        try {
            const now = Date.now();
            const keysToRemove = [];
            for (let i = 0; i < sessionStorage.length; i++) {
                const key = sessionStorage.key(i);
                if (key && key.startsWith(this.PREFIX)) {
                    try {
                        const stored = sessionStorage.getItem(key);
                        if (stored) {
                            const { expiry } = JSON.parse(stored);
                            if (now >= expiry) keysToRemove.push(key);
                        }
                    } catch (e) { /* skip malformed entries */ }
                }
            }
            keysToRemove.forEach(k => sessionStorage.removeItem(k));
        } catch (e) { }
    }

    /**
     * Starts a background interval that sweeps expired cache entries every 5 minutes.
     * Prevents gradual sessionStorage quota pressure during long sessions.
     */
    _startPeriodicCleanup() {
        this._cleanupInterval = setInterval(() => {
            if (typeof window !== 'undefined' && 'requestIdleCallback' in window) {
                window.requestIdleCallback(() => this.clearExpiredStorage());
            } else {
                this.clearExpiredStorage();
            }
        }, 5 * 60 * 1000);
    }

    /**
     * Clears the periodic cleanup interval and purges all active memory cache entries.
     * This is used during application teardown or testing.
     */
    destroy() {
        if (this._cleanupInterval) {
            clearInterval(this._cleanupInterval);
            this._cleanupInterval = null;
        }
        this.clear();
    }
}

export const cacheManager = new CacheManager();
