/** Explicit, bounded sync fields. Missing means uninitialized; [] means deliberately cleared. */
export class CloudLibrarySnapshot {
    static fields = ['playlists', 'recentlyWatched', 'preferences'];
    static preferenceFields = ['accentColor', 'includeAdult', 'dataSaver'];
    static owner(value) {
        return typeof value === 'string' && /^[A-Za-z0-9_-]{1,128}$/.test(value) && value !== 'anon' && value !== 'guest';
    }

    static item(value, history) {
        if (!value || !['movie', 'tv'].includes(value.media_type) || !/^[1-9]\d{0,14}$/.test(String(value.id))) {
            throw new Error('Invalid media identity');
        }
        const out = { id: String(value.id), media_type: value.media_type };
        for (const field of ['title', 'name', 'overview']) {
            if (typeof value[field] === 'string') out[field] = value[field].slice(0, field === 'overview' ? 2048 : 300);
        }
        for (const field of ['poster_path', 'backdrop_path']) {
            if (typeof value[field] === 'string' && /^\/[A-Za-z0-9_.-]{1,200}$/.test(value[field])) out[field] = value[field];
        }
        for (const field of ['season', 'episode', history ? 'timestamp' : 'addedAt']) {
            if (Number.isSafeInteger(value[field]) && value[field] >= 0) out[field] = value[field];
        }
        return out;
    }

    static items(value, history) {
        const max = history ? 20 : 200;
        if (!Array.isArray(value) || value.length > max) throw new Error('Invalid media collection');
        const rows = value.map(row => this.item(row, history));
        if (new Set(rows.map(this.mediaId)).size !== rows.length) throw new Error('Duplicate media identity');
        return rows;
    }

    static mediaId(row) { return row.media_type + ':' + row.id; }

    static list(row) {
        if (!row || typeof row.id !== 'string' || row.id === 'history' || !row.id || row.id.length > 128 ||
            typeof row.name !== 'string' || !row.name.trim() || row.name.length > 128) throw new Error('Invalid playlist');
        const out = { id: row.id, name: row.name.trim(), createdAt: Number.isSafeInteger(row.createdAt) ? row.createdAt : 0 };
        out.items = this.items(row.items, false);
        return out;
    }

    /** Never serializes raw user settings, provider tokens, URLs or account/session attributes. */
    static normalize(input = {}) {
        if (!input || typeof input !== 'object' || Array.isArray(input)) throw new Error('Invalid snapshot');
        const snapshot = {};
        if (Object.hasOwn(input, 'playlists')) {
            if (!Array.isArray(input.playlists) || input.playlists.length > 50) throw new Error('Invalid playlist collection');
            snapshot.playlists = input.playlists.map(row => this.list(row));
            if (new Set(snapshot.playlists.map(row => row.id)).size !== snapshot.playlists.length) throw new Error('Duplicate playlist');
        }
        if (Object.hasOwn(input, 'recentlyWatched')) snapshot.recentlyWatched = this.items(input.recentlyWatched, true);
        if (Object.hasOwn(input, 'preferences')) {
            const prefs = input.preferences;
            if (!prefs || typeof prefs !== 'object' || Array.isArray(prefs)) throw new Error('Invalid preferences');
            snapshot.preferences = {};
            if (Object.hasOwn(prefs, 'accentColor')) {
                if (typeof prefs.accentColor !== 'string' || !/^#[0-9a-f]{6}$/i.test(prefs.accentColor)) throw new Error('Invalid accent');
                snapshot.preferences.accentColor = prefs.accentColor.toLowerCase();
            }
            for (const key of ['includeAdult', 'dataSaver']) if (Object.hasOwn(prefs, key)) {
                if (typeof prefs[key] !== 'boolean') throw new Error('Invalid preference');
                snapshot.preferences[key] = prefs[key];
            }
        }
        return snapshot;
    }

    static equal(a, b) { return JSON.stringify(a) === JSON.stringify(b); }
}

/** Bridges only a known owner's legacy fields. Existing nonsync settings are retained. */
export class CloudLibraryLocal {
    constructor(storage, currentOwner, afterApply = () => {}) {
        this.storage = storage;
        this.currentOwner = currentOwner;
        this.afterApply = afterApply;
    }

    prefix(owner) {
        if (!CloudLibrarySnapshot.owner(owner) || this.currentOwner() !== owner) throw new Error('Owner changed');
        return 'ivids-acc-' + owner + '-';
    }

    read(owner) {
        const p = this.prefix(owner);
        const raw = {};
        const playlists = this.storage.getItem(p + 'user_playlists') ?? this.storage.getItem(p + 'playlists');
        const history = this.storage.getItem(p + 'recentlyWatched');
        const settings = this.storage.getItem(p + 'settings');
        if (playlists != null) raw.playlists = JSON.parse(playlists);
        if (history != null) raw.recentlyWatched = JSON.parse(history);
        if (settings != null) raw.preferences = JSON.parse(settings);
        return CloudLibrarySnapshot.normalize(raw);
    }

    /** Keep local-only metadata of retained entries without ever adding it to a remote snapshot. */
    overlayItems(previous, next) {
        const byId = new Map(previous.map(row => [CloudLibrarySnapshot.mediaId(row), row]));
        return next.map(row => ({ ...byId.get(CloudLibrarySnapshot.mediaId(row)), ...row }));
    }

    overlayLists(previous, next) {
        const byId = new Map(previous.map(row => [row.id, row]));
        return next.map(row => {
            const old = byId.get(row.id);
            return { ...old, ...row, items: this.overlayItems(old?.items ?? [], row.items) };
        });
    }

    /** Returns false for a changed owner or concurrent local edit; no background writes to another profile. */
    apply(owner, expected, next) {
        const p = this.prefix(owner);
        if (!CloudLibrarySnapshot.equal(this.read(owner), expected)) return false;
        const safe = CloudLibrarySnapshot.normalize(next);
        const writes = [];
        for (const [field, key] of [['playlists', 'user_playlists'], ['recentlyWatched', 'recentlyWatched']]) {
            if (Object.hasOwn(safe, field) && !CloudLibrarySnapshot.equal(expected[field], safe[field])) {
                const raw = this.storage.getItem(p + key) ?? (field === 'playlists' ? this.storage.getItem(p + 'playlists') : null);
                const previous = JSON.parse(raw ?? '[]');
                const value = field === 'playlists' ? this.overlayLists(previous, safe[field]) : this.overlayItems(previous, safe[field]);
                writes.push([p + key, JSON.stringify(value)]);
            }
        }
        if (Object.hasOwn(safe, 'preferences') && !CloudLibrarySnapshot.equal(expected.preferences, safe.preferences)) {
            const key = p + 'settings';
            const current = JSON.parse(this.storage.getItem(key) ?? '{}');
            for (const field of CloudLibrarySnapshot.preferenceFields) {
                if (Object.hasOwn(expected.preferences ?? {}, field) && !Object.hasOwn(safe.preferences, field)) delete current[field];
            }
            writes.push([key, JSON.stringify({ ...current, ...safe.preferences })]);
        }
        // Synchronous local operations: no await between owner/version check and the write.
        for (const [key, value] of writes) this.storage.setItem(key, value);
        if (writes.length) this.afterApply();
        return true;
    }
}
