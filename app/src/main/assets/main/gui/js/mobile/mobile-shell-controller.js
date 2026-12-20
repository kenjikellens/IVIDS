const MOBILE_MEDIA_QUERY = '(max-aspect-ratio: 1/1), (max-height: 500px) and (pointer: coarse), (max-width: 950px) and (max-height: 500px)';
const MOBILE_ROOT_PAGES = new Set(['home', 'movies', 'series', 'search', 'playlists']);
const FULLSCREEN_CHROME_HIDDEN_PAGES = new Set(['player', 'tv-player']);
const IME_OBSTRUCTION_THRESHOLD_PX = 140;

/**
 * MobileShellController
 * =====================
 * Synchronizes IVIDS Music-style mobile chrome state: sticky MobileTopHeader on subpages,
 * inline OfflineStatusStrip banner, and soft-keyboard (IME) bottom-bar auto-hiding.
 */
export class MobileShellController {
    /**
     * Binds controller references to the shell root and registers mobile state observers.
     *
     * @param {HTMLElement|null} shellEl - Root #app shell element.
     * @param {Function|null} [onBack=null] - Callback invoked when the top mobile Back arrow is pressed.
     * @param {Function|null} [onNavigate=null] - Callback invoked by top mobile Account/Settings shortcuts.
     */
    constructor(shellEl, onBack = null, onNavigate = null) {
        this.shellEl = shellEl;
        this.onBack = onBack;
        this.onNavigate = onNavigate;
        this.mediaQuery = typeof window !== 'undefined' && typeof window.matchMedia === 'function'
            ? window.matchMedia(MOBILE_MEDIA_QUERY)
            : null;
        this._baselineViewportHeight = typeof window !== 'undefined' ? window.innerHeight : 0;
        this._currentPage = 'home';
        this._stackDepth = 0;
        this._blurTimer = null;
        this._boundViewportHandler = () => this._syncImeState();
        this._boundFocusInHandler = (e) => this._handleFocusIn(e);
        this._boundFocusOutHandler = () => this._handleFocusOut();
        this._boundOnlineHandler = () => this.syncOfflineState(true);
        this._boundOfflineHandler = () => this.syncOfflineState(false);
        this._boundMediaHandler = () => this.refresh();
    }

    /**
     * Attaches viewport keyboard, connectivity, and media-query listeners and wires header buttons.
     */
    init() {
        if (!this.shellEl) return;

        const backBtn = document.getElementById('mobile-top-back-btn');
        if (backBtn) {
            backBtn.onclick = () => {
                if (typeof this.onBack === 'function') this.onBack();
            };
        }
        const settingsBtn = document.getElementById('mobile-header-settings-btn');
        if (settingsBtn) {
            settingsBtn.onclick = () => {
                if (typeof this.onNavigate === 'function') this.onNavigate('settings');
            };
        }
        const subpageSettingsBtn = document.getElementById('mobile-subpage-settings-btn');
        if (subpageSettingsBtn) {
            subpageSettingsBtn.onclick = () => {
                if (typeof this.onNavigate === 'function') this.onNavigate('settings');
            };
        }

        if (window.visualViewport) {
            window.visualViewport.addEventListener('resize', this._boundViewportHandler);
        }
        window.addEventListener('resize', this._boundViewportHandler);
        document.addEventListener('focusin', this._boundFocusInHandler);
        document.addEventListener('focusout', this._boundFocusOutHandler);
        window.addEventListener('online', this._boundOnlineHandler);
        window.addEventListener('offline', this._boundOfflineHandler);
        if (this.mediaQuery && typeof this.mediaQuery.addEventListener === 'function') {
            this.mediaQuery.addEventListener('change', this._boundMediaHandler);
        }

        this.syncOfflineState(typeof navigator === 'undefined' ? true : navigator.onLine !== false);
        this.refresh();
    }

    /**
     * Returns true when the current viewport matches mobile portrait or compact landscape bounds.
     *
     * @returns {boolean} True when mobile chrome rules apply.
     */
    isMobileMode() {
        return Boolean(this.mediaQuery && this.mediaQuery.matches);
    }

    /**
     * Updates top mobile header visibility and localized screen title based on the active route.
     * Shows the sticky Back header on subpages (details, playlists details, account, settings, login)
     * and the compact brand + Account/Settings bar on root discovery tabs.
     *
     * @param {string} pageName - Active route name.
     * @param {number} [stackDepth=0] - Current router history length.
     * @param {string} [explicitTitle=''] - Optional pre-resolved header title override.
     */
    syncRoute(pageName, stackDepth = 0, explicitTitle = '') {
        this._currentPage = pageName || 'home';
        this._stackDepth = stackDepth;
        if (!this.shellEl) return;

        const isMobile = this.isMobileMode();
        const isPlayer = FULLSCREEN_CHROME_HIDDEN_PAGES.has(this._currentPage);
        const isRootTab = MOBILE_ROOT_PAGES.has(this._currentPage);
        const showSubpageHeader = isMobile && !isPlayer && (!isRootTab || this._stackDepth > 0 && !isRootTab);
        const showRootUtilities = isMobile && !isPlayer && isRootTab;

        this.shellEl.classList.toggle('is-mobile-chrome', isMobile && !isPlayer);
        this.shellEl.classList.toggle('app-shell--mobile-subpage', showSubpageHeader);
        this.shellEl.classList.toggle('app-shell--mobile-root', showRootUtilities);

        const headerEl = document.getElementById('mobile-top-header');
        const titleEl = document.getElementById('mobile-top-header-title');
        const subpageGroup = document.getElementById('mobile-header-subpage-group');
        const rootGroup = document.getElementById('mobile-header-root-group');
        const subpageSettingsBtn = document.getElementById('mobile-subpage-settings-btn');

        if (headerEl) {
            headerEl.classList.toggle('hidden', !isMobile || isPlayer);
        }
        if (subpageGroup) {
            subpageGroup.classList.toggle('hidden', !showSubpageHeader);
        }
        if (rootGroup) {
            rootGroup.classList.toggle('hidden', !showRootUtilities);
            const isYou = this._currentPage === 'playlists';
            rootGroup.querySelector('.mobile-top-header__brand')?.classList.toggle('hidden', isYou);
            document.getElementById('mobile-header-you-title')?.classList.toggle('hidden', !isYou);
        }
        if (subpageSettingsBtn) {
            subpageSettingsBtn.classList.toggle('hidden', !(showSubpageHeader && this._currentPage === 'account'));
        }
        if (titleEl && showSubpageHeader) {
            titleEl.textContent = explicitTitle || this._resolveRouteTitle(this._currentPage);
        }
    }

    /**
     * Updates the inline mobile offline banner visibility when network connectivity changes.
     *
     * @param {boolean} isOnline - True when browser reports an active network connection.
     */
    syncOfflineState(isOnline) {
        const stripEl = document.getElementById('mobile-offline-strip');
        if (!stripEl) return;
        const shouldShow = this.isMobileMode() && !isOnline;
        stripEl.classList.toggle('hidden', !shouldShow);
    }

    /**
     * Refreshes mobile chrome classes after viewport breakpoint or orientation transitions.
     */
    refresh() {
        this.syncRoute(this._currentPage, this._stackDepth);
        this.syncOfflineState(typeof navigator === 'undefined' ? true : navigator.onLine !== false);
        this._syncImeState();
    }

    /**
     * Resolves a localized screen title for subpages displayed inside MobileTopHeader.
     *
     * @param {string} pageName - Active route identifier.
     * @returns {string} Human-readable header title.
     */
    _resolveRouteTitle(pageName) {
        const i18n = typeof window !== 'undefined' ? window.i18n : null;
        const label = (key, fallback) => {
            const val = i18n?.t(key);
            return val && val !== key ? val : fallback;
        };
        const map = {
            account: label('nav.account', 'Account'),
            settings: label('nav.settings', 'Settings'),
            login: label('account.signIn', 'Sign In'),
            'playlist-details': label('nav.playlists', 'Playlist'),
            details: label('details.title', '')
        };
        return map[pageName] || '';
    }

    /**
     * Marks mobile IME open immediately when a text input receives focus on compact screens.
     *
     * @param {FocusEvent} event - Document focusin event.
     */
    _handleFocusIn(event) {
        if (this._blurTimer) {
            clearTimeout(this._blurTimer);
            this._blurTimer = null;
        }
        if (!this.isMobileMode() || !this.shellEl) return;
        const target = event?.target;
        const isEditable = target && (target.tagName === 'INPUT' || target.tagName === 'TEXTAREA')
            && !target.readOnly && !target.disabled;
        if (isEditable && target.type !== 'checkbox' && target.type !== 'radio') {
            this.shellEl.classList.add('is-ime-open');
        }
    }

    /**
     * Restores the mobile bottom navigation bar smoothly after input focus leaves editable fields.
     */
    _handleFocusOut() {
        if (this._blurTimer) clearTimeout(this._blurTimer);
        this._blurTimer = setTimeout(() => {
            this._blurTimer = null;
            this._syncImeState();
        }, 90);
    }

    /**
     * Evaluates visualViewport height deltas and active input focus to toggle .is-ime-open cleanly.
     */
    _syncImeState() {
        if (!this.shellEl || !this.isMobileMode()) {
            this.shellEl?.classList.remove('is-ime-open');
            return;
        }
        const active = document.activeElement;
        const isEditableActive = Boolean(
            active && (active.tagName === 'INPUT' || active.tagName === 'TEXTAREA')
            && !active.readOnly && !active.disabled
            && active.type !== 'checkbox' && active.type !== 'radio'
        );
        const vvHeight = window.visualViewport ? window.visualViewport.height : window.innerHeight;
        if (window.innerHeight > this._baselineViewportHeight) {
            this._baselineViewportHeight = window.innerHeight;
        }
        const heightLost = (this._baselineViewportHeight - vvHeight) > IME_OBSTRUCTION_THRESHOLD_PX;
        this.shellEl.classList.toggle('is-ime-open', isEditableActive || heightLost);
    }

    /**
     * Detaches all global viewport, focus, and connectivity event listeners cleanly.
     */
    destroy() {
        if (this._blurTimer) {
            clearTimeout(this._blurTimer);
            this._blurTimer = null;
        }
        if (window.visualViewport) {
            window.visualViewport.removeEventListener('resize', this._boundViewportHandler);
        }
        window.removeEventListener('resize', this._boundViewportHandler);
        document.removeEventListener('focusin', this._boundFocusInHandler);
        document.removeEventListener('focusout', this._boundFocusOutHandler);
        window.removeEventListener('online', this._boundOnlineHandler);
        window.removeEventListener('offline', this._boundOfflineHandler);
        if (this.mediaQuery && typeof this.mediaQuery.removeEventListener === 'function') {
            this.mediaQuery.removeEventListener('change', this._boundMediaHandler);
        }
    }
}
