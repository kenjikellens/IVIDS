const MOBILE_MEDIA_QUERY = '(max-aspect-ratio: 1/1), (max-height: 500px) and (pointer: coarse), (max-width: 950px) and (max-height: 500px)';
const FULLSCREEN_CHROME_HIDDEN_PAGES = new Set(['player', 'tv-player']);
const IME_OBSTRUCTION_THRESHOLD_PX = 140;

/**
 * MobileShellController
 * =====================
 * Synchronizes mobile connectivity and soft-keyboard (IME) bottom-bar auto-hiding.
 */
export class MobileShellController {
    /**
     * Binds controller references to the shell root and registers mobile state observers.
     *
     * @param {HTMLElement|null} shellEl - Root #app shell element.
     */
    constructor(shellEl) {
        this.shellEl = shellEl;
        this.mediaQuery = typeof window !== 'undefined' && typeof window.matchMedia === 'function'
            ? window.matchMedia(MOBILE_MEDIA_QUERY)
            : null;
        this._baselineViewportHeight = typeof window !== 'undefined' ? window.innerHeight : 0;
        this._currentPage = 'home';
        this._blurTimer = null;
        this._boundViewportHandler = () => this._syncImeState();
        this._boundFocusInHandler = (e) => this._handleFocusIn(e);
        this._boundFocusOutHandler = () => this._handleFocusOut();
        this._boundOnlineHandler = () => this.syncOfflineState(true);
        this._boundOfflineHandler = () => this.syncOfflineState(false);
        this._boundMediaHandler = () => this.refresh();
    }

    /**
     * Attaches viewport keyboard, connectivity, and media-query listeners.
     */
    init() {
        if (!this.shellEl) return;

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

    /** Synchronizes mobile connectivity status for the active route. */
    syncRoute(pageName) {
        this._currentPage = pageName || 'home';
        this.syncOfflineState(typeof navigator === 'undefined' ? true : navigator.onLine !== false);
    }

    /**
     * Updates the inline mobile offline banner visibility when network connectivity changes.
     *
     * @param {boolean} isOnline - True when browser reports an active network connection.
     */
    syncOfflineState(isOnline) {
        const stripEl = document.getElementById('mobile-offline-strip');
        if (!stripEl) return;
        const shouldShow = this.isMobileMode() && !isOnline && !FULLSCREEN_CHROME_HIDDEN_PAGES.has(this._currentPage);
        stripEl.classList.toggle('hidden', !shouldShow);
    }

    /**
     * Refreshes mobile chrome classes after viewport breakpoint or orientation transitions.
     */
    refresh() {
        this.syncOfflineState(typeof navigator === 'undefined' ? true : navigator.onLine !== false);
        this._syncImeState();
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
