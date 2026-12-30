import { getActiveAccount } from './account-helper.js';
import { PersistentStorage } from './persistent-storage.js';

/** Builds the portable library from explicitly supported fields, excluding provider secrets and PINs. */
export class LibraryTransfer {
    /** Reads one legacy value and leaves malformed data available for a later retry. */
    static read(key, fallback) {
        const raw = PersistentStorage.getItem(key);
        return raw == null ? fallback : JSON.parse(raw);
    }

    /** Copies only catalog metadata used by history and playlists. */
    static entries(items) {
        return items.filter(item => !['music', 'music_song', 'music_track'].includes(item.media_type))
            .map(({ id, media_type, title, name, poster_path, backdrop_path, overview, season, episode, timestamp, addedAt }) =>
                ({ id, media_type, title, name, poster_path, backdrop_path, overview, season, episode, timestamp, addedAt }));
    }

    /** Keeps the current list authoritative even when the user has cleared it. */
    static profile({ id, name, color }) {
        const prefix = id === 'anon' ? 'ivids-anon-' : 'ivids-acc-' + id + '-';
        const lists = this.read(prefix + 'user_playlists', null) ?? this.read(prefix + 'playlists', []);
        return {
            id, name, color,
            playlists: lists.filter(list => list.id !== 'history').map(list => ({
                id: list.id, name: list.name, createdAt: list.createdAt, items: this.entries(list.items)
            })),
            history: this.entries(this.read(prefix + 'recentlyWatched', [])),
            favorites: this.read(prefix + 'livetv-favorites', [])
        };
    }

    /** Applies pending native edits only to the currently active profile and shared search list. */
    static applyChanges(raw = window.ElectronAPI?.readLibraryChanges?.()) {
        if (!raw) return;
        const changes = JSON.parse(raw);
        if (changes.version !== 1 || !Array.isArray(changes.profiles)) return;
        const owner = String(getActiveAccount()?.id || 'anon');
        const profile = changes.profiles.find(item => item.id === owner);
        const prefix = owner === 'anon' ? 'ivids-anon-' : 'ivids-acc-' + owner + '-';
        const edits = [
            [prefix + 'user_playlists', profile?.playlists],
            [prefix + 'recentlyWatched', profile?.history],
            ['ivids_recent_searches', changes.searches]
        ];
        let updated = false;
        for (const [key, values] of edits) {
            if (!Array.isArray(values)) continue;
            const value = JSON.stringify(values);
            const marker = 'ivids-library-applied-' + key;
            if (localStorage.getItem(marker) === value) continue;
            if (key === 'ivids_recent_searches') localStorage.setItem(key, value);
            else PersistentStorage.setItem(key, value);
            localStorage.setItem(marker, value);
            updated = true;
        }
        if (updated) window.dispatchEvent(new Event('ivids-library-updated'));
    }

    /** Discovers guest, registered profiles and older account namespaces before switching platforms. */
    static capture() {
        this.applyChanges();
        const profiles = new Map([['anon', { id: 'anon', name: 'Guest' }]]);
        for (const key of Object.keys(localStorage)) {
            const id = /^ivids-acc-(.+)-(?:user_playlists|playlists|recentlyWatched|livetv-favorites)$/.exec(key)?.[1];
            if (id) profiles.set(id, { id, name: id });
        }
        const active = getActiveAccount();
        for (const profile of [...this.read('ivids-profiles', []), active]) {
            if (!profile?.id || profile.id === 'guest' || profile.name === 'Guest') continue;
            const id = String(profile.id);
            profiles.set(id, { id, name: profile.name || id, color: profile.color ?? profiles.get(id)?.color });
        }
        const { language, updateMode, uiScale, delayAction } = this.read('ivids-settings', {});
        return {
            version: 1, activeId: String(active?.id || 'anon'),
            global: { language, updateMode, uiScale, delayAction },
            searches: JSON.parse(localStorage.getItem('ivids_recent_searches') || '[]'),
            profiles: Array.from(profiles.values(), profile => this.profile(profile))
        };
    }

    /** Hands the migration off to the native host without blocking app startup on an import error. */
    static connect(syncBinding = null) {
        this.applyChanges();
        // Explicit opt-in only: normal Windows/Android startup has no remote transport.
        syncBinding?.connect();
        if (window.AndroidSettings?.libraryReady) {
            window.ividsLibrarySnapshot = () => JSON.stringify(this.capture());
            window.ividsApplyLibrary = changes => this.applyChanges(changes);
            window.AndroidSettings.libraryReady();
        }
        if (window.ElectronAPI?.exportLibrary) {
            window.addEventListener('pagehide', () => {
                try {
                    if (!window.ElectronAPI.exportLibrary(JSON.stringify(this.capture()))) {
                        console.warn('IVIDS library export failed');
                    }
                } catch (error) {
                    console.warn('IVIDS library export failed', error.name);
                }
            }, { once: true });
        }
    }
}
