/**
 * Unified Update Checker module for IVIDS.
 * Handles update verification, storage-level throttle checks, and environment routing.
 */

import { PersistentStorage } from '../../logic/persistent-storage.js';
import { VersionManager } from './version-manager.js';

const Config = {
    isNative: !!window.AndroidUpdate,
    isElectron: !!window.ElectronAPI,
    isStaticWeb: !window.AndroidUpdate && !window.ElectronAPI
};

/**
 * Retrieves the current installed version of the application asynchronously.
 * Delegates to centralized VersionManager service.
 * @returns {Promise<string>} A promise resolving to the version string (e.g., 'v0.6.2').
 */
async function getLocalVersion() {
    return VersionManager.getInstance().getVersion();
}

/**
 * Compares the local version string against the remote version string.
 * Splits version strings by period and compares each segment numerically.
 * @param {string} local - The local version string (e.g., 'v0.4.1').
 * @param {string} remote - The remote version string (e.g., 'v0.2.4').
 * @returns {boolean} True if the remote version is newer, false otherwise.
 */
export function isNewer(local, remote) {
    if (!local || !remote) return false;
    const cleanLocal = local.startsWith('v') ? local.substring(1) : local;
    const cleanRemote = remote.startsWith('v') ? remote.substring(1) : remote;

    const localParts = cleanLocal.split('.').map(x => parseInt(x, 10) || 0);
    const remoteParts = cleanRemote.split('.').map(x => parseInt(x, 10) || 0);

    const maxLen = Math.max(localParts.length, remoteParts.length);
    for (let i = 0; i < maxLen; i++) {
        const lVal = localParts[i] || 0;
        const rVal = remoteParts[i] || 0;
        if (rVal > lVal) return true;
        if (lVal > rVal) return false;
    }
    return false;
}

/**
 * Initiates an update check either automatically or manually.
 * Bypasses the 24-hour frequency limit if forced manually from settings.
 * @param {boolean} force - If true, ignores the 24-hour rate limit check.
 */
export async function checkForUpdates(force = false) {
    if (!force) {
        const lastCheck = localStorage.getItem('iv_last_update_check');
        const now = Date.now();
        if (lastCheck && (now - parseInt(lastCheck, 10) < 24 * 60 * 60 * 1000)) {
            console.log('Updater: Last update check was less than 24 hours ago. Skipping...');
            return;
        }
    }

    // Both startup and manual checks share one update operation.
    if (window.onUpdateCheckStarted && !window.onUpdateCheckStarted(force)) return;
    // Save last check timestamp
    localStorage.setItem('iv_last_update_check', String(Date.now()));

    if (window.AndroidUpdate) {
        console.log('Updater: Routing update check to Native Android layer');
        if (typeof window.onUpdateStatus === 'function') {
            window.onUpdateStatus('connecting-api');
        }
        try {
            window.AndroidUpdate.checkForUpdates();
        } catch (error) {
            console.error('Updater: native update check failed', error);
            window.onUpdateCheckError?.();
        }
    } else if (window.ElectronAPI) {
        console.log('Updater: Routing update check to Electron IPC');
        if (typeof window.onUpdateStatus === 'function') {
            window.onUpdateStatus('connecting-api');
        }
        try {
            if (typeof window.onUpdateStatus === 'function') {
                window.onUpdateStatus('fetching-releases');
            }
            const result = await window.ElectronAPI.checkPcUpdate();
            if (result && result.status === 'ok' && result.release) {
                if (typeof window.onUpdateStatus === 'function') {
                    window.onUpdateStatus('comparing-versions');
                }
                const release = result.release;
                const remoteVersion = release.tag_name;
                const localVersion = await getLocalVersion();
                console.log(`Updater (Electron): Local: ${localVersion}, Remote: ${remoteVersion}`);
                if (isNewer(localVersion, remoteVersion)) {
                    console.log(`Updater (Electron): Newer version found: ${remoteVersion}`);
                    const exeAsset = release.assets && release.assets.find(asset => asset.name.toLowerCase().endsWith('.exe'));
                    if (exeAsset) {
                        window.latestUpdateDownloadUrl = exeAsset.browser_download_url;
                        window.latestUpdateVersion = remoteVersion;
                        window.latestRelease = release;
                        if (typeof window.onUpdateFound === 'function') {
                            window.onUpdateFound(remoteVersion, release, exeAsset.browser_download_url);
                        }
                    } else {
                        console.warn('Updater (Electron): No EXE asset found in latest release');
                        if (typeof window.onNoUpdateFound === 'function') {
                            window.onNoUpdateFound();
                        }
                    }
                } else {
                    console.log('Updater (Electron): App is up to date.');
                    if (typeof window.onNoUpdateFound === 'function') {
                        window.onNoUpdateFound();
                    }
                }
            } else {
                throw new Error(result ? result.message : 'Invalid response');
            }
        } catch (err) {
            console.error('Updater (Electron): Failed to check updates', err);
            if (typeof window.onUpdateCheckError === 'function') {
                window.onUpdateCheckError();
            }
        }
    } else {
        console.log('Updater: Direct update check via Static Web API');
        if (typeof window.onUpdateStatus === 'function') {
            window.onUpdateStatus('connecting-api');
        }

        try {
            if (typeof window.onUpdateStatus === 'function') {
                window.onUpdateStatus('fetching-releases');
            }
            const response = await fetch('https://api.github.com/repos/kenjikellens/IVIDS/releases/latest');
            if (!response.ok) {
                throw new Error(`GitHub API returned status ${response.status}`);
            }
            const release = await response.json();
            
            if (typeof window.onUpdateStatus === 'function') {
                window.onUpdateStatus('comparing-versions');
            }

            const remoteVersion = release.tag_name;
            const localVersion = await getLocalVersion();

            console.log(`Updater: Local: ${localVersion}, Remote: ${remoteVersion}`);

            if (isNewer(localVersion, remoteVersion)) {
                console.log(`Updater: Newer version found: ${remoteVersion}`);
                
                // Select platform-appropriate installer asset (.exe for Windows PC web, .apk for Android/TV)
                const ua = navigator.userAgent.toLowerCase();
                const isAndroid = ua.includes('android');
                const isWindows = !isAndroid && (ua.includes('windows') || (navigator.platform && navigator.platform.toLowerCase().includes('win')));
                const isTv = ua.includes('smarttv') || ua.includes('tizen') || ua.includes('webos') || ua.includes('androidtv') || ua.includes('appletv');
                const targetKeyword = isTv ? 'tv' : 'mobile';

                let downloadUrl = null;
                if (release.assets && release.assets.length > 0) {
                    if (isWindows) {
                        const exeAsset = release.assets.find(asset => asset.name && asset.name.toLowerCase().endsWith('.exe'));
                        if (exeAsset) {
                            downloadUrl = exeAsset.browser_download_url;
                        }
                    } else {
                        const matchedAsset = release.assets.find(asset => {
                            const name = asset.name.toLowerCase();
                            return name.endsWith('.apk') && name.includes(targetKeyword);
                        });
                        if (matchedAsset) {
                            downloadUrl = matchedAsset.browser_download_url;
                        } else {
                            // Fallback to first APK asset
                            const fallbackAsset = release.assets.find(asset => asset.name.toLowerCase().endsWith('.apk'));
                            if (fallbackAsset) {
                                downloadUrl = fallbackAsset.browser_download_url;
                            }
                        }
                    }
                }

                if (downloadUrl) {
                    window.latestUpdateDownloadUrl = downloadUrl;
                    window.latestUpdateVersion = remoteVersion;
                    window.latestRelease = release;
                    if (typeof window.onUpdateFound === 'function') {
                        window.onUpdateFound(remoteVersion, release, downloadUrl);
                    }
                } else {
                    console.warn(`Updater: No ${isWindows ? 'EXE' : 'APK'} asset found in the latest release`);
                    if (typeof window.onNoUpdateFound === 'function') {
                        window.onNoUpdateFound();
                    }
                }
            } else {
                console.log('Updater: Application is up to date.');
                if (typeof window.onNoUpdateFound === 'function') {
                    window.onNoUpdateFound();
                }
            }
        } catch (error) {
            console.error('Updater: Failed to check updates directly', error);
            if (typeof window.onUpdateCheckError === 'function') {
                window.onUpdateCheckError();
            }
        }
    }
}

/**
 * Initializes the auto-updater background service on boot.
 * Schedules an automatic check if update mode is enabled (checking both localStorage and cookies fallback) and last check was > 24 hours ago.
 */
export function initAutoCheck() {
    try {
        let updateMode = null;
        const savedSettings = PersistentStorage.getItem('ivids-settings');
        if (savedSettings) {
            const settings = JSON.parse(savedSettings);
            updateMode = settings.updateMode;
        }
        if (!updateMode) {
            const match = document.cookie.match(/(?:^|; )updateMode=([^;]*)/);
            if (match) {
                updateMode = decodeURIComponent(match[1]);
            }
        }
        if (!updateMode) {
            updateMode = 'manual'; // Default fallback
        }

        if (updateMode !== 'none') {
            console.log('Updater: Starting automatic boot update check...');
            checkForUpdates(false);
        }
    } catch (e) {
        console.error('Updater: Error in initAutoCheck trigger', e);
    }
}

export const Updater = {
    checkForUpdates,
    initAutoCheck,
    isNewer
};
