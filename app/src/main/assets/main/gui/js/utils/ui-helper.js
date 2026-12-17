import { Api } from '../../../logic/api.js';
import { Router } from '../router.js';
import { createLoaderElement } from '../loader.js';
import { lazyLoader } from '../lazy-loader.js';
import { imageCache } from '../../../logic/image-cache.js';
import { domRecycler } from '../dom-recycler.js';
import { renderSkeletonRow, renderSkeletonErrorRow } from '../skeleton-renderer.js';
import { SpatialNav } from '../spatial-nav.js';
import { PosterGridController } from './poster-grid-controller.js';
import { MobileActionSheet } from '../mobile/mobile-action-sheet.js';


/**
 * Increments the global boot images loaded counter and signals the Splash screen when 12 items have loaded.
 * Affects the window.bootImagesLoadedCount state and potentially triggers Splash screen dismissal.
 */
function triggerBootImageLoaded() {
    if (window.bootImagesLoadedCount !== undefined) {
        window.bootImagesLoadedCount++;
        if (window.bootImagesLoadedCount >= 12) {
            import('../splash.js').then(({ Splash }) => {
                Splash.signalContentLoaded();
            }).catch(err => {
                console.error('Error importing Splash in triggerBootImageLoaded:', err);
            });
            delete window.bootImagesLoadedCount;
        }
    }
}

/**
 * Populates a content row with poster buttons, configures lazy loading, and runs DOM recycling.
 * It dynamically creates button/image elements in the specified container and links clicking them to page routing.
 * @param {string} elementId - The ID of the target row element.
 * @param {Array<Object>} items - List of content objects to render.
 * @param {string} [defaultType] - Default media type ('movie' or 'tv') if not present on the item.
 */
export function setupRow(elementId, items, defaultType = null) {
    try {
        const rowPosters = document.getElementById(elementId);
        if (!rowPosters) {
            return;
        }

        // Get existing skeleton or poster buttons
        const existingButtons = Array.from(rowPosters.querySelectorAll('.card--poster, .poster-wrapper'));

        // Compact the list before reusing skeletons so absent posters never leave empty slots.
        const posters = Array.isArray(items) ? items.filter(item => item?.poster_path) : [];
        const row = rowPosters.closest('.row');
        if (row) row.hidden = !posters.length;
        if (posters.length === 0) {
            rowPosters.replaceChildren();
            return;
        }

        // Create container if not already wrapped (idempotency check)
        try {
            let container = rowPosters.parentElement;
            if (container && !container.classList.contains('row-container')) {
                container = document.createElement('div');
                container.className = 'row-container';
                rowPosters.parentNode.insertBefore(container, rowPosters);
                container.appendChild(rowPosters);

                // Observe container for DOM recycling (pruning off-screen rows)
                domRecycler.observe(container);
            }
        } catch (containerError) {
            console.error('Error creating row container:', containerError);
        }

        PosterGridController.bindContainer(rowPosters);

        const options = { delegated: true, inline: row?.classList.contains('row--compact') };
        const fragment = document.createDocumentFragment();
        posters.forEach((item, index) => {
            try {
                const existingBtn = existingButtons[index] || null;
                const btn = createPosterElement(item, defaultType, 0, false, existingBtn, options);
                if (btn && !existingBtn) {
                    fragment.appendChild(btn);
                }
            } catch (itemError) {
                console.error('Error rendering poster item:', itemError);
            }
        });
        if (fragment.childNodes.length > 0) {
            rowPosters.appendChild(fragment);
        }

        // Remove any remaining skeletons if data count is smaller
        for (let i = posters.length; i < existingButtons.length; i++) {
            existingButtons[i].remove();
        }

        // Ensure newly created poster elements have tabindex
        SpatialNav.ensureTabindex(rowPosters);
    } catch (error) {
        console.error(`Error in setupRow for ${elementId}:`, error);
    }
}

/**
 * Registers lazy loaders for content rows and renders skeleton rows dynamically on intersection.
 * It manages the lifecycle of rendering skeletons, fetching actual content, and updating rows.
 * @param {Array<Object>} categories - List of category objects containing element id and fetcher function.
 * @param {string} [defaultType] - Default media type ('movie' or 'tv') passed down to setupRow.
 */
export function setupLazyLoadedRows(categories, defaultType = null) {
    categories.forEach(cat => {
        lazyLoader.register(cat.id, async () => {
            // Render the skeletons only when the row is about to load/fetch
            renderSkeletonRow(cat.id, 20, 'poster');
            return await cat.fetcher();
        }, (id, data, error) => {
            if (error) {
                renderSkeletonErrorRow(id, error);
            } else if (data) {
                setupRow(id, data, defaultType);
            } else {
                const el = document.getElementById(id);
                if (el) el.innerHTML = '';
            }
        });
    });

    // Run 3-Phase Progressive Preloading Pipeline
    requestAnimationFrame(() => {
        lazyLoader.runProgressivePipeline(categories);
    });
}

/**
 * Manages modal container lifecycle, portaling it to document.body, updating inline style attributes, 
 * applying activation transitions, and configuring spatial navigation focus traps.
 * @param {HTMLElement} modal - The modal container element to manage.
 * @param {HTMLElement} [focusTarget] - The element to focus initially when opening the modal.
 * @param {Function} [onClose] - Custom close handler callback to invoke when back button or tap-outside occurs.
 * @returns {Function} A cleanup function to safely close the modal, fade it out, and return it to its original DOM parent.
 */
export function manageModal(modal, focusTarget = null, onClose = null) {
    const originalParent = modal.parentElement;
    const triggerElement = document.querySelector('.focused');

    // Move to body to escape parent stacking context or overflow bounds
    document.body.appendChild(modal);

    // Ensure dialog ARIA semantics on opened modal overlays
    modal.setAttribute('role', 'dialog');
    modal.setAttribute('aria-modal', 'true');
    const modalTitle = modal.querySelector('.modal__title');
    if (modalTitle) {
        if (!modalTitle.id && modal.id) {
            modalTitle.id = `${modal.id}-title`;
        }
        if (modalTitle.id) {
            modal.setAttribute('aria-labelledby', modalTitle.id);
        }
    }

    // Clear any stale inline overrides and activate modal classes cleanly without !important
    modal.removeAttribute('hidden');
    modal.classList.remove('hidden');
    modal.style.removeProperty('display');
    modal.style.removeProperty('visibility');
    modal.style.removeProperty('opacity');
    modal.style.removeProperty('z-index');

    let modalBackHandler;
    let sheetController = modal.classList.contains('modal--sheet') ? new MobileActionSheet() : null;

    const handleOutsideClick = (e) => {
        if (e.target === modal) {
            if (onClose) {
                onClose();
            } else {
                closeModal();
            }
        }
    };
    modal.addEventListener('click', handleOutsideClick);

    /**
     * Closes the managed modal, detaches drag-to-dismiss mobile sheet listeners,
     * restores back-handler stack state, and returns focus cleanly.
     */
    const closeModal = () => {
        if (sheetController) {
            sheetController.detach();
            sheetController = null;
        }
        modal.removeEventListener('click', handleOutsideClick);
        if (modalBackHandler) {
            SpatialNav.popBackHandler(modalBackHandler);
            modalBackHandler = null;
        }
        modal.classList.remove('show', 'is-open');
        setTimeout(() => {
            modal.classList.remove('active', 'is-open');
            if (originalParent && originalParent.appendChild) {
                originalParent.appendChild(modal);
            }
        }, 300);
        SpatialNav.clearFocusTrap();
        if (triggerElement && SpatialNav.isVisible(triggerElement)) {
            SpatialNav.setFocus(triggerElement);
        } else {
            SpatialNav.refocus();
        }
    };

    if (sheetController) {
        sheetController.attach(modal, () => {
            if (onClose) {
                onClose();
            } else {
                closeModal();
            }
        });
    }

    modalBackHandler = () => {
        if (onClose) {
            onClose();
        } else {
            closeModal();
        }
        return true; // Handled
    };
    SpatialNav.pushBackHandler(modalBackHandler);

    modal.classList.add('is-open', 'active', 'show');
    SpatialNav.setFocusTrap(modal);
    if (focusTarget) {
        SpatialNav.setFocus(focusTarget);
        if (typeof focusTarget.focus === 'function') {
            focusTarget.focus();
        }
    } else {
        SpatialNav.focusFirst();
    }

    return closeModal;
}

/**
 * Creates or updates a focusable poster button element for a media item.
 * Centralizes markup generation between rows and grids using CSS loading states and optional delegated clicks.
 * @param {Object} item - Media content object.
 * @param {string} [defaultType] - Default media type ('movie' or 'tv').
 * @param {number} [sizeContainerWidth] - Width for recommended size calculation.
 * @param {boolean} [isWatched] - Whether to render a watched pill indicator.
 * @param {HTMLElement} [existingBtn] - Optional existing button element to recycle.
 * @param {Object} [options] - Delegate clicks to the rail or show a compact title alongside the poster.
 * @returns {HTMLElement} The created or recycled button element.
 */
export function createPosterElement(item, defaultType = null, sizeContainerWidth = 0, isWatched = false, existingBtn = null, options = {}) {
    if (!item.poster_path) return null;

    let btn = existingBtn;
    if (btn) {
        btn.innerHTML = '';
        btn.classList.remove('is-skeleton', 'is-loading');
        btn.classList.add('universal-onclick');
        btn.removeAttribute('aria-hidden');
    } else {
        btn = document.createElement('button');
        btn.type = 'button';
        btn.className = 'card card--poster card--interactive poster-wrapper focusable focusable-card universal-onclick';
    }

    const img = document.createElement('img');
    img.className = 'card__media poster';
    img.decoding = 'async';
    img.onload = () => {
        btn.classList.remove('is-loading');
        img.classList.add('is-loaded');
        triggerBootImageLoaded();
    };
    /** A failed poster still provides a readable, actionable title instead of broken-image chrome. */
    img.onerror = () => {
        if (img.parentNode !== btn) return;
        btn.classList.remove('is-loading');
        if (options.inline) {
            img.remove();
        } else {
            const fallback = document.createElement('span');
            fallback.className = 'card__title card__title--fallback';
            fallback.textContent = img.alt;
            img.replaceWith(fallback);
        }
        triggerBootImageLoaded();
    };

    const sizeKey = Api.getRecommendedPosterSize();
    const imageUrl = Api.getImageUrl(item.poster_path, sizeKey);

    // If the image is already in the blob cache, set src directly for instant rendering
    if (imageCache.has(imageUrl)) {
        img.src = imageCache.get(imageUrl);
        img.classList.add('is-loaded');
    } else {
        img.dataset.src = imageUrl;
        btn.classList.add('is-loading');
    }
    img.alt = item.title || item.name || window.i18n.t('details.unknownTitle');

    btn.appendChild(img);

    // Determine media type
    let type = item.media_type;
    if (!type || type === 'all') {
        if (defaultType) {
            type = defaultType;
        } else if (item.title) {
            type = 'movie';
        } else if (item.name) {
            type = 'tv';
        } else {
            type = 'movie';
        }
    }

    btn.dataset.id = item.id;
    btn.dataset.type = type;

    if (options.inline) {
        btn.classList.add('card--inline');
        const body = document.createElement('span');
        body.className = 'card__body';
        const title = document.createElement('span');
        title.className = 'card__title';
        title.textContent = img.alt;
        img.alt = '';
        const caption = document.createElement('span');
        caption.className = 'card__desc';
        caption.textContent = type === 'tv' && item.season != null && item.episode != null
            ? `${window.i18n.t('details.season')} ${item.season} · ${window.i18n.t('details.episode')} ${item.episode}`
            : window.i18n.t(type === 'tv' ? 'nav.series' : 'nav.movies');
        body.append(title, caption);
        btn.appendChild(body);
    }

    if (!options?.delegated) {
        btn.onclick = () => {
            try {
                Router.loadPage('details', { id: item.id, type: type });
            } catch (navError) {
                console.error('Error navigating to details:', navError);
            }
        };
    }

    if (isWatched) {
        const watched = document.createElement('div');
        watched.className = 'watched-pill';
        watched.textContent = window.i18n.t('search.watched');
        btn.appendChild(watched);
    }

    lazyLoader.observeItem(btn);
    return btn;
}

/**
 * Loads an image element with a centered SVG loader (.poster-loader) inside its container until decoding completes.
 * @param {HTMLImageElement} imgEl - Target image element.
 * @param {HTMLElement} containerEl - Parent container element with relative positioning.
 * @param {string} imageUrl - Network URL of the image to load.
 * @param {Function} [onFallback] - Optional callback invoked when the image fails to load.
 */
export function attachImageWithLoader(imgEl, containerEl, imageUrl, onFallback = null) {
    if (!imgEl) return;
    const host = containerEl || imgEl.parentElement;
    if (host) {
        host.querySelectorAll('.poster-loader').forEach(el => el.remove());
    }

    if (!imageUrl) {
        if (host) host.classList.remove('is-loading');
        if (typeof onFallback === 'function') onFallback();
        return;
    }

    if (imageCache.has(imageUrl)) {
        if (host) host.classList.remove('is-loading');
        imgEl.style.opacity = '1';
        imgEl.src = imageCache.get(imageUrl);
        return;
    }

    if (host) host.classList.add('is-loading');
    imgEl.style.opacity = '0';
    imgEl.style.transition = 'opacity 0.25s ease';

    const loader = createLoaderElement();
    loader.classList.add('poster-loader');
    if (host) host.appendChild(loader);

    let finished = false;
    const finalize = (ok) => {
        if (finished) return;
        finished = true;
        loader.remove();
        if (host) host.classList.remove('is-loading');
        if (ok) {
            imgEl.style.opacity = '1';
        } else if (typeof onFallback === 'function') {
            onFallback();
        }
    };

    imgEl.onload = () => finalize(true);
    imgEl.onerror = () => finalize(false);

    imageCache.getOrFetch(imageUrl).then(blobUrl => {
        imgEl.src = blobUrl || imageUrl;
        if (imgEl.complete && imgEl.naturalWidth > 0) {
            finalize(true);
        }
    }).catch(() => {
        imgEl.src = imageUrl;
    });
}

/**
 * Loads a CSS background-image on a target container while displaying a centered SVG loader (.poster-loader).
 * @param {HTMLElement} targetEl - Target element to receive background-image.
 * @param {string} imageUrl - Network URL of the background image.
 */
export function loadBackgroundWithLoader(targetEl, imageUrl) {
    if (!targetEl || !imageUrl) return;
    targetEl.querySelectorAll('.poster-loader').forEach(el => el.remove());

    if (imageCache.has(imageUrl)) {
        targetEl.style.backgroundImage = `url(${imageCache.get(imageUrl)})`;
        return;
    }

    const loader = createLoaderElement();
    loader.classList.add('poster-loader');
    targetEl.appendChild(loader);

    imageCache.getOrFetch(imageUrl).then(blobUrl => {
        const finalUrl = blobUrl || imageUrl;
        targetEl.style.backgroundImage = `url(${finalUrl})`;
        loader.remove();
    }).catch(() => {
        loader.remove();
    });
}

/**
 * Applies --primary-color, --primary-rgb, and WCAG-contrasted --primary-foreground tokens
 * to the target document root based on relative luminance.
 * @param {string} accentHex - Six-digit hex accent color (e.g. '#46d369').
 * @param {Document} [targetDoc=document] - Target document whose :root receives the theme variables.
 */
export function applyAccentColorTheme(accentHex, targetDoc = document) {
    if (!accentHex || !targetDoc?.documentElement) return;
    const hex = String(accentHex).replace('#', '').trim();
    if (!/^[0-9a-fA-F]{6}$/.test(hex)) return;
    const r = parseInt(hex.substring(0, 2), 16);
    const g = parseInt(hex.substring(2, 4), 16);
    const b = parseInt(hex.substring(4, 6), 16);
    const luminance = (0.299 * r + 0.587 * g + 0.114 * b) / 255;
    const foreground = luminance > 0.55 ? '#000000' : '#ffffff';
    const iconFilter = foreground === '#000000' ? 'brightness(0)' : 'brightness(0) invert(1)';
    const rootStyle = targetDoc.documentElement.style;
    rootStyle.setProperty('--primary-color', `#${hex}`);
    rootStyle.setProperty('--primary-rgb', `${r}, ${g}, ${b}`);
    rootStyle.setProperty('--primary-foreground', foreground);
    rootStyle.setProperty('--primary-icon-filter', iconFilter);
}
