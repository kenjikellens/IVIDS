import { CloudLibrarySnapshot as Snapshot } from './cloud-library-snapshot.js';

/** Strict native protected storage, without the generic dual-write preference bridge. */
export class CloudProtectedJournalStorage {
    constructor(bridge) { this.bridge = bridge; }

    read(owner) {
        if (!Snapshot.owner(owner) || typeof this.bridge?.readProtectedSyncJournal !== 'function') throw new Error('Protected journal unavailable');
        let response = this.bridge.readProtectedSyncJournal(owner);
        if (typeof response === 'string') response = JSON.parse(response);
        if (response?.status === 'absent') return null;
        if (response?.status !== 'ok' || typeof response.value !== 'string' || response.value.length > 5 * 1024 * 1024) {
            throw new Error('Protected journal unavailable');
        }
        return response.value;
    }

    write(owner, value) {
        if (!Snapshot.owner(owner) || typeof value !== 'string' || value.length > 5 * 1024 * 1024 ||
            typeof this.bridge?.writeProtectedSyncJournal !== 'function' ||
            this.bridge.writeProtectedSyncJournal(owner, value) !== true) throw new Error('Protected journal unavailable');
    }
}
