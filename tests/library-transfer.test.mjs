import assert from 'node:assert/strict';
import test from 'node:test';
import { LibraryTransfer } from '../app/src/main/assets/main/logic/library-transfer.js';

test('exports guest and accounts without PINs, provider secrets or expired playlist data', () => {
    globalThis.window = {};
    globalThis.localStorage = {
        'ivids-profiles': JSON.stringify([{ id: 'a', name: 'Alice', pin: 'excluded' }]),
        'ivids-cloud-session': JSON.stringify({ pushId: 'b', username: 'Bob', refreshToken: 'excluded' }),
        'ivids-settings': JSON.stringify({ language: 'nl', xtreamPassword: 'excluded' }),
        'ivids-acc-a-user_playlists': '[]',
        'ivids-acc-a-playlists': JSON.stringify([{ id: 'old', name: 'Deleted', items: [] }]),
        'ivids-acc-b-livetv-favorites': '["news"]',
        'ivids-anon-playlists': JSON.stringify([{ id: 'p', name: 'Guest list', items: [
            { id: 7, media_type: 'tv', season: 0, episode: 3, url: 'excluded' }
        ] }]),
        getItem(key) { return this[key] ?? null; }
    };
    try {
        const snapshot = LibraryTransfer.capture();
        const byId = new Map(snapshot.profiles.map(profile => [profile.id, profile]));
        assert.equal(snapshot.activeId, 'b');
        assert.equal(snapshot.global.language, 'nl');
        assert.equal(byId.size, 3);
        assert.deepEqual(byId.get('a').playlists, []);
        assert.deepEqual(byId.get('b').favorites, ['news']);
        assert.equal(byId.get('anon').playlists[0].items[0].season, 0);
        assert.equal(JSON.stringify(snapshot).includes('excluded'), false);
    } finally {
        delete globalThis.window;
        delete globalThis.localStorage;
    }
});
