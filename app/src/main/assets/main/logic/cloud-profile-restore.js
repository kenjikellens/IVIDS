/** Safely seeds a fresh local profile from the existing cloud response without overwriting local edits. */
export class CloudProfileRestore {
    /** Receives the existing native-aware storage owner. */
    constructor(storage) {
        this.storage = storage;
    }

    /** Restores only known collections and display settings for this authenticated owner. */
    apply(owner, info) {
        if (typeof owner !== 'string' || !/^[\w-]{1,128}$/.test(owner) || !info || typeof info !== 'object') return null;
        const prefix = 'ivids-acc-' + owner;
        this.seed(prefix + '-user_playlists', info.playlists, 50, row => this.playlist(row), row => row.id,
            [prefix + '-playlists']);
        this.seed(prefix + '-recentlyWatched', info.recentlyWatched, 20, row => this.item(row, true),
            row => `${row.media_type}:${row.id}`);
        return this.preferences(prefix + '-settings', info.settings);
    }

    /** Treats an explicitly empty local collection as a deliberate edit, not missing data. */
    seed(key, rows, limit, normalize, identity, alternatives = []) {
        if (!Array.isArray(rows) || [key, ...alternatives].some(candidate => this.storage.getItem(candidate) != null)) return;
        const found = new Map();
        for (const candidate of rows.slice(0, limit)) {
            const row = normalize(candidate);
            if (row && !found.has(identity(row))) found.set(identity(row), row);
        }
        if (!rows.length || found.size) this.storage.setItem(key, JSON.stringify([...found.values()]));
    }

    /** Keeps only display preferences; existing local values and provider settings are untouched. */
    preferences(key, remote) {
        if (!remote || typeof remote !== 'object' || Array.isArray(remote)) return null;
        const raw = this.storage.getItem(key);
        let local;
        try { local = raw == null ? {} : JSON.parse(raw); } catch { return null; }
        if (!local || typeof local !== 'object' || Array.isArray(local)) return null;
        const safe = {};
        if (!Object.hasOwn(local, 'accentColor') && typeof remote.accentColor === 'string' &&
            /^#[0-9a-f]{6}$/i.test(remote.accentColor)) safe.accentColor = remote.accentColor;
        for (const field of ['includeAdult', 'dataSaver']) {
            if (!Object.hasOwn(local, field) && typeof remote[field] === 'boolean') safe[field] = remote[field];
        }
        if (Object.keys(safe).length) this.storage.setItem(key, JSON.stringify({ ...local, ...safe }));
        return safe.accentColor ?? null;
    }

    /** Normalizes one user playlist and deduplicates entries by the actual media identity. */
    playlist(row) {
        if (typeof row?.id !== 'string' || row.id === 'history' || !row.id || row.id.length > 128 ||
            typeof row.name !== 'string' || !row.name.trim() || !Array.isArray(row.items)) return null;
        const byId = new Map();
        for (const source of row.items.slice(0, 200)) {
            const item = this.item(source, false);
            if (item && !byId.has(`${item.media_type}:${item.id}`)) byId.set(`${item.media_type}:${item.id}`, item);
        }
        return { id: row.id, name: row.name.trim().slice(0, 128),
            createdAt: Number.isSafeInteger(row.createdAt) ? row.createdAt : 0, items: [...byId.values()] };
    }

    /** Copies only media metadata recognized by the shared library, never source URLs or settings. */
    item(row, history) {
        if (!row || typeof row !== 'object' || !['movie', 'tv'].includes(row.media_type) ||
            !/^[1-9]\d{0,14}$/.test(String(row.id))) return null;
        const item = { id: String(row.id), media_type: row.media_type };
        for (const field of ['title', 'name', 'poster_path', 'backdrop_path', 'overview']) {
            if (typeof row[field] === 'string') item[field] = row[field].slice(0, field === 'overview' ? 2048 : 300);
        }
        for (const field of ['season', 'episode', history ? 'timestamp' : 'addedAt']) {
            if (Number.isSafeInteger(row[field]) && row[field] >= 0) item[field] = row[field];
        }
        return item;
    }
}
