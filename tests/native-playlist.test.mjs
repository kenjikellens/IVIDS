import test from 'node:test';
import assert from 'node:assert/strict';
import { M3uProvider } from '../app/src/main/assets/main/logic/livetv/providers/m3u-provider.js';

/** Checks the authorized Android route and the ordinary web parser against the same source. */
test('Android JSON and web M3U produce the same custom channel', async () => {
    const location = { hostname: 'appassets.androidplatform.net', protocol: 'https:' };
    const row = { name: 'News', url: 'https://media.test/live', tvgId: 'news.be',
        headers: { 'User-Agent': 'Sample' }, logo: null, group: null, country: null };
    const provider = new M3uProvider('custom_1', 'Custom', 'https://source.test/list.m3u');
    let request;
    try {
        globalThis.window = { location, AndroidSettings: {}, ividsAuthorizeProxyUrl: path => path + '&session=test' };
        provider.fetchWithTimeout = async path => {
            request = path;
            return JSON.stringify([row]);
        };
        const native = await provider.fetchChannels();
        assert.match(request, /^\/proxy\?url=.*&session=test&raw=1&guide=1$/);
        assert.equal(native.length, 1);
        globalThis.window = { location: { hostname: 'localhost' } };
        provider.fetchWithTimeout = async () =>
            '#EXTINF:-1 tvg-id="news.be",News\n#EXTVLCOPT:http-user-agent=Sample\nhttps://media.test/live';
        assert.deepEqual(native, await provider.fetchChannels());
    } finally {
        delete globalThis.window;
    }
});
