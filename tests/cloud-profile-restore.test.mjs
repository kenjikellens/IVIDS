import assert from 'node:assert/strict';
import test from 'node:test';
import { CloudProfileRestore } from '../app/src/main/assets/main/logic/cloud-profile-restore.js';

/** Supplies local storage without contacting a Firebase project or using a real account. */
function fixture(initial = {}) {
    const data = new Map(Object.entries(initial));
    return { data, restore: new CloudProfileRestore({ getItem: key => data.get(key), setItem: (key, value) => data.set(key, value) }) };
}

test('cloud restore preserves explicit clears, legacy lists and existing profile settings', () => {
    const { data, restore } = fixture({
        'ivids-acc-a-playlists': '[]', 'ivids-acc-a-recentlyWatched': '[]',
        'ivids-acc-a-settings': '{"includeAdult":false,"accentColor":"#123456","localProvider":"owned"}'
    });
    const accent = restore.apply('a', { playlists: [], recentlyWatched: [{ id: 1, media_type: 'tv' }],
        settings: { includeAdult: true, dataSaver: true, accentColor: '#ffffff', localProvider: 'not-restored' } });
    assert.equal(accent, null);
    assert.equal(data.has('ivids-acc-a-user_playlists'), false);
    assert.equal(data.get('ivids-acc-a-recentlyWatched'), '[]');
    assert.deepEqual(JSON.parse(data.get('ivids-acc-a-settings')), {
        includeAdult: false, accentColor: '#123456', localProvider: 'owned', dataSaver: true
    });
});

test('fresh restore allows only known media and does not erase another profile or save credentials', () => {
    const { data, restore } = fixture({ 'ivids-acc-b-user_playlists': 'keep' });
    const item = { id: 9, media_type: 'tv', season: 0, episode: 3, url: 'excluded' };
    restore.apply('a', { playlists: [{ id: 'list', name: 'Saved', items: [item, item] }],
        recentlyWatched: [item, { id: 7, media_type: 'music' }],
        settings: { accentColor: '#123456', xtreamPassword: 'excluded' } });
    assert.equal(data.get('ivids-acc-b-user_playlists'), 'keep');
    assert.deepEqual(JSON.parse(data.get('ivids-acc-a-user_playlists'))[0].items,
        [{ id: '9', media_type: 'tv', season: 0, episode: 3 }]);
    assert.equal(JSON.parse(data.get('ivids-acc-a-recentlyWatched')).length, 1);
    assert.equal([...data.values()].join(' ').includes('excluded'), false);
});
