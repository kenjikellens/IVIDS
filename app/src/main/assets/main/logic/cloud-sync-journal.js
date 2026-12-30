import { CloudLibrarySnapshot as Snapshot } from './cloud-library-snapshot.js';

/** Owner-scoped local checkpoint; no credentials or provider settings. */
export class CloudSyncJournal {
    constructor(storage) { this.storage = storage; }
    static revision(value) {
        if (value === null || (Number.isSafeInteger(value) && value >= 0) ||
            (typeof value === 'string' && /^[A-Za-z0-9_:"=+/#.-]{1,256}$/.test(value))) return value;
        throw new Error('Invalid sync revision');
    }
    read(owner) {
        if (!Snapshot.owner(owner)) throw new Error('Invalid sync owner');
        const raw = this.storage.read(owner);
        if (raw == null) return { base: {}, revision: null, status: 'uninitialized' };
        const row = JSON.parse(raw);
        if (row.owner !== owner || row.version !== 2) throw new Error('Invalid sync journal');
        return { base: Snapshot.normalize(row.base), revision: CloudSyncJournal.revision(row.revision), status: row.status,
            intent: CloudSyncJournal.intent(row.intent), recovery: CloudSyncJournal.recovery(row.recovery) };
    }
    static intent(intent) {
        if (!intent) return undefined;
        if (typeof intent.operationId !== 'string' || !/^[A-Za-z0-9_-]{1,128}$/.test(intent.operationId)) throw new Error('Invalid sync intent');
        return { operationId: intent.operationId, expectedRevision: this.revision(intent.expectedRevision),
            localBefore: Snapshot.normalize(intent.localBefore), remoteBefore: Snapshot.normalize(intent.remoteBefore),
            candidate: Snapshot.normalize(intent.candidate) };
    }
    /** A proven commit whose merged snapshot is not yet reflected in local storage. */
    static recovery(recovery) {
        if (!recovery) return undefined;
        if (typeof recovery.operationId !== 'string' || !/^[A-Za-z0-9_-]{1,128}$/.test(recovery.operationId)) throw new Error('Invalid sync recovery');
        return { operationId: recovery.operationId, revision: this.revision(recovery.revision),
            localBefore: Snapshot.normalize(recovery.localBefore), committed: Snapshot.normalize(recovery.committed) };
    }
    write(owner, base, revision, status, intent, recovery) {
        if (!Snapshot.owner(owner)) throw new Error('Invalid sync owner');
        this.storage.write(owner, JSON.stringify({ version: 2, owner, base: Snapshot.normalize(base),
            revision: CloudSyncJournal.revision(revision), status, intent: CloudSyncJournal.intent(intent),
            recovery: CloudSyncJournal.recovery(recovery) }));
    }
}
