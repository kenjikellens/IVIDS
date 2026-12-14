import { Router } from '../router.js';

/**
 * PosterGridController - Event delegation controller for poster rails and media grids.
 * Replaces individual per-poster click closures with a single delegated listener per host container.
 */
export class PosterGridController {
    static _boundContainers = new WeakSet();

    /**
     * Binds a single delegated click handler to a poster rail or grid container if not already attached.
     * Uses _boundContainers WeakSet to stay idempotent across row re-renders and page updates.
     * @param {HTMLElement|null} container - The .media-rail or .media-grid--posters host container.
     */
    static bindContainer(container) {
        if (!container || this._boundContainers.has(container)) return;
        this._boundContainers.add(container);
        container.addEventListener('click', (event) => this.handleClick(event));
    }

    /**
     * Handles delegated clicks on poster cards and routes to the details view via Router.
     * Reads dataset.id and dataset.type from the nearest matching poster card element.
     * @param {MouseEvent} event - The bubbling click event inside a bound poster container.
     */
    static handleClick(event) {
        const target = event.target?.closest?.('.card--poster, .poster-wrapper');
        if (!target || target.classList.contains('is-skeleton') || target.classList.contains('has-error')) {
            return;
        }
        const id = target.dataset?.id;
        const type = target.dataset?.type;
        if (!id || !type) return;

        try {
            Router.loadPage('details', { id, type });
        } catch (navError) {
            console.error('PosterGridController: Error navigating to details:', navError);
        }
    }
}
