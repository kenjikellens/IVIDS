import { SpatialNav } from './spatial-nav.js';
import { getActiveAccount, getNamespacedKey } from '../../logic/account-helper.js';
import { applyAccentColorTheme } from './utils/ui-helper.js';
import { PersistentStorage } from '../../logic/persistent-storage.js';
import { LibraryTransfer } from '../../logic/library-transfer.js';
import { CatalogSettingsHandoff } from '../../logic/catalog-settings-handoff.js';
import { catalogSettingsSelector } from './catalog-settings-targets.js';
import { getLoaderHtml } from './loader.js';
import { Splash } from './splash.js';
import { Sidebar } from '../components/sidebar/sidebar.js';
import { lazyLoader } from './lazy-loader.js';
import { domRecycler } from './dom-recycler.js';
import { NavigationTransitionCoordinator } from './mobile/navigation-transition-coordinator.js';

const _transitionCoordinator = new NavigationTransitionCoordinator();
const _catalogSettingsHandoff = new CatalogSettingsHandoff();

/** In-memory cache of fetched page HTML templates, keyed by page name. Eliminates re-fetching on back-nav. */
const _htmlCache = new Map();

/** Keep the page templates in sync with the stylesheet revisions in index.html. */
const PAGE_TEMPLATE_CACHE_VERSION = '20261226-modal-heading';

/** Flag to track whether the initial boot page has loaded. Used to skip splash signals on subsequent loads. */
let _initialLoadComplete = false;

/** Tracks the current loading generation to prevent race conditions during rapid navigation. */
let _loadGeneration = 0;
let _androidCatalogVodRevision = null;

/** Active AbortController for aborting in-flight HTML template fetches on page change or timeout. */
let _activeAbortController = null;

/** Active loaded page controller module whose destroy() hook runs on route departure. */
let _activePageModule = null;

/** Session storage key for persisting navigation history across reloads on mobile/browser. */
const NAV_HISTORY_STORAGE_KEY = 'ivids-nav-history';
const MAX_NAV_HISTORY = 30;
const VALID_ROUTES = new Set(['home', 'movies', 'series', 'livetv', 'tv-player', 'player', 'details', 'search', 'playlists', 'playlist-details', 'account', 'login', 'settings']);
const PRIVATE_ROUTE_FIELDS = new Set(['url', 'headers', 'logo', 'token', 'password', 'apiKey']);
const privateRouteParams = new Map();
let routeRefCounter = 0;

/** Keeps stream URLs and credentials out of address bars and persisted route history. */
function publicRouteParams(params) {
    return Object.fromEntries(Object.entries(params || {}).filter(([key]) => key !== 'route' && !PRIVATE_ROUTE_FIELDS.has(key)));
}

/** Captures the current focusable content element and viewport position for Back navigation. */
function captureRouteFocus() {
    const view = document.getElementById('main-view');
    const active = document.activeElement;
    const focused = view?.contains(active) ? active : view?.querySelector('.focused');
    let selector = null;
    const escape = value => String(value).replace(/["\\\r\n]/g, character => '\\' + character.codePointAt(0).toString(16) + ' ');
    if (focused?.id) selector = `[id="${escape(focused.id)}"]`;
    else if (focused?.dataset.id && focused.dataset.type) selector = `[data-id="${escape(focused.dataset.id)}"][data-type="${escape(focused.dataset.type)}"]`;
    return { selector, scrollTop: view?.scrollTop || 0 };
}

export const Router = {
    currentPage: null,
    params: {},
    history: [],
    isLoading: false,
    _pendingBrowserRoute: null,
    _browserBackPending: false,
    _pendingBack: null,
    _shellController: null,
    _temporaryViewClose: null,
    _catalogOpen: false,
    _catalogResume: null,

    /** Supplies only the current profile's display and catalog preferences. */
    catalogSettings() {
        const general = JSON.parse(PersistentStorage.getItem('ivids-settings') || '{}');
        const ownerKey = getNamespacedKey('settings');
        const profile = JSON.parse(PersistentStorage.getItem(ownerKey) || '{}');
        const settings = { ...general, ...profile };
        const settingsRevision = _catalogSettingsHandoff.begin(ownerKey);
        if (window.location.hostname === 'appassets.androidplatform.net' && window.AndroidSettings?.openCatalog)
            _androidCatalogVodRevision = { revision: settingsRevision, generation: _loadGeneration };
        return {
            language: settings.language || document.documentElement.lang || 'en',
            settingsRevision,
            languages: window.i18n?.availableLanguages || [],
            account: getActiveAccount()?.name || null,
            dataSaver: settings.dataSaver === true || settings.dataSaver === 'true',
            rows: _activePageModule?.catalogRows?.(),
            accent: getComputedStyle(document.documentElement).getPropertyValue('--primary-color').trim(),
            includeAdult: settings.includeAdult === true || settings.includeAdult === 'true'
        };
    },

    /** Android-only VOD compatibility boundary: the private owner never leaves the trusted renderer. */
    openAndroidCatalogVod(revision, media, changes) {
        if (window.location.hostname !== 'appassets.androidplatform.net' ||
            !window.AndroidSettings?.openCatalog || this.currentPage !== 'home' || this.isLoading ||
            !Number.isSafeInteger(media?.id) || media.id < 1 || !['movie', 'tv'].includes(media.type)) return false;
        const params = { id: media.id, type: media.type };
        if (media.type === 'tv') {
            if (!Number.isInteger(media.season) || media.season < 0 ||
                !Number.isInteger(media.episode) || media.episode < 1) return false;
            Object.assign(params, { season: media.season, episode: media.episode });
        }
        const pending = _androidCatalogVodRevision;
        if (!pending || pending.revision !== revision || pending.generation !== _loadGeneration) return false;
        _androidCatalogVodRevision = null;
        const ownerKey = getNamespacedKey('settings');
        if (!_catalogSettingsHandoff.claim(revision, ownerKey)) return false;
        if (typeof changes === 'string') window.ividsApplyLibrary?.(changes);
        if (pending.generation !== _loadGeneration || this.currentPage !== 'home' ||
            this.isLoading || ownerKey !== getNamespacedKey('settings')) return false;
        // Keep the existing provider/player implementation authoritative in compatibility mode.
        void this.loadPage('player', params);
        return true;
    },

    /** Merges display edits with the current profile's existing protected preferences. */
    async saveCatalogSettings(values, revision) {
        if (this.currentPage !== 'home' || !window.i18n?.availableLanguages.includes(values?.language) ||
            !/^#[0-9a-f]{6}$/i.test(values.accent) || typeof values.includeAdult !== 'boolean' ||
            typeof values.dataSaver !== 'boolean') return false;
        const key = getNamespacedKey('settings');
        if (!_catalogSettingsHandoff.claim(revision, key)) return false;
        const general = JSON.parse(PersistentStorage.getItem('ivids-settings') || '{}');
        const profile = JSON.parse(PersistentStorage.getItem(key) || '{}');
        PersistentStorage.setItem('ivids-settings', JSON.stringify({ ...general, language: values.language }));
        PersistentStorage.setItem(key, JSON.stringify({
            ...profile, accentColor: values.accent, includeAdult: values.includeAdult, dataSaver: values.dataSaver
        }));
        applyAccentColorTheme(values.accent);
        document.documentElement.lang = values.language;
        await window.i18n.setLanguage(values.language);
        const { Api } = await import('../../logic/api.js');
        Api.invalidatePlayerConfig();
        await this.openCatalog();
        return true;
    },

    /** Signs out only the account that opened the native catalogue and restores its route as guest. */
    async signOutCatalog(revision) {
        if (this.currentPage !== 'home' || !getActiveAccount()) return false;
        const { signOutAccount } = await import('../pages/account.js');
        if (this.currentPage !== 'home' || !_catalogSettingsHandoff.claim(revision, getNamespacedKey('settings'))) return false;
        signOutAccount();
        await this.openCatalog();
        return true;
    },

    /** Opens the native catalog after the current Home route has committed. */
    async openCatalog() {
        if (this.currentPage !== 'home' || this._catalogOpen || this.isLoading) return;
        if (window.AndroidSettings?.openCatalog) {
            window.AndroidSettings.libraryReady();
            window.AndroidSettings.openCatalog();
            return;
        }
        if (!window.ElectronAPI?.openCatalog) return;
        this._catalogOpen = true;
        try {
            if (!window.ElectronAPI.exportLibrary(JSON.stringify(LibraryTransfer.capture()))) return;
            const settings = this.catalogSettings();
            const result = await window.ElectronAPI.openCatalog({ ...settings, resume: this._catalogResume });
            this._catalogResume = null;
            LibraryTransfer.applyChanges();
            if (this.currentPage !== 'home' || !result?.route) return;
            const { route, id, type, season, episode } = result;
            if (route === 'saveSettings') {
                this._catalogOpen = false;
                await this.saveCatalogSettings(result.values, settings.settingsRevision);
            } else if (route === 'signout') {
                this._catalogOpen = false;
                this._catalogResume = result.resume;
                await this.signOutCatalog(settings.settingsRevision);
            } else if (route === 'login' || route === 'register') {
                this._catalogResume = result.resume;
                await this.loadPage('login', { mode: route === 'register' ? 'register' : 'signin' });
            } else if (route === 'settings' && catalogSettingsSelector(result.catalogTarget)) {
                this._catalogOpen = false;
                this._catalogResume = result.resume;
                await this.loadPage('settings', { catalogTarget: result.catalogTarget });
            } else if (['livetv', 'settings', 'account', 'playlists'].includes(route)) {
                this._catalogOpen = false;
                if (route === 'account') this._catalogResume = result.resume;
                await this.loadPage(route);
            } else if (route === 'trailer' && ['movie', 'tv'].includes(type) && /^[1-9]\d*$/.test(id) &&
                /^[A-Za-z0-9_-]{1,32}$/.test(result.trailer)) {
                this._catalogResume = result.resume;
                await this.loadPage('player', { id: Number(id), type: 'trailer', mediaType: type, ytKey: result.trailer });
            } else if (route === 'player' && ['movie', 'tv'].includes(type) && /^[1-9]\d*$/.test(id)) {
                const params = { id: Number(id), type };
                if (type === 'tv') {
                    if (!Number.isInteger(season) || season < 0 || !Number.isInteger(episode) || episode < 1) return;
                    Object.assign(params, { season, episode });
                }
                this._catalogResume = result.resume;
                await this.loadPage('player', params);
            }
        } catch (error) {
            console.warn('Catalog unavailable', error.name);
        } finally {
            this._catalogOpen = false;
        }
    },

    /** Registers the close action for a view mounted inside the current route. */
    setTemporaryView(close) {
        this._temporaryViewClose = close;
    },

    /**
     * Registers the MobileShellController instance used to synchronize mobile connectivity and navigation chrome.
     * Decouples shell chrome updates from router module imports.
     *
     * @param {object|null} controller - MobileShellController instance.
     */
    setShellController(controller) {
        this._shellController = controller;
    },

    /**
     * Persists the in-memory navigation history stack to sessionStorage.
     */
    saveHistory() {
        try {
            const trimmed = this.history.slice(-MAX_NAV_HISTORY);
            sessionStorage.setItem(NAV_HISTORY_STORAGE_KEY, JSON.stringify(trimmed.map(entry => ({ ...entry, params: publicRouteParams(entry.params) }))));
        } catch (e) {
            // Ignore storage quota or restricted-context errors
        }
    },

    /**
     * Restores the navigation history stack from sessionStorage if available.
     */
    restoreHistory() {
        try {
            const raw = sessionStorage.getItem(NAV_HISTORY_STORAGE_KEY);
            if (raw) {
                const parsed = JSON.parse(raw);
                if (Array.isArray(parsed)) {
                    this.history = parsed.filter(entry => entry && typeof entry.page === 'string');
                }
            }
        } catch (e) {
            this.history = [];
        }
    },

    /**
     * Converts a route name and parameter dictionary into a standard query string.
     * Supports subpage and deep-link parameters without server-side URL rewriting.
     * @param {string} pageName - The page identifier (e.g. 'details', 'playlist-details').
     * @param {Object} params - The parameter key-value pairs (e.g. { sub: 'playback', id: '123' }).
     * @returns {string} Serialized query string (e.g. '?page=details&type=movie&id=550').
     */
    buildQueryString(pageName, params = {}) {
        const queryParams = new URLSearchParams();
        queryParams.set('page', pageName || 'home');

        for (const [key, value] of Object.entries(params)) {
            if (value !== undefined && value !== null && value !== '' && key !== 'route' && !PRIVATE_ROUTE_FIELDS.has(key)) {
                queryParams.set(key, String(value));
            }
        }
        return `?${queryParams.toString()}`;
    },

    /**
     * Parses the current browser URL query parameters (or legacy hash) into route name and params.
     * @returns {{ page: string, params: Object }} Parsed route state.
     */
    parseCurrentUrl() {
        const search = window.location.search;
        if (search) {
            const queryParams = new URLSearchParams(search);
            const page = queryParams.get('page');
            if (page) {
                const params = Object.create(null);
                for (const [key, value] of queryParams.entries()) {
                    if (key !== 'page') {
                        params[key] = value;
                    }
                }
                return { page, params };
            }
        }

        // Legacy hash fallback (e.g. #settings)
        const hashRoute = window.location.hash ? window.location.hash.replace(/^#\/?/, '').split('?')[0] : '';
        if (hashRoute) {
            return { page: hashRoute, params: {} };
        }

        return { page: 'home', params: {} };
    },

    /**
     * Synchronizes browser URL bar with the active route and subpage parameters without reloading.
     * Safely no-ops on file:// environments (Android WebView / Tizen).
     * @param {string} pageName - The route name.
     * @param {Object} params - The route/subpage parameters.
     * @param {boolean} replace - Whether to replace the current history entry instead of pushing.
     */
    syncUrl(pageName, params = {}, replace = false) {
        if (window.location.protocol === 'file:' || !window.history || !window.history.pushState) return;

        const cleanParams = publicRouteParams(params);
        const newUrl = `${window.location.pathname}${this.buildQueryString(pageName, cleanParams)}`;
        const state = { page: pageName, params: cleanParams, routeHistory: this.history.map(entry => ({ ...entry, params: publicRouteParams(entry.params) })), hasPreviousRoute: !replace || Boolean(window.history.state?.hasPreviousRoute) };
        if (Object.keys(params).some(key => PRIVATE_ROUTE_FIELDS.has(key))) {
            const routeRef = ++routeRefCounter;
            privateRouteParams.set(routeRef, { ...params });
            if (privateRouteParams.size > MAX_NAV_HISTORY) privateRouteParams.delete(privateRouteParams.keys().next().value);
            state.routeRef = routeRef;
        }

        try {
            if (replace) {
                window.history.replaceState(state, '', newUrl);
            } else {
                window.history.pushState(state, '', newUrl);
            }
        } catch (e) {
            console.warn('Router.syncUrl failed:', e);
        }
    },

    /**
     * Updates subpage/tab query parameters for the currently active page without reloading it.
     * @param {Object} partialParams - Key-value pairs to merge into active route params (null/'' removes key).
     * @param {boolean} replace - Whether to replace history instead of pushing a new entry.
     */
    updateSubpageParams(partialParams = {}, replace = false) {
        if (!this.currentPage) return;
        const merged = { ...this.params };
        for (const [key, value] of Object.entries(partialParams)) {
            if (value === undefined || value === null || value === '') {
                delete merged[key];
            } else {
                merged[key] = String(value);
            }
        }
        this.params = merged;
        this.syncUrl(this.currentPage, merged, replace);
    },

    /**
     * Clears the HTML template cache and forces a clean reload of the currently active route.
     * Refreshes stylesheets and HTML templates without creating duplicate ES module instances.
     */
    reloadCurrentPage() {
        _htmlCache.clear();
        const activePage = this.currentPage || 'home';
        const activeParams = this.params || {};
        this.currentPage = null;
        this.isLoading = false;
        const stamp = Date.now();
        document.querySelectorAll('link[rel="stylesheet"][href^="css/"]').forEach(link => {
            const baseHref = link.getAttribute('href')?.split('?')[0];
            if (baseHref) link.setAttribute('href', `${baseHref}?v=${stamp}`);
        });
        this.loadPage(activePage, activeParams, false);
    },

    /**
     * Tears down the previously active page module and player hooks before unmounting its DOM.
     * Prevents capturing window listeners and active decoders from leaking across page transitions.
     */
    _teardownActivePage() {
        if (_activePageModule && typeof _activePageModule.destroy === 'function') {
            try {
                _activePageModule.destroy();
            } catch (destroyErr) {
                console.error('Error destroying active page module:', destroyErr);
            }
        }
        _activePageModule = null;

        if (typeof window.playerCleanups === 'function') {
            try { window.playerCleanups(); } catch (e) { console.error('Error in playerCleanups:', e); }
        }
        if (typeof window.tvPlayerCleanups === 'function') {
            try { window.tvPlayerCleanups(); } catch (e) { console.error('Error in tvPlayerCleanups:', e); }
        }
    },

    /**
     * Sequentially prefetches lightweight HTML page templates during browser idle slices.
     * Avoids eager bulk JS module parsing spikes on low-end Android TV hardware.
     * @param {string} activePage - Currently mounted route name to skip.
     */
    _scheduleIdleHtmlPrefetch(activePage) {
        const templateQueue = ['details', 'search', 'playlists', 'movies', 'series'].filter(p => p !== activePage && !_htmlCache.has(p));
        const scheduleStep = (fn) => {
            if (typeof window.requestIdleCallback === 'function') {
                window.requestIdleCallback(fn, { timeout: 3000 });
            } else {
                setTimeout(fn, 600);
            }
        };

        const prefetchNext = () => {
            const nextPage = templateQueue.shift();
            if (!nextPage) return;
            if (_htmlCache.has(nextPage)) {
                scheduleStep(prefetchNext);
                return;
            }
            fetch(`pages/${nextPage}.html?v=${PAGE_TEMPLATE_CACHE_VERSION}`)
                .then(res => (res.ok ? res.text() : null))
                .then(html => { if (html) _htmlCache.set(nextPage, html); })
                .catch(() => {})
                .finally(() => {
                    if (templateQueue.length > 0) scheduleStep(prefetchNext);
                });
        };

        setTimeout(() => scheduleStep(prefetchNext), 2000);
    },

    /**
     * Loads page HTML templates, JS controllers, and spatial navigation rules, updating viewport layout and sidebar display status.
     * Affects page loading state, route history stack, active sidebar visibility, mobile connectivity status, and focus target.
     * @param {string} pageName - The ID of the page to load.
     * @param {Object} params - Route parameter mapping.
     * @param {boolean} addToHistory - Whether to push the previous route onto the history stack.
     * @param {HTMLElement|string} targetFocus - Optional element/selector to focus after load.
     * @param {boolean} [isBackTransition=false] - Whether this navigation was triggered via back history.
     */
    async loadPage(pageName, params = {}, addToHistory = true, targetFocus = null, isBackTransition = false, restoreScrollTop = null) {
        if (this.isLoading) return; // Prevent double loading
        this._desktopLiveFallback = null; // Only the active native result may populate this one-shot state.
        if (pageName === 'livetv' && this.currentPage && this.currentPage !== 'livetv' && this.currentPage !== 'tv-player' &&
                this.currentPage !== 'player' && !isBackTransition && window.ElectronAPI?.openLive) {
            this.isLoading = true;
            let result;
            try {
                if (window.ElectronAPI.exportLibrary(JSON.stringify(LibraryTransfer.capture()))) {
                    result = await window.ElectronAPI.openLive();
                    if (result?.action === 'canonical-required') {
                        const { captureDesktopLiveGuide } = await import('../pages/livetv.js');
                        const guide = await captureDesktopLiveGuide();
                        result = guide ? await window.ElectronAPI.openLive({ ...guide, revision: result.revision }) : 'web';
                    }
                    LibraryTransfer.applyChanges();
                }
            } catch (failure) {
                console.warn('Native guide unavailable', failure.name);
            } finally {
                this.isLoading = false;
            }
            if (result === 'back') {
                if (this.currentPage === 'home') setTimeout(() => this.openCatalog(), 0);
                return;
            }
            if (result === 'settings') return this.loadPage('settings');
            if (result?.action === 'webLive') this._desktopLiveFallback = result;
        }
        this._temporaryViewClose?.();
        if (!VALID_ROUTES.has(pageName)) pageName = 'home';
        if (pageName === 'account' && window.matchMedia?.('(max-aspect-ratio: 1/1), (max-height: 500px) and (pointer: coarse), (max-width: 950px) and (max-height: 500px)').matches) {
            pageName = 'playlists';
        }
        const previousPage = this.currentPage;

        // Re-selecting the active rail item must not tear down the displayed carousel.
        if (this.currentPage === pageName && JSON.stringify(this.params) === JSON.stringify(params)) {
            if (isBackTransition) {
                this.resetFocus(targetFocus, restoreScrollTop);
            } else if (window.activeHeroSlider) {
                document.getElementById('main-view')?.scrollTo(0, 0);
                this.resetFocus(targetFocus);
            }
            return;
        }

        if (window.activeHeroSlider && typeof window.activeHeroSlider.destroy === 'function') {
            try {
                window.activeHeroSlider.destroy();
                window.activeHeroSlider = null;
            } catch (e) {
                console.error('Error destroying hero slider on page navigation:', e);
            }
        }

        // Save current page to history before navigating away
        if (addToHistory && this.currentPage) {
            const cleanPrevParams = { ...this.params };
            delete cleanPrevParams.route;
            const focus = captureRouteFocus();
            try {
                if (location.protocol !== 'file:' && window.history.state?.page === this.currentPage) {
                    window.history.replaceState({ ...window.history.state, focus }, '', window.location.href);
                }
            } catch { /* The internal route stack still retains focus on restricted WebViews. */ }
            this.history.push({
                page: this.currentPage,
                params: cleanPrevParams,
                focus
            });
            if (this.history.length > MAX_NAV_HISTORY) {
                this.history.shift();
            }
            this.saveHistory();
        }

        _loadGeneration++;
        const currentGen = _loadGeneration;

        if (_activeAbortController) {
            _activeAbortController.abort();
            _activeAbortController = null;
        }

        this.isLoading = true;
        this.params = params;

        // Unmount previous spatial nav page logic and active page controller safely prior to clearing view
        this._teardownActivePage();
        if (SpatialNav && SpatialNav.currentPageLogic && typeof SpatialNav.currentPageLogic.unmount === 'function') {
            try {
                SpatialNav.currentPageLogic.unmount();
            } catch (unmountErr) {
                console.error('Error unmounting spatial nav logic:', unmountErr);
            }
        }
        if (SpatialNav && typeof SpatialNav.setPageLogic === 'function') {
            SpatialNav.setPageLogic(null);
        }

        // Clear orphan back handlers registered by previous page
        if (SpatialNav && typeof SpatialNav.clearBackHandlers === 'function') {
            SpatialNav.clearBackHandlers();
            SpatialNav.resetFocusTraps();
        }

        // Reset lazy loader and DOM recycler observers/state to prevent memory leaks and detached node retention
        if (lazyLoader && typeof lazyLoader.reset === 'function') {
            lazyLoader.reset();
        }
        if (domRecycler && typeof domRecycler.reset === 'function') {
            domRecycler.reset();
        }

        const mainView = document.getElementById('main-view');
        if (!mainView) {
            console.error('Main view container not found');
            if (currentGen === _loadGeneration) {
                this.isLoading = false;
            }
            return;
        }

        // Show Loader
        const app = document.getElementById('app');
        if (app) {
            app.classList.remove('fullscreen-layout');
            if (pageName === 'login') {
                app.classList.add('fullscreen-layout');
            }
            // Toggle always-expanded sidebar class based on page
            const alwaysExpandedPages = ['search', 'playlists', 'settings', 'account'];
            const mobileNavigation = window.matchMedia?.('(max-aspect-ratio: 1/1), (max-height: 500px) and (pointer: coarse), (max-width: 950px) and (max-height: 500px)').matches;
            if (alwaysExpandedPages.includes(pageName) && !mobileNavigation) {
                app.classList.add('sidebar-always-expanded');
            } else {
                app.classList.remove('sidebar-always-expanded');
            }
        }

        // Explicitly hide sidebar for player pages to prevent DOM traversal/focus issues
        const sidebar = document.getElementById('sidebar-container');
        if (sidebar) {
            if (pageName === 'player' || pageName === 'tv-player' || pageName === 'login') {
                sidebar.style.display = 'none';
            } else {
                sidebar.style.display = '';
            }
        }

        const originalContent = mainView.innerHTML;
        mainView.innerHTML = `<div class="page-loader">${getLoaderHtml()}</div>`;

        try {
            console.log(`Loading page: ${pageName}`);

            // 1. Fetch HTML (use cache if available, otherwise fetch with timeout and abort signal)
            let html;
            if (_htmlCache.has(pageName)) {
                html = _htmlCache.get(pageName);
            } else {
                const controller = new AbortController();
                _activeAbortController = controller;
                const fetchPromise = fetch(`pages/${pageName}.html?v=${PAGE_TEMPLATE_CACHE_VERSION}`, { signal: controller.signal });

                let timeoutId;
                const timeoutPromise = new Promise((_, reject) => {
                    timeoutId = setTimeout(() => {
                        controller.abort();
                        reject(new Error('Request timed out'));
                    }, 10000);
                });

                try {
                    const response = await Promise.race([fetchPromise, timeoutPromise]);
                    if (!response.ok) {
                        throw new Error(`Failed to fetch page HTML: ${response.status} ${response.statusText}`);
                    }
                    html = await response.text();
                    _htmlCache.set(pageName, html);
                } finally {
                    clearTimeout(timeoutId);
                    if (_activeAbortController === controller) {
                        _activeAbortController = null;
                    }
                }
            }

            if (currentGen !== _loadGeneration) return;

            // Clear loader and set content
            mainView.innerHTML = html;
            mainView.scrollTop = 0;

            const isMobile = Boolean(this._shellController?.isMobileMode());
            const transitionDirection = _transitionCoordinator.resolveDirection(previousPage, pageName, isBackTransition);
            _transitionCoordinator.playTransition(mainView, transitionDirection, isMobile);
            if (this._shellController) {
                this._shellController.syncRoute(pageName);
            }

            // Apply translations immediately and synchronously to prevent visual glitching of default English texts
            try {
                if (window.i18n && typeof window.i18n.applyTranslations === 'function') {
                    window.i18n.applyTranslations(mainView);
                }
            } catch (i18nError) {
                console.error('Error applying translations immediately:', i18nError);
            }

            // 2. Load JS Module
            try {
                const isBrowsePage = ['home', 'movies', 'series'].includes(pageName);
                const modulePath = isBrowsePage ? '../pages/browse.js' : `../pages/${pageName}.js`;
                const module = await import(`${modulePath}?v=${PAGE_TEMPLATE_CACHE_VERSION}`);
                if (currentGen !== _loadGeneration) return;

                // 3. Initialize Page
                _activePageModule = module;
                if (module && module.init) {
                    const initParams = isBrowsePage ? { ...params, route: pageName } : params;
                    await module.init(initParams, { restoreFocus: Boolean(targetFocus) });
                } else {
                    console.warn(`No init function found for ${pageName}`);
                }
                if (currentGen !== _loadGeneration) return;

                // 4. Load Spatial Navigation Logic
                try {
                    const navModule = await import(`../../logic/spatial-nav/spatial-nav-${pageName}.js?v=${PAGE_TEMPLATE_CACHE_VERSION}`);
                    if (currentGen !== _loadGeneration) return;
                    const logicKey = `spatialNav${pageName.charAt(0).toUpperCase()}${pageName.slice(1).replace(/-([a-z])/g, (g) => g[1].toUpperCase())}`;
                    if (navModule && navModule[logicKey]) {
                        const rawController = navModule[logicKey] || navModule.default;
                        const controller = (typeof rawController === 'function') ? new rawController() : rawController;
                        SpatialNav.setPageLogic(controller);
                        if (controller && typeof controller.mount === 'function') {
                            try {
                                controller.mount(params);
                            } catch (mountErr) {
                                console.error(`Error mounting spatial nav logic for ${pageName}:`, mountErr);
                            }
                        }
                    } else {
                        SpatialNav.setPageLogic(null);
                    }
                } catch (navError) {
                    console.log(`No spatial nav logic for ${pageName}`);
                    if (currentGen !== _loadGeneration) return;
                    SpatialNav.setPageLogic(null);
                }
            } catch (moduleError) {
                console.error(`Error loading module for ${pageName}:`, moduleError);
                if (currentGen !== _loadGeneration) return;
            }

            // Signal Splash that HTML is rendered (only on first boot, skip on subsequent navigations)
            if (!_initialLoadComplete) {
                _initialLoadComplete = true;
                Splash.signalContentLoaded();
                this._scheduleIdleHtmlPrefetch(pageName);
            }

            // Re-translate only if the page controller injected untranslated dynamic markup
            if (!['home', 'movies', 'series'].includes(pageName)) {
                try {
                    if (window.i18n && typeof window.i18n.applyTranslations === 'function') {
                        window.i18n.applyTranslations(mainView);
                    }
                } catch (i18nError) {
                    console.error('Error applying translations:', i18nError);
                }
            }
            if (currentGen !== _loadGeneration) return;

            this.currentPage = pageName;
            if (pageName === 'livetv') window.kotlinLiveGuide?.activate();
            this.syncUrl(pageName, params, !addToHistory);

            // 4. Update active nav item
            this.updateActiveNavLink(pageName);
            if (Sidebar && typeof Sidebar.updateActiveLink === 'function') {
                Sidebar.updateActiveLink(pageName);
            }

            // 5. Reset Navigation Focus
            // The guide has already restored the actually played channel (possibly
            // different from the one used to open the player). A delayed generic
            // focusFirst may pick another virtual row after a resize/scroll.
            const restored = previousPage === 'tv-player' && pageName === 'livetv'
                ? mainView.querySelector('#channels-list .channel-list-item.focused') : null;
            this.resetFocus(restored || targetFocus, restoreScrollTop);
            if (pageName === 'settings') {
                const selector = catalogSettingsSelector(params.catalogTarget);
                if (selector) mainView.querySelector(selector)?.click();
            }

        } catch (error) {
            if (currentGen !== _loadGeneration) return;
            this._desktopLiveFallback = null;
            console.error(`Critical error loading page ${pageName}:`, error);

            // Restore original content or show error
            mainView.innerHTML = `
                <div class="error-page-container">
                    <h1 data-i18n="error.pageTitle">Error loading page</h1>
                    <p data-i18n="error.message">An unexpected error occurred.</p>
                    <div class="btn-group">
                        <button id="retry-page-btn" class="btn btn--primary focusable" data-i18n="error.retry">Retry</button>
                        <button id="home-page-btn" class="btn btn--secondary focusable" data-i18n="error.goHome">Go Home</button>
                    </div>
                </div>
            `;

            // Bind retry buttons
            setTimeout(() => {
                const retryBtn = document.getElementById('retry-page-btn');
                const homeBtn = document.getElementById('home-page-btn');

                if (retryBtn) {
                    retryBtn.onclick = () => {
                        this.isLoading = false; // Reset state before retry
                        this.loadPage(pageName, params);
                    };
                }
                if (homeBtn) {
                    homeBtn.onclick = () => {
                        this.isLoading = false;
                        this.loadPage('home');
                    };
                }

                if (window.i18n) window.i18n.applyTranslations(mainView);
                if (retryBtn && SpatialNav) SpatialNav.setFocus(retryBtn);
            }, 100);

            // Ensure Splash is dismissed if it encountered an error
            Splash.signalContentLoaded();

        } finally {
            if (currentGen === _loadGeneration) {
                this.isLoading = false;
                if (this._pendingBrowserRoute) {
                    const route = this._pendingBrowserRoute;
                    this._pendingBrowserRoute = null;
                    this._pendingBack = null;
                    this.restoreBrowserRoute(route);
                } else if (this._pendingBack) {
                    const back = this._pendingBack;
                    this._pendingBack = null;
                    this.goBack(back.page, back.params);
                } else if (pageName === 'home' && this.currentPage === 'home') {
                    void this.openCatalog();
                }
            }
        }
    },

    updateActiveNavLink(pageName) {
        try {
            document.querySelectorAll('.nav-item').forEach(link => {
                link.classList.remove('active');
                if (link.dataset.route === pageName) {
                    link.classList.add('active');
                }
            });
        } catch (navError) {
            console.error('Error updating navigation:', navError);
        }
    },

    /** Restores route focus while ignoring callbacks from previous routes or user input. */
    resetFocus(targetFocus = null, restoreScrollTop = null) {
        const generation = _loadGeneration;
        const focusVersion = SpatialNav.focusVersion;
        try {
            setTimeout(() => {
                if (generation !== _loadGeneration || focusVersion !== SpatialNav.focusVersion) return;
                if (Number.isFinite(restoreScrollTop)) document.getElementById('main-view')?.scrollTo(0, restoreScrollTop);
                // If we have a target focus element, use it
                if (targetFocus) {
                    const el = typeof targetFocus === 'string' ? document.querySelector(targetFocus) : targetFocus;
                    if (el && SpatialNav && typeof SpatialNav.isVisible === 'function' && SpatialNav.isVisible(el)) {
                        SpatialNav.setFocus(el);
                        return;
                    }
                }

                if (SpatialNav && typeof SpatialNav.focusFirst === 'function') {
                    SpatialNav.focusFirst();
                }
            }, 100);
        } catch (focusError) {
            console.error('Error setting initial focus:', focusError);
        }
    },

    /**
     * Navigates back to the previous page on the router stack or its hierarchy fallback route.
     * Plays a mobile pop transition when returning on compact layouts.
     *
     * @param {string|null} [fallbackPage=null] - Optional override destination when history is empty.
     * @param {Object} [fallbackParams={}] - Parameters for fallback destination.
     */
    goBack(fallbackPage = null, fallbackParams = {}) {
        if (this._temporaryViewClose) {
            this._temporaryViewClose();
            return;
        }
        if (this._browserBackPending) return;
        if (this.isLoading) {
            this._pendingBack = { page: fallbackPage, params: fallbackParams };
            return;
        }
        if (this.history.length > 0) {
            if (location.protocol !== 'file:' && window.history.state?.hasPreviousRoute && window.history.state?.routeHistory?.length === this.history.length) {
                this._browserBackPending = true;
                window.history.back();
                return;
            }
            const lastPage = this.history.pop();
            this.saveHistory();
            this.loadPage(lastPage.page, lastPage.params || {}, false, lastPage.focus?.selector, true, lastPage.focus?.scrollTop);
        } else {
            // No history (likely after direct deep-link boot)
            const fallback = fallbackPage
                ? { page: fallbackPage, params: fallbackParams }
                : this.getFallbackRoute(this.currentPage, this.params);
            if (fallback && fallback.page) {
                console.log(`No history, using fallback: ${fallback.page}`);
                this.loadPage(fallback.page, fallback.params || {}, false, null, true);
            } else if (this.currentPage !== 'home') {
                this.loadPage('home', {}, false, null, true);
            } else {
                console.log('Already on home and no history. App will not close.');
            }
        }
    },

    /** Synchronizes the internal route stack after a browser Back or Forward traversal. */
    restoreBrowserRoute(route) {
        this._browserBackPending = false;
        if (this.isLoading) {
            this._pendingBrowserRoute = route;
            return;
        }
        if (Array.isArray(route.routeHistory)) this.history = route.routeHistory.slice(-MAX_NAV_HISTORY);
        else if (this.history.length) this.history.pop();
        this.saveHistory();
        const params = privateRouteParams.get(route.routeRef) || route.params || {};
        const page = route.page === 'tv-player' && !params.url ? 'livetv' : route.page;
        this.loadPage(page, params, false, route.focus?.selector, true, route.focus?.scrollTop);
    },

    /**
     * Resolves a smart fallback route (including required IDs) when history is empty.
     * Ensures returning from player always lands on details for that item when possible.
     * @param {string} currentPage - The name of the active page.
     * @param {Object} [params] - Active route parameter mapping.
     * @returns {{ page: string, params: Object }} Target fallback route and parameters.
     */
    getFallbackRoute(currentPage, params = {}) {
        if (currentPage === 'settings' && window.matchMedia?.('(max-aspect-ratio: 1/1), (max-height: 500px) and (pointer: coarse), (max-width: 950px) and (max-height: 500px)').matches) {
            return { page: 'playlists', params: {} };
        }
        if (currentPage === 'login' && params.mode === 'reset') {
            return { page: 'login', params: { mode: 'signin', ...(params.returnTo === 'playlists' ? { returnTo: 'playlists' } : {}) } };
        }
        if (currentPage === 'player' && params && params.id && params.type) {
            return { page: 'details', params: { id: params.id, type: params.type } };
        }
        const page = this.getFallbackPage(currentPage, params);
        return { page, params: {} };
    },

    /**
     * Determines the appropriate fallback page name when there is no navigation history.
     * Maps the current page to its logical parent page in the app hierarchy.
     * @param {string} currentPage - The name of the active page.
     * @param {Object} [params] - Route parameter mapping.
     * @returns {string} The name of the fallback page.
     */
    getFallbackPage(currentPage, params) {
        const fallbacks = {
            'player': 'details',
            'tv-player': 'livetv',
            'details': 'home',
            'playlist-details': 'playlists',
            'playlists': 'home',
            'settings': 'home',
            'account': 'home',
            'login': 'account',
            'search': 'home',
            'movies': 'home',
            'series': 'home',
            'livetv': 'home'
        };

        return fallbacks[currentPage] || 'home';
    }
};
window.Router = Router;
