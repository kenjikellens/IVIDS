import test from 'node:test';
import assert from 'node:assert/strict';
import { DesktopLiveTransfer } from '../desktop-live-transfer.js';

/** Verifies legacy settings precedence and excludes non-TV secrets. */
test('only active Live TV fields enter the Windows handoff', () => {
    const prefs = {
        'ivids-settings': { m3uUrl: 'https://old.test', apiKey: 'ignored' },
        'ivids-acc-a-settings': {
            m3uPlaylists: [{ url: 'https://a.test' }, { url: 'https://a.test' }, null],
            xtreamServer: 'https://tv.test', xtreamUser: 'user', xtreamPassword: 'test',
            pin: 'ignored'
        },
        'ivids-anon-settings': { m3uUrl: 'https://guest.test' }
    };
    const exporter = new DesktopLiveTransfer('.', key => prefs[key]);
    assert.deepEqual(exporter.collect('a'), {
        owner: 'a', urls: ['https://a.test'], xtream: { server: 'https://tv.test', user: 'user', password: 'test' }
    });
    assert.deepEqual(exporter.collect('anon'), { owner: 'anon', urls: ['https://guest.test'], xtream: null });
    assert.deepEqual(exporter.collect('b'), { owner: 'b', urls: ['https://old.test'], xtream: null });
});
