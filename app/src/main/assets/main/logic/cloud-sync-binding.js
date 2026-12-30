import { CloudLibrarySnapshot as Snapshot } from './cloud-library-snapshot.js';

/** Optional shared renderer binding. Nothing starts until a trusted host supplies a transport. */
export class CloudSyncBinding {
    constructor(service, storage, currentOwner, schedule = queueMicrotask, onStatus = () => {},
        wait = CloudSyncBinding.wait) {
        Object.assign(this, { service, storage, currentOwner, schedule, onStatus, wait });
        this.unsubscribe = null;
        this.queued = false;
        this.running = false;
        this.dirty = false;
        this.closed = false;
        this.controller = null;
    }

    static wait(ms, signal) {
        return new Promise(resolve => {
            if (signal.aborted) { resolve(false); return; }
            const finish = ready => {
                clearTimeout(timer);
                signal.removeEventListener('abort', abort);
                resolve(ready);
            };
            const abort = () => finish(false);
            const timer = setTimeout(() => finish(true), ms);
            signal.addEventListener('abort', abort, { once: true });
        });
    }

    connect() {
        if (this.unsubscribe || this.closed) return;
        this.unsubscribe = this.storage.subscribeWrites(key => {
            if (key === 'ivids-current-profile' || key === 'ivids-cloud-session') {
                this.ownerChanged();
                // Account storage and cache updates complete synchronously before this scheduled pass.
                return;
            }
            const owner = this.currentOwner();
            if (!Snapshot.owner(owner)) { this.service.cancel(); return; }
            const prefix = 'ivids-acc-' + owner + '-';
            if (['user_playlists', 'playlists', 'recentlyWatched', 'settings'].some(suffix => key === prefix + suffix)) {
                this.changed();
            }
        });
        this.changed();
    }

    changed() {
        if (this.closed) return;
        if (this.running) { this.dirty = true; return; }
        if (this.queued) return;
        this.queued = true;
        this.schedule(async () => {
            this.queued = false;
            if (this.closed) return;
            this.running = true;
            const owner = this.currentOwner();
            const controller = new AbortController();
            this.controller = controller;
            const current = () => !this.closed && !controller.signal.aborted && owner === this.currentOwner();
            try {
                let result = await this.service.synchronize();
                // A race may be temporary; bounded delay and attempts prevent busy/offline spinning.
                for (const delay of [200, 500, 1000]) {
                    if (result.status !== 'retry' || !current() || !await this.wait(delay, controller.signal) || !current()) break;
                    result = await this.service.synchronize();
                }
                if (current() && result.status !== 'cancelled') this.onStatus(result);
            }
            finally {
                if (this.controller === controller) this.controller = null;
                this.running = false;
                if (this.dirty) { this.dirty = false; this.changed(); }
            }
        });
    }

    ownerChanged() {
        this.controller?.abort();
        this.service.cancel();
        this.changed();
    }

    close() {
        this.closed = true;
        this.controller?.abort();
        this.unsubscribe?.();
        this.unsubscribe = null;
        this.service.cancel();
    }
}
