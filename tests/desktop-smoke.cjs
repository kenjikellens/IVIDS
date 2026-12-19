/* Local Electron smoke test. All catalog requests are blocked and all channels are synthetic. */
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { spawn } = require('node:child_process');

/** Waits for an observable browser or route condition. */
async function eventually(check, timeout = 30000) {
    const deadline = Date.now() + timeout;
    while (Date.now() < deadline) {
        try {
            const result = await check();
            if (result) return result;
        } catch { /* The browser may still be starting. */ }
        await new Promise(resolve => setTimeout(resolve, 100));
    }
    throw new Error('Timed out waiting for the Electron fixture');
}

if (process.versions.electron) {
    const { app, BrowserWindow, session } = require('electron');
    app.setPath('userData', process.env.IVIDS_SMOKE_PROFILE);
    app.commandLine.appendSwitch('remote-debugging-port', process.env.IVIDS_SMOKE_PORT);
    BrowserWindow.prototype.show = function hideFixtureWindow() {};
    require('../main.js');
    app.whenReady().then(() => {
        session.defaultSession.webRequest.onBeforeRequest({ urls: ['http://*/*', 'https://*/*'] }, (details, callback) => callback({ cancel: true }));
    });
} else {
    /** Exercises the actual application routes and focus logic through Chrome DevTools. */
    async function run() {
        const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'ivids-smoke-'));
        const port = 19000 + Math.floor(Math.random() * 1000);
        const electron = require('electron');
        const child = spawn(electron, [__filename, '--disable-gpu'], {
            windowsHide: true,
            env: { ...process.env, IVIDS_SMOKE_PROFILE: profile, IVIDS_SMOKE_PORT: String(port) },
            stdio: ['ignore', 'pipe', 'pipe']
        });
        let output = '';
        child.stdout.on('data', data => { output = (output + data).slice(-6000); });
        child.stderr.on('data', data => { output = (output + data).slice(-6000); });
        let socket;
        try {
            const tab = await eventually(async () => {
                const list = await (await fetch(`http://127.0.0.1:${port}/json`)).json();
                return list.find(item => item.url.startsWith('ivids://app/gui/index.html'));
            });
            socket = new WebSocket(tab.webSocketDebuggerUrl);
            await new Promise((resolve, reject) => {
                socket.addEventListener('open', resolve, { once: true });
                socket.addEventListener('error', reject, { once: true });
            });
            let requestId = 0;
            const pending = new Map();
            socket.addEventListener('message', event => {
                const message = JSON.parse(event.data);
                const waiter = pending.get(message.id);
                if (!waiter) return;
                pending.delete(message.id);
                if (message.error) waiter.reject(new Error(message.error.message));
                else waiter.resolve(message.result);
            });
            const command = (method, params) => new Promise((resolve, reject) => {
                const id = ++requestId;
                pending.set(id, { resolve, reject });
                socket.send(JSON.stringify({ id, method, params }));
            });
            const evaluate = async expression => {
                const result = await command('Runtime.evaluate', { expression, awaitPromise: true, returnByValue: true });
                if (result.exceptionDetails) throw new Error(result.exceptionDetails.exception?.description || result.exceptionDetails.text);
                return result.result.value;
            };

            await eventually(() => evaluate('Boolean(window.Router?.currentPage && !window.Router.isLoading)'));
            assert.equal(await evaluate('location.origin'), 'ivids://app');
            assert.equal(await evaluate('Boolean(window.ElectronAPI && window.isSecureContext)'), true);

            const hero = await evaluate(`(async () => {
                const { HeroSlider } = await import('./js/hero-slider.js');
                const container = document.createElement('header');
                container.className = 'hero';
                container.id = 'fixture-hero';
                container.innerHTML = '<div class="hero-content"><div class="text-meta"></div><h1 id="fixture-title"></h1><p id="fixture-desc"></p><button id="fixture-play" class="focusable">Play</button></div>';
                document.body.append(container);
                const slider = new HeroSlider([{id:1,title:'One',backdrop_path:'/test.jpg'},{id:2,title:'Two',backdrop_path:'/test2.jpg'}], { containerId:'fixture-hero',titleId:'fixture-title',descId:'fixture-desc',playBtnId:'fixture-play' });
                const result = { buttons: container.querySelectorAll('button').length, controls: container.querySelectorAll('[data-step], progress, .btn-group--carousel').length };
                slider.destroy(); container.remove();
                return result;
            })()`);
            assert.deepEqual(hero, { buttons: 1, controls: 0 });

            await evaluate(`(async () => {
                const { sourceManager } = await import('../logic/livetv/core/source-manager.js');
                const { Channel } = await import('../logic/livetv/core/channel.js');
                const { PersistentStorage } = await import('../logic/persistent-storage.js');
                const { getNamespacedKey } = await import('../logic/account-helper.js');
                const account = getNamespacedKey('settings');
                const settings = { ...JSON.parse(PersistentStorage.getItem('ivids-settings') || '{}'), ...JSON.parse(PersistentStorage.getItem(account) || '{}') };
                sourceManager.configureForAccount(settings, account);
                const channels = Array.from({length: 10000}, (_, i) => new Channel({id:'fixture-'+i,name:'Fixture '+String(i).padStart(5,'0'),url:'http://127.0.0.1:1/'+i,group:'General'}));
                sourceManager.cachedChannels = channels;
                sourceManager._rebuildCategoryIndex(channels, true);
                sourceManager.isCacheComplete = true;
                sourceManager.lastFetchTimestamp = Date.now();
                await Router.loadPage('livetv');
            })()`);

            const navigation = await evaluate(`(() => {
                const list = document.getElementById('channels-list');
                SpatialNav.isMouseInteraction = false;
                SpatialNav.setFocus(list.querySelector('.channel-list-item'));
                for (let i=0;i<120;i++) SpatialNav.handleKey({keyCode:40,key:'ArrowDown',preventDefault(){}});
                const focused = list.querySelector('.focused');
                return {rows:list.querySelectorAll('.channel-list-item').length, focused:focused?.dataset.channelId, containsRawUrl:Boolean(list.querySelector('[data-url]')), scrollHeight:list.scrollHeight };
            })()`);
            assert.equal(navigation.focused, 'fixture-120');
            assert.ok(navigation.rows <= 90);
            assert.ok(navigation.scrollHeight > 200000);
            assert.equal(navigation.containsRawUrl, false);

            await evaluate("document.querySelector('#channels-list .focused').click()");
            await eventually(() => evaluate("Router.currentPage === 'tv-player' && !Router.isLoading"));
            await evaluate("window.tvHideOverlay(); SpatialNav.handleKey({keyCode:27,key:'Escape',repeat:false,preventDefault(){}})");
            await eventually(() => evaluate("Router.currentPage === 'livetv' && !Router.isLoading"));
            assert.equal(await evaluate("document.querySelector('#channels-list .focused')?.dataset.channelId"), 'fixture-120');

            console.log('Electron secure origin, hero, 10,000-channel virtualization and hidden-overlay Back passed.');
        } catch (error) {
            console.error(output);
            throw error;
        } finally {
            socket?.close();
            if (child.exitCode === null && child.signalCode === null) {
                const exited = new Promise(resolve => child.once('exit', resolve));
                child.kill();
                await exited;
            }
            if (path.basename(profile).startsWith('ivids-smoke-') && path.resolve(path.dirname(profile)) === path.resolve(os.tmpdir())) fs.rmSync(profile, { recursive: true, force: true, maxRetries: 3 });
        }
    }
    run().catch(error => { console.error(error); process.exitCode = 1; });
}
