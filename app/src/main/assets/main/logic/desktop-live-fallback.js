/** One visit only: resolve an opaque native row against the existing authorized web catalog. */
export class DesktopLiveFallback {
    constructor(intent, owner, digest = DesktopLiveFallback.digest, timing = {}) {
        this.intent = intent?.action === 'webLive' && intent.owner === owner ? Object.freeze({...intent}) : null;
        this.digest = digest;
        this.pending = false;
        this.matchCandidate = null;
        this.now = timing.now || (() => performance.now());
        this.clear = timing.clear || ((...args) => globalThis.clearTimeout(...args));
        const schedule = timing.schedule || ((...args) => globalThis.setTimeout(...args));
        this.deadline = this.now() + (timing.timeoutMs ?? 30_000);
        this.cancelled = new Promise(resolve => { this.resolveCancellation = resolve; });
        this.expiry = null;
        if (this.intent) {
            this.expiry = schedule(()=>this.cancel(), Math.max(0,this.deadline-this.now()));
            this.expiry?.unref?.();
        }
    }

    static async digest(url) {
        const bytes = await globalThis.crypto.subtle.digest('SHA-256', new TextEncoder().encode(url));
        return Array.from(new Uint8Array(bytes), x => x.toString(16).padStart(2, '0')).join('');
    }

    cancel() {
        this.intent = null;
        this.matchCandidate = null;
        this.pending = false;
        const expiry = this.expiry;
        this.expiry = null;
        try { if (expiry !== null) this.clear(expiry); }
        catch { /* Timer housekeeping may not break an accepted claim or leave cancellation pending. */ }
        finally { this.resolveCancellation(); }
    }

    /** Monotonic expiry is checked even if timer callbacks were delayed by the renderer. */
    hasTime() {
        if (this.now() >= this.deadline) { this.cancel(); return false; }
        return this.intent !== null;
    }

    /** Generic route restoration or delayed focus cannot change the pending native category. */
    allowsCategoryActivation(key) { return !this.hasTime() || key === this.intent.category; }

    /** Real keyboard/pointer/accessibility input may take over; synthetic focus never impersonates input. */
    cancelFromInput(event) {
        if (event?.isTrusted === true && ['keydown','pointerdown','click','input'].includes(event.type)) this.cancel();
    }

    /** A provider refresh may replace rows between digest completion and the caller's claim. */
    discardMatched(row) { if (this.matchCandidate?.row === row) this.matchCandidate = null; }

    /** Claim the exact matched row only after the caller revalidates the live visit and deadline. */
    claimMatched(row, active) {
        if (!this.hasTime() || !this.matchCandidate || this.matchCandidate.row !== row || this.matchCandidate.intent !== this.intent || !active() || !this.hasTime()) {
            this.cancel(); return false;
        }
        this.cancel();
        return true;
    }

    /** Exact variant only. Cancellation races a stalled digest and releases the single-flight lock. */
    async match(rows, complete, active) {
        if (!this.hasTime() || this.pending || this.matchCandidate) return {state: 'pending'};
        const intent = this.intent;
        this.pending = true;
        const current = () => this.intent === intent && this.hasTime() && active();
        try {
            for (const row of rows) {
                if (row.id !== intent.rowId || typeof row.url !== 'string') continue;
                const result = await Promise.race([
                    Promise.resolve(this.digest(row.url)).then(digest=>({digest})),
                    this.cancelled.then(()=>({cancelled:true}))
                ]);
                if (result.cancelled || !current()) return {state: 'cancelled'};
                if (result.digest === intent.urlDigest) {
                    this.matchCandidate = {intent,row};
                    return {state: 'matched', row};
                }
            }
            if (!current()) return {state: 'cancelled'};
            if (complete) { this.cancel(); return {state: 'missing'}; }
            return {state: 'pending'};
        } catch {
            const valid = current();
            if (this.intent === intent) this.cancel();
            return {state: valid ? 'missing' : 'cancelled'};
        } finally { this.pending = false; }
    }
}
