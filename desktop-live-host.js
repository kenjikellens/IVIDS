const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawn } = require('node:child_process');
const { DesktopLiveFallbackHost } = require('./desktop-live-fallback-host.js');
const { NativeSearchFixture } = require('./native-search-fixture.js');
const { NativeLiveFixture } = require('./packaged-release-fixture.js');

/** Keeps the existing IVIDS window alive until its owned Kotlin guide has closed. */
class DesktopLiveHost {
    /** Resolves only the bundled launcher and the current application data directory. */
    constructor(app) {
        this.directory = app.getPath('userData');
        this.packaged = app.isPackaged;
        this.executable = app.isPackaged
            ? path.join(process.resourcesPath, 'native-live', 'IVIDS.exe')
            : path.join(__dirname, 'composeApp', 'build', 'compose', 'binaries', 'main', 'app', 'IVIDS', 'IVIDS.exe');
        this.child = null;
        this.pending = false;
    }

    /** Opens the native guide once, keeping the web guide available on startup failure. */
    async open(window, catalog = null, owner = null, ownerIsCurrent = () => true) {
        return this.#openOwned(window, catalog, owner, ownerIsCurrent, null);
    }

    /** Transfers the exact renderer-owned catalogue without adding an independent provider. */
    async openCanonical(window, owner, ownerIsCurrent, guide) {
        if (!ownerIsCurrent() || !Array.isArray(guide?.channels) || guide.channels.length === 0 || guide.channels.length > 100000) return 'web';
        return this.#openOwned(window, null, owner, ownerIsCurrent, null, null, guide);
    }

    /** The fixture guide comes from the internally constructed nonce witness, never renderer input. */
    async openNativeFixture(window, owner, ownerIsCurrent, fixture) {
        if (!this.packaged || !(fixture instanceof NativeLiveFixture) || this.child || this.pending || !ownerIsCurrent()) return 'back';
        const guide = fixture.openGuide(owner,this.directory);
        if (!guide) return 'back';
        const result = await this.#openOwned(window,null,owner,ownerIsCurrent,guide);
        return fixture.acceptHostResult(result);
    }

    async openSearchFixture(window, settings, fixture, owner, ownerIsCurrent) {
        if (!this.packaged || !(fixture instanceof NativeSearchFixture) || this.child || this.pending || owner!=='anon' || !ownerIsCurrent()) return 'web';
        return this.#openOwned(window,settings,owner,ownerIsCurrent,null,fixture);
    }

    async #openOwned(window, catalog, owner, ownerIsCurrent, fixtureGuide, searchFixture = null, canonical = null) {
        if (this.child || this.pending) return 'back';
        if (process.platform !== 'win32' || !fs.existsSync(this.executable)) return 'web';
        this.pending = true;
        let fallback = null, fallbackEnv = {};
        const fixtureStages = fixtureGuide ? {spawned:false,mounted:false,deadline:null,exit:null,marker:null,hostResult:false,prepared:false,committed:false,cancelled:false} : null;
        const recordFixture = () => {
            if (!fixtureStages) return;
            try { fs.writeFileSync(path.join(this.directory,'native-host-stage.json'),JSON.stringify(fixtureStages),{flag:'wx'}); } catch { /* diagnostic does not alter route */ }
        };
        if (!catalog && typeof owner === 'string' && owner && owner.length <= 100) {
            fallback = new DesktopLiveFallbackHost(owner, fixtureStages ? phase => {
                if (phase === 'prepare') fixtureStages.prepared = true;
                if (phase === 'commit') fixtureStages.committed = true;
                if (phase === 'cancel') fixtureStages.cancelled = true;
            } : null);
            try { fallbackEnv = await fallback.bind(); }
            catch { fallback.close(); fallback = null; }
        }
        if (window.isDestroyed()) { this.pending = false; fallback?.close(); if (fixtureStages) fixtureStages.deadline = 'owner-closed'; recordFixture(); return 'back'; }
        const session = crypto.randomUUID();
        const marker = path.join(this.directory, 'guide-' + session);
        let child;
        try {
            const bounds = window.getBounds();
            const searchEnv = searchFixture ? searchFixture.issue(catalog,this.directory,session,owner,ownerIsCurrent) : {};
            if (!searchEnv || (canonical && !ownerIsCurrent())) return 'web';
            let canonicalEnv = {};
            if (canonical) {
                if (!fallback) return 'web';
                const bytes = Buffer.from(JSON.stringify({ ...canonical, session }), 'utf8');
                const sha = fallback.offerCatalogue(bytes, session, ownerIsCurrent);
                if (!sha) return 'web';
                canonicalEnv = { IVIDS_CANONICAL_LIVE_SHA: sha };
            }
            child = spawn(this.executable, fixtureGuide ? ['--live',fixtureGuide] : [catalog ? '--catalog' : '--live'], {
                stdio: 'ignore', windowsHide: true,
                env: { ...process.env, ...fallbackEnv, ...searchEnv, ...canonicalEnv, ...(fixtureGuide ? {IVIDS_NATIVE_LIVE_PROOF:'accessible-v1'} : {}), IVIDS_GUIDE_SESSION: session, IVIDS_DATA_ROOT: this.directory,
                    IVIDS_CATALOG: JSON.stringify(catalog),
                    IVIDS_GUIDE_BOUNDS: [bounds.x, bounds.y, bounds.width, bounds.height].join(',') }
            });
        } catch { if (fixtureStages) fixtureStages.deadline = 'spawn-error'; recordFixture(); return 'web'; }
        finally { this.pending = false; if (!child) fallback?.close(); }
        this.child = child;
        if (fixtureStages) fixtureStages.spawned = true;
        return new Promise(resolve => {
            let ready = false;
            let stopReason = null;
            /** Ends the child when the owning window closes. */
            const stop = () => { stopReason ??= 'owner-closed'; child.kill(); };
            window.once('closed', stop);
            const timeout = setTimeout(() => { stopReason = 'mount-timeout'; stop(); }, 25000);
            // Only the isolated proof has a post-mount deadline; normal live visits do not.
            const fixtureDeadline = (fixtureGuide || searchFixture) ? setTimeout(() => { stopReason = 'fixture-timeout'; stop(); }, 40000) : null;
            const poll = setInterval(() => {
                if (!fs.existsSync(marker)) return;
                ready = true;
                if (fixtureStages) fixtureStages.mounted = true;
                clearInterval(poll);
                clearTimeout(timeout);
                if (!window.isDestroyed()) window.hide();
            }, 100);
            /** Restores the same renderer, including focus and scroll position. */
            const finish = code => {
                if (this.child !== child) return;
                this.child = null;
                clearTimeout(timeout);
                if (fixtureDeadline) clearTimeout(fixtureDeadline);
                clearInterval(poll);
                window.removeListener('closed', stop);
                let action = 'web';
                try {
                    if (code === 0 && fs.existsSync(marker)) {
                        const result = fs.readFileSync(marker, 'utf8');
                        if (searchFixture) searchFixture.accept(code,result,ready,stopReason,owner,ownerIsCurrent);
                        if (fixtureStages) fixtureStages.marker = result === 'fallback' ? 'fallback' : result === '' ? 'ready' : result === 'settings' ? 'settings' : 'other';
                        if (!catalog && result === 'fallback') {
                            action = 'back';
                            if (!window.isDestroyed() && ownerIsCurrent()) action = fallback?.consume(result, code) || 'web';
                        }
                        else action = catalog && result ? JSON.parse(result) : result === 'settings' ? 'settings' : result === 'web' && canonical ? 'web' : 'back';
                    }
                } catch { /* Let the existing web guide handle an interrupted start. */ }
                if (fixtureStages) {
                    fixtureStages.deadline = stopReason;
                    fixtureStages.exit = Number.isInteger(code) ? code : null;
                    fixtureStages.hostResult = action?.action === 'webLive';
                    recordFixture();
                }
                fallback?.close();
                fs.rm(marker, { force: true }, () => {});
                if (ready && !window.isDestroyed()) {
                    window.show();
                    window.focus();
                }
                resolve(action);
            };
            child.once('error', () => finish(-1));
            child.once('exit', finish);
        });
    }
}

module.exports = { DesktopLiveHost };
