const DISMISS_SWIPE_THRESHOLD_PX = 110;

/**
 * MobileActionSheet
 * =================
 * Manages rounded bottom action sheets on mobile screens, adding drag-down-to-dismiss
 * gesture support matching IVIDS Music's vertical swipe threshold.
 */
export class MobileActionSheet {
    /**
     * Initializes swipe state tracking for mobile action-sheet dialogs.
     */
    constructor() {
        this._startY = 0;
        this._currentDeltaY = 0;
        this._activeDialog = null;
        this._activeModal = null;
        this._onDismiss = null;
        this._boundTouchStart = (e) => this._handleTouchStart(e);
        this._boundTouchMove = (e) => this._handleTouchMove(e);
        this._boundTouchEnd = () => this._handleTouchEnd();
    }

    /**
     * Binds vertical drag-to-dismiss touch handlers onto the sheet dialog surface.
     * Resets inline transform state cleanly before attaching listeners.
     *
     * @param {HTMLElement|null} modalEl - Root modal container (.modal--sheet).
     * @param {Function|null} [onDismiss=null] - Callback executed when swipe threshold is exceeded.
     */
    attach(modalEl, onDismiss = null) {
        this.detach();
        if (!modalEl) return;
        const dialog = modalEl.querySelector('.modal__dialog');
        if (!dialog) return;

        this._activeModal = modalEl;
        this._activeDialog = dialog;
        this._onDismiss = onDismiss;
        dialog.style.transform = '';
        dialog.addEventListener('touchstart', this._boundTouchStart, { passive: true });
        dialog.addEventListener('touchmove', this._boundTouchMove, { passive: false });
        dialog.addEventListener('touchend', this._boundTouchEnd, { passive: true });
        dialog.addEventListener('touchcancel', this._boundTouchEnd, { passive: true });
    }

    /**
     * Detaches active swipe handlers and resets any transient drag offsets on the dialog.
     */
    detach() {
        if (this._activeDialog) {
            this._activeDialog.removeEventListener('touchstart', this._boundTouchStart);
            this._activeDialog.removeEventListener('touchmove', this._boundTouchMove);
            this._activeDialog.removeEventListener('touchend', this._boundTouchEnd);
            this._activeDialog.removeEventListener('touchcancel', this._boundTouchEnd);
            this._activeDialog.style.transform = '';
            this._activeDialog.style.transition = '';
        }
        this._activeDialog = null;
        this._activeModal = null;
        this._onDismiss = null;
        this._currentDeltaY = 0;
    }

    /**
     * Captures the starting Y touch position only when scrolled to the top of the sheet body.
     *
     * @param {TouchEvent} event - Native touchstart event.
     */
    _handleTouchStart(event) {
        if (!event.touches || event.touches.length === 0) return;
        const body = this._activeDialog?.querySelector('.modal__body');
        if (body && body.scrollTop > 0) {
            this._startY = -1;
            return;
        }
        this._startY = event.touches[0].clientY;
        this._currentDeltaY = 0;
        if (this._activeDialog) {
            this._activeDialog.style.transition = 'none';
        }
    }

    /**
     * Translates the action sheet downward in response to downward vertical swipe motion.
     *
     * @param {TouchEvent} event - Native touchmove event.
     */
    _handleTouchMove(event) {
        if (this._startY < 0 || !event.touches || event.touches.length === 0 || !this._activeDialog) return;
        const deltaY = event.touches[0].clientY - this._startY;
        if (deltaY <= 0) return;
        event.preventDefault();
        this._currentDeltaY = deltaY;
        this._activeDialog.style.transform = `translateY(${deltaY}px)`;
    }

    /**
     * Dismisses the sheet when dragged past DISMISS_SWIPE_THRESHOLD_PX or snaps back cleanly.
     */
    _handleTouchEnd() {
        if (!this._activeDialog) return;
        this._activeDialog.style.transition = '';
        const shouldDismiss = this._currentDeltaY >= DISMISS_SWIPE_THRESHOLD_PX;
        const dismissFn = this._onDismiss;
        this._activeDialog.style.transform = '';
        this._currentDeltaY = 0;
        this._startY = -1;
        if (shouldDismiss && typeof dismissFn === 'function') {
            dismissFn();
        }
    }
}
