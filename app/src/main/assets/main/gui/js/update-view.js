import { SpatialNav } from './spatial-nav.js';
import { Router } from './router.js';
import { Updater } from './updater.js';
import { VersionManager } from './version-manager.js';
import { parseMarkdown } from './utils/markdown-parser.js';
import { UrlSecurityPolicy } from './utils/url-security-policy.js';

const CHECK_STAGES = new Set(['connecting-api', 'fetching-releases', 'searching-apk', 'comparing-versions']);
const INSTALL_STAGES = new Set(['downloading', 'installing', 'permission_required', 'ready', 'download-error']);
const RELEASES_API = 'https://api.github.com/repos/kenjikellens/IVIDS/releases';
const REPO_URL = 'https://github.com/kenjikellens/IVIDS/raw/main/';

/** Resolves an existing IVIDS translation for an updater control or status. */
function t(key) {
    return window.i18n?.t(key) || key;
}

/** Holds the active check and selected package independently of any visible application screen. */
export class UpdateSession {
    constructor() {
        this.phase = 'idle';
        this.status = 'connecting-api';
        this.target = null;
        this.progress = null;
        this.errorReason = null;
        this.checkPending = false;
        this.manualCheck = false;
        this.onChange = () => {};
    }

    /** Updates the phase and notifies the currently mounted view. */
    setPhase(phase) {
        this.phase = phase;
        this.onChange();
    }

    /** Reserves a single check operation and preserves any installation already underway. */
    beginCheck(manual) {
        if (this.checkPending || this.phase === 'downloading' || this.phase === 'installing') return false;
        this.manualCheck = manual;
        this.checkPending = true;
        this.target = null;
        this.status = 'connecting-api';
        this.progress = null;
        this.errorReason = null;
        this.setPhase('checking');
        return true;
    }

    /** Selects a validated release and snapshots its download information for subsequent retries. */
    select(release, url, branch = false, manualSelection = false) {
        if (!release?.tag_name || !UrlSecurityPolicy.isAllowedReleaseUrl(url)) return false;
        if (['downloading', 'installing'].includes(this.phase)) return false;
        this.target = { version: release.tag_name, release, url, branch, manualSelection };
        this.progress = null;
        this.errorReason = null;
        this.setPhase('available');
        return true;
    }

    /** Completes a release check without discarding a developer selection made during that check. */
    found(version, release, url) {
        const notify = !this.manualCheck;
        this.checkPending = false;
        this.manualCheck = false;
        if (this.phase !== 'checking') {
            this.onChange();
            return false;
        }
        if (!this.select(release || { tag_name: version, name: version }, url)) {
            this.setPhase('check-error');
            return false;
        }
        return notify;
    }

    /** Completes an update check when no newer compatible package exists. */
    noUpdate() {
        this.checkPending = false;
        this.manualCheck = false;
        if (this.phase === 'checking') this.setPhase('up-to-date');
        else this.onChange();
    }

    /** Records native check, download and permission status without reopening a dismissed view. */
    handleStatus(status) {
        if (CHECK_STAGES.has(status)) {
            if (this.phase === 'checking') {
                this.status = status;
                this.onChange();
            }
        } else if (['downloading', 'installing', 'permission_required'].includes(status) && this.target) {
            if (status === 'installing' || status === 'permission_required') this.progress = 100;
            this.setPhase(status);
        }
    }

    /** Records bounded progress from Android or Electron. */
    handleProgress(percent) {
        if (this.phase !== 'downloading') return;
        const value = Number(percent);
        if (!Number.isFinite(value)) return;
        this.progress = Math.max(0, Math.min(100, Math.round(value)));
        this.onChange();
    }

    /** Preserves the selected package after an installation failure so Retry uses the same version. */
    handleError(reason = 'network') {
        this.errorReason = reason;
        if (this.phase === 'checking') {
            this.checkPending = false;
            this.manualCheck = false;
            this.setPhase('check-error');
        } else if (INSTALL_STAGES.has(this.phase)) {
            this.setPhase('download-error');
        } else if (this.checkPending) {
            this.checkPending = false;
            this.manualCheck = false;
            this.onChange();
        }
    }

    /** Delegates to the existing platform installer, keeping the requested version fixed during the operation. */
    async install(retry = false) {
        const target = this.target;
        if (!target || this.checkPending || ['downloading', 'installing'].includes(this.phase)) return;
        this.progress = null;
        this.errorReason = null;
        this.setPhase('downloading');

        try {
            if (window.AndroidUpdate) {
                const bridge = window.AndroidUpdate;
                // The latest mutable branch must be fetched anew unless retrying this exact attempt.
                if (target.branch && !retry) bridge.clearCachedApk?.();
                if ((!target.branch || retry) && bridge.installExistingApkForVersion?.(target.version)) {
                    // The native bridge emits the installation and permission states itself.
                    return;
                }
                if (bridge.downloadAndInstallForUrlAndVersion) {
                    bridge.downloadAndInstallForUrlAndVersion(target.url, target.version);
                } else {
                    bridge.downloadAndInstallForUrl(target.url);
                }
            } else if (window.ElectronAPI) {
                const bridge = window.ElectronAPI;
                const unsubscribe = bridge.onUpdateProgress(percent => this.handleProgress(percent));
                try {
                    const result = await bridge.downloadPcUpdate(target.url, target.version);
                    if (result?.status !== 'downloaded') {
                        this.handleError(result?.reason || 'network');
                        return;
                    }
                    this.handleStatus('installing');
                    const installed = await bridge.installPcUpdate(result.filePath);
                    if (installed?.status !== 'launching') this.handleError('install');
                } finally {
                    unsubscribe?.();
                }
            } else {
                if (!UrlSecurityPolicy.isAllowedReleaseUrl(target.url)) throw new Error('Invalid download URL');
                window.open(target.url, '_blank', 'noopener,noreferrer');
                this.setPhase('available');
            }
        } catch (error) {
            console.error('UpdateSession: update operation failed', error);
            this.handleError();
        }
    }

    /** Returns to a retryable installation state when Android's system installer is closed. */
    resume() {
        if (window.AndroidUpdate && this.phase === 'installing') {
            this.setPhase('ready');
        }
    }
}

export const updateSession = new UpdateSession();

/** Presents check, release selection, download and installation within the existing main viewport. */
export class UpdateView {
    static element = null;
    static previousFocus = null;
    static previousScroll = 0;
    static previousLogic = null;
    static suppressedElements = [];
    static developer = false;
    static selecting = false;
    static releaseRequest = 0;

    /** Indicates whether the temporary application screen is currently mounted. */
    static isOpen() {
        return Boolean(this.element?.isConnected);
    }

    /** Opens the current update, checking for a release only when no active result is available. */
    static open(anchor = null, developer = false) {
        if (!this.isOpen() && !this.mount(anchor)) return;
        this.developer = developer;
        this.element.querySelector('#update-versions-btn').hidden = !developer;
        if (developer && !INSTALL_STAGES.has(updateSession.phase)) {
            this.showVersions();
        } else if (['idle', 'up-to-date', 'check-error'].includes(updateSession.phase)
            || (!developer && updateSession.phase === 'available' && updateSession.target?.manualSelection)) {
            this.check();
        } else {
            if (updateSession.phase === 'checking') updateSession.manualCheck = true;
            this.selecting = false;
            this.render();
        }
    }

    /** Opens the same retained update from a notification or startup event. */
    static show(version, anchor = null) {
        if (updateSession.target?.version !== version && !INSTALL_STAGES.has(updateSession.phase)) return;
        if (!this.isOpen() && !this.mount(anchor)) return;
        this.selecting = false;
        this.render();
    }

    /** Temporarily replaces the displayed content while preserving its DOM, scroll position and D-pad logic. */
    static mount(anchor) {
        const main = document.getElementById('main-view');
        if (!main || Router.isLoading) return false;
        this.previousFocus = anchor || document.querySelector('.focused') || document.activeElement;
        this.previousScroll = main.scrollTop;
        this.previousLogic = SpatialNav.currentPageLogic;
        // The Settings category or any other open dialog is kept in place for Back.
        const existing = new Set([...main.children, ...document.querySelectorAll('body > .modal.is-open, body > .modal.show')]);
        this.suppressedElements = [...existing].map(element => ({
            element, hidden: element.hidden, inert: element.inert
        }));
        for (const { element } of this.suppressedElements) {
            element.hidden = true;
            element.inert = true;
        }

        const section = document.createElement('section');
        section.id = 'update-view';
        section.className = 'settings-container update-view';
        section.setAttribute('aria-labelledby', 'update-view-title');
        section.innerHTML = `
            <header class="page-header">
                <button id="update-back-btn" class="app-back-btn btn btn--ghost btn--circle focusable universal-onclick" type="button" data-i18n-aria-label="common.back">
                    <img src="images/back.svg" class="btn__icon" alt="" aria-hidden="true">
                </button>
                <h1 class="page-title" id="update-view-title" data-i18n="settings.updates"></h1>
            </header>
            <div class="settings-section">
                <div class="setting-item">
                    <div class="setting-info"><span class="setting-label" data-i18n="settings.installed"></span></div>
                    <span id="update-current-version" class="current-value-display">--</span>
                </div>
                <div id="update-target-row" class="setting-item" hidden>
                    <div class="setting-info"><span class="setting-label" data-i18n="settings.updateFound"></span></div>
                    <span id="update-target-version" class="badge badge--outline"></span>
                </div>
                <div id="update-state" class="update-state" aria-live="polite">
                    <div class="update-status-row">
                        <span id="update-state-loader" class="loader-inline-container loader-inline-container--sm" hidden aria-hidden="true">
                            <span class="ivids-loader"><img src="svg/loader.svg" class="ivids-loader-svg" alt=""></span>
                        </span>
                        <h2 id="update-status-heading" class="section-title"></h2>
                    </div>
                    <p id="update-status-description" class="section-subtitle" hidden></p>
                    <progress id="update-progress" class="update-progress" max="100" hidden aria-labelledby="update-status-heading"></progress>
                    <div class="btn-group">
                        <button id="update-action-btn" class="btn btn--primary focusable universal-onclick" type="button" hidden></button>
                        <button id="update-versions-btn" class="btn btn--secondary focusable universal-onclick" type="button" data-i18n="settings.selectVersion" hidden></button>
                    </div>
                </div>
            </div>
            <div id="update-warning" class="update-experimental-warning" hidden>
                <img src="images/error.svg" class="warning-icon" alt="" aria-hidden="true">
                <div class="warning-content">
                    <span class="warning-title" data-i18n="settings.branchWarningTitle"></span>
                    <p class="warning-text" data-i18n="settings.branchWarningDesc"></p>
                </div>
            </div>
            <div id="update-notes" class="settings-section" hidden>
                <h2 class="section-title" data-i18n="settings.changes"></h2>
                <div id="update-release-notes" class="markdown-body"></div>
            </div>
            <div id="update-version-list" class="settings-section" hidden>
                <div class="update-section-header">
                    <h2 class="section-title" data-i18n="settings.selectVersion"></h2>
                    <span id="update-list-loader" class="loader-inline-container loader-inline-container--sm" role="status" hidden>
                        <span class="ivids-loader"><img src="svg/loader.svg" class="ivids-loader-svg" alt=""></span>
                    </span>
                </div>
                <div id="update-version-options" class="version-option-list"></div>
                <p id="update-list-status" class="section-subtitle" role="status" hidden></p>
                <div class="btn-group"><button id="update-refresh-versions" class="btn btn--secondary focusable universal-onclick" type="button" data-i18n="settings.refresh"></button></div>
            </div>
        `;
        this.element = section;
        this.renderedBody = null;
        main.appendChild(section);
        main.classList.add('main-viewport--temporary-view');
        main.scrollTop = 0;
        window.i18n?.applyTranslations(section);
        section.querySelector('#update-back-btn').onclick = () => this.close();
        section.querySelector('#update-versions-btn').onclick = () => this.developer ? this.showVersions() : this.check();
        section.querySelector('#update-refresh-versions').onclick = () => this.showVersions();
        SpatialNav.setPageLogic(null);
        SpatialNav.setFocusTrap(section);
        this.backHandler = () => { this.close(); return true; };
        SpatialNav.pushBackHandler(this.backHandler);
        Router.setTemporaryView(() => this.close());
        VersionManager.getInstance().getVersion().then(version => {
            if (this.element === section) section.querySelector('#update-current-version').textContent = version;
        });
        return true;
    }

    /** Restores the previous application content and releases its temporary navigation scope. */
    static close() {
        if (!this.element) return;
        const element = this.element;
        this.element = null;
        this.releaseRequest++;
        this.selecting = false;
        this.developer = false;
        Router.setTemporaryView(null);
        SpatialNav.popBackHandler(this.backHandler);
        for (const state of this.suppressedElements) {
            state.element.hidden = state.hidden;
            state.element.inert = state.inert;
        }
        this.suppressedElements = [];
        element.remove();
        SpatialNav.clearFocusTrap(element);
        SpatialNav.setPageLogic(this.previousLogic);
        const main = document.getElementById('main-view');
        if (main) {
            main.classList.remove('main-viewport--temporary-view');
            main.scrollTop = this.previousScroll;
        }
        if (SpatialNav.isVisible(this.previousFocus)) SpatialNav.setFocus(this.previousFocus);
        else SpatialNav.refocus();
        this.previousFocus = null;
        this.previousLogic = null;
    }

    /** Starts a new manual check or joins the already running automatic check. */
    static check() {
        this.selecting = false;
        updateSession.manualCheck = true;
        if (!updateSession.checkPending) Updater.checkForUpdates(true);
        this.render();
    }

    /** Renders the status and actions without replacing focused controls or interrupting download progress. */
    static render() {
        if (!this.isOpen()) return;
        const root = this.element;
        const { phase, status, target, progress, checkPending, errorReason } = updateSession;
        const get = id => root.querySelector('#' + id);
        get('update-state').hidden = this.selecting;
        get('update-version-list').hidden = !this.selecting;
        get('update-target-row').hidden = this.selecting || !target;
        get('update-target-version').textContent = target?.version || '';
        get('update-warning').hidden = this.selecting || !target?.branch;
        get('update-notes').hidden = this.selecting || !target?.release?.body;
        const notes = get('update-release-notes');
        if (notes.dataset.version !== target?.version || this.renderedBody !== target?.release?.body) {
            notes.innerHTML = target?.release?.body ? parseMarkdown(target.release.body) : '';
            notes.querySelectorAll('a[href]').forEach(link => link.classList.add('focusable'));
            SpatialNav.ensureTabindex(notes);
            notes.dataset.version = target?.version || '';
            this.renderedBody = target?.release?.body;
        }
        const heading = get('update-status-heading');
        const stateLoader = get('update-state-loader');
        const desc = get('update-status-description');
        const bar = get('update-progress');
        const action = get('update-action-btn');
        const versions = get('update-versions-btn');
        const wasFocused = document.activeElement === action || action.classList.contains('focused');
        let headingKey = 'settings.checkNow';
        let descriptionKey = '';
        let actionKey = 'settings.checkNow';
        let onAction = () => this.check();
        if (this.selecting) {
            headingKey = 'settings.selectVersion';
            actionKey = '';
        } else if (phase === 'checking') {
            headingKey = 'settings.updateStatus.' + status;
            actionKey = '';
        } else if (phase === 'up-to-date') {
            headingKey = 'settings.noUpdate';
            descriptionKey = 'settings.noUpdateDesc';
        } else if (phase === 'check-error') {
            headingKey = 'settings.updateError';
            descriptionKey = 'settings.updateErrorDesc';
            actionKey = 'update_retry';
        } else if (phase === 'available' || phase === 'ready') {
            headingKey = target?.branch ? 'settings.branchBuild' : 'settings.updateFound';
            descriptionKey = 'settings.updateFoundDesc';
            actionKey = window.AndroidUpdate || window.ElectronAPI ? 'settings.installNow' : 'settings.downloadButton';
            onAction = () => updateSession.install(phase === 'ready');
        } else if (phase === 'downloading' || phase === 'installing') {
            headingKey = 'update_status_' + phase;
            actionKey = '';
        } else if (phase === 'permission_required' || phase === 'download-error') {
            headingKey = phase === 'permission_required' ? 'settings.updateFound' : 'error.title';
            descriptionKey = phase === 'permission_required' ? 'update_status_permission_required' : ({
                'package-verification': 'settings.updatePackageError',
                downgrade: 'settings.updateDowngradeError',
                install: 'settings.updateInstallError'
            }[errorReason] || 'settings.updateErrorDesc');
            actionKey = 'update_retry';
            onAction = () => updateSession.install(true);
            if (errorReason === 'downgrade') {
                actionKey = this.developer ? 'settings.selectVersion' : 'settings.checkNow';
                onAction = () => this.developer ? this.showVersions() : this.check();
            }
        }

        heading.textContent = t(headingKey);
        heading.hidden = this.selecting || ['available', 'ready', 'permission_required'].includes(phase);
        stateLoader.hidden = this.selecting || phase !== 'checking';
        desc.textContent = descriptionKey ? t(descriptionKey) : '';
        desc.hidden = !descriptionKey;
        bar.hidden = this.selecting || !['downloading', 'installing'].includes(phase);
        if (phase === 'checking' || progress === null) bar.removeAttribute('value');
        else bar.value = progress;
        if (phase === 'downloading' && progress !== null && !this.selecting) heading.textContent += ' ' + progress + '%';
        action.hidden = !actionKey;
        action.textContent = actionKey ? t(actionKey) : '';
        action.disabled = !!(checkPending && phase !== 'checking');
        action.onclick = onAction;
        const secondaryKey = this.developer ? 'settings.selectVersion' : 'settings.checkNow';
        versions.dataset.i18n = secondaryKey;
        versions.textContent = t(secondaryKey);
        versions.hidden = this.selecting || checkPending || actionKey === secondaryKey || !['available', 'ready', 'permission_required', 'download-error'].includes(phase);
        if (wasFocused && (action.hidden || action.disabled)) SpatialNav.setFocus(get('update-back-btn'));
        else if (!action.hidden && !action.disabled && ['available', 'ready', 'permission_required', 'download-error'].includes(phase) && document.activeElement === get('update-back-btn')) {
            SpatialNav.setFocus(action);
        }
    }

    /** Loads the developer branch and official release list directly in the same updater screen. */
    static async showVersions() {
        if (!this.isOpen() || ['downloading', 'installing'].includes(updateSession.phase)) return;
        this.selecting = true;
        this.render();
        const root = this.element;
        const request = ++this.releaseRequest;
        const grid = root.querySelector('#update-version-options');
        const listLoader = root.querySelector('#update-list-loader');
        const status = root.querySelector('#update-list-status');
        const extension = window.AndroidUpdate || /android/i.test(navigator.userAgent) ? '.apk'
            : window.ElectronAPI || /windows/i.test(navigator.userAgent) ? '.exe' : '.apk';
        const branch = { tag_name: 'Branch', name: t('settings.branchBuild'), body: t('settings.branchBuildDesc').replace('IVIDS.apk', 'IVIDS' + extension) };
        grid.replaceChildren();
        const branchButton = this.addVersion(grid, branch, REPO_URL + 'IVIDS' + extension, true);
        /** Replaces only the official releases, retaining the developer branch action. */
        const renderReleases = releases => {
            if (!Array.isArray(releases)) return 0;
            if (grid.contains(document.activeElement) && document.activeElement !== branchButton) SpatialNav.setFocus(branchButton);
            while (branchButton.nextElementSibling) branchButton.nextElementSibling.remove();
            let count = 0;
            for (const release of releases) {
                const asset = release.assets?.find(item => item.name?.toLowerCase().endsWith(extension) && UrlSecurityPolicy.isAllowedReleaseUrl(item.browser_download_url));
                if (!asset || !release.tag_name) continue;
                this.addVersion(grid, release, asset.browser_download_url, false);
                count++;
            }
            SpatialNav.ensureTabindex(grid);
            return count;
        };
        try { renderReleases(JSON.parse(localStorage.getItem('ivids_cached_github_releases') || '[]')); } catch { /* Refresh still proceeds if cached data is corrupt. */ }
        SpatialNav.ensureTabindex(grid);
        SpatialNav.setFocus(branchButton);
        listLoader.setAttribute('aria-label', t('settings.updateStatus.fetching-releases'));
        listLoader.hidden = false;
        status.hidden = true;
        try {
            const response = await fetch(RELEASES_API);
            if (!response.ok) throw new Error('Release request failed');
            const releases = await response.json();
            if (this.element !== root || request !== this.releaseRequest || !this.selecting) return;
            if (!Array.isArray(releases) || !releases.length) throw new Error('Release list is empty');
            const count = renderReleases(releases);
            if (count) {
                try { localStorage.setItem('ivids_cached_github_releases', JSON.stringify(releases)); } catch { /* Browsing remains available when storage is full. */ }
            }
            listLoader.hidden = true;
            status.hidden = count > 0;
            if (!count) status.textContent = t('settings.failedToFetchReleases');
            SpatialNav.ensureTabindex(grid);
        } catch (error) {
            if (this.element !== root || request !== this.releaseRequest || !this.selecting) return;
            listLoader.hidden = true;
            status.textContent = t('settings.failedToFetchReleases');
            status.hidden = false;
        }
    }

    /** Adds a keyboard-accessible release card, keeping its validated URL tied to its release. */
    static addVersion(grid, release, url, branch) {
        const button = document.createElement('button');
        button.type = 'button';
        button.className = 'setting-item focusable universal-onclick';
        const label = document.createElement('span');
        label.className = 'setting-label';
        label.textContent = branch ? release.name : release.name && release.name !== release.tag_name
            ? release.tag_name + ' · ' + release.name : release.tag_name;
        const value = document.createElement('span');
        const installed = !branch && VersionManager.getInstance().getVersionSync().replace(/^v/i, '') === release.tag_name.replace(/^v/i, '');
        value.className = installed ? 'badge badge--outline' : 'mobile-settings-chevron';
        if (installed) value.textContent = t('settings.installed');
        else value.setAttribute('aria-hidden', 'true');
        button.append(label, value);
        button.onclick = () => {
            if (!updateSession.select(release, url, branch, true)) return;
            this.selecting = false;
            this.releaseRequest++;
            this.render();
            SpatialNav.setFocus(this.element.querySelector('#update-action-btn'));
        };
        grid.appendChild(button);
        return button;
    }
}

updateSession.onChange = () => UpdateView.render();
