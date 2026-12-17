import { Api } from '../../logic/api.js';
import { Router } from '../js/router.js';
import { Splash } from './splash.js';
import { imageCache } from '../../logic/image-cache.js';
import { HERO_CONFIG } from '../../logic/constants.js';

/**
 * Timing configuration shared by the browse headers.
 */
const CONFIG = HERO_CONFIG;

/**
 * Helper class that sets up and manages the home/movies/series hero slider.
 * Handles backdrop transitions, slide controls, auto-play, and content fades.
 */
export class HeroSlider {
    /**
     * Constructs a HeroSlider instance.
     * @param {Array<Object>} items - Array of movie/series items to populate.
     * @param {Object} config - Configuration mapping container, title, description, and button IDs.
     */
    constructor(items, config) {
        // Destroy existing global slider if any to prevent memory leaks and interval conflicts
        if (window.activeHeroSlider && typeof window.activeHeroSlider.destroy === 'function') {
            try {
                window.activeHeroSlider.destroy();
            } catch (e) {
                console.error('Error destroying previous hero slider:', e);
            }
        }
        window.activeHeroSlider = this;

        this.items = Array.isArray(items) ? items.filter(item => item?.backdrop_path) : [];

        this.container = document.getElementById(config.containerId);
        this.titleEl = document.getElementById(config.titleId);
        this.descEl = document.getElementById(config.descId);
        this.playBtn = document.getElementById(config.playBtnId);
        this.metaEl = this.container?.querySelector('.text-meta');
        this.reducedMotion = window.matchMedia?.('(prefers-reduced-motion: reduce)').matches;

        this.currentIndex = 0;
        this.interval = null;
        this._fadeTimer = null;
        this.duration = CONFIG.DEFAULT_DURATION;
        this.isDestroyed = false;
        this.LOOKAHEAD_COUNT = 2;
        this._prefetchedIndices = new Set();

        if (!this.container || this.items.length === 0) {
            if (this.container) this.showUnavailable();
            Splash.signalContentLoaded();
            return;
        }

        this.init();
    }

    /** Replace a failed banner with one recoverable status, leaving cached rows accessible. */
    showUnavailable() {
        const status = document.createElement('div');
        status.className = 'empty-state empty-state--plain';
        const message = document.createElement('p');
        message.className = 'empty-state__text';
        message.dataset.i18n = navigator.onLine ? 'error.contentLoadFailed' : 'error.networkError';
        const retry = document.createElement('button');
        retry.type = 'button';
        retry.className = 'btn btn--secondary focusable universal-onclick';
        retry.dataset.i18n = 'error.retry';
        retry.onclick = () => Router.reloadCurrentPage();
        status.append(message, retry);
        window.i18n.applyTranslations(status);
        this.container.replaceChildren(status);
        this.container.classList.add('is-empty');
    }

    /**
     * Loads the backdrop image for a slide element and caches it in imageCache.
     * @param {number} slideIndex - Index of slide in this.items.
     * @param {boolean} [applyStyle=false] - Whether to set backgroundImage directly on the slide DOM node.
     */
    loadSlideBackdrop(slideIndex, applyStyle = false) {
        if (slideIndex < 0 || slideIndex >= this.items.length) return;
        const item = this.items[slideIndex];
        if (!item || !item.backdrop_path) return;

        const slide = this.track?.children[slideIndex];
        if (!slide || slide.dataset.loaded === 'true') return;
        const url = slide.dataset.src;
        if (!applyStyle && this._prefetchedIndices.has(slideIndex)) return;
        this._prefetchedIndices.add(slideIndex);

        // A prefetch warms the shared cache. Only a slide actually shown needs a texture.
        imageCache.getOrFetch(url).then(cachedUrl => {
            if (this.isDestroyed || !applyStyle || slideIndex !== this.currentIndex) return;
            slide.style.backgroundImage = `url("${cachedUrl || url}")`;
            slide.dataset.loaded = 'true';
        }).catch(() => {
            if (!this.isDestroyed && applyStyle && slideIndex === this.currentIndex) {
                slide.style.backgroundImage = `url("${url}")`;
            }
        }).finally(() => {
            if (!this.isDestroyed && applyStyle) this.container.querySelector('.hero-loader')?.classList.add('hidden');
        });
    }

    /**
     * Preloads the upcoming LOOKAHEAD_COUNT slides ahead of the current active index.
     * Ensures smooth transitions without downloading all slides at once.
     * @param {number} currentIndex - Current active slide index.
     */
    preloadLookahead(currentIndex) {
        const total = this.items.length;
        if (total <= 1) return;

        for (let offset = 1; offset <= this.LOOKAHEAD_COUNT; offset++) {
            const lookaheadIndex = (currentIndex + offset) % total;
            this.loadSlideBackdrop(lookaheadIndex, false);
        }
    }

    /**
     * Initializes the slider layout, constructs the background track/slide elements,
     * builds the slide controls, sets up event listeners, and starts auto-play.
     */
    init() {
        // Create the artwork track behind the content.
        this.track = document.createElement('div');
        this.track.className = 'hero-slides-track';

        // Choose a sharp source for the banner, capped at 1280px and respecting Data Saver.
        const backdropSize = Api.getRecommendedSizeForContainer(this.container.clientWidth, true);
        this.items.forEach((item, idx) => {
            const slide = document.createElement('div');
            slide.className = idx === 0 ? 'hero-slide active' : 'hero-slide';
            const imageUrl = Api.getImageUrl(item.backdrop_path, backdropSize === 'original' ? Api.BACKDROP_SIZE : backdropSize);
            slide.dataset.src = imageUrl;
            slide.dataset.loaded = 'false';
            this.track.appendChild(slide);
        });

        // Prepend track behind overlay and content
        this.container.insertBefore(this.track, this.container.firstChild);

        // Use the same render path for boot and subsequent artwork loads.
        if (this.items.length > 1) this.createControls();
        this.render(this.currentIndex, true);

        // Pause auto-play when the hero is scrolled offscreen.
        this.isPausedOffscreen = false;
        if ('IntersectionObserver' in window && this.container) {
            this.visibilityObserver = new IntersectionObserver((entries) => {
                entries.forEach(entry => {
                    this.isPausedOffscreen = !entry.isIntersecting;
                });
            }, { threshold: 0.05 });
            this.visibilityObserver.observe(this.container);
        }

        // Respect reduced motion without taking away manual browsing.
        if (!this.reducedMotion) this.startAutoPlay();
        this.updateControls();

        /** Record both coordinates so a vertical page scroll cannot change the movie. */
        this.onTouchStart = event => {
            this.touchStart = event.touches.length === 1 ? event.touches[0] : null;
        };
        /** Require a deliberate horizontal swipe and give the new selection a full viewing interval. */
        this.onTouchEnd = event => {
            const start = this.touchStart;
            this.touchStart = null;
            if (!start || event.touches.length || !event.changedTouches.length) return;
            const end = event.changedTouches[0];
            const dx = start.clientX - end.clientX;
            const dy = start.clientY - end.clientY;
            if (Math.abs(dx) > Math.max(50, Math.abs(dy) * 1.3)) {
                this.step(dx > 0 ? 1 : -1);
            }
        };
        this.container.addEventListener('touchstart', this.onTouchStart, { passive: true });
        this.container.addEventListener('touchend', this.onTouchEnd, { passive: true });
    }

    /** Mount shared, remote-friendly slide controls outside the fading text. */
    createControls() {
        this.controls = document.createElement('div');
        this.controls.className = 'btn-group btn-group--carousel';
        this.controls.innerHTML = `
            <span aria-hidden="true"><b></b><progress></progress>${String(this.items.length).padStart(2, '0')}</span>
            <button type="button" class="btn btn--secondary btn--circle-md focusable universal-onclick" data-step="-1">
                <img class="btn__icon" alt="" src="images/arrow.svg">
            </button>
            <button type="button" class="btn btn--secondary btn--circle-md focusable universal-onclick" data-step="0">
                <img class="btn__icon" alt="" src="images/pause.svg">
            </button>
            <button type="button" class="btn btn--secondary btn--circle-md focusable universal-onclick" data-step="1">
                <img class="btn__icon" alt="" src="images/arrow.svg">
            </button>`;
        this.controls.querySelector('progress').max = this.items.length;
        this.controls.addEventListener('click', event => {
            const button = event.target.closest('button');
            if (!button) return;
            const step = Number(button.dataset.step);
            if (step) {
                this.step(step);
            } else {
                if (this.interval) this.stopAutoPlay();
                else this.startAutoPlay();
                this.updateControls();
            }
        });
        this.container.appendChild(this.controls);
    }

    /** Describe the previous and next choices by title, even when several share a name. */
    updateControls() {
        if (!this.controls) return;
        const total = this.items.length;
        this.controls.querySelector('b').textContent = String(this.currentIndex + 1).padStart(2, '0');
        this.controls.querySelector('progress').value = this.currentIndex + 1;
        this.controls.querySelectorAll('button').forEach(button => {
            const delta = Number(button.dataset.step);
            const index = (this.currentIndex + delta + total) % total;
            const item = this.items[index];
            if (delta) {
                button.title = `${index + 1} / ${total} · ${item.title || item.name || window.i18n.t('details.unknownTitle')}`;
            } else {
                button.title = window.i18n.t(this.interval ? 'player.pause' : 'player.play');
                button.querySelector('img').src = this.interval ? 'images/pause.svg' : 'images/play.svg';
            }
            button.setAttribute('aria-label', button.title);
        });
    }

    /** Step from an explicit click or swipe without changing the viewer's pause preference. */
    step(delta) {
        if (this.items.length < 2 || this.isDestroyed) return;
        this.goTo((this.currentIndex + delta + this.items.length) % this.items.length);
        if (this.interval) this.startAutoPlay();
    }

    /** Show localized type, valid year and score directly from the catalog response. */
    updateMetadata(item, type) {
        if (!this.metaEl) return;
        const kind = document.createElement('span');
        kind.dataset.type = type;
        kind.dataset.i18n = type === 'tv' ? 'nav.series' : 'nav.movies';
        kind.textContent = window.i18n.t(kind.dataset.i18n);
        this.metaEl.replaceChildren(kind);

        const year = (item.release_date || item.first_air_date || '').slice(0, 4);
        if (/^\d{4}$/.test(year)) {
            const date = document.createElement('span');
            date.textContent = year;
            this.metaEl.appendChild(date);
        }
        const rating = Number(item.vote_average);
        if (rating > 0 && rating <= 10) {
            const score = document.createElement('span');
            const star = document.createElement('img');
            star.alt = '';
            star.src = 'images/star-filled.svg';
            score.append(star, rating.toLocaleString(window.i18n.currentLanguage, { minimumFractionDigits: 1, maximumFractionDigits: 1 }));
            this.metaEl.appendChild(score);
        }
    }

    /**
     * Renders the hero slide at the specified index, shifting the background and updating title/description elements.
     * This method directly modifies the DOM content of the hero section and manages the fade transition state.
     * Also lazy loads the current slide's backdrop and pre-fetches the next slide's backdrop.
     * @param {number} index - Index of slide to render.
     * @param {boolean} [isInitial=false] - True if this is the first render, skipping animation.
     */
    render(index, isInitial = false) {
        if (this.isDestroyed) return;

        const item = this.items[index];
        if (!item) return;

        const slides = this.track ? this.track.querySelectorAll('.hero-slide') : [];

        // Ensure current slide backdrop is populated before active transition
        this.loadSlideBackdrop(index, true);

        // Toggle active class across slides to trigger smooth CSS opacity cross-fade
        slides.forEach((slide, idx) => {
            if (idx === index) {
                slide.classList.add('active');
            } else {
                slide.classList.remove('active');
            }
        });

        // Preload upcoming lookahead buffer (next 2 slides ahead)
        this.preloadLookahead(index);

        // Release distant backdrop textures on low-RAM/TV devices outside the ±lookahead window
        if (typeof Api !== 'undefined' && typeof Api.isTV === 'function' && Api.isTV()) {
            const total = slides.length;
            slides.forEach((slide, idx) => {
                const dist = Math.min(Math.abs(idx - index), total - Math.abs(idx - index));
                if (dist > this.LOOKAHEAD_COUNT && slide.style.backgroundImage) {
                    slide.style.backgroundImage = '';
                    slide.dataset.loaded = 'false';
                }
            });
        }

        this.updateControls();
        const content = this.container.querySelector('.hero-content');
        if (this._fadeTimer) clearTimeout(this._fadeTimer);

        /** Keep the title, synopsis and navigation destination in sync during slide changes. */
        const showContent = () => {
            this._fadeTimer = null;
            if (this.isDestroyed) return;
            const type = item.media_type || (item.name ? 'tv' : 'movie');
            this.updateMetadata(item, type);
            if (this.titleEl) this.titleEl.textContent = item.title || item.name || window.i18n.t('details.unknownTitle');
            if (this.descEl) {
                const description = (item.overview || '').trim();
                this.descEl.textContent = description;
                this.descEl.classList.toggle('hidden', !description);
            }
            if (this.playBtn) this.playBtn.onclick = () => Router.loadPage('details', { id: item.id, type });
            content?.classList.remove('transitioning');
        };

        if (isInitial || this.reducedMotion) {
            showContent();
        } else {
            content?.classList.add('transitioning');
            this._fadeTimer = setTimeout(showContent, CONFIG.FADE_TRANSITION_TIMEOUT);
        }
    }

    /**
     * Triggers auto-play interval to cycle through slides automatically.
     */
    startAutoPlay() {
        this.stopAutoPlay();
        if (this.isDestroyed || this.items.length < 2) return;
        this.interval = setInterval(() => {
            if (!document.hidden && !this.isPausedOffscreen && !document.querySelector('.modal.is-open')) this.next();
        }, this.duration);
    }

    /**
     * Stops the auto-play timer.
     */
    stopAutoPlay() {
        if (this.interval) {
            clearInterval(this.interval);
            this.interval = null;
        }
    }

    /**
     * Cycles to the next slide in sequence if slider is active and visible in the viewport.
     * Skips DOM updates and image transitions when scrolled off-screen.
     */
    next() {
        if (this.isDestroyed || this.isPausedOffscreen) return;
        this.currentIndex = (this.currentIndex + 1) % this.items.length;
        this.render(this.currentIndex);
    }

    /**
     * Cycles to the previous slide in sequence and updates the DOM elements.
     */
    prev() {
        if (this.isDestroyed) return;
        this.currentIndex = (this.currentIndex - 1 + this.items.length) % this.items.length;
        this.render(this.currentIndex);
    }

    /**
     * Manually navigates to a specific slide index.
     * @param {number} index - Target slide index.
     */
    goTo(index) {
        if (this.isDestroyed || !this.items[index]) return;
        this.currentIndex = index;
        this.render(this.currentIndex, true);
    }

    /**
     * Releases timers, disconnects visibility observers, cleans up event listeners, and marks slider as destroyed.
     */
    destroy() {
        this.isDestroyed = true;
        this.stopAutoPlay();
        if (this._fadeTimer) {
            clearTimeout(this._fadeTimer);
            this._fadeTimer = null;
        }
        
        if (this.visibilityObserver) {
            this.visibilityObserver.disconnect();
            this.visibilityObserver = null;
        }

        this.container?.removeEventListener('touchstart', this.onTouchStart);
        this.container?.removeEventListener('touchend', this.onTouchEnd);
        this.track?.remove();
        this.controls?.remove();
    }
}
