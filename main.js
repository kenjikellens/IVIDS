const { app, BrowserWindow, ipcMain, session, protocol, net, safeStorage } = require('electron');
const path = require('path');
const fs = require('fs');
const https = require('https');
const crypto = require('crypto');
const { Transform } = require('stream');
const { pipeline } = require('stream/promises');
const { spawn } = require('child_process');
const { pathToFileURL } = require('url');
const { handleDesktopStreamRequest, isPublicAddress } = require('./desktop-stream-proxy.js');
const { DesktopLiveTransfer } = require('./desktop-live-transfer.js');
const { DesktopLiveHost } = require('./desktop-live-host.js');
const { DesktopVodHost } = require('./desktop-vod-host.js');
const { PackagedReleaseFixture } = require('./packaged-release-fixture.js');
const { isIP } = require('node:net');
// Configure isolated synthetic storage before deriving any profile or update path.
const releaseFixture = PackagedReleaseFixture.create(app, process.argv);

// A detached development launch can outlive the terminal that received its logs.
for (const stream of [process.stdout, process.stderr]) {
    stream.on('error', error => {
        if (error.code !== 'EPIPE') throw error;
        stream.destroy();
    });
}

protocol.registerSchemesAsPrivileged([{ scheme: 'ivids', privileges: { standard: true, secure: true, supportFetchAPI: true, corsEnabled: true, stream: true } }]);

// Enable GPU rasterization for smoother CSS animations and scrolling
app.commandLine.appendSwitch('enable-gpu-rasterization');

// Performance optimizations for better core and hardware utilization
app.commandLine.appendSwitch('ignore-gpu-blocklist');
app.commandLine.appendSwitch('enable-zero-copy');
app.commandLine.appendSwitch('enable-hardware-overlays');
app.commandLine.appendSwitch('enable-features', 'WebAssemblyThreads,SharedArrayBuffer');

const GITHUB_RELEASE_API_URL = 'https://api.github.com/repos/kenjikellens/IVIDS/releases/latest';
const GUI_ROOT_DIR = path.resolve(__dirname, 'app/src/main/assets/main/gui');
const ASSET_ROOT_DIR = path.dirname(GUI_ROOT_DIR);
const APP_ORIGIN = 'ivids://app';
const APP_ENTRY = `${APP_ORIGIN}/gui/index.html`;
const MAX_UPDATE_BYTES = 1024 * 1024 * 1024;
const verifiedUpdates = new Map();
const SECURE_PREFS_PATH = path.join(app.getPath('userData'), 'secure-preferences.json');
let securePreferences = null;

// Determine local directories for cached/downloaded files inside User Data
const updateDir = path.join(app.getPath('userData'), 'updates');
if (!fs.existsSync(updateDir)) {
    fs.mkdirSync(updateDir, { recursive: true });
}

/**
 * Validates that an update download URL uses HTTPS and points exclusively to official IVIDS GitHub release hosts.
 * Rejects non-HTTPS schemes, embedded credentials, and third-party origins.
 *
 * @param {string} rawUrl - Candidate update download URL.
 * @returns {boolean} True if the URL matches the official GitHub/CDN allowlist.
 */
function isAllowedUpdateUrl(rawUrl) {
    if (typeof rawUrl !== 'string' || !rawUrl.trim()) return false;
    try {
        const parsed = new URL(rawUrl);
        if (parsed.protocol !== 'https:' || parsed.username || parsed.password) {
            return false;
        }
        const host = parsed.hostname.toLowerCase();
        if (host === 'github.com' || host === 'raw.githubusercontent.com') {
            return /^\/kenjikellens\/IVIDS\//i.test(parsed.pathname) && !parsed.pathname.includes('..');
        }
        if (host === 'media.githubusercontent.com') {
            return /^\/media\/kenjikellens\/IVIDS\//i.test(parsed.pathname) && !parsed.pathname.includes('..');
        }
        return host === 'objects.githubusercontent.com' || host === 'release-assets.githubusercontent.com';
    } catch (e) {
        return false;
    }
}

/** Returns the official release tag encoded in an initial Windows asset URL. */
function officialAssetTag(rawUrl) {
    try {
        const url = new URL(rawUrl);
        const match = /^\/kenjikellens\/IVIDS\/releases\/download\/([^/]+)\/([^/]+\.exe)$/i.exec(url.pathname);
        if (url.protocol !== 'https:' || url.hostname !== 'github.com' || url.username || url.password || url.search || url.hash || !match) return null;
        return decodeURIComponent(match[1]);
    } catch {
        return null;
    }
}

/** Resolves the selected executable against trusted repository metadata before downloading it. */
async function getVerifiedReleaseAsset(downloadUrl) {
    if (downloadUrl === 'https://github.com/kenjikellens/IVIDS/raw/main/IVIDS.exe') {
        // Pin the live branch to a commit and verify the executable against its Git LFS pointer.
        const api = 'https://api.github.com/repos/kenjikellens/IVIDS';
        const ref = await fetchJson(`${api}/git/ref/heads/main`);
        const commit = ref.object?.sha;
        if (!/^[a-f0-9]{40}$/i.test(commit || '')) throw new Error('Invalid branch commit.');
        const metadata = await fetchJson(`${api}/contents/IVIDS.exe?ref=${commit}`);
        const pointerSha = metadata.sha;
        if (!/^[a-f0-9]{40}$/i.test(pointerSha || '')) throw new Error('Invalid branch executable metadata.');
        const blob = await fetchJson(`${api}/git/blobs/${pointerSha}`);
        if (blob.encoding !== 'base64' || typeof blob.content !== 'string' || blob.content.length > 1024) {
            throw new Error('Invalid Git LFS pointer.');
        }
        const pointer = Buffer.from(blob.content, 'base64').toString('utf8');
        const match = /^version https:\/\/git-lfs\.github\.com\/spec\/v1\r?\noid sha256:([a-f0-9]{64})\r?\nsize (\d+)\r?\n?$/i.exec(pointer);
        const size = Number(match?.[2]);
        if (!match || !Number.isSafeInteger(size) || size <= 0 || size > MAX_UPDATE_BYTES) {
            throw new Error('Branch executable has no verified SHA-256 digest or valid size.');
        }
        return { url: `https://media.githubusercontent.com/media/kenjikellens/IVIDS/${commit}/IVIDS.exe`, size, digest: match[1].toLowerCase(), tag: 'Branch' };
    }
    const tag = officialAssetTag(downloadUrl);
    if (!tag) throw new Error('Invalid official release asset URL.');
    const release = await fetchJson(`https://api.github.com/repos/kenjikellens/IVIDS/releases/tags/${encodeURIComponent(tag)}`);
    const asset = release.assets?.find(item => item.browser_download_url === downloadUrl && /\.exe$/i.test(item.name || ''));
    if (!asset || !Number.isSafeInteger(asset.size) || asset.size <= 0 || asset.size > MAX_UPDATE_BYTES || !/^sha256:[a-f0-9]{64}$/i.test(asset.digest || '')) {
        throw new Error('Release executable has no verified SHA-256 digest or valid size.');
    }
    return { url: asset.browser_download_url, size: asset.size, digest: asset.digest.slice(7).toLowerCase(), tag };
}

/**
 * Validates that an update metadata API request targets the official IVIDS GitHub repository API over HTTPS.
 *
 * @param {string} rawUrl - Candidate API URL.
 * @returns {boolean} True if the URL points to the official GitHub API endpoint.
 */
function isAllowedApiUrl(rawUrl) {
    if (typeof rawUrl !== 'string' || !rawUrl.trim()) return false;
    try {
        const parsed = new URL(rawUrl);
        if (parsed.protocol !== 'https:' || parsed.username || parsed.password) {
            return false;
        }
        return parsed.hostname.toLowerCase() === 'api.github.com' &&
            /^\/repos\/kenjikellens\/IVIDS\//i.test(parsed.pathname);
    } catch (e) {
        return false;
    }
}

/**
 * Validates whether a top-level Electron navigation URL stays within the local bundled GUI directory.
 * Prevents top-level navigation to external origins or arbitrary local filesystem paths.
 *
 * @param {string} navigationUrl - Target navigation URL.
 * @returns {boolean} True if navigation stays inside the local GUI directory.
 */
function isAllowedLocalNavigation(navigationUrl) {
    try {
        const parsed = new URL(navigationUrl);
        return parsed.protocol === 'ivids:' && parsed.hostname === 'app' && !parsed.username && !parsed.password && parsed.pathname === '/gui/index.html';
    } catch (e) {
        return false;
    }
}

/** Serves the bundled application and its validated, same-origin stream route. */
function registerAppProtocol() {
    protocol.handle('ivids', async request => {
        const url = new URL(request.url);
        if (url.hostname !== 'app' || (request.initiatorOrigin && request.initiatorOrigin !== APP_ORIGIN)) return new Response('Forbidden', { status: 403 });
        if (url.pathname === '/proxy') {
            if (request.initiatorOrigin !== APP_ORIGIN) return new Response('Forbidden', { status: 403 });
            return releaseFixture ? releaseFixture.mediaResponse(request) : handleDesktopStreamRequest(request);
        }
        if (url.pathname === '/bootstrap') return new Response('<!doctype html><html><body></body></html>', {
            headers: {
                'Content-Type': 'text/html; charset=utf-8',
                'Content-Security-Policy': "default-src 'none'; base-uri 'none'; form-action 'none'; frame-ancestors 'none'",
                'X-Content-Type-Options': 'nosniff',
                'Cache-Control': 'no-store'
            }
        });
        if (!['GET', 'HEAD'].includes(request.method)) return new Response('Method not allowed', { status: 405 });
        try {
            const filename = path.resolve(ASSET_ROOT_DIR, '.' + decodeURIComponent(url.pathname));
            const relative = path.relative(ASSET_ROOT_DIR, filename);
            if (!relative || relative.startsWith('..') || path.isAbsolute(relative) || !fs.statSync(filename).isFile()) return new Response('Not found', { status: 404 });
            return net.fetch(pathToFileURL(filename).href);
        } catch {
            return new Response('Not found', { status: 404 });
        }
    });
}

/** Copies existing file-origin application preferences once into the secure app origin. */
async function migrateDesktopStorage(window) {
    await window.loadURL(`${APP_ORIGIN}/bootstrap`);
    const migrated = await window.webContents.executeJavaScript("localStorage.getItem('ivids-desktop-origin-migrated') === 'true'");
    if (migrated) return;
    const legacy = new BrowserWindow({ show: false, webPreferences: { sandbox: true, contextIsolation: true, nodeIntegration: false, webSecurity: true } });
    try {
        legacy.webContents.setWindowOpenHandler(() => ({ action: 'deny' }));
        await legacy.loadFile(path.join(GUI_ROOT_DIR, 'index.html'));
        const entries = await legacy.webContents.executeJavaScript('Object.entries(localStorage)');
        await window.webContents.executeJavaScript(`(() => { for (const [key, value] of ${JSON.stringify(entries)}) { if (localStorage.getItem(key) === null) localStorage.setItem(key, value); } localStorage.setItem('ivids-desktop-origin-migrated', 'true'); })()`);
    } finally {
        legacy.destroy();
    }
}

/**
 * requestUrl Function
 * ===================
 * Performs an HTTPS GET request with strict URL validation on the initial target and every redirect hop.
 * Used internally for checking and downloading official updates.
 *
 * @param {string} url - The HTTPS URL to make the request to.
 * @param {number} redirects - Recursion tracker for redirect count.
 * @param {function} validator - URL allowlist predicate applied before every request and redirect.
 * @returns {Promise<http.IncomingMessage>} Resolve with response object.
 */
function requestUrl(url, redirects = 0, validator = isAllowedUpdateUrl) {
    return new Promise((resolve, reject) => {
        if (typeof validator === 'function' && !validator(url)) {
            reject(new Error('Blocked disallowed update URL.'));
            return;
        }
        let parsed;
        try {
            parsed = new URL(url);
        } catch (err) {
            reject(err);
            return;
        }
        if (parsed.protocol !== 'https:') {
            reject(new Error('Only HTTPS update URLs are allowed.'));
            return;
        }

        const request = https.get(url, {
            headers: {
                'Accept': 'application/vnd.github.v3+json',
                'User-Agent': 'IVIDS-PC-App'
            }
        }, (response) => {
            if (response.statusCode >= 300 && response.statusCode <= 308 && response.headers.location) {
                response.resume();
                if (redirects >= 5) {
                    reject(new Error('Too many redirects while fetching update.'));
                    return;
                }
                let nextUrl;
                try {
                    nextUrl = new URL(response.headers.location, url).toString();
                } catch (err) {
                    reject(err);
                    return;
                }
                requestUrl(nextUrl, redirects + 1, validator).then(resolve).catch(reject);
                return;
            }
            resolve(response);
        });
        request.on('error', reject);
        request.setTimeout(15000, () => request.destroy(new Error('Update request timed out.')));
    });
}

/**
 * fetchJson Function
 * ==================
 * Fetches and parses a JSON response from the official GitHub release API URL.
 * Used for fetching latest release details from GitHub API.
 *
 * @param {string} url - The URL of the API endpoint.
 * @returns {Promise<object>} Resolved JSON payload.
 */
async function fetchJson(url) {
    const response = await requestUrl(url, 0, isAllowedApiUrl);
    if (response.statusCode < 200 || response.statusCode >= 300) {
        response.resume();
        throw new Error(`HTTP ${response.statusCode}`);
    }
    return new Promise((resolve, reject) => {
        let body = '';
        response.setEncoding('utf8');
        response.on('data', chunk => {
            body += chunk;
            if (body.length > 4 * 1024 * 1024) response.destroy(new Error('Release response too large.'));
        });
        response.on('end', () => {
            try {
                resolve(JSON.parse(body));
            } catch (error) {
                reject(error);
            }
        });
        response.on('error', reject);
    });
}

/**
 * downloadFile Function
 * =====================
 * Downloads a verified official update file to disk and reports progress via callback function.
 * Validates download URLs and redirects against the official GitHub/CDN allowlist.
 *
 * @param {string} url - Remote file download URL.
 * @param {string} outputPath - Local output path.
 * @param {function} onProgress - Callback triggered with percent value (0-100).
 * @returns {Promise<string>} Resolved with local output path upon completion.
 */
async function downloadFile(asset, outputPath, onProgress) {
    const response = await requestUrl(asset.url, 0, isAllowedUpdateUrl);
    if (response.statusCode < 200 || response.statusCode >= 300) {
        response.resume();
        throw new Error(`HTTP ${response.statusCode}`);
    }
    let downloadedBytes = 0;
    const hash = crypto.createHash('sha256');
    const temporaryPath = outputPath + '.part';
    const verifier = new Transform({
        transform(chunk, encoding, callback) {
            downloadedBytes += chunk.length;
            if (downloadedBytes > asset.size) return callback(Object.assign(new Error('Update exceeds verified asset size.'), { code: 'UPDATE_INTEGRITY' }));
            hash.update(chunk);
            onProgress?.(Math.min(99, Math.round(downloadedBytes * 100 / asset.size)));
            callback(null, chunk);
        }
    });
    try {
        await pipeline(response, verifier, fs.createWriteStream(temporaryPath, { flags: 'wx' }));
        if (downloadedBytes !== asset.size || hash.digest('hex') !== asset.digest) {
            throw Object.assign(new Error('Update integrity check failed.'), { code: 'UPDATE_INTEGRITY' });
        }
        await fs.promises.rename(temporaryPath, outputPath);
        onProgress?.(100);
        return outputPath;
    } catch (error) {
        await fs.promises.unlink(temporaryPath).catch(() => {});
        throw error;
    }
}

const STATIC_CDN_BYPASS_HOST_RE = /^https?:\/\/(?:image\.tmdb\.org|api\.themoviedb\.org|fonts\.googleapis\.com|fonts\.gstatic\.com)\//i;

/**
 * Checks whether a webRequest target is a static CDN asset (image/font/stylesheet/TMDB API)
 * that can bypass IPTV stream header rewriting without header cloning or URL parsing overhead.
 *
 * @param {Electron.OnBeforeSendHeadersListenerDetails|Electron.OnHeadersReceivedListenerDetails} details - Request metadata.
 * @returns {boolean} True when the request does not need stream proxy header rewriting.
 */
function shouldBypassStreamInterceptor(details) {
    return Boolean(details && details.url && STATIC_CDN_BYPASS_HOST_RE.test(details.url));
}

let mainWindow = null;

/** Grants privileged IPC calls exclusively to the bundled top-level renderer. */
function isTrustedRenderer(event) {
    return Boolean(mainWindow && event.sender === mainWindow.webContents && event.senderFrame === mainWindow.webContents.mainFrame && isAllowedLocalNavigation(event.senderFrame.url));
}

/** Limits secure preference IPC to the application keys that may contain account credentials. */
function isSecurePreferenceKey(key) {
    return typeof key === 'string' && key.length <= 256 && !key.startsWith('ivids-library-sync-v') &&
        (key === 'ivids-settings' || key === 'ivids-cloud-session' || /^ivids-.*-settings$/.test(key));
}

/** Reads the device-bound encrypted preferences once per desktop session. */
function readSecurePreferences() {
    if (securePreferences) return securePreferences;
    const values = Object.create(null);
    if (fs.existsSync(SECURE_PREFS_PATH)) Object.assign(values, JSON.parse(fs.readFileSync(SECURE_PREFS_PATH, 'utf8')));
    securePreferences = values;
    return securePreferences;
}

/** Atomically persists encrypted preference values to the application data directory. */
function writeSecurePreferences(values, durable = false) {
    const temporary = SECURE_PREFS_PATH + '.' + crypto.randomUUID() + '.tmp';
    try {
        if (durable) {
            const file = fs.openSync(temporary, 'wx');
            try {
                fs.writeFileSync(file, JSON.stringify(values));
                fs.fsyncSync(file);
            } finally { fs.closeSync(file); }
        } else fs.writeFileSync(temporary, JSON.stringify(values), { flag: 'wx' });
        fs.renameSync(temporary, SECURE_PREFS_PATH);
        securePreferences = values;
    } finally {
        if (fs.existsSync(temporary)) fs.unlinkSync(temporary);
    }
}

/** Separate journal namespace, authorized by the encrypted current cloud-session owner. */
function syncJournalKey(event, owner) {
    if (!isTrustedRenderer(event) || process.platform !== 'win32' || !safeStorage.isEncryptionAvailable() ||
        typeof owner !== 'string' || !/^[A-Za-z0-9_-]{1,128}$/.test(owner) || ['anon', 'guest'].includes(owner)) return null;
    const stored = readSecurePreferences()['ivids-cloud-session'];
    if (typeof stored !== 'string' || !stored) return null;
    const session = JSON.parse(safeStorage.decryptString(Buffer.from(stored, 'base64')));
    if (session?.pushId !== owner || typeof session.refreshToken !== 'string' || !session.refreshToken) return null;
    return 'ivids-library-sync-v2-' + owner;
}

/** Registers synchronous, origin-checked preference operations required by the existing storage API. */
function registerSecurePreferenceIpc() {
    const liveHost = new DesktopLiveHost(app);
    let liveOwner = null;
    let exportRevision = 0;
    const vodHost = new DesktopVodHost(app);
    /** Restricts playback, refresh and cancellation to the bundled main frame. */
    ipcMain.handle('vod:open', (event, request) =>
        isTrustedRenderer(event) && !releaseFixture ? vodHost.open(mainWindow, request) : null);
    ipcMain.on('vod:refresh', (event, id, links) => {
        if (isTrustedRenderer(event)) vodHost.refresh(id, links);
    });
    ipcMain.on('vod:cancel', (event, requestId) => {
        if (isTrustedRenderer(event)) vodHost.cancel(requestId);
    });
    /** Only the top-level local renderer may open the fixed native guide. */
    ipcMain.handle('live:open', (event, guide) => {
        if (!isTrustedRenderer(event)) return 'web';
        const owner = liveOwner;
        const revision = exportRevision;
        const ownerIsCurrent = () => owner != null && liveOwner === owner && exportRevision === revision && isTrustedRenderer(event);
        if (releaseFixture?.nativeLiveProof) return liveHost.openNativeFixture(mainWindow,owner,ownerIsCurrent,releaseFixture.nativeFixture);
        if (releaseFixture) return releaseFixture.takeLiveIntent(owner);
        if (!guide) return { action: 'canonical-required', revision };
        if (!ownerIsCurrent() || guide.profileId !== owner || guide.revision !== revision) return 'web';
        return liveHost.openCanonical(mainWindow, owner, ownerIsCurrent, guide);
    });
    /** Opens the catalog with display preferences from the trusted renderer. */
    ipcMain.handle('catalog:open', (event, settings) => {
        if (!isTrustedRenderer(event) || !settings || (releaseFixture && !releaseFixture.nativeEnabled)) return 'web';
        const catalog = {
            language: String(settings.language || 'en').slice(0, 12),
            languages: Array.isArray(settings.languages) ? settings.languages.filter(code => /^[a-z-]{2,12}$/i.test(code)) : [],
            account: typeof settings.account === 'string' ? settings.account.slice(0, 100) : null,
            dataSaver: settings.dataSaver === true,
            rows: settings.rows && JSON.stringify(settings.rows).length < 65536 ? settings.rows : null,
            accent: String(settings.accent || '').slice(0, 9),
            resume: settings.resume && JSON.stringify(settings.resume).length < 4096 ? settings.resume : null,
            includeAdult: settings.includeAdult === true
        };
        if (releaseFixture?.nativeSearchProof) {
            const owner = liveOwner, revision = exportRevision, window = mainWindow, frame = event.senderFrame, url = frame.url;
            const ownerIsCurrent = () => {
                try { return owner === 'anon' && liveOwner === owner && exportRevision === revision && mainWindow === window &&
                    !window.isDestroyed() && event.senderFrame === frame && frame.url === url && isTrustedRenderer(event); }
                catch { return false; }
            };
            return liveHost.openSearchFixture(window,catalog,releaseFixture.searchFixture,owner,ownerIsCurrent);
        }
        return liveHost.open(mainWindow,catalog);
    });
    /** Reads the native library handoff only for the trusted application window. */
    ipcMain.on('library:changes', event => {
        event.returnValue = null;
        if (!isTrustedRenderer(event)) return;
        const file = path.join(app.getPath('userData'), 'library-changes.json');
        try {
            if (fs.statSync(file).size <= 16 * 1024 * 1024) event.returnValue = fs.readFileSync(file, 'utf8');
        } catch { /* No pending transfer on a fresh installation. */ }
    });
    /** Publishes only a complete transfer from the bundled top-level renderer. */
    ipcMain.on('library:export', (event, snapshot) => {
        const target = path.join(app.getPath('userData'), 'library-v1.json');
        const temporary = target + '.' + crypto.randomUUID() + '.tmp';
        let exported = false;
        try {
            if (!isTrustedRenderer(event) || typeof snapshot !== 'string') return;
            liveOwner = null;
            exportRevision++;
            const library = JSON.parse(snapshot);
            if (library.version !== 1 || !Array.isArray(library.profiles)) return;
            if (!library.profiles.some(profile => profile.id === library.activeId)) return;
            delete library.liveTransferId;
            if (process.platform === 'win32') {
                try {
                    const transfer = new DesktopLiveTransfer(app.getPath('userData'), key => {
                        const value = readSecurePreferences()[key];
                        return value ? JSON.parse(safeStorage.decryptString(Buffer.from(value, 'base64'))) : {};
                    });
                    library.liveTransferId = transfer.publish(library.activeId);
                } catch (failure) {
                    console.warn('Live TV transfer unavailable', failure.name);
                }
            }
            fs.writeFileSync(temporary, JSON.stringify(library), { flag: 'wx', mode: 0o600 });
            fs.renameSync(temporary, target);
            liveOwner = typeof library.activeId === 'string' && library.activeId.length <= 100 ? library.activeId : null;
            exported = true;
        } catch (error) {
            console.warn('Library transfer failed', error.name);
        } finally {
            event.returnValue = exported;
            if (!exported) fs.rm(temporary, { force: true }, () => {});
        }
    });
    ipcMain.on('secure-pref:get', (event, key) => {
        let result = null;
        try {
            if (isTrustedRenderer(event) && isSecurePreferenceKey(key) && safeStorage.isEncryptionAvailable()) {
                const value = readSecurePreferences()[key];
                if (value) result = safeStorage.decryptString(Buffer.from(value, 'base64'));
            }
        } catch { /* Preserve data if platform decryption is unavailable. */ }
        event.returnValue = result;
    });
    ipcMain.on('secure-pref:set', (event, key, value) => {
        let saved = false;
        try {
            if (isTrustedRenderer(event) && isSecurePreferenceKey(key) && typeof value === 'string' && value.length <= 5 * 1024 * 1024 && safeStorage.isEncryptionAvailable()) {
                const next = Object.assign(Object.create(null), readSecurePreferences());
                next[key] = safeStorage.encryptString(value).toString('base64');
                writeSecurePreferences(next);
                saved = true;
            }
        } catch { /* Existing values remain on disk when a write fails. */ }
        event.returnValue = saved;
    });
    ipcMain.on('secure-pref:remove', (event, key) => {
        let removed = false;
        try {
            if (isTrustedRenderer(event) && isSecurePreferenceKey(key)) {
                const next = Object.assign(Object.create(null), readSecurePreferences());
                delete next[key];
                writeSecurePreferences(next);
                removed = true;
            }
        } catch { /* A failed delete must not overwrite the store. */ }
        event.returnValue = removed;
    });
    ipcMain.on('sync-journal:get', (event, owner) => {
        let response = { status: 'unavailable' };
        try {
            const key = syncJournalKey(event, owner);
            if (!key) return;
            const stored = readSecurePreferences()[key];
            if (stored === undefined) { response = { status: 'absent' }; return; }
            if (typeof stored !== 'string' || !stored) return;
            const value = safeStorage.decryptString(Buffer.from(stored, 'base64'));
            if (value.length > 5 * 1024 * 1024) return;
            response = { status: 'ok', value };
        } catch { /* Missing and unavailable remain distinguishable; no plaintext fallback. */ }
        finally { event.returnValue = response; }
    });
    ipcMain.on('sync-journal:set', (event, owner, value) => {
        let saved = false;
        try {
            const key = syncJournalKey(event, owner);
            if (!key || typeof value !== 'string' || value.length > 5 * 1024 * 1024) return;
            const next = Object.assign(Object.create(null), readSecurePreferences());
            next[key] = safeStorage.encryptString(value).toString('base64');
            writeSecurePreferences(next, true);
            saved = true;
        } catch { /* Keep the last encrypted journal if platform protection fails. */ }
        finally { event.returnValue = saved; }
    });
}

/** Recalculates the digest of a downloaded executable before executing it. */
async function hashFile(filename) {
    const hash = crypto.createHash('sha256');
    for await (const chunk of fs.createReadStream(filename)) hash.update(chunk);
    return hash.digest('hex');
}

/**
 * createWindow Function
 * =====================
 * Creates the primary browser window, configures a dark background to eliminate white startup flash,
 * configures secure webPreferences, and loads the HTML5 GUI.
 */
async function createWindow() {
    mainWindow = new BrowserWindow({
        width: 1280,
        height: 720,
        backgroundColor: '#000000',
        show: false,
        webPreferences: {
            preload: path.join(__dirname, 'preload.js'),
            contextIsolation: true,
            nodeIntegration: false,
            sandbox: true,
            webSecurity: true
        },
        icon: path.join(__dirname, 'app/src/main/ic_launcher-playstore.png')
    });

    // Hide default menu bar for standard app look
    mainWindow.setMenuBarVisibility(false);

    // Block top-level navigation to external origins or paths outside the bundled GUI directory
    mainWindow.webContents.on('will-navigate', (event, navigationUrl) => {
        if (!isAllowedLocalNavigation(navigationUrl)) {
            console.warn('[SECURITY] Blocked top-level navigation');
            event.preventDefault();
        }
    });

    // Block popup windows and target="_blank" external window creation
    mainWindow.webContents.setWindowOpenHandler(({ url }) => {
        console.warn('[SECURITY] Blocked new window request');
        return { action: 'deny' };
    });

    if (!app.isPackaged || process.env.IVIDS_DEBUG_LOGS === '1') {
        mainWindow.webContents.on('console-message', (event, level, message, line, sourceId) => {
            console.log(`[RENDERER CONSOLE] [Level ${level}] ${message} (${path.basename(sourceId)}:${line})`);
        });
    }

    mainWindow.on('closed', () => {
        mainWindow = null;
    });

    try {
        if (!releaseFixture) await migrateDesktopStorage(mainWindow);
    } catch (error) {
        console.warn('[IVIDS] Existing desktop preferences could not be migrated:', error.name);
    }
    if (mainWindow && !mainWindow.isDestroyed()) {
        await mainWindow.loadURL(APP_ENTRY);
        mainWindow.show();
        if (releaseFixture) void releaseFixture.run(mainWindow);
    }
}

// App lifecycle listeners
/**
 * Configures Electron session network interceptors so Live TV HLS streams (.m3u8 / .ts)
 * work in IVIDS.exe without CORS blocks, file:// Origin rejections, or Electron User-Agent blocks.
 */
function configureStreamNetworkInterceptors() {
    const defaultSession = session.defaultSession;
    if (!defaultSession || !defaultSession.webRequest) return;
    defaultSession.setPermissionRequestHandler((webContents, permission, callback) => callback(false));
    defaultSession.setPermissionCheckHandler(() => false);

    /** Restrict opaque local destinations and credentials before Chromium issues direct requests. */
    defaultSession.webRequest.onBeforeRequest({ urls: ['http://*/*', 'https://*/*'] }, (details, callback) => {
        if (releaseFixture) { callback({ cancel: true }); return; }
        try {
            const target = new URL(details.url);
            const host = target.hostname.replace(/^\[|\]$/g, '');
            const forbidden = target.username || target.password || host === 'localhost' || host.endsWith('.localhost') || host.endsWith('.local') || (isIP(host) && !isPublicAddress(host));
            callback({ cancel: Boolean(forbidden) });
        } catch {
            callback({ cancel: true });
        }
    });

    const chromeUA = 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36';
    const vlcUA = 'VLC/3.0.20 LibVLC/3.0.20';

    defaultSession.webRequest.onBeforeSendHeaders({ urls: ['http://*/*', 'https://*/*'] }, (details, callback) => {
        if (details.initiator !== APP_ORIGIN || shouldBypassStreamInterceptor(details)) {
            callback({});
            return;
        }
        const headers = { ...details.requestHeaders };
        const urlLower = (details.url || '').toLowerCase();
        const isRawIptv = /^https?:\/\/\d+\.\d+\.\d+\.\d+|:(?:8008|8080|8880|25461|1935)\/|\/play\/[a-z0-9]+/i.test(urlLower);

        // Extract optional per-channel override headers injected by LiveStreamEngine
        let customUa = null;
        let customRef = null;
        let customOrig = null;
        Object.keys(headers).forEach((k) => {
            const lk = k.toLowerCase();
            if (lk === 'x-ivids-user-agent') {
                customUa = headers[k];
                delete headers[k];
            } else if (lk === 'x-ivids-referer') {
                customRef = headers[k];
                delete headers[k];
            } else if (lk === 'x-ivids-origin') {
                customOrig = headers[k];
                delete headers[k];
            }
        });

        if (customUa || customRef || customOrig) {
            headers['User-Agent'] = customUa || (isRawIptv ? vlcUA : chromeUA);
            if (customRef) headers['Referer'] = customRef;
            if (customOrig) headers['Origin'] = customOrig;
        } else if (isRawIptv) {
            headers['User-Agent'] = vlcUA;
            delete headers['Origin'];
            delete headers['Referer'];
        } else {
            headers['User-Agent'] = chromeUA;
            if (urlLower.includes('daddylive') || urlLower.includes('dlhd') || urlLower.includes('daddyhd')) {
                headers['Referer'] = 'https://daddylive.mp/';
                headers['Origin'] = 'https://daddylive.mp';
            } else if (urlLower.includes('sportshub')) {
                headers['Referer'] = 'https://sportshub.stream/';
                headers['Origin'] = 'https://sportshub.stream';
            } else if (urlLower.includes('1stream')) {
                headers['Referer'] = 'https://1stream.top/';
                headers['Origin'] = 'https://1stream.top';
            } else if (urlLower.includes('canal') || urlLower.includes('mycanal')) {
                headers['Referer'] = 'https://www.canalplus.com/';
                headers['Origin'] = 'https://www.canalplus.com';
            } else if (!headers['Origin'] || headers['Origin'] === 'null' || String(headers['Origin']).startsWith('file://')) {
                try {
                    const parsed = new URL(details.url);
                    headers['Origin'] = `${parsed.protocol}//${parsed.host}`;
                    if (!headers['Referer'] || String(headers['Referer']).startsWith('file://')) {
                        headers['Referer'] = `${parsed.protocol}//${parsed.host}/`;
                    }
                } catch (e) {
                    delete headers['Origin'];
                }
            }
        }

        callback({ requestHeaders: headers });
    });

    defaultSession.webRequest.onHeadersReceived({ urls: ['http://*/*', 'https://*/*'] }, (details, callback) => {
        if (details.initiator !== APP_ORIGIN || shouldBypassStreamInterceptor(details) || !['xhr', 'media'].includes(details.resourceType)) {
            callback({});
            return;
        }
        const responseHeaders = { ...(details.responseHeaders || {}) };
        delete responseHeaders['access-control-allow-origin'];
        delete responseHeaders['Access-Control-Allow-Origin'];
        responseHeaders['Access-Control-Allow-Origin'] = [APP_ORIGIN];
        responseHeaders['Access-Control-Allow-Methods'] = ['GET, HEAD, POST, PUT, PATCH, DELETE, OPTIONS'];
        responseHeaders['Access-Control-Allow-Headers'] = ['Content-Type, Authorization, Range, If-Match, X-RD-Token, X-IVIDS-User-Agent, X-IVIDS-Referer, X-IVIDS-Origin'];
        callback({ responseHeaders });
    });
}

app.whenReady().then(() => {
    registerAppProtocol();
    registerSecurePreferenceIpc();
    configureStreamNetworkInterceptors();
    createWindow();
    app.on('activate', () => {
        if (BrowserWindow.getAllWindows().length === 0) createWindow();
    });
});

app.on('window-all-closed', () => {
    if (process.platform !== 'darwin') app.quit();
});

// IPC Handler implementations for Native Desktop Logic

/**
 * check-pc-update IPC Handler
 * ===========================
 * Handles request to query latest release version from GitHub API.
 */
ipcMain.handle('check-pc-update', async (event) => {
    try {
        if (!isTrustedRenderer(event)) throw new Error('Untrusted update caller.');
        if (releaseFixture) return { status: 'error', message: 'Offline release fixture' };
        const release = await fetchJson(GITHUB_RELEASE_API_URL);
        return { status: 'ok', release };
    } catch (error) {
        console.error('Failed to check PC update', error);
        return { status: 'error', message: error.message };
    }
});

/**
 * get-app-version IPC Handler
 * ===========================
 * Retrieves the current Electron application version name from package.json.
 * This is used by the renderer process to display and compare version numbers.
 */
ipcMain.handle('get-app-version', (event) => {
    if (!isTrustedRenderer(event)) throw new Error('Untrusted version caller.');
    return app.getVersion();
});


/**
 * download-pc-update IPC Handler
 * =============================
 * Validates the update URL against the official GitHub/CDN allowlist, downloads the update executable,
 * and sends progress events to the renderer.
 */
ipcMain.handle('download-pc-update', async (event, downloadUrl, version) => {
    try {
        if (!isTrustedRenderer(event)) throw new Error('Untrusted update caller.');
        if (releaseFixture) throw new Error('Offline release fixture');
        const asset = await getVerifiedReleaseAsset(downloadUrl);
        const safeVersion = asset.tag.replace(/[^a-zA-Z0-9._-]/g, '').slice(0, 60) || 'latest';
        const resolvedUpdateDir = path.resolve(updateDir);
        const outputPath = path.resolve(updateDir, `IVIDS_PC_${safeVersion}_${crypto.randomUUID()}.exe`);
        if (!outputPath.startsWith(resolvedUpdateDir + path.sep)) {
            throw new Error('Invalid update output path.');
        }
        await downloadFile(asset, outputPath, (progress) => {
            if (!event.sender.isDestroyed()) event.sender.send('pc-update-progress', progress);
        });
        verifiedUpdates.set(outputPath, asset);
        return { status: 'downloaded', filePath: outputPath };
    } catch (error) {
        console.error('Failed to download PC update', error);
        return { status: 'error', message: error.message, reason: error.code === 'UPDATE_INTEGRITY' ? 'package-verification' : 'network' };
    }
});

/**
 * install-pc-update IPC Handler
 * ============================
 * Verifies the downloaded file is a regular .exe inside updateDir, spawns it, and exits the app.
 */
ipcMain.handle('install-pc-update', async (event, filePath) => {
    try {
        if (!isTrustedRenderer(event)) throw new Error('Untrusted installer caller.');
        if (releaseFixture) throw new Error('Offline release fixture');
        if (typeof filePath !== 'string' || !filePath.trim()) {
            throw new Error('Invalid update executable path.');
        }
        const resolvedUpdateDir = path.resolve(updateDir);
        const resolvedFilePath = path.resolve(filePath);
        const asset = verifiedUpdates.get(resolvedFilePath);
        if (
            !asset ||
            !resolvedFilePath.startsWith(resolvedUpdateDir + path.sep) ||
            path.extname(resolvedFilePath).toLowerCase() !== '.exe' ||
            !fs.existsSync(resolvedFilePath) ||
            !fs.lstatSync(resolvedFilePath).isFile() ||
            fs.realpathSync(resolvedFilePath) !== path.join(fs.realpathSync(resolvedUpdateDir), path.basename(resolvedFilePath)) ||
            fs.statSync(resolvedFilePath).size !== asset.size ||
            await hashFile(resolvedFilePath) !== asset.digest
        ) {
            throw new Error('Invalid update executable path.');
        }
        const child = spawn(resolvedFilePath, [], {
            detached: true,
            stdio: 'ignore'
        });
        await new Promise((resolve, reject) => {
            child.once('spawn', resolve);
            child.once('error', reject);
        });
        verifiedUpdates.delete(resolvedFilePath);
        child.unref();
        setTimeout(() => app.quit(), 500);
        return { status: 'launching' };
    } catch (error) {
        console.error('Failed to install PC update', error);
        return { status: 'error', message: error.message };
    }
});
