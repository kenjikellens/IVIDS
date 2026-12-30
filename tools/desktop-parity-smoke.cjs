/* Local, guest-only parity fixture for the actual Electron shell and packaged Kotlin catalogue. */
const { app, BrowserWindow, ipcMain } = require('electron');
const { existsSync, mkdtempSync, readdirSync, readFileSync, writeFileSync } = require('node:fs');
const { resolve, join } = require('node:path');
const assert = require('node:assert/strict');

const mode = process.argv.find(arg => arg === '--reference' || arg === '--native');
const interactive = process.argv.includes('--interactive');
const capture = process.argv.includes('--capture');
const resumeList = process.argv.includes('--resume-playlist');
const protectedJournal = process.argv.includes('--protected-journal');
const root = resolve(__dirname, '..');
const frame = process.argv.includes('--phone') ? [390, 844]
    : process.argv.includes('--landscape') ? [844, 390] : process.argv.includes('--tv') ? [1920, 1080] : [1280, 720];
if (!mode) throw new Error('Use --reference or --native for the isolated fixture.');
if (mode === '--native' && !existsSync(join(root, 'composeApp/build/compose/binaries/main/app/IVIDS/IVIDS.exe'))) {
    throw new Error('A staged :composeApp:createDistributable is required; the released EXE is never used.');
}
const directory = mkdtempSync(join(root, 'scratch', 'desktop-parity-'));
app.setAppPath(root);
app.setPath('userData', directory);
writeFileSync(join(directory, 'guest-fixture.marker'), 'synthetic data only\n');
if (mode === '--native') process.env.IVIDS_PARITY_CAPTURE = 'guest-fixture';
app.commandLine.appendSwitch('host-resolver-rules', 'MAP * ~NOTFOUND, EXCLUDE localhost');
// The isolated Kotlin child must not request remote catalog data in the fixture either.
process.env.JAVA_TOOL_OPTIONS = '-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1 -Dhttp.proxyHost=127.0.0.1 -Dhttp.proxyPort=1';

const { DesktopLiveHost } = require('../desktop-live-host.js');
const originalOpen = DesktopLiveHost.prototype.open;
let seeded = false;
DesktopLiveHost.prototype.open = function (window, catalog) {
    return seeded && mode === '--native' ? originalOpen.call(this, window, catalog) : 'web';
};
require('../main.js');
ipcMain.removeHandler('check-pc-update');
ipcMain.handle('check-pc-update', () => null);

/** Waits only for this isolated window and never enumerates or modifies the user's running app. */
async function until(read, timeout = 35_000) {
    const end = Date.now() + timeout;
    while (Date.now() < end) {
        const value = await read();
        if (value) return value;
        await new Promise(resolve => setTimeout(resolve, 200));
    }
    throw new Error('Isolated IVIDS fixture did not reach the expected route.');
}

/** Seeds identical local history and playlist metadata through the app's own storage APIs. */
async function seed(win) {
    await win.webContents.executeJavaScript(`(async () => {
        const { PersistentStorage } = await import('../logic/persistent-storage.js');
        const item = (id, name, type='movie') => ({ id, title:name, name, media_type:type, addedAt:42, timestamp:42 });
        PersistentStorage.setItem('ivids-settings', JSON.stringify({language:'en', updateMode:'manual'}));
        PersistentStorage.setItem('ivids-anon-recentlyWatched', JSON.stringify([item(8,'Fixture History')]));
        PersistentStorage.setItem('ivids-anon-user_playlists', JSON.stringify([
            {id:'fixture-a',name:'Fixture Films',createdAt:42,items:[item(1,'Fixture Film')]},
            {id:'fixture-b',name:'Fixture Series',createdAt:43,items:[item(2,'Fixture Series','tv')]}
        ]));
        window.dispatchEvent(new Event('ivids-library-updated'));
        return true;
    })()`);
}

/** Exercises the original web route or the authenticated Kotlin handoff with the same fixture. */
async function run() {
    const win = await until(async () => {
        const candidate = BrowserWindow.getAllWindows().find(w => w.webContents.getURL().startsWith('ivids:'));
        return candidate && await candidate.webContents.executeJavaScript('window.Router?.currentPage === "home" && !window.Router.isLoading')
            ? candidate : null;
    });
    if (protectedJournal) {
        const checks = await win.webContents.executeJavaScript(`(() => {
            const api=window.ElectronAPI, owner="fixture-journal-owner",
                key="ivids-library-sync-v2-"+owner, marker="synthetic-journal-fixture",
                session=id=>JSON.stringify({pushId:id, refreshToken:"not-a-real-token"});
            const result=[];
            result.push(api.readProtectedSyncJournal(owner)?.status==="unavailable");
            result.push(api.setStoredPreference("ivids-cloud-session",session(owner))===true);
            result.push(api.readProtectedSyncJournal(owner)?.status==="absent");
            result.push(api.writeProtectedSyncJournal(owner,marker)===true);
            result.push(api.readProtectedSyncJournal(owner)?.value===marker);
            result.push(api.readProtectedSyncJournal("fixture-other")?.status==="unavailable");
            result.push(api.writeProtectedSyncJournal("fixture-other",marker)===false);
            result.push(api.getStoredPreference(key)==null);
            result.push(api.setStoredPreference(key,marker)===false);
            result.push(api.setStoredPreference("ivids-cloud-session",session("fixture-other"))===true);
            result.push(api.readProtectedSyncJournal(owner)?.status==="unavailable");
            result.push(api.readProtectedSyncJournal("fixture-other")?.status==="absent");
            result.push(api.removeStoredPreference("ivids-cloud-session")===true);
            return result;
        })()`);
        assert.deepEqual(checks, Array(13).fill(true), 'Protected journal checks failed: ' +
            checks.map((ok, index) => ok ? null : index + 1).filter(Boolean).join(', '));
        const encrypted = readFileSync(join(directory, 'secure-preferences.json'), 'utf8');
        assert.ok(JSON.parse(encrypted)['ivids-library-sync-v2-fixture-journal-owner']);
        assert.ok(!encrypted.includes('synthetic-journal-fixture'));
        assert.ok(!encrypted.includes('not-a-real-token'));
        console.log('IVIDS protected journal: synthetic owner authorization, isolation and encrypted disk round-trip passed');
    }
    win.setContentSize(...frame);
    if (process.argv.includes('--tv')) {
        await win.webContents.executeJavaScript("document.documentElement.setAttribute('data-tv','')");
    }
    await seed(win);
    seeded = true;
    const viewport = await win.webContents.executeJavaScript('({width:innerWidth,height:innerHeight,scale:devicePixelRatio})');
    writeFileSync(join(directory, 'viewport.json'), JSON.stringify(viewport));
    if (mode === '--reference') {
        await win.webContents.executeJavaScript("window.Router.loadPage('playlists')");
        await until(() => win.webContents.executeJavaScript("document.querySelectorAll('.playlist-card').length === 3 && document.querySelector('.playlist-card--history .playlist-card__count')?.textContent.trim() === '1 item'"));
        await new Promise(resolve => setTimeout(resolve, 350));
        writeFileSync(join(directory, 'web-you.png'), (await win.webContents.capturePage()).toPNG());
        await win.webContents.executeJavaScript("document.querySelector('.playlist-card[data-id=fixture-a]').click()");
        await until(() => win.webContents.executeJavaScript("document.querySelector('#playlist-title')?.textContent === 'Fixture Films' && document.querySelectorAll('.playlist-poster-tile').length === 1"));
        await new Promise(resolve => setTimeout(resolve, 350));
        writeFileSync(join(directory, 'web-playlist-detail.png'), (await win.webContents.capturePage()).toPNG());
        console.log('IVIDS web fixture: 3 cards, screenshot saved');
    } else {
        const resume = resumeList ? { section: 'Playlists', listId: 'fixture-a' } : { section: 'Playlists' };
        const catalogue = win.webContents.executeJavaScript(`window.Router._catalogResume = ${JSON.stringify(resume)}; window.Router.openCatalog()`);
        await until(() => !win.isVisible() && readdirSync(directory).some(file => file.startsWith('guide-')) &&
            existsSync(join(directory, 'library.db')));
        console.log('IVIDS native fixture: normal shell handoff, isolated DB and mounted window verified');
        if (capture) {
            const view = resumeList ? 'playlist-detail' : 'playlists';
            const filename = join(directory, 'native-' + view + '.png');
            await until(() => existsSync(filename) && readFileSync(filename).length > 1024);
            console.log('IVIDS native app layer:', view, filename);
        } else if (!interactive) {
            app.quit();
            return;
        } else {
            await catalogue;
            await until(() => win.isVisible());
            for (const view of ['playlists', 'playlist-detail']) {
                const image = readFileSync(join(directory, 'native-' + view + '.png'));
                if (image.length < 1024 || image.toString('ascii', 1, 4) !== 'PNG') {
                    throw new Error('Missing app-owned screenshot for ' + view);
                }
                console.log('IVIDS native app layer:', view, image.readUInt32BE(16) + 'x' + image.readUInt32BE(20));
            }
            console.log('IVIDS native fixture: owning web window restored');
        }
    }
    writeFileSync(join(directory, 'result.txt'), `${mode} ${frame.join('x')} mount verified\n`);
    console.log(`Fixture: ${directory}`);
    if (!interactive || mode === '--native') app.quit();
}

app.whenReady().then(run).catch(error => {
    console.error(error.message);
    app.exit(1);
});
