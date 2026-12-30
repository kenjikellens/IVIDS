import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { runInNewContext } from 'node:vm';

const source = readFileSync(new URL('../app/src/main/assets/main/gui/pages/livetv.js', import.meta.url), 'utf8');
const start = source.indexOf('function createKotlinGuideAdapter(');
const end = source.indexOf('function playChannel(', start);
assert.ok(start >= 0 && end > start);
const adapterSource = source.slice(start, end);

/** Mounts the production adapter with isolated route, storage and player callbacks. */
function mount(savedGuide = null, nativePublic = false) {
    const calls = [];
    const preferences = new Map();
    const context = {
        isPageActive: true, Router: { currentPage: 'livetv' }, activeSourceLoadId: 7,
        guideAccountKey: 'ivids-acc-a-settings', activeCategoryKey: 'all', searchQuery: savedGuide?.searchQuery || '',
        selectedChannel: null, document: { documentElement: {} },
        getComputedStyle: () => ({ getPropertyValue: () => '#fff' }),
        getNamespacedKey: key => 'ivids-acc-a-' + key, getActiveAccountId: () => 'a',
        PersistentStorage: {
            getItem: key => preferences.get(key),
            setItem: (key, value) => preferences.set(key, value)
        },
        allChannels: [], window: { AndroidSettings: { openLiveGuide: () => calls.push('open') } },
        cleanupPreview: () => calls.push('stop'),
        startLegacySources: token => calls.push(['legacy', token]),
        playChannel: (...args) => calls.push(args),
        sourceManager: { isCacheComplete: true },
        triggerDeferredLoad: () => calls.push('deferred'),
        EpgManager: { getChannelEpgBundle: async () => ({ current: null, upcoming: [] }),
            cancelPendingGuideRequests: () => calls.push('cancel-epg') }
    };
    const factory = runInNewContext(adapterSource + '\ncreateKotlinGuideAdapter', context);
    const guide = factory(savedGuide, nativePublic);
    context.window.kotlinLiveGuide = guide;
    return { guide, context, calls, preferences };
}

/** Proves that native and legacy catalogue fetching cannot begin for the same route at once. */
test('curated native route has one active revision and falls back exactly once', async () => {
    const { guide, context, calls, preferences } = mount(null, true);
    assert.equal(guide.nativeSeed(), null);
    guide.activate();
    guide.activate();
    assert.deepEqual(calls, ['open']);
    const seed = JSON.parse(guide.nativeSeed());
    assert.equal(seed.profileId, 'a');
    assert.equal(guide.acceptNative('old-revision'), false);
    assert.equal(guide.acceptNative(seed.revision), true);
    guide.nativeFavorite(seed.revision, 'sport_test', true);
    assert.equal(preferences.get('ivids-acc-a-livetv-favorites'), '["sport_test"]');
    assert.equal(guide.acceptNative(seed.revision), true);
    assert.deepEqual(calls, ['open', 'stop']);
    await guide.requestNativePrograms(seed.revision, 0, 'Fixture News', 'General', 'fixture.be');
    assert.equal(guide.programs(seed.revision, 0), '[]');
    assert.equal(guide.fallbackNative(seed.revision), true);
    assert.equal(guide.fallbackNative(seed.revision), false);
    assert.equal(guide.nativeSeed(), null);
    assert.deepEqual(calls, ['open', 'stop', ['legacy', 7]]);
    context.window.kotlinLiveGuide = null;
    assert.equal(guide.acceptNative(seed.revision), false);
});

/** Drops the native revision if the user changes profile before catalogue publication. */
test('curated native publication and favorite writes check the original profile', () => {
    const { guide, context, preferences } = mount(null, true);
    guide.activate();
    const { revision } = JSON.parse(guide.nativeSeed());
    context.getNamespacedKey = key => 'ivids-acc-b-' + key;
    assert.equal(guide.acceptNative(revision), false);
    guide.nativeFavorite(revision, 'sport_test', true);
    assert.equal(preferences.size, 0);
    assert.equal(guide.fallbackNative(revision), false);
});

/** Exercises progressive loading and verifies the row identity across a reordered batch. */
test('normal route binds ready rows and plays the correct variant across refresh', () => {
    const { guide, context, calls, preferences } = mount();
    const first = { id: 'a', url: 'https://example.test/1' };
    const second = { id: 'a', url: 'https://example.test/2' };
    guide.activate();
    assert.deepEqual(calls, []);
    context.allChannels = [first, second];
    guide.changed();
    assert.deepEqual(calls, ['open']);
    const initial = JSON.parse(guide.snapshot());
    assert.equal(initial.size, 2);
    assert.equal(JSON.parse(guide.rows(initial.revision, 1, 1))[0].url, second.url);
    assert.equal(guide.suspend(initial.revision), true);
    context.allChannels = [second, first];
    guide.changed();
    const latest = JSON.parse(guide.snapshot());
    assert.equal(guide.suspend(initial.revision), false);
    assert.equal(guide.suspend(latest.revision), true);
    guide.play(initial.revision, 1, [1, 0], 'all', '');
    assert.equal(calls.at(-1)[0], second);
    assert.equal(calls.at(-1)[1][1], first);
    guide.favorite('a', true);
    assert.deepEqual(JSON.parse(preferences.get('ivids-acc-a-livetv-favorites')), ['a']);
    guide.expand(latest.revision);
    assert.equal(calls.at(-1), 'deferred');
    context.window.kotlinLiveGuide = null;
    assert.equal(guide.snapshot(), null);
    guide.play(latest.revision, 1, [1], 'all', '');
    assert.equal(calls.at(-1), 'deferred');
});

/** Checks a return from fullscreen where the last successful zap differs from the attempted channel. */
test('restores the last played variant, favorites filter and search after zapping', () => {
    const { guide, context } = mount({ native: true, categoryKey: 'favorites', searchQuery: 'news' });
    const rows = [{ id: 'a', url: 'https://example.test/1' }, { id: 'a', url: 'https://example.test/2' }];
    context.window.liveTvState = { channels: rows, currentIndex: 0, lastPlayedIndex: 1 };
    context.allChannels = rows.slice().reverse();
    const snapshot = JSON.parse(guide.snapshot());
    assert.equal(snapshot.selected.url, rows[1].url);
    assert.equal(snapshot.selectedIndex, 1);
    assert.equal(snapshot.categoryKey, 'favorites');
    assert.equal(snapshot.searchQuery, 'news');
});

test('cancelled EPG cannot publish a late result or cancel another route or row', async () => {
    const { guide, context, calls } = mount(null, true);
    guide.activate();
    const { revision } = JSON.parse(guide.nativeSeed());
    guide.acceptNative(revision);
    let finish;
    context.EpgManager.getChannelEpgBundle = () => new Promise(resolve => { finish = resolve; });
    const stale = guide.requestNativePrograms(revision, 2, 'Fixture old', 'General', '');
    guide.cancelPrograms('old-revision', 2);
    guide.cancelPrograms(revision, 3);
    assert.equal(calls.filter(call => call === 'cancel-epg').length, 0);
    guide.cancelPrograms(revision, 2);
    assert.equal(calls.filter(call => call === 'cancel-epg').length, 1);
    const publish = finish;
    const next = guide.requestNativePrograms(revision, 3, 'Fixture new', 'General', '');
    const program = title => ({ current: { hasData: true, title, start: '18:00', end: '18:30', progress: 50 }, upcoming: [] });
    publish(program('Stale'));
    await stale;
    assert.equal(guide.programs(revision, 2), null);
    finish(program('Current'));
    await next;
    assert.equal(JSON.parse(guide.programs(revision, 3))[0].title, 'Current');
    context.guideAccountKey = 'another-owner';
    guide.cancelPrograms(revision, 3);
    assert.equal(calls.filter(call => call === 'cancel-epg').length, 1);
});

test('native EPG result distinguishes resolved empty and unavailable without changing legacy arrays', async () => {
    const {guide, context} = mount(null, true);
    guide.activate();
    const {revision} = JSON.parse(guide.nativeSeed());
    guide.acceptNative(revision);
    context.EpgManager.getChannelEpgBundle = async () => ({current: null, upcoming: [], resolved: true});
    await guide.requestNativePrograms(revision, 0, 'Fixture', 'General', 'known.be');
    assert.deepEqual(JSON.parse(guide.programResult(revision, 0)), {resolved: true, programs: []});
    assert.equal(guide.programs(revision, 0), '[]');
    context.EpgManager.getChannelEpgBundle = async () => { throw Error('fixture unavailable'); };
    await guide.requestNativePrograms(revision, 0, 'Fixture', 'General', 'known.be');
    assert.deepEqual(JSON.parse(guide.programResult(revision, 0)), {resolved: false, programs: []});
    assert.equal(guide.programs(revision, 0), '[]');
});
