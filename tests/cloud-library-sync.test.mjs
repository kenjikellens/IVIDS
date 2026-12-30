import { test } from 'node:test';
import assert from 'node:assert/strict';
import { CloudLibrarySnapshot, CloudLibraryLocal } from '../app/src/main/assets/main/logic/cloud-library-snapshot.js';
import { CloudSyncJournal } from '../app/src/main/assets/main/logic/cloud-sync-journal.js';
import { CloudLibrarySyncService } from '../app/src/main/assets/main/logic/cloud-library-sync.js';
import { CloudLibraryMerge } from '../app/src/main/assets/main/logic/cloud-library-merge.js';
import { CloudSyncBinding } from '../app/src/main/assets/main/logic/cloud-sync-binding.js';
import { CloudProtectedJournalStorage } from '../app/src/main/assets/main/logic/cloud-protected-journal-storage.js';
import { LibraryTransfer } from '../app/src/main/assets/main/logic/library-transfer.js';
import { PersistentStorage } from '../app/src/main/assets/main/logic/persistent-storage.js';
import { getActiveAccountId, clearActiveAccountCache } from '../app/src/main/assets/main/logic/account-helper.js';

class FixtureStorage {
    records = new Map();
    listeners = new Set();
    getItem(key) { return this.records.get(key) ?? null; }
    setItem(key, value) { this.records.set(key, value); for (const listener of this.listeners) listener(key); }
    subscribeWrites(listener) { this.listeners.add(listener); return () => this.listeners.delete(listener); }
}
/** Dedicated synthetic storage, deliberately separate from ordinary profile preferences. */
class FixtureProtectedStorage {
    records = new Map();
    unavailable = false;
    read(owner) { if (this.unavailable) throw new Error('Unavailable'); return this.records.get(owner) ?? null; }
    write(owner, value) { if (this.unavailable) throw new Error('Unavailable'); this.records.set(owner, value); }
}
const testJournals = new WeakMap();
function fixtureJournal(storage) {
    if (!testJournals.has(storage)) testJournals.set(storage, new FixtureProtectedStorage());
    return new CloudSyncJournal(testJournals.get(storage));
}

/** Synthetic transport only; never opens sockets or receives account credentials. */
class FixtureTransport {
    records = new Map();
    readWait;
    writeWait;
    offline = false;
    loseResponse = false;
    rejectAdditions = [];
    async read(owner) {
        if (this.offline) throw new Error('Offline');
        const row = structuredClone(this.records.get(owner) ?? { revision: 0, snapshot: {} });
        if (this.readWait) await this.readWait;
        return row;
    }
    async compareAndSet(owner, revision, snapshot, operationId) {
        if (this.offline) throw new Error('Offline');
        let current = this.records.get(owner) ?? { revision: 0 };
        if (this.rejectAdditions.length) {
            const added = this.rejectAdditions.shift();
            current = { revision: current.revision + 1,
                snapshot: { ...current.snapshot, playlists: [...current.snapshot.playlists, added] },
                operationId: 'other-' + current.revision };
            this.records.set(owner, current);
        }
        if (current.revision !== revision) return { applied: false };
        const record = { revision: revision + 1, snapshot: structuredClone(snapshot), operationId };
        this.records.set(owner, record);
        if (this.writeWait) await this.writeWait;
        if (this.loseResponse) throw new Error('Response lost after commit');
        return { applied: true, revision: record.revision, operationId };
    }
}

const item = (id, title = 'Title') => ({ id: String(id), media_type: 'movie', title });
const list = (id, items = [], name = id) => ({ id, name, createdAt: 1, items });
const key = (owner, suffix) => 'ivids-acc-' + owner + '-' + suffix;
function device(transport, initialOwner = 'fixture-a', storage = new FixtureStorage()) {
    let owner = initialOwner;
    const active = () => owner;
    const local = new CloudLibraryLocal(storage, active);
    const journal = fixtureJournal(storage);
    const service = new CloudLibrarySyncService(local, journal, transport, active);
    return { storage, local, journal, service, active, switchTo(next) { owner = next; service.cancel(); } };
}
const set = (d, field, value, owner = d.active()) => d.storage.setItem(key(owner, field), JSON.stringify(value));

test('projection excludes credentials, source URLs and installation preferences', () => {
    const normalized = CloudLibrarySnapshot.normalize({
        playlists: [list('p', [{ ...item(1), url: 'secret', poster_path: 'https://secret', backdrop_path: '/safe.jpg' }])],
        preferences: { includeAdult: false, dataSaver: true, accentColor: '#AABBCC', debrid: 'secret' },
        global: { language: 'private' }, credentials: 'secret'
    });
    assert.deepEqual(normalized, { playlists: [list('p', [{ ...item(1), backdrop_path: '/safe.jpg' }])],
        preferences: { accentColor: '#aabbcc', includeAdult: false, dataSaver: true } });
});

test('two devices upload, pull, preserve unsynced settings and propagate deliberate clear', async () => {
    const remote = new FixtureTransport(), a = device(remote), b = device(remote);
    set(a, 'user_playlists', [list('p', [item(1)])]);
    set(a, 'settings', { includeAdult: false, providerToken: 'not-uploaded' });
    set(b, 'settings', { dataSaver: true, providerToken: 'local-only' });
    assert.equal((await a.service.synchronize()).status, 'synced');
    assert.equal((await b.service.synchronize()).status, 'synced');
    assert.equal(b.local.read(b.active()).playlists[0].id, 'p');
    assert.equal(JSON.parse(b.storage.getItem(key(b.active(), 'settings'))).providerToken, 'local-only');
    assert.equal((await a.service.synchronize()).status, 'synced');
    set(a, 'user_playlists', []);
    assert.equal((await a.service.synchronize()).status, 'synced');
    assert.equal((await b.service.synchronize()).status, 'synced');
    assert.deepEqual(b.local.read(b.active()).playlists, []);
    assert.equal(JSON.stringify([...remote.records]).includes('providerToken'), false);
});

test('explicit empty versus never initialized is not silently resurrected', () => {
    const merge = new CloudLibraryMerge();
    assert.deepEqual(merge.merge({}, {}, { playlists: [list('p')] }).snapshot, { playlists: [list('p')] });
    assert.deepEqual(merge.merge({}, { playlists: [] }, { playlists: [list('p')] }).conflicts, ['playlists/clear']);
});

test('three-way edits merge unrelated fields and conflict on deletion versus edit', () => {
    const merge = new CloudLibraryMerge(), base = { playlists: [list('a', [item(1)]), list('b')] };
    const left = { playlists: [list('a', [item(1)], 'Renamed'), list('b')] };
    const right = { playlists: [list('a', [item(1), item(2)]), list('b')] };
    assert.deepEqual(merge.merge(base, left, right).snapshot.playlists[0], list('a', [item(1), item(2)], 'Renamed'));
    assert.ok(merge.merge(base, { playlists: [list('b')] }, right).conflicts.includes('playlists/a'));
});

test('offline checkpoint survives restart; late owner callback cannot apply data across accounts', async () => {
    const remote = new FixtureTransport(), a = device(remote);
    set(a, 'user_playlists', [list('a')]);
    remote.offline = true;
    assert.equal((await a.service.synchronize()).status, 'offline');
    remote.offline = false;
    const restarted = device(remote, a.active(), a.storage);
    assert.equal((await restarted.service.synchronize()).status, 'synced');
    let release;
    remote.readWait = new Promise(resolve => { release = resolve; });
    const pending = restarted.service.synchronize();
    restarted.switchTo('fixture-b');
    set(restarted, 'user_playlists', [list('b')]);
    release();
    assert.equal((await pending).status, 'cancelled');
    assert.deepEqual(restarted.local.read('fixture-b').playlists, [list('b')]);
    assert.equal(restarted.journal.read('fixture-b').status, 'uninitialized');
});

test('local edits during conditional write remain pending and recover from recorded receipt', async () => {
    const remote = new FixtureTransport(), a = device(remote);
    set(a, 'user_playlists', [list('a')]);
    let release;
    remote.writeWait = new Promise(resolve => { release = resolve; });
    const syncing = a.service.synchronize();
    while (!remote.records.has(a.active())) await new Promise(resolve => setImmediate(resolve));
    set(a, 'user_playlists', [list('a'), list('b')]);
    release();
    assert.equal((await syncing).status, 'retry');
    assert.deepEqual(a.local.read(a.active()).playlists.map(x => x.id), ['a', 'b']);
    remote.writeWait = undefined;
    assert.equal((await a.service.synchronize()).status, 'synced');
    assert.deepEqual(remote.records.get(a.active()).snapshot.playlists.map(x => x.id), ['a', 'b']);
});

test('conditional revision race retries without applying an outdated merge', async () => {
    const remote = new FixtureTransport(), a = device(remote);
    set(a, 'user_playlists', [list('a')]);
    let release;
    remote.readWait = new Promise(resolve => { release = resolve; });
    const pending = a.service.synchronize();
    remote.records.set(a.active(), { revision: 1, snapshot: { playlists: [list('b')] } });
    release();
    assert.equal((await pending).status, 'retry');
    assert.deepEqual(a.local.read(a.active()).playlists, [list('a')]);
    remote.readWait = undefined;
    assert.equal((await a.service.synchronize()).status, 'synced');
    assert.deepEqual(new Set(remote.records.get(a.active()).snapshot.playlists.map(row => row.id)), new Set(['a', 'b']));
});

test('lost committed response followed by deletion never resurrects locally added B', async () => {
    const remote = new FixtureTransport(), a = device(remote), other = device(remote);
    set(a, 'user_playlists', [list('A')]);
    assert.equal((await a.service.synchronize()).status, 'synced');
    assert.equal((await other.service.synchronize()).status, 'synced');
    set(a, 'user_playlists', [list('A'), list('B')]);
    set(other, 'user_playlists', [list('A'), list('C')]);
    assert.equal((await other.service.synchronize()).status, 'synced');
    remote.loseResponse = true;
    assert.equal((await a.service.synchronize()).status, 'offline');
    assert.ok(a.journal.read(a.active()).intent);
    assert.deepEqual(new Set(remote.records.get(a.active()).snapshot.playlists.map(row => row.id)), new Set(['A','B','C']));
    set(a, 'user_playlists', [list('A')]);
    remote.loseResponse = false;
    const restarted = device(remote, a.active(), a.storage);
    assert.equal((await restarted.service.synchronize()).status, 'synced');
    assert.deepEqual(remote.records.get(a.active()).snapshot.playlists.map(row => row.id), ['A', 'C']);
    assert.deepEqual(restarted.local.read(a.active()).playlists.map(row => row.id), ['A', 'C']);
    assert.equal(restarted.journal.read(a.active()).intent, undefined);
});

test('confirmed recovery survives successive rejected CAS and owner switch without deleting remote C', async () => {
    const remote = new FixtureTransport(), a = device(remote), other = device(remote);
    set(a, 'user_playlists', [list('A')]);
    assert.equal((await a.service.synchronize()).status, 'synced');
    assert.equal((await other.service.synchronize()).status, 'synced');
    set(a, 'user_playlists', [list('A'), list('B')]);
    set(other, 'user_playlists', [list('A'), list('C')]);
    assert.equal((await other.service.synchronize()).status, 'synced');
    remote.loseResponse = true;
    assert.equal((await a.service.synchronize()).status, 'offline');
    set(a, 'user_playlists', [list('A')]);
    remote.loseResponse = false;
    remote.rejectAdditions.push(list('D'), list('E'));
    assert.equal((await a.service.synchronize()).status, 'retry');
    let checkpoint = a.journal.read(a.active());
    assert.ok(checkpoint.recovery);
    assert.equal(checkpoint.intent, undefined);
    assert.deepEqual(new Set(checkpoint.recovery.committed.playlists.map(row => row.id)), new Set(['A','B','C']));
    a.switchTo('fixture-other');
    set(a, 'user_playlists', [list('Other private')]);
    assert.equal(a.journal.read('fixture-other').recovery, undefined);
    a.switchTo('fixture-a');
    const restarted = device(remote, a.active(), a.storage);
    assert.equal((await restarted.service.synchronize()).status, 'retry');
    checkpoint = restarted.journal.read('fixture-a');
    assert.ok(checkpoint.recovery);
    assert.equal(checkpoint.intent, undefined);
    assert.equal((await restarted.service.synchronize()).status, 'synced');
    assert.deepEqual(new Set(remote.records.get('fixture-a').snapshot.playlists.map(row => row.id)), new Set(['A','C','D','E']));
    assert.deepEqual(new Set(restarted.local.read('fixture-a').playlists.map(row => row.id)), new Set(['A','C','D','E']));
    assert.equal(restarted.journal.read('fixture-a').recovery, undefined);
});

test('owner switch before commit ACK leaves durable intent and unknown later revision is explicit conflict', async () => {
    const remote = new FixtureTransport(), a = device(remote);
    set(a, 'user_playlists', [list('A')]);
    let release;
    remote.writeWait = new Promise(resolve => { release = resolve; });
    const pending = a.service.synchronize();
    while (!remote.records.has('fixture-a')) await new Promise(resolve => setImmediate(resolve));
    a.switchTo('fixture-b');
    set(a, 'user_playlists', [list('private-B')]);
    release();
    assert.equal((await pending).status, 'cancelled');
    assert.ok(a.journal.read('fixture-a').intent);
    assert.equal(a.journal.read('fixture-b').status, 'uninitialized');
    a.switchTo('fixture-a');
    set(a, 'user_playlists', []);
    const old = remote.records.get('fixture-a');
    remote.records.set('fixture-a', { revision: old.revision + 1, snapshot: { playlists: [list('A'), list('C')] }, operationId: 'different' });
    remote.writeWait = undefined;
    assert.deepEqual(await a.service.synchronize(), { status: 'conflict', conflicts: ['uncertain-remote-operation'] });
    assert.deepEqual(a.local.read('fixture-a').playlists, []);
    assert.throws(() => a.local.read('fixture-b'), /Owner changed/);
    a.switchTo('fixture-b');
    assert.deepEqual(a.local.read('fixture-b').playlists, [list('private-B')]);
});

test('protected storage unavailable or decryption error never reads transport or falls back to localStorage', async () => {
    const a = device(new FixtureTransport());
    let contacted = false;
    const transport = { read() { contacted = true; throw new Error('must not contact'); } };
    for (const bridge of [{}, { readProtectedSyncJournal: () => ({ status: 'unavailable' }) },
        { readProtectedSyncJournal: () => '{bad json' }]) {
        const service = new CloudLibrarySyncService(a.local, new CloudSyncJournal(new CloudProtectedJournalStorage(bridge)),
            transport, a.active);
        assert.equal((await service.synchronize()).status, 'offline');
    }
    assert.equal(contacted, false);
    assert.equal(a.storage.records.size, 0);
});

test('failed protected intent write stops conditional mutation before transport CAS', async () => {
    const remote = new FixtureTransport(), a = device(remote);
    set(a, 'user_playlists', [list('A')]);
    const journal = new CloudSyncJournal(new CloudProtectedJournalStorage({
        readProtectedSyncJournal: () => ({ status: 'absent' }), writeProtectedSyncJournal: () => false
    }));
    const service = new CloudLibrarySyncService(a.local, journal, remote, a.active);
    assert.equal((await service.synchronize()).status, 'offline');
    assert.equal(remote.records.size, 0);
});

test('revision retry budget is bounded, offline does not retry and cancellation stops backoff', async () => {
    const storage = new FixtureStorage(), queue = [], delays = [];
    let calls = 0, mode = 'retry';
    const service = { async synchronize() { calls++; return { status: mode }; }, cancel() {} };
    const binding = new CloudSyncBinding(service, storage, () => 'fixture-a', fn => queue.push(fn), () => {},
        async (ms, signal) => { delays.push(ms); return !signal.aborted; });
    binding.connect(); await queue.shift()();
    assert.equal(calls, 4);
    assert.deepEqual(delays, [200, 500, 1000]);
    mode = 'offline'; binding.changed(); await queue.shift()();
    assert.equal(calls, 5);
    binding.close();
    let waiting;
    const stopped = new CloudSyncBinding(service, storage, () => 'fixture-a', fn => queue.push(fn), () => {},
        (_, signal) => new Promise(resolve => { waiting = () => resolve(); signal.addEventListener('abort', () => resolve(false), { once: true }); }));
    mode = 'retry'; stopped.connect();
    const running = queue.shift()();
    while (!waiting) await new Promise(resolve => setImmediate(resolve));
    stopped.close(); await running;
    assert.equal(calls, 6);
});

test('optional shared write binding schedules only active owner data and avoids repeated no-op writes', async () => {
    const remote = new FixtureTransport(), a = device(remote);
    const queue = [];
    const binding = new CloudSyncBinding(a.service, a.storage, a.active, fn => queue.push(fn));
    binding.connect();
    await queue.shift()();
    set(a, 'user_playlists', [list('a')]);
    set(a, 'user_playlists', [list('not-active')], 'fixture-b');
    assert.equal(queue.length, 1);
    await queue.shift()();
    assert.equal(queue.length, 0);
    assert.deepEqual(remote.records.get(a.active()).snapshot.playlists, [list('a')]);
    assert.equal(remote.records.has('fixture-b'), false);
    binding.close();
});

test('real native pending library bridge enters the shared synthetic sync and preserves owner isolation', async () => {
    globalThis.window = { dispatchEvent() {} };
    globalThis.localStorage = new FixtureStorage();
    PersistentStorage.clearMemCache();
    clearActiveAccountCache();
    const remote = new FixtureTransport(), remoteDevice = device(remote);
    const queue = [];
    const local = new CloudLibraryLocal(PersistentStorage, getActiveAccountId);
    const service = new CloudLibrarySyncService(local, new CloudSyncJournal(new FixtureProtectedStorage()), remote, getActiveAccountId);
    const binding = new CloudSyncBinding(service, PersistentStorage, getActiveAccountId, fn => queue.push(fn));
    try {
        PersistentStorage.setItem('ivids-current-profile', JSON.stringify({ id: 'fixture-a', name: 'Synthetic account' }));
        clearActiveAccountCache();
        binding.connect();
        await queue.shift()();
        LibraryTransfer.applyChanges(JSON.stringify({ version: 1, profiles: [
            { id: 'fixture-a', playlists: [list('native-list')], history: [item(7)] },
            { id: 'fixture-b', playlists: [list('other-owner')] }
        ] }));
        assert.equal(queue.length, 1);
        await queue.shift()();
        assert.equal((await remoteDevice.service.synchronize()).status, 'synced');
        assert.deepEqual(remoteDevice.local.read('fixture-a').playlists, [list('native-list')]);
        assert.equal(remote.records.has('fixture-b'), false);
    } finally {
        binding.close();
        PersistentStorage.clearMemCache();
        clearActiveAccountCache();
        delete globalThis.window;
        delete globalThis.localStorage;
    }
});
