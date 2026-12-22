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
    // No API/provider/updater calls leave this temporary test process. Exercise
    // the real app protocol and allow only this generated fixture at the upstream adapter.
    const unavailable = (_options, cb) => { queueMicrotask(() => cb(new Error('Offline test fixture'))); };
    require('node:https').Agent.prototype.createConnection = unavailable;
    require('node:http').Agent.prototype.createConnection = unavailable;
    if (process.env.IVIDS_SMOKE_UPDATER === '1') {
        const https = require('node:https');
        const { Readable } = require('node:stream');
        const { EventEmitter } = require('node:events');
        const bytes = Buffer.from('Offline IVIDS desktop update fixture');
        const digest = require('node:crypto').createHash('sha256').update(bytes).digest('hex');
        const commit = 'a'.repeat(40);
        const blob = 'b'.repeat(40);
        const pointer = `version https://git-lfs.github.com/spec/v1\noid sha256:${digest}\nsize ${bytes.length}\n`;
        const api = 'https://api.github.com/repos/kenjikellens/IVIDS';
        const responses = new Map([
            [`${api}/git/ref/heads/main`, JSON.stringify({ object: { sha: commit } })],
            [`${api}/contents/IVIDS.exe?ref=${commit}`, JSON.stringify({ sha: blob })],
            [`${api}/git/blobs/${blob}`, JSON.stringify({ encoding: 'base64', content: Buffer.from(pointer).toString('base64') })],
            [`https://media.githubusercontent.com/media/kenjikellens/IVIDS/${commit}/IVIDS.exe`, bytes]
        ]);
        const originalGet = https.get;
        https.get = (url, options, callback) => {
            if (!responses.has(url)) return originalGet(url, options, callback);
            const request = new EventEmitter();
            request.setTimeout = () => request;
            queueMicrotask(() => {
                const response = Readable.from([responses.get(url)]);
                response.statusCode = 200;
                response.headers = {};
                callback(response);
            });
            return request;
        };
    }
    require('../desktop-stream-proxy.js').handleDesktopStreamRequest = async request => {
        const url = new URL(request.url);
        const remote = url.searchParams.get('url');
        if (remote === 'https://fixture.invalid/tv/guide.m3u8') {
            const segment = 'ivids://app/proxy?url=' + encodeURIComponent('https://fixture.invalid/tv/guide.ts');
            return new Response('#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:4.000,\n' + segment + '\n#EXT-X-ENDLIST\n', {headers:{'Content-Type':'application/vnd.apple.mpegurl'}});
        }
        if(remote === 'https://fixture.invalid/tv/guide.ts')
            return new Response(fs.readFileSync(path.join(__dirname,'fixtures','guide-test.ts')), {headers:{'Content-Type':'video/mp2t'}});
        return new Response('Offline fixture',{status:404});
    };
    require('../main.js');
    if (process.env.IVIDS_SMOKE_UPDATER === '1') {
        // The real downloader verifies the synthetic Git LFS pointer. Never execute the test file.
        const { ipcMain } = require('electron');
        ipcMain.removeHandler('install-pc-update');
        ipcMain.handle('install-pc-update', (_event, filePath) => {
            const relative = path.relative(process.env.IVIDS_SMOKE_PROFILE, filePath);
            assert.ok(relative && !relative.startsWith('..') && !path.isAbsolute(relative));
            assert.equal(fs.readFileSync(filePath, 'utf8'), 'Offline IVIDS desktop update fixture');
            fs.writeFileSync(path.join(process.env.IVIDS_SMOKE_PROFILE, 'updater-installer-verified'), 'verified');
            return { status: 'launching' };
        });
    }
    app.whenReady().then(() => {
        session.defaultSession.webRequest.onBeforeRequest({ urls: ['http://*/*', 'https://*/*'] }, (details, callback) => callback({ cancel: true }));
    });
} else {
    /** Exercises the actual application routes and focus logic through Chrome DevTools. */
    async function run(size) {
        const profile = fs.mkdtempSync(path.join(os.tmpdir(), 'ivids-smoke-'));
        const port = 19000 + Math.floor(Math.random() * 1000);
        const electron = require('electron');
        const child = spawn(electron, [__filename, '--disable-gpu'], {
            windowsHide: true,
            env: { ...process.env, IVIDS_SMOKE_PROFILE: profile, IVIDS_SMOKE_PORT: String(port), IVIDS_SMOKE_UPDATER: process.argv.includes('--updater-only') ? '1' : '0' },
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
            socket.addEventListener('close',()=>{ for(const task of pending.values()) task.reject(new Error('Fixture window closed')); pending.clear(); });
            const command = (method, params) => new Promise((resolve, reject) => {
                const id = ++requestId;
                const timer = setTimeout(()=>{pending.delete(id);reject(new Error('Fixture timed out: '+method));},20000);
                pending.set(id, {resolve:value=>{clearTimeout(timer);resolve(value);},reject:error=>{clearTimeout(timer);reject(error);}});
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

            if (process.argv.includes('--updater-only')) {
                await eventually(() => evaluate("import('./js/update-view.js').then(m=>!m.updateSession.checkPending)"));
                await evaluate(`(async () => {
                    window.fixtureUpdate = { downloads: [], retries: 0, cached: false };
                    window.AndroidUpdate = {
                        getCurrentVersion: () => 'v0.6.6',
                        checkForUpdates: () => window.onUpdateStatus('fetching-releases'),
                        downloadAndInstallForUrlAndVersion: (url, version) => window.fixtureUpdate.downloads.push({url, version}),
                        installExistingApkForVersion: () => {
                            window.fixtureUpdate.retries++;
                            if (!window.fixtureUpdate.cached) return false;
                            window.onUpdateStatus('installing');
                            return true;
                        },
                        clearCachedApk: () => { window.fixtureUpdate.cached = false; }
                    };
                    await Router.loadPage('settings');
                })()`);
                await command('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: false });
                await eventually(() => evaluate("Router.currentPage==='settings' && !Router.isLoading && matchMedia('(max-aspect-ratio: 1/1)').matches"));
                await evaluate("document.querySelector('[data-category-section=updates-info-settings-section]').click(); document.querySelector('#check-updates-btn').click();");
                await eventually(() => evaluate("!!document.querySelector('#update-view')"));
                assert.equal(await evaluate("document.querySelector('#update-view').parentElement.id"), 'main-view');
                assert.equal(await evaluate("[...document.querySelectorAll('.modal.is-open')].every(m=>!m.getClientRects().length)"), true);
                assert.equal(await evaluate("document.querySelector('#update-state-loader').getClientRects().length>0"), true);
                assert.equal(await evaluate("document.querySelector('#update-progress').hidden"), true);
                assert.equal(await evaluate("document.querySelector('#update-status-heading').getClientRects().length>0"), true);
                await evaluate("window.onUpdateFound('v9.0.0', {tag_name:'v9.0.0', body:'## Changes\\n- Offline fixture'}, 'https://github.com/kenjikellens/IVIDS/releases/download/v9.0.0/IVIDS.apk')");
                assert.match(await evaluate("document.querySelector('#update-release-notes').textContent"), /Offline fixture/);
                assert.equal(await evaluate("document.querySelector('#update-notes').getClientRects().length>0"), true);
                if (process.argv.includes('--updater-screenshot')) {
                    const shot = await command('Page.captureScreenshot', { format: 'png', fromSurface: true, captureBeyondViewport: false, optimizeForSpeed: true });
                    const destination = path.join(os.tmpdir(), 'IVIDS-updater-preview.png');
                    fs.writeFileSync(destination, Buffer.from(shot.data, 'base64'));
                    console.log('Updater screenshot: ' + destination);
                }
                await evaluate("document.querySelector('#update-action-btn').click(); window.onUpdateProgress(47)");
                assert.equal(await evaluate("document.querySelector('#update-progress').value"), 47);
                assert.equal(await evaluate("document.querySelector('#update-progress').getClientRects().length>0"), true);
                assert.match(await evaluate("document.querySelector('#update-status-heading').innerText"), /47%/);
                assert.equal(await evaluate("window.fixtureUpdate.downloads[0].version"), 'v9.0.0');
                await evaluate("document.querySelector('#update-back-btn').click()");
                assert.equal(await evaluate("!!document.querySelector('#update-view')"), false);
                await evaluate("window.onUpdateProgress(74); document.querySelector('#check-updates-btn').click()");
                assert.equal(await evaluate("document.querySelector('#update-progress').value"), 74);
                await evaluate("window.fixtureUpdate.cached=true; window.onUpdateStatus('permission_required')");
                assert.equal(await evaluate("document.querySelector('#update-action-btn').getClientRects().length>0"), true);
                await evaluate("document.querySelector('#update-action-btn').click(); window.onAppResume()");
                assert.equal(await evaluate("window.fixtureUpdate.downloads.length"), 1);
                assert.equal(await evaluate("import('./js/update-view.js').then(m=>m.updateSession.phase)"), 'ready');
                await evaluate("window.onUpdateCheckError('package-verification')");
                assert.equal(await evaluate("document.querySelector('#update-status-description').textContent===i18n.t('settings.updatePackageError')"), true);
                await evaluate("document.querySelector('#update-back-btn').click()");
                await command('Emulation.setDeviceMetricsOverride', { width: 1280, height: 720, deviceScaleFactor: 1, mobile: false });
                await evaluate("Router.loadPage('home')");
                await eventually(() => evaluate("Router.currentPage==='home' && !Router.isLoading"));
                await evaluate("import('./js/update-view.js').then(({UpdateView})=>{UpdateView.open();UpdateView.check();window.onNoUpdateFound()})");
                assert.equal(await evaluate("import('./js/update-view.js').then(m=>m.updateSession.phase)"), 'up-to-date');
                await evaluate("document.querySelector('#update-action-btn').click();window.onUpdateCheckError()");
                assert.equal(await evaluate("import('./js/update-view.js').then(m=>m.updateSession.phase)"), 'check-error');
                await evaluate("import('./js/update-view.js').then(({UpdateView})=>UpdateView.open(null,true))");
                await eventually(() => evaluate("!!document.querySelector('#update-version-options button')"));
                await evaluate("document.querySelector('#update-version-options button').click()");
                assert.equal(await evaluate("document.querySelector('#update-warning').getClientRects().length>0"), true);
                await evaluate("SpatialNav.back()");
                assert.equal(await evaluate("!document.querySelector('#update-view') && Router.currentPage==='home'"), true);
                await evaluate("delete window.AndroidUpdate; import('./js/update-view.js').then(({UpdateView})=>UpdateView.open(null,true))");
                await eventually(() => evaluate("!!document.querySelector('#update-version-options button')"));
                await evaluate("document.querySelector('#update-version-options button').click();document.querySelector('#update-action-btn').click()");
                await eventually(() => fs.existsSync(path.join(profile, 'updater-installer-verified')));
                assert.equal(await evaluate("import('./js/update-view.js').then(m=>m.updateSession.phase)"), 'installing');
                console.log('Updater: mobile in-page check, release notes, retained progress, cached APK retry, permission resume, desktop no-update/error and developer branch selection passed.');
                console.log('Electron: the pinned branch executable passed size and SHA-256 verification; installer dispatch was intercepted safely.');
                return;
            }

            if (process.argv.includes('--mobile-shell-only')) {
                const captureMobile = async name => {
                    if (!process.argv.includes('--capture=' + name)) return;
                    await new Promise(resolve => setTimeout(resolve, 450));
                    const shot = await command('Page.captureScreenshot', { format: 'png', fromSurface: true, captureBeyondViewport: false });
                    fs.writeFileSync(path.join(os.tmpdir(), 'ivids-mobile-' + name + '.png'), Buffer.from(shot.data, 'base64'));
                };
                await command('Emulation.setDeviceMetricsOverride', { width: 390, height: 844, deviceScaleFactor: 1, mobile: false });
                await eventually(() => evaluate("matchMedia('(max-aspect-ratio: 1/1)').matches"));
                for (const route of ['home', 'movies', 'series', 'search', 'playlists']) {
                    await evaluate(`Router.loadPage('${route}')`);
                    await eventually(() => evaluate(`Router.currentPage==='${route}' && !Router.isLoading`));
                    const state = await evaluate(`({
                        header: !!document.querySelector('#mobile-top-header'),
                        settings: !!document.querySelector('#account-settings-btn')?.getClientRects().length,
                        padding: parseFloat(getComputedStyle(document.querySelector('#main-view')).paddingTop)
                    })`);
                    assert.deepEqual(state, { header: false, settings: route === 'playlists', padding: 0 }, route);
                    await captureMobile(route);
                    if (route === 'search') {
                        await evaluate(`import('../logic/api.js').then(({Api}) => {
                            window.searchCalls = [];
                            Api.searchContent = async q => { searchCalls.push(q); return []; };
                            Api.discoverContent = async () => [];
                            const input = document.querySelector('#search-input');
                            input.value = 'A long search that should not stretch the controls';
                            input.dispatchEvent(new Event('input'));
                            document.querySelector('#search-btn').click();
                        })`);
                        await eventually(() => evaluate("!!document.querySelector('#search-results .empty-state')"));
                        await captureMobile('recent');
                        await evaluate(`const field = document.querySelector('#search-input');
                            field.value = 'discard'; field.dispatchEvent(new Event('input'));
                            document.querySelector('#search-clear-btn').click();`);
                        await new Promise(resolve => setTimeout(resolve, 420));
                        assert.equal(await evaluate("searchCalls.length"), 2);
                        assert.equal(await evaluate("document.querySelector('#search-input').value"), '');
                        await evaluate("document.querySelector('#filter-btn').click()");
                        await eventually(() => evaluate("!!document.querySelector('#cancel-filters-btn').getClientRects().length"));
                        for (const width of [320,390]) {
                            await command('Emulation.setDeviceMetricsOverride', { width, height: 720, deviceScaleFactor: 1, mobile: false });
                            await eventually(() => evaluate(`['clear','cancel','close'].every(name => {
                                const btn = document.getElementById(name + '-filters-btn');
                                const r = btn.getBoundingClientRect();
                                return r.left >= 0 && r.right <= innerWidth && r.bottom <= innerHeight && r.height >= 44 &&
                                    btn.contains(document.elementFromPoint(r.left + r.width / 2, r.top + r.height / 2));
                            })`), 3000);
                        }
                        await command('Emulation.setDeviceMetricsOverride', {width:390,height:844,deviceScaleFactor:1,mobile:false});
                        await captureMobile('filters');
                        await evaluate("document.querySelector('#cancel-filters-btn').click()");
                        await eventually(() => evaluate("getComputedStyle(document.querySelector('#filter-modal')).visibility === 'hidden'"), 3000);
                        console.log('Search: empty state, clear during debounce and mobile filter controls passed.');
                    }
                }
                if (process.argv.includes('--settings-screenshots')) {
                    // Warm the hidden fixture renderer before capturing the Settings route.
                    await command('Page.captureScreenshot', { format: 'png', fromSurface: true, captureBeyondViewport: false });
                }
                await eventually(() => evaluate("!document.querySelector('#splash-screen')?.getClientRects().length && document.querySelector('#main-view').getAnimations().every(a => a.playState !== 'running')"), 5000);
                const gear = await evaluate(`(() => {
                    const button = document.querySelector('#account-settings-btn');
                    const { right, top, width, height } = button.getBoundingClientRect();
                    return { rightGap: innerWidth - right, top, width, height,
                        clickable: button.contains(document.elementFromPoint(right - width / 2, top + height / 2)) };
                })()`);
                console.log('Mobile You settings:', gear);
                assert.ok(gear.rightGap >= 0 && gear.rightGap <= 16 && gear.top >= 0 && gear.top <= 16);
                assert.ok(gear.clickable && gear.width >= 44 && gear.height >= 44);
                const beforeSettings = await evaluate('({length: history.length, stack: Router.history.length})');
                await evaluate("document.querySelector('#account-settings-btn').focus(); document.querySelector('#account-settings-btn').click()");
                await eventually(() => evaluate("Router.currentPage==='settings' && !Router.isLoading"));
                await captureMobile('settings');
                await eventually(() => evaluate("document.querySelector('#main-view').getAnimations().every(animation => animation.playState !== 'running')"));
                const back = await evaluate(`(() => {
                    const el = document.getElementById('settings-back-btn');
                    const r = el.getBoundingClientRect();
                    const heading = document.querySelector('.settings-header .page-title').getBoundingClientRect();
                    return { left: r.left, right: r.right, top: r.top, width: r.width, titleLeft: heading.left };
                })()`);
                assert.ok(back.left >= 0 && back.left <= 16 && back.right <= back.titleLeft && back.top < 56 && back.width >= 44, JSON.stringify(back));
                if (process.argv.includes('--settings-screenshots')) {
                    const image = await command('Page.captureScreenshot', { format: 'png', fromSurface: true, captureBeyondViewport: false });
                    const destination = path.join(os.tmpdir(), 'IVIDS-settings-mobile-back-left.png');
                    fs.writeFileSync(destination, Buffer.from(image.data, 'base64'));
                    console.log(destination);
                }
                // Compare with the existing mobile Settings subpage, which uses the same Back component.
                await evaluate("document.querySelector('[data-settings-modal=language-modal]').click()");
                await eventually(() => evaluate("document.querySelector('#language-modal .app-back-btn').getClientRects().length > 0"));
                const comparator = await evaluate(`(() => {
                    const el = document.querySelector('#language-modal .app-back-btn');
                    const r = el.getBoundingClientRect();
                    return { left: r.left, right: r.right, width: r.width };
                })()`);
                assert.ok(Math.abs(comparator.left - back.left) <= 1 && Math.abs(comparator.width - back.width) <= 1,
                    JSON.stringify({ settings: back, language: comparator }));
                console.log('Back button geometry:', JSON.stringify({ settings: back, language: comparator }));
                await evaluate("document.querySelector('#language-modal .app-back-btn').click()");
                await eventually(() => evaluate("!SpatialNav.isVisible(document.querySelector('#language-modal .app-back-btn'))"));
                await evaluate("document.querySelector('#settings-back-btn').click()");
                await eventually(() => evaluate("Router.currentPage==='playlists' && !Router.isLoading"));
                await eventually(() => evaluate("document.activeElement?.id==='account-settings-btn'"));
                assert.deepEqual(await evaluate('({length: history.length, stack: Router.history.length})'), { length: beforeSettings.length + 1, stack: beforeSettings.stack });
                await evaluate("document.querySelector('#account-sign-in-btn').click()");
                await eventually(() => evaluate("Router.currentPage==='login' && !Router.isLoading"));
                await captureMobile('login');
                assert.equal(await evaluate("!!document.querySelector('#login-circle-back').getClientRects().length"), true);
                await evaluate("document.querySelector('#login-circle-back').click()");
                await eventually(() => evaluate("Router.currentPage==='playlists' && !Router.isLoading"));
                await evaluate("Router.loadPage('playlist-details', {id:'history'})");
                await eventually(() => evaluate("Router.currentPage==='playlist-details' && !Router.isLoading"));
                await captureMobile('history');
                assert.equal(await evaluate("!!document.querySelector('#back-btn').getClientRects().length"), true);
                await evaluate("document.querySelector('#back-btn').click()");
                await eventually(() => evaluate("Router.currentPage==='playlists' && !Router.isLoading"));
                await command('Emulation.setDeviceMetricsOverride', { width: 1280, height: 720, deviceScaleFactor: 1, mobile: false });
                await eventually(() => evaluate("!matchMedia('(max-aspect-ratio: 1/1)').matches && !document.querySelector('#account-settings-btn').getClientRects().length"));
                await evaluate("Router.loadPage('settings')");
                await eventually(() => evaluate("Router.currentPage==='settings' && !Router.isLoading"));
                assert.equal(await evaluate("!!document.querySelector('#settings-back-btn').getClientRects().length"), false);
                await command('Emulation.setDeviceMetricsOverride', { width:390, height:844, deviceScaleFactor:1, mobile:false });
                await evaluate("Router.history = []; Router.saveHistory(); history.replaceState(null, '', '?page=settings')");
                const oldPage = await evaluate('performance.timeOrigin');
                await command('Page.reload', {ignoreCache:true});
                await eventually(() => evaluate(`performance.timeOrigin !== ${oldPage}`));
                await eventually(() => evaluate("Router.currentPage==='settings' && !Router.isLoading && !Router.history.length"));
                const directLength = await evaluate('history.length');
                await evaluate("document.querySelector('#settings-back-btn').click()");
                await eventually(() => evaluate("Router.currentPage==='playlists' && !Router.isLoading"));
                assert.equal(await evaluate('history.length'), directLength);
                await evaluate(`import('../logic/api.js').then(({Api}) => {
                    Api.getDetails = async id => ({
                        id, title:'The Final Crossing', release_date:'2026-03-01',
                        genres:[{id:1,name:'Adventure'}, {id:2,name:'Science Fiction'}],
                        overview:'A ship lost in the Arctic returns after twenty years. Its crew has only been away for one night.',
                        release_dates:{results:[{iso_3166_1:'US',release_dates:[{certification:'PG-13'}]}]},
                        videos:{results:[{site:'YouTube',type:'Trailer',key:'fixture',name:'Official extended theatrical trailer'}]}
                    });
                    return Router.loadPage('details', {id:17,type:'movie'});
                })`);
                await eventually(() => evaluate("!!document.querySelector('#details-trailer')?.getClientRects().length"));
                for (const width of [320,390,430]) {
                    await command('Emulation.setDeviceMetricsOverride', { width, height: 844, deviceScaleFactor: 1, mobile: false });
                    await eventually(() => evaluate(`innerWidth === ${width} && !Router.isLoading &&
                        document.querySelector('#main-view').getAnimations().every(a => a.playState !== 'running')`));
                    await captureMobile('details-' + width);
                    const layout = await evaluate(`(() => {
                        const rect = id => document.getElementById('details-' + id).getBoundingClientRect();
                        const play = rect('play'), trailer = rect('trailer'), list = rect('playlist');
                        return { separate: play.bottom <= trailer.top && trailer.top === list.top,
                            icons: [trailer,list].every(r => r.width >= 44 && r.width <= 48 && r.height >= 44),
                            fits: play.left >= 0 && play.right <= innerWidth && play.width > innerWidth * .75,
                            metadata: rect('date').height > 0 && Math.abs(rect('date').top - rect('rating').top) < 3 };
                    })()`);
                    assert.deepEqual(layout, { separate:true, icons:true, fits:true, metadata:true }, 'mobile details ' + width);
                }
                await evaluate("document.querySelector('#details-trailer').classList.add('hidden'); document.querySelector('#details-rating').replaceChildren()");
                assert.equal(await evaluate("document.querySelector('#details-trailer').getClientRects().length"), 0);
                assert.equal(await evaluate("getComputedStyle(document.querySelector('#details-rating'), '::before').content"), 'none');
                console.log('Mobile detail actions and metadata passed at 320, 390 and 430px.');
                console.log('Mobile Settings back is top-left, returns to You with focus restored, and direct entry stays inside the app. Existing desktop and You Settings entry points are unchanged.');
                return;
            }

            if(size === 1000) {
                const playback = await evaluate(`(async () => {
                    const {LiveStreamEngine} = await import('../logic/livetv/core/live-stream-engine.js');
                    const v = document.createElement('video'); v.muted = true; v.autoplay = true;
                    document.body.append(v);
                    const engine = new LiveStreamEngine(v,{isPreview:true});
                    try {
                        const started = await engine.loadChannel({id:'local-media',name:'Offline sample',url:'https://fixture.invalid/tv/guide.m3u8'});
                        const until=Date.now()+5000;
                        while (started && v.currentTime<0.1 && Date.now()<until) await new Promise(r=>setTimeout(r,25));
                        const observed={started,width:v.videoWidth,height:v.videoHeight,advanced:v.currentTime>=0.1};
                        engine.stop();
                        observed.released = !engine.hls && !engine.activeChannel;
                        return observed;
                    } finally {engine.destroy();v.remove();}
                })()`);
                assert.deepEqual(playback,{started:true,width:160,height:90,advanced:true,released:true});
                console.log('Decoded 160x90 generated HLS fixture, video clock advanced and engine released playback resources.');
            }

            const bootstrap = await evaluate(`(async () => {
                const r=await fetch('/bootstrap');
                return {csp:r.headers.get('Content-Security-Policy'),cache:r.headers.get('Cache-Control')};
            })()`);
            assert.match(bootstrap.csp,/default-src 'none'/);
            assert.equal(bootstrap.cache,'no-store');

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
                const { LiveStreamEngine } = await import('../logic/livetv/core/live-stream-engine.js');
                // Observe actual page request commits; substitute only the network/decoder.
                // All HTTP requests remain blocked and no stream is decoded in this fixture.
                window.fixtureLoads = [];
                LiveStreamEngine.prototype.loadChannel = async function(channel) {
                    fixtureLoads.push([this.isPreview ? 'guide' : 'fullscreen', channel.id]);
                    this.activeChannel = channel;
                    this.onLoading?.(channel);
                    this.onPlaying?.(channel, 'fixture');
                    return true;
                };
                const channels = Array.from({length: ${size}}, (_, i) => new Channel({id:'fixture-'+i,name:'Fixture '+String(i).padStart(5,'0'),url:'http://127.0.0.1:1/'+i,group:'General'}));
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
            assert.ok(navigation.scrollHeight > size * 24);
            assert.equal(navigation.containsRawUrl, false);

            // Simulate actual remote key cadence (25 Hz), then allow the final guide preview to settle.
            await evaluate(`(async () => {
                fixtureLoads.length = 0;
                for(let i=0;i<8;i++){
                    SpatialNav.handleKey({keyCode:40,key:'ArrowDown',preventDefault(){}});
                    await new Promise(resolve => setTimeout(resolve,40));
                }
            })()`);
            await eventually(() => evaluate("fixtureLoads.some(([mode])=>mode==='guide')"),8000);
            const settled = await evaluate(`({
                loads:fixtureLoads.slice(), selected:document.querySelector('#channels-list .is-selected')?.dataset.channelId,
                focus:document.querySelector('#channels-list .focused')?.dataset.channelId,
                playing:document.querySelector('#channels-list [aria-current=true]')?.dataset.channelId,
                title:document.querySelector('#preview-channel-name')?.textContent
            })`);
            assert.equal(settled.playing, 'fixture-128', JSON.stringify(settled));
            assert.deepEqual(await evaluate("fixtureLoads"), [['guide','fixture-128']]);
            await evaluate(`(() => {
                SpatialNav.handleKey({keyCode:40,key:'ArrowDown',preventDefault(){}});
                document.querySelector('#channels-list .focused').click();
            })()`);
            await eventually(() => evaluate("Router.currentPage === 'tv-player' && !Router.isLoading"));
            await eventually(() => evaluate("fixtureLoads.some(([mode,id])=>mode==='fullscreen' && id==='fixture-129')"));
            await evaluate(`(async () => {
                for(let i=0;i<6;i++) { window.tvSwitchChannel(1); await new Promise(r=>setTimeout(r,40)); }
            })()`);
            await eventually(() => evaluate("window.liveTvState.lastPlayedIndex === 135"));
            assert.deepEqual(await evaluate('fixtureLoads'), [['guide','fixture-128'],['fullscreen','fixture-129'],['fullscreen','fixture-135']]);
            const layers=await evaluate(`(() => {
                const back=repeat=>SpatialNav.handleKey({keyCode:27,key:'Escape',repeat,preventDefault(){}});
                const drawer=document.querySelector('#tv-settings-panel');
                window.tvShowOverlay();document.querySelector('#tv-settings-btn').click();
                drawer.querySelector('[data-submenu=aspect]').click();
                back(true);const repeatedStillInSubmenu=!drawer.querySelector('[data-submenu=aspect]');
                back(false);const rootVisible=!drawer.classList.contains('hidden') && Boolean(drawer.querySelector('[data-submenu=aspect]'));
                back(false);return {repeatedStillInSubmenu,rootVisible,closed:drawer.classList.contains('hidden'),
                    focus:document.querySelector('.focused')?.id,player:Router.currentPage};
            })()`);
            assert.deepEqual(layers,{repeatedStillInSubmenu:true,rootVisible:true,closed:true,focus:'tv-settings-btn',player:'tv-player'});
            await evaluate("window.tvHideOverlay(); SpatialNav.handleKey({keyCode:27,key:'Escape',repeat:false,preventDefault(){}})");
            await eventually(() => evaluate("Router.currentPage === 'livetv' && !Router.isLoading"));
            // Include delayed router focus and resize callbacks rather than testing only first paint.
            await new Promise(resolve=>setTimeout(resolve,400));
            assert.equal(await evaluate("document.querySelector('#channels-list .focused')?.dataset.channelId"), 'fixture-135');

            if (size === 1000) {
                // A provider refreshed its URL while the player used a frozen selection.
                for (const [mode,expected] of [['rotate','fixture-135'],['remove','fixture-136']]) {
                    await evaluate("document.querySelector('#channels-list .focused').click()");
                    await eventually(()=>evaluate("Router.currentPage==='tv-player' && !Router.isLoading"));
                    await evaluate(`(async () => {
                        const {sourceManager:m}=await import('../logic/livetv/core/source-manager.js');
                        const {Channel}=await import('../logic/livetv/core/channel.js');
                        const old=m.cachedChannels.find(c=>c.id==='fixture-135');
                        m.cachedChannels = ${JSON.stringify(mode)}==='remove' ? m.cachedChannels.filter(c=>c.id!==old.id)
                            : m.cachedChannels.map(c=>c.id===old.id?new Channel({...c,url:'https://fixture.invalid/rotated'}):c);
                        m._rebuildCategoryIndex(m.cachedChannels,false);m.isCacheComplete=true;m.lastFetchTimestamp=Date.now();
                        window.tvHideOverlay();SpatialNav.handleKey({keyCode:27,key:'Escape',repeat:false,preventDefault(){}});
                    })()`);
                    await eventually(()=>evaluate("Router.currentPage==='livetv' && !Router.isLoading"));
                    await new Promise(resolve=>setTimeout(resolve,300));
                    assert.equal(await evaluate("document.querySelector('#channels-list .focused')?.dataset.channelId"),expected);
                }
                console.log('Provider refresh: same-ID endpoint rotation restores original channel; removal restores nearest row.');
                // Shared GUI layout fixtures, not a substitute for TV GPU or physical remote checks.
                for (const [width,height] of [[1280,720],[1920,1080],[2560,1080],[375,812],[812,375]]) {
                    await command('Emulation.setDeviceMetricsOverride',{width,height,deviceScaleFactor:1,mobile:false});
                    for(const scale of [0.8,1,2]) {
                        await evaluate("document.documentElement.style.setProperty('--ui-scale'," + JSON.stringify(String(scale)) + ")");
                        await new Promise(resolve=>setTimeout(resolve,125));
                        const geometry=await evaluate(`(() => {
                            const rect=s=>document.querySelector(s).getBoundingClientRect();
                            // At maximum zoom the outer guide may scroll vertically; make the
                            // list visible the same way a keyboard/user can reach it.
                            const panel=document.querySelector('.livetv-two-column-layout');
                            const before=rect('#channels-list'), bounds=panel.getBoundingClientRect();
                            if(before.bottom>bounds.bottom) panel.scrollTop+= (before.bottom-bounds.bottom)*panel.clientHeight/bounds.height;
                            const channels=rect('#channels-list'),row=rect('.channel-list-item');
                            const title=rect('#preview-channel-name'), grid=rect('.livetv-two-column-layout');
                            const one=document.querySelector('.channel-list-item');
                            const next=one.nextElementSibling;
                            const actualPitch=next.getBoundingClientRect().top-one.getBoundingClientRect().top;
                            const expectedPitch=one.getBoundingClientRect().height + (parseFloat(getComputedStyle(one.closest('#channels-list')).rowGap)||0)*one.getBoundingClientRect().height/one.offsetHeight;
                            return {pitch:Math.round(actualPitch),expectedPitch:Math.round(expectedPitch),top:one.style.top,nextTop:next.style.top,h:Math.round(channels.height), row:Math.round(row.height), w:Math.round(channels.width),
                                title:Math.round(title.width), gridLeft:Math.round(grid.left),gridRight:Math.round(grid.right),
                                listBottom:Math.round(channels.bottom), viewport:[innerWidth,innerHeight] };
                        })()`);
                        if(process.argv.includes('--screenshot='+width+'x'+height) && scale===1) {
                            const shot=await command('Page.captureScreenshot',{format:'png',fromSurface:true,clip:{x:0,y:0,width,height,scale:1},captureBeyondViewport:false});
                            const dest=path.join(os.tmpdir(),'IVIDS-guide-fixture-'+width+'x'+height+'.png');
                            fs.writeFileSync(dest,Buffer.from(shot.data,'base64'));
                            console.log('Offline guide screenshot: '+dest);
                        }
                        const label=width+'x'+height+' @'+scale+' '+JSON.stringify(geometry);
                        assert.ok(Math.abs(geometry.pitch-geometry.expectedPitch)<=3,label);
                        assert.ok(geometry.w>25 && geometry.h>=geometry.row-1 && geometry.row>0,label);
                        assert.ok(geometry.title>15 && geometry.listBottom<=height+3 && geometry.gridLeft>=-3 && geometry.gridRight<=width+3,label);
                    }
                }
                console.log('Shared GUI: 5 desktop/mobile emulated viewports x 3 UI scales; visible selectable row and bounded panel width.');
            }

            console.log(`Electron: ${size} channels; ${navigation.rows} mounted rows after 120 D-pad presses; guide 128 after 25Hz input; OK 129; fullscreen zap 135; Back restored 135.`);
        } catch (error) {
            // Render errors can include provider request URLs: do not print URL values.
            console.error(output.replace(/https?:\/\/[^\s)<>]+/gi, '[URL]'));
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
    (async () => { for (const size of process.argv.includes('--mobile-shell-only') || process.argv.includes('--updater-only') ? [1000] : [1000, 10000, 50000]) await run(size); })().catch(error => { console.error(error); process.exitCode = 1; });
}
