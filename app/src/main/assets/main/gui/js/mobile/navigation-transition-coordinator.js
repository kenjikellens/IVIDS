const MOBILE_ROOT_ROUTES = new Set(['home', 'movies', 'series', 'search', 'playlists']);
const TRANSITION_CLASSES = ['route-enter--push', 'route-enter--pop', 'route-enter--tab'];

/**
 * NavigationTransitionCoordinator
 * ===============================
 * Computes mobile route transition directions (push, pop, tab) mirroring IVIDS Music navigation
 * semantics and drives GPU-only viewport transition classes on route switches.
 */
export class NavigationTransitionCoordinator {
    /**
     * Initializes transition tracking on the primary viewport element.
     *
     * @param {HTMLElement|null} viewportEl - Main route viewport container (#main-view).
     */
    constructor(viewportEl = null) {
        this.viewportEl = viewportEl;
        this._cleanupTimer = null;
        this._onAnimEnd = null;
    }

    /**
     * Resolves whether a route change represents a forward push, back pop, or root tab crossfade.
     * Uses MOBILE_ROOT_ROUTES membership so root switches crossfade while detail/settings screens slide.
     *
     * @param {string|null} fromPage - Previous active route identifier.
     * @param {string} toPage - Destination route identifier.
     * @param {boolean} isBack - True when triggered by Router.goBack().
     * @returns {'push'|'pop'|'tab'|'none'} Resolved transition mode.
     */
    resolveDirection(fromPage, toPage, isBack = false) {
        if (!toPage || fromPage === toPage) return 'none';
        if (isBack) return 'pop';
        if (!fromPage) return 'tab';
        if (MOBILE_ROOT_ROUTES.has(toPage) && MOBILE_ROOT_ROUTES.has(fromPage)) {
            return 'tab';
        }
        if (MOBILE_ROOT_ROUTES.has(toPage) && !MOBILE_ROOT_ROUTES.has(fromPage)) {
            return 'tab';
        }
        return 'push';
    }

    /**
     * Plays the resolved transition animation on the viewport when compact mobile mode is active
     * and the user has not requested reduced motion.
     *
     * @param {HTMLElement|null} viewportEl - Target viewport element to animate.
     * @param {'push'|'pop'|'tab'|'none'} direction - Transition direction from resolveDirection().
     * @param {boolean} isMobile - Whether mobile chrome is currently active.
     */
    playTransition(viewportEl, direction, isMobile) {
        const target = viewportEl || this.viewportEl;
        if (!target || !isMobile || direction === 'none') return;
        if (window.matchMedia?.('(prefers-reduced-motion: reduce)').matches) return;

        this.clearTransition(target);
        const cls = `route-enter--${direction}`;
        void target.offsetWidth;
        target.classList.add(cls);

        const timeoutMs = direction === 'tab' ? 190 : 290;
        this._onAnimEnd = () => this.clearTransition(target);
        target.addEventListener('animationend', this._onAnimEnd, { once: true });
        this._cleanupTimer = setTimeout(() => this.clearTransition(target), timeoutMs);
    }

    /**
     * Removes any active route transition class and cancels pending fallback cleanup timers.
     *
     * @param {HTMLElement|null} viewportEl - Target viewport element to clean up.
     */
    clearTransition(viewportEl) {
        if (this._cleanupTimer) {
            clearTimeout(this._cleanupTimer);
            this._cleanupTimer = null;
        }
        const target = viewportEl || this.viewportEl;
        if (!target) return;
        if (this._onAnimEnd) {
            target.removeEventListener('animationend', this._onAnimEnd);
            this._onAnimEnd = null;
        }
        target.classList.remove(...TRANSITION_CLASSES);
    }
}
