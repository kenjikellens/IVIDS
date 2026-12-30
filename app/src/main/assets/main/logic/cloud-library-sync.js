import { CloudLibrarySnapshot as Snapshot } from './cloud-library-snapshot.js';
import { CloudLibraryMerge } from './cloud-library-merge.js';
import { CloudSyncJournal } from './cloud-sync-journal.js';

/** Explicit sync coordinator. Transport is injected; the production app supplies no transport yet. */
export class CloudLibrarySyncService {
    constructor(local, journal, transport, currentOwner, merge = new CloudLibraryMerge(),
        createOperationId = () => globalThis.crypto.randomUUID()) {
        Object.assign(this, { local, journal, transport, currentOwner, merge, createOperationId });
        this.generation = 0;
        this.pending = null;
    }

    cancel() {
        this.generation++;
        this.pending?.controller.abort();
        this.pending = null;
    }

    synchronize() {
        const owner = this.currentOwner();
        if (!Snapshot.owner(owner)) return Promise.resolve({ status: 'signed-out' });
        if (this.pending?.owner === owner) return this.pending.promise;
        this.cancel();
        const generation = this.generation;
        const controller = new AbortController();
        const pending = { owner, controller };
        this.pending = pending;
        pending.promise = this.run(owner, generation, controller.signal).finally(() => {
            if (this.pending === pending) this.pending = null;
        });
        return pending.promise;
    }

    async run(owner, generation, signal) {
        const current = () => !signal.aborted && generation === this.generation && this.currentOwner() === owner;
        let checkpoint;
        const report = (status, conflicts = []) => {
            if (!current()) return { status: 'cancelled' };
            if (checkpoint) {
                try { this.journal.write(owner, checkpoint.base, checkpoint.revision, status, checkpoint.intent, checkpoint.recovery); }
                catch { return { status: 'offline', conflicts: [] }; }
            }
            return { status, conflicts };
        };
        try {
            checkpoint = this.journal.read(owner);
            const local = this.local.read(owner);
            const remoteRecord = await this.transport.read(owner, signal);
            if (!current()) return { status: 'cancelled' };
            const remote = Snapshot.normalize(remoteRecord.snapshot ?? {});
            let base = checkpoint.base;
            let candidate = local;
            let revision = CloudSyncJournal.revision(remoteRecord.revision);
            if (checkpoint.intent) {
                const intent = checkpoint.intent;
                if (remoteRecord.operationId === intent.operationId && Snapshot.equal(remote, intent.candidate)) {
                    // This exact CAS committed. Persist that proof independently of the next CAS.
                    const recovery = CloudSyncJournal.recovery({ operationId: intent.operationId, revision,
                        localBefore: intent.localBefore, committed: intent.candidate });
                    checkpoint = { ...checkpoint, intent: undefined, recovery };
                    this.journal.write(owner, checkpoint.base, checkpoint.revision, 'retry', undefined, recovery);
                } else if (revision !== intent.expectedRevision || !Snapshot.equal(remote, intent.remoteBefore)) {
                    // A later remote revision may have overwritten the operation marker. Never guess.
                    return report('conflict', ['uncertain-remote-operation']);
                } else {
                    checkpoint = { ...checkpoint, intent: undefined };
                    this.journal.write(owner, checkpoint.base, checkpoint.revision, 'retry', undefined, checkpoint.recovery);
                }
            }
            if (checkpoint.recovery) {
                // Raw local storage still lacks remote-owned additions until apply succeeds.
                // Rebase from its last actual contents, not from a snapshot that never reached local storage.
                const recovery = checkpoint.recovery;
                const recovered = this.merge.merge(recovery.localBefore, local, recovery.committed);
                if (recovered.conflicts.length) return report('conflict', recovered.conflicts);
                candidate = recovered.snapshot;
                base = recovery.committed;
            }
            const merged = this.merge.merge(base, candidate, remote);
            if (merged.conflicts.length) return report('conflict', merged.conflicts);
            if (!Snapshot.equal(this.local.read(owner), local)) return report('retry');
            const next = merged.snapshot;
            if (!Snapshot.equal(remote, next)) {
                const intent = CloudSyncJournal.intent({ operationId: this.createOperationId(), expectedRevision: revision,
                    localBefore: local, remoteBefore: remote, candidate: next });
                checkpoint = { ...checkpoint, base, intent };
                // Durable, owner-bound pre-CAS record. A failed write must never reach the transport.
                this.journal.write(owner, checkpoint.base, checkpoint.revision, 'retry', intent, checkpoint.recovery);
                if (!current()) return { status: 'cancelled' };
                const write = await this.transport.compareAndSet(owner, revision, next, intent.operationId, signal);
                if (!current()) return { status: 'cancelled' };
                if (!write.applied) {
                    checkpoint = { ...checkpoint, intent: undefined };
                    return report('retry');
                }
                revision = CloudSyncJournal.revision(write.revision);
                if (write.operationId !== intent.operationId) return report('retry');
            }
            if (!current()) return { status: 'cancelled' };
            if (!this.local.apply(owner, local, next)) return report('retry');
            this.journal.write(owner, next, revision, 'synced');
            return { status: 'synced', conflicts: [] };
        } catch {
            return report(current() ? 'offline' : 'cancelled');
        }
    }
}
