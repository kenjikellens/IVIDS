const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const { NativeSearchFixture } = require('./native-search-fixture.js');
const { ReleaseArtifactManifest } = require('./release-artifact-manifest.js');

/** Immutable one-row native source for the genuine button/host proof, only in a fresh packaged guest. */
class NativeLiveFixture {
    static guide = '{"channels":[{"id":"live_x3zq0w","name":"Fixture Channel","url":"https://fixture.invalid/channel.m3u8","group":"News","tvgId":"","logo":"","headers":{"X-IVIDS-Fixture-Offline":"1"}}],"categoryKey":"genre:news","searchQuery":"Fixture","selected":{"id":"live_x3zq0w","url":"https://fixture.invalid/channel.m3u8"},"selectedIndex":0}';
    static expected = Object.freeze({action:'webLive',owner:'anon',category:'genre:news',search:'Fixture',rowId:'live_x3zq0w',
        urlDigest:'13117e4d236f5169f71ffc18e53ee2606e45d63e66b44896fe79a8574084774e',selectedIndex:0});
    constructor(directory) { this.directory = directory; this.issued = false; }
    checkedDirectory() {
        const root = path.join(os.tmpdir(),'IVIDS-ReleaseProof','scratch');
        const directory = this.directory;
        if (typeof directory !== 'string' || path.dirname(directory) !== root || !/^desktop-parity-[a-f0-9]{32}$/.test(path.basename(directory))) return false;
        try {
            const marker = path.join(directory,'guest-fixture.marker');
            return fs.realpathSync(root) === root && fs.realpathSync(directory) === directory && fs.realpathSync(marker) === marker &&
                fs.statSync(marker).isFile() && fs.statSync(marker).size === 20 && fs.readFileSync(marker,'utf8') === 'synthetic data only\n';
        } catch { return false; }
    }
    openGuide(owner, hostDirectory) {
        if (this.issued || owner !== 'anon' || hostDirectory !== this.directory || !this.checkedDirectory()) return null;
        const file = path.join(this.directory,'native-live-guide.json');
        fs.writeFileSync(file,NativeLiveFixture.guide,{flag:'wx',mode:0o600});
        if (fs.realpathSync(file) !== file || fs.readFileSync(file,'utf8') !== NativeLiveFixture.guide) return null;
        this.issued = true;
        return file;
    }
    guideUnchanged() {
        try {
            const file=path.join(this.directory,'native-live-guide.json');
            return fs.realpathSync(file)===file && fs.statSync(file).size===Buffer.byteLength(NativeLiveFixture.guide) &&
                fs.readFileSync(file,'utf8')===NativeLiveFixture.guide;
        } catch { return false; }
    }
    accepts(action) {
        return this.issued && this.checkedDirectory() && this.guideUnchanged() && action && typeof action === 'object' &&
            Object.keys(action).sort().join(',') === Object.keys(NativeLiveFixture.expected).sort().join(',') &&
            Object.entries(NativeLiveFixture.expected).every(([key,value])=>action[key]===value);
    }
    acceptHostResult(action) {
        if (!this.accepts(action)) return 'back';
        // A genuine host result is insufficient if the real visible accessibility action was not recorded.
        try {
            const evidence = path.join(this.directory,'native-fallback-action.json');
            const screenshot = path.join(this.directory,'native-fallback-button.png');
            if (fs.realpathSync(evidence) !== evidence || fs.realpathSync(screenshot) !== screenshot || fs.statSync(evidence).size > 1024 || fs.statSync(screenshot).size > 16*1024*1024) return 'back';
            const recorded = JSON.parse(fs.readFileSync(evidence,'utf8'));
            const image = fs.readFileSync(screenshot);
            if (recorded.action !== 'Use web player' || recorded.accessibleClick !== true || recorded.visible !== true ||
                !Number.isInteger(recorded.buttonWidth) || recorded.buttonWidth <= 0 || !Number.isInteger(recorded.buttonHeight) || recorded.buttonHeight <= 0 || image.length < 1024 || image.toString('ascii',1,4) !== 'PNG') return 'back';
        } catch { return 'back'; }
        fs.writeFileSync(path.join(this.directory,'native-host-receipt.json'),JSON.stringify({committed:true,action}),{flag:'wx'});
        return action;
    }
}

/** Fixed counters and app-owned renderer facts only; never records request URLs, headers or profile values. */
class LiveProofWitness {
    constructor() {
        this.counts = {playlist:0,manifest:0,segment:0,denied:0};
        this.stages = {};
    }
    count(kind) {
        if (Object.hasOwn(this.counts,kind)) this.counts[kind] = Math.min(4096,this.counts[kind]+1);
    }
    snapshot() { return {counts:{...this.counts},stages:{...this.stages}}; }
    async bounded(action, timeout = 2000) {
        let timer;
        try {
            return await Promise.race([Promise.resolve().then(action),new Promise(resolve=>{timer=setTimeout(()=>resolve(null),timeout)})]);
        } catch { return null; }
        finally { clearTimeout(timer); }
    }
    async observe(window, stage) {
        if (!['guide-return','decoded','back','failure'].includes(stage)) return;
        const value = await this.bounded(()=>window.webContents.executeJavaScript(`(()=>{
            const route=window.Router?.currentPage, v=document.querySelector('#tv-video'), preview=document.querySelector('#livetv-preview-video');
            const n=(x,max)=>Number.isFinite(x)?Math.max(0,Math.min(max,Math.trunc(x))):0;
            return {route:['home','livetv','tv-player','settings','player'].includes(route)?route:'other', loading:window.Router?.isLoading===true,
                visible:document.visibilityState==='visible', searchExact:document.querySelector('#search-input')?.value==='Fixture',
                categoryExact:document.querySelector('.category-list-item.is-selected')?.dataset.categoryKey==='genre:news',
                rowExists:!!document.querySelector('.channel-list-item[data-channel-id="live_x3zq0w"]'),
                rowFocused:document.querySelector('.channel-list-item.focused')?.dataset.channelId==='live_x3zq0w',
                video:!!v, preview:!!preview, ready:n(v?.readyState,4),network:n(v?.networkState,3),width:n(v?.videoWidth,8192),
                timeMs:n(v?.currentTime*1000,120000),frames:n(v?.getVideoPlaybackQuality?.()?.totalVideoFrames,100000),error:n(v?.error?.code,4),
                errorPage:!!document.querySelector('.error-page-container')};
        })()`));
        // Renderer result uses a fixed schema, with no arbitrary strings, even if an unexpected page is displayed.
        this.stages[stage] = value && typeof value === 'object' ? {
            route:['home','livetv','tv-player','settings','player','other'].includes(value.route)?value.route:'other',
            ...Object.fromEntries(['loading','visible','searchExact','categoryExact','rowExists','rowFocused','video','preview','errorPage'].map(key=>[key,value[key]===true])),
            ...Object.fromEntries(Object.entries({ready:4,network:3,width:8192,timeMs:120000,frames:100000,error:4}).map(([key,max])=>[key,Number.isFinite(value[key])?Math.max(0,Math.min(max,Math.trunc(value[key]))):0]))
        } : null;
    }
}

/** A fixed, app-owned offline fixture for the actual packaged executable, never the active profile. */
class PackagedReleaseFixture {
    /** Fixed synthetic normal-mode playlists; fixture-a remains the one-poster gate. */
    static playlistSeed() {
        const item = (id, name, type='movie') => ({ id, title:name, name, media_type:type, addedAt:42, timestamp:42 });
        return [
            {id:'fixture-a',name:'Fixture Films',createdAt:42,items:[item(1,'Fixture Film')]},
            {id:'fixture-b',name:'Fixture Series',createdAt:43,items:[
                item(1,'Fixture Movie One'),item(1,'Fixture Series One','tv'),item(2,'Fixture Series','tv'),
                item(2,'Fixture Movie Two'),item(3,'Fixture Movie Three'),item(3,'Fixture Series Three','tv'),item(4,'Fixture Movie Four')
            ]}
        ];
    }

    static create(app, argv) {
        const argument = argv.find(value => value.startsWith('--ivids-release-fixture'));
        const liveProof = argv.includes('--ivids-live-proof');
        const nativeLiveProof = argv.includes('--ivids-live-native-proof');
        const nativeSearchProof = argv.includes('--ivids-search-native-proof');
        if ((nativeSearchProof && (liveProof || nativeLiveProof)) || argv.filter(value=>value==='--ivids-search-native-proof').length > 1) throw new Error('Choose exactly one proof mode');
        if ((liveProof && nativeLiveProof) || argv.filter(value => value === '--ivids-live-proof').length > 1 ||
            argv.filter(value => value === '--ivids-live-native-proof').length > 1) throw new Error('Choose exactly one live proof mode');
        if (!argument) {
            if (liveProof || nativeLiveProof || nativeSearchProof) throw new Error('Live proof requires a packaged fixture nonce');
            return null;
        }
        const match = /^--ivids-release-fixture=([a-f0-9]{32})$/.exec(argument);
        if (!app.isPackaged || !match || argv.filter(value => value.startsWith('--ivids-release-fixture')).length !== 1) {
            throw new Error('Invalid packaged release fixture');
        }
        const root = path.join(os.tmpdir(), 'IVIDS-ReleaseProof', 'scratch');
        fs.mkdirSync(root, { recursive: true });
        if (fs.realpathSync(root) !== root) throw new Error('Fixture root is redirected');
        const directory = path.join(root, 'desktop-parity-' + match[1]);
        // A fresh directory only: no caller-supplied path, no pre-existing profile, no symlink target.
        fs.mkdirSync(directory);
        if (fs.realpathSync(directory) !== directory) throw new Error('Fixture directory is redirected');
        fs.writeFileSync(path.join(directory, 'guest-fixture.marker'), 'synthetic data only\n', { flag: 'wx' });
        app.setPath('userData', directory);
        app.setPath('sessionData', directory);
        app.commandLine.appendSwitch('host-resolver-rules', 'MAP * ~NOTFOUND, EXCLUDE localhost');
        app.commandLine.appendSwitch('disable-background-networking');
        process.env.JAVA_TOOL_OPTIONS = '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1';
        process.env.IVIDS_PARITY_CAPTURE = 'guest-fixture';
        return new PackagedReleaseFixture(app, directory, liveProof, nativeLiveProof, nativeSearchProof);
    }

    constructor(app, directory, liveProof = false, nativeLiveProof = false, nativeSearchProof = false) {
        this.app = app;
        this.liveProof = liveProof;
        this.nativeLiveProof = nativeLiveProof;
        this.nativeSearchProof = nativeSearchProof;
        this.searchFixture = nativeSearchProof ? new NativeSearchFixture(directory) : null;
        this.nativeFixture = nativeLiveProof ? new NativeLiveFixture(directory) : null;
        this.liveIntentIssued = false;
        this.directory = directory;
        this.nativeEnabled = false;
        this.running = false;
        this.liveStage = 'initial';
        this.liveWitness = (liveProof || nativeLiveProof) ? new LiveProofWitness() : null;
    }

    async until(check, timeout = 30000) {
        const end = Date.now() + timeout;
        while (Date.now() < end) {
            const value = await check();
            if (value) return value;
            await new Promise(resolve => setTimeout(resolve, 200));
        }
        throw new Error('Fixture route did not reach expected state');
    }

    evidence(name, value) { fs.writeFileSync(path.join(this.directory, name), value); }

    /** Fixed offline bytes, not an upstream proxy or private-address exception. */
    mediaResponse(request) {
        const denied = () => { this.liveWitness?.count('denied'); return new Response('Offline release fixture', {status:403}); };
        if (!(this.liveProof || this.nativeLiveProof) || request.method !== 'GET') return denied();
        const origin = new URL(request.url);
        if (origin.protocol !== 'ivids:' || origin.hostname !== 'app' || origin.pathname !== '/proxy') return denied();
        const target = origin.searchParams.get('url');
        const options = {headers: {'Cache-Control':'no-store','Content-Security-Policy':"sandbox; default-src 'none'", 'X-Content-Type-Options':'nosniff'}};
        const reply = (kind,body,type) => { this.liveWitness?.count(kind); return new Response(body,{...options,headers:{...options.headers,'Content-Type':type}}); };
        if (target === 'https://fixture.invalid/channels.m3u') return reply('playlist','#EXTM3U\n#EXTINF:-1 group-title="News",Fixture Channel\nhttps://fixture.invalid/channel.m3u8\n','application/x-mpegurl');
        if (target === 'https://fixture.invalid/channel.m3u8') return reply('manifest','#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:4\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:4.000,\n/proxy?url=https%3A%2F%2Ffixture.invalid%2Fsegment.ts\n#EXT-X-ENDLIST\n','application/vnd.apple.mpegurl');
        if (target === 'https://fixture.invalid/segment.ts') {
            const bytes = fs.readFileSync(path.join(this.app.getAppPath(),'tests/fixtures/guide-test.ts'));
            if (ReleaseArtifactManifest.digest(bytes) !== 'f3ff67f303b641769a16a0adca37e80b8968150d10d0037ab5ef21b5076b5cc3') return denied();
            return reply('segment',bytes,'video/mp2t');
        }
        return denied();
    }

    /** Test-only simulated native result, for real renderer/decoder proof independently of native UI automation. */
    takeLiveIntent(owner) {
        if (!this.liveProof || this.nativeLiveProof || this.liveIntentIssued || owner !== 'anon') return 'web';
        this.liveIntentIssued = true;
        return {action:'webLive',owner:'anon',category:'genre:news',search:'Fixture',rowId:'live_x3zq0w',
            urlDigest:'13117e4d236f5169f71ffc18e53ee2606e45d63e66b44896fe79a8574084774e',selectedIndex:0};
    }

    /** Exercises actual authorized provider parsing, legacy Hls.js decoding, and Back in the packaged renderer. */
    async runLiveProof(window) {
        this.liveStage = 'home';
        await this.until(() => window.webContents.executeJavaScript('window.Router?.currentPage === "home" && !window.Router.isLoading && !window.Router._catalogOpen'));
        window.setContentSize(1280,720);
        this.liveStage = 'open-guide';
        await window.webContents.executeJavaScript(`(async()=>{
            const {PersistentStorage}=await import('../logic/persistent-storage.js');
            PersistentStorage.setItem('ivids-anon-settings',JSON.stringify({language:'en',updateMode:'manual',m3uPlaylists:[{url:'https://fixture.invalid/channels.m3u'}]}));
            const {EpgManager}=await import('../logic/livetv/epg-manager.js');
            EpgManager.init=async()=>{};
            const current={title:'Fixture evening bulletin',start:'18:00',end:'18:30',progress:50,hasData:true};
            EpgManager.getCurrentProgram=async()=>current;
            EpgManager.getChannelEpgBundle=async()=>({current,upcoming:[],resolved:true});
            await Router.loadPage('livetv');
        })()`);
        this.liveStage = 'decode';
        await this.liveWitness.observe(window,'guide-return');
        const decoded = await this.until(()=>window.webContents.executeJavaScript(`(()=>{
            const v=document.querySelector('#tv-video');
            return Router.currentPage==='tv-player' && v && v.readyState>=2 && v.videoWidth===160 && v.currentTime>0.1 &&
                v.getVideoPlaybackQuality().totalVideoFrames>0 ? {time:v.currentTime,frames:v.getVideoPlaybackQuality().totalVideoFrames,width:v.videoWidth} : false;
        })()`),40_000);
        await this.liveWitness.observe(window,'decoded');
        await window.webContents.executeJavaScript('window.tvShowOverlay(true)');
        this.evidence('web-live-decoded.png',(await window.webContents.capturePage()).toPNG());
        this.liveStage = 'back';
        await window.webContents.executeJavaScript('document.querySelector("#tv-back").click()');
        await this.until(()=>window.webContents.executeJavaScript(`Router.currentPage==='livetv' && !Router.isLoading &&
            document.querySelector('#search-input')?.value==='Fixture' && document.querySelector('.channel-list-item.focused')?.dataset.channelId==='live_x3zq0w' &&
            document.querySelector('.category-list-item.is-selected')?.dataset.categoryKey==='genre:news' && !document.querySelector('#tv-video')`));
        await this.liveWitness.observe(window,'back');
        this.evidence('web-live-back.png',(await window.webContents.capturePage()).toPNG());
        if (this.nativeLiveProof) {
            this.liveStage = 'native-receipt';
            const action = JSON.parse(fs.readFileSync(path.join(this.directory,'native-fallback-action.json'),'utf8'));
            const receipt = JSON.parse(fs.readFileSync(path.join(this.directory,'native-host-receipt.json'),'utf8'));
            const screenshot = fs.readFileSync(path.join(this.directory,'native-fallback-button.png'));
            if (action.action !== 'Use web player' || action.accessibleClick !== true || action.visible !== true || receipt.committed !== true ||
                !this.nativeFixture.accepts(receipt.action) || screenshot.length < 1024 || screenshot.toString('ascii',1,4) !== 'PNG') {
                throw new Error('Native fallback proof missing actual button or host receipt');
            }
        }
        try { this.evidence('web-live-witness.json',JSON.stringify(this.liveWitness.snapshot())); } catch { /* diagnostic does not change acceptance */ }
        this.evidence('live-result.json',JSON.stringify({status:'passed',version:this.app.getVersion(),decoder:decoded,
            exactRowRestored:true,fixtureIntent:!this.nativeLiveProof,nativeButton:this.nativeLiveProof,nativeHostReceipt:this.nativeLiveProof}));
    }

    async runSearchProof(window) {
        const ownerReady = () => window.webContents.executeJavaScript(`(async()=>{
            const { getActiveAccountId } = await import('../logic/account-helper.js');
            return getActiveAccountId()==='anon' && window.Router?.currentPage==='home' && !Router.isLoading && !Router._catalogOpen;
        })()`);
        await this.until(ownerReady);
        window.setContentSize(1280,720);
        this.nativeEnabled = true;
        const catalogue = window.webContents.executeJavaScript("Router._catalogResume = {section:'Search',query:''}; Router.openCatalog()");
        await this.until(() => !window.isVisible() && this.searchFixture.issued, 30000);
        await Promise.race([catalogue, new Promise((_,reject)=>{const t=setTimeout(()=>reject(new Error('Search proof did not return')),60000);t.unref();})]);
        await this.until(()=>!window.isDestroyed() && window.isVisible() && this.searchFixture.guestCurrent() && ownerReady());
        const proof = this.searchFixture.accepted;
        if (!proof) throw new Error('Native search proof missing expected action and receipt');
        this.evidence('search-result.json', JSON.stringify({status:'passed',version:this.app.getVersion(),ownerRestored:true,...proof}));
    }

    async run(window) {
        if (this.running) return;
        this.running = true;
        try {
            if (this.liveProof || this.nativeLiveProof) { await this.runLiveProof(window); this.app.quit(); return; }
            if (this.nativeSearchProof) { await this.runSearchProof(window); this.app.quit(); return; }
            await this.until(() => window.webContents.executeJavaScript('window.Router?.currentPage === "home" && !window.Router.isLoading && !window.Router._catalogOpen'));
            window.setContentSize(1280, 720);
            await window.webContents.executeJavaScript(`(async () => {
                const { PersistentStorage } = await import('../logic/persistent-storage.js');
                const item = (id, name, type='movie') => ({ id, title:name, name, media_type:type, addedAt:42, timestamp:42 });
                PersistentStorage.setItem('ivids-settings', JSON.stringify({language:'en', updateMode:'manual'}));
                PersistentStorage.setItem('ivids-anon-recentlyWatched', JSON.stringify([item(8,'Fixture History')]));
                PersistentStorage.setItem('ivids-anon-user_playlists', JSON.stringify(${JSON.stringify(PackagedReleaseFixture.playlistSeed())}));
                window.dispatchEvent(new Event('ivids-library-updated'));
                await Router.loadPage('playlists');
            })()`);
            await this.until(() => window.webContents.executeJavaScript("document.querySelectorAll('.playlist-card').length === 3 && document.querySelector('.playlist-card--history .playlist-card__count')?.textContent.trim() === '1 item'"));
            this.evidence('web-playlists.png', (await window.webContents.capturePage()).toPNG());
            await window.webContents.executeJavaScript("document.querySelector('.playlist-card[data-id=fixture-a]').click()");
            await this.until(() => window.webContents.executeJavaScript("document.querySelector('#playlist-title')?.textContent === 'Fixture Films' && document.querySelectorAll('.playlist-poster-tile').length === 1"));
            this.evidence('web-playlist-detail.png', (await window.webContents.capturePage()).toPNG());
            await window.webContents.executeJavaScript("Router.loadPage('home')");
            await this.until(() => window.webContents.executeJavaScript('window.Router?.currentPage === "home" && !window.Router.isLoading && !window.Router._catalogOpen'));
            this.nativeEnabled = true;
            const catalogue = window.webContents.executeJavaScript("Router._catalogResume = {section:'Playlists',listId:'fixture-a'}; Router.openCatalog()");
            await this.until(() => !window.isVisible() && fs.existsSync(path.join(this.directory, 'library.db')));
            await this.until(() => fs.existsSync(path.join(this.directory, 'native-playlist-detail.png')) &&
                fs.statSync(path.join(this.directory, 'native-playlist-detail.png')).size > 1024);
            this.evidence('native-mounted.json', JSON.stringify({ version: this.app.getVersion(), guest: true }));
            await Promise.race([catalogue, new Promise((_, reject) => {
                const timer = setTimeout(() => reject(new Error('Fixture native window did not return')), 120000);
                timer.unref();
            })]);
            await this.until(() => window.isVisible());
            this.evidence('result.json', JSON.stringify({ status: 'passed', version: this.app.getVersion(),
                webPlaylists: 3, webDetailItems: 1, nativeMounted: true, ownerRestored: true,
                asar: ReleaseArtifactManifest.file(path.join(process.resourcesPath, 'app.asar')).sha256,
                native: ReleaseArtifactManifest.treeDigest(path.join(process.resourcesPath, 'native-live')) }));
            this.app.quit();
        } catch (error) {
            if (this.liveWitness) {
                try {
                    await this.liveWitness.observe(window,'failure');
                    const capture = await this.liveWitness.bounded(()=>window.webContents.capturePage());
                    if (capture) { const image = capture.toPNG(); if (image.length > 1024 && image.length <= 16*1024*1024) this.evidence('web-live-failed.png',image); }
                } catch { /* no diagnostic may turn a failed proof into a hang */ }
                try { this.evidence('web-live-witness.json',JSON.stringify(this.liveWitness.snapshot())); } catch { /* retain actual failure result */ }
            }
            this.evidence(this.nativeSearchProof ? 'search-result.json' : this.liveProof || this.nativeLiveProof ? 'live-result.json' : 'result.json', JSON.stringify({ status: 'failed', reason: error.name, ...(this.nativeLiveProof ? {stage:this.liveStage} : {}) }));
            this.app.exit(1);
        }
    }
}

module.exports = { PackagedReleaseFixture, NativeLiveFixture, LiveProofWitness };
