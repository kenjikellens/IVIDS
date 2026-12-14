import { Api } from '../../logic/api.js';
import { Router } from '../js/router.js';
import { Splash } from './splash.js';
import { imageCache } from '../../logic/image-cache.js';
import { HERO_CONFIG } from '../../logic/constants.js';

/**
 * Default configuration parameters for Hero Slider rendering, transitions, and truncation.
 */
const CONFIG = HERO_CONFIG;

/**
 * Helper class that sets up and manages the home/movies/series hero slider.
 * Handles background sliding transition tracks, indicator dots, auto-play, and content fades.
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

        // Filter out items without backdrop_path
        this.items = items.filter(item => item.backdrop_path);
        this.config = config;

        this.container = document.getElementById(config.containerId);
        this.titleEl = document.getElementById(config.titleId);
        this.descEl = document.getElementById(config.descId);
        this.playBtn = document.getElementById(config.playBtnId);
        this.detailsBtn = document.getElementById(config.detailsBtnId);

        this.currentIndex = 0;
        this.interval = null;
        this._fadeTimer = null;
        this.duration = CONFIG.DEFAULT_DURATION;
        this.isDestroyed = false;
        this.LOOKAHEAD_COUNT = 2;
        this._prefetchedIndices = new Set();

        if (!this.container || this.items.length === 0) {
            console.warn('HeroSlider: Container not found or no items with backdrops.');
            return;
        }

        this.init();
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

        const slides = this.track ? this.track.querySelectorAll('.hero-slide') : [];
        const slide = slides[slideIndex];
        if (!slide) return;

        const imageUrl = slide.dataset.src;
        if (!imageUrl) return;

        if (applyStyle) {
            if (imageCache.has(imageUrl)) {
                const cachedUrl = imageCache.get(imageUrl);
                slide.style.backgroundImage = `linear-gradient(to right, rgba(5,5,5,0.7), rgba(5,5,5,0)), url(${cachedUrl})`;
                slide.dataset.loaded = 'true';
                if (slideIndex === 0 && this.container) {
                    const loader = this.container.querySelector('.loader-center-container');
                    if (loader) loader.style.display = 'none';
                }
            } else {
                imageCache.getOrFetch(imageUrl).then((blobUrl) => {
                    const finalUrl = blobUrl || imageUrl;
                    slide.style.backgroundImage = `linear-gradient(to right, rgba(5,5,5,0.7), rgba(5,5,5,0)), url(${finalUrl})`;
                    slide.dataset.loaded = 'true';
                    if (slideIndex === 0 && this.container) {
                        const loader = this.container.querySelector('.loader-center-container');
                        if (loader) loader.style.display = 'none';
                    }
                }).catch(() => {
                    slide.style.backgroundImage = `linear-gradient(to right, rgba(5,5,5,0.7), rgba(5,5,5,0)), url(${imageUrl})`;
                    if (slideIndex === 0 && this.container) {
                        const loader = this.container.querySelector('.loader-center-container');
                        if (loader) loader.style.display = 'none';
                    }
                });
            }
        }

        if (!this._prefetchedIndices.has(slideIndex)) {
            this._prefetchedIndices.add(slideIndex);
            if (!imageCache.has(imageUrl)) {
                imageCache.getOrFetch(imageUrl).then(() => {
                    if (applyStyle && slide) {
                        const cachedUrl = imageCache.get(imageUrl);
                        if (cachedUrl) {
                            slide.style.backgroundImage = `linear-gradient(to right, rgba(5,5,5,0.7), rgba(5,5,5,0)), url(${cachedUrl})`;
                        }
                    }
                }).catch(err => console.warn('Hero backdrop prefetch failed:', err));
            }
        }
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
     * builds indicator dots, sets up event listeners, and starts auto-play.
     */
    init() {
        // 1. Create slides track
        this.track = document.createElement('div');
        this.track.className = 'hero-slides-track';

        // 2. Add slide backdrop elements (without eager bulk download of all items)
        const backdropSize = Api.getRecommendedBackdropSize();
        this.items.forEach((item, idx) => {
            const slide = document.createElement('div');
            slide.className = idx === 0 ? 'hero-slide active' : 'hero-slide';
            const imageUrl = Api.getImageUrl(item.backdrop_path, backdropSize);
            slide.dataset.src = imageUrl;
            slide.dataset.loaded = 'false';
            this.track.appendChild(slide);
        });

        // Prepend track behind overlay and content
        this.container.insertBefore(this.track, this.container.firstChild);

        // Load slide 0 immediately and prefetch next 2 slides (lookahead window)
        this.loadSlideBackdrop(0, true);
        this.preloadLookahead(0);

        // Hide initial loader if present
        const loader = this.container.querySelector('.loader-center-container');
        if (loader && imageCache.has(this.items[0] ? Api.getImageUrl(this.items[0].backdrop_path, backdropSize) : '')) loader.style.display = 'none';

        // 4. Initial render to set text content
        this.render(this.currentIndex, true);

        // 5. Setup visibility observer to pause auto-play when hero is scrolled offscreen
        this.isPausedOffscreen = false;
        if ('IntersectionObserver' in window && this.container) {
            this.visibilityObserver = new IntersectionObserver((entries) => {
                entries.forEach(entry => {
                    this.isPausedOffscreen = !entry.isIntersecting;
                });
            }, { threshold: 0.05 });
            this.visibilityObserver.observe(this.container);
        }

        // 6. Start auto-play (every 6 seconds)
        this.startAutoPlay();

        // 7. Add swipe handlers for mobile devices
        this.touchStartX = 0;
        this.touchEndX = 0;
        this.onTouchStart = (e) => {
            this.touchStartX = e.touches[0].clientX;
        };
        this.onTouchMove = (e) => {
            this.touchEndX = e.touches[0].clientX;
        };
        this.onTouchEnd = () => {
            if (!this.touchStartX || !this.touchEndX) return;
            const diffX = this.touchStartX - this.touchEndX;
            const minSwipeDistance = 50; // Minimum px to count as swipe

            if (Math.abs(diffX) > minSwipeDistance) {
                if (diffX > 0) {
                    this.next(); // Swiped left -> Next slide
                } else {
                    this.prev(); // Swiped right -> Previous slide
                }
            }

            // Reset touch coordinates
            this.touchStartX = 0;
            this.touchEndX = 0;
        };

        this.container.addEventListener('touchstart', this.onTouchStart, { passive: true });
        this.container.addEventListener('touchmove', this.onTouchMove, { passive: true });
        this.container.addEventListener('touchend', this.onTouchEnd);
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

        // Highlight matching circular dot indicator
        if (this.indicatorsContainer) {
            const dots = this.indicatorsContainer.querySelectorAll('.hero-indicator-dot');
            dots.forEach((dot, idx) => {
                if (idx === index) {
                    dot.classList.add('active');
                } else {
                    dot.classList.remove('active');
                }
            });
        }

        // Get content box text parent
        const content = this.container ? this.container.querySelector('.hero-content') : null;

        if (isInitial) {
            // Initial render - set text content instantly without fade out
            if (this.titleEl) this.titleEl.textContent = item.title || item.name;
            const cleanDesc = (item.overview || '').trim();
            if (this.descEl) {
                this.descEl.textContent = cleanDesc ? this.truncate(cleanDesc, CONFIG.TRUNCATE_LIMIT) : '';
                this.descEl.classList.toggle('hidden', !cleanDesc);
            }
            this.updateButtonHandlers(item);
        } else {
            // Subsequent transitions - fade out content, change text, fade in
            if (content) content.classList.add('transitioning');
            if (this._fadeTimer) {
                clearTimeout(this._fadeTimer);
                this._fadeTimer = null;
            }

            this._fadeTimer = setTimeout(() => {
                this._fadeTimer = null;
                if (this.isDestroyed) return;

                if (this.titleEl) this.titleEl.textContent = item.title || item.name;
                const cleanDesc = (item.overview || '').trim();
            if (this.descEl) {
                this.descEl.textContent = cleanDesc ? this.truncate(cleanDesc, CONFIG.TRUNCATE_LIMIT) : '';
                this.descEl.classList.toggle('hidden', !cleanDesc);
            }
                this.updateButtonHandlers(item);

                if (content) content.classList.remove('transitioning');
            }, CONFIG.FADE_TRANSITION_TIMEOUT);
        }
    }

    /**
     * Updates click event handlers for play and details buttons for the current item.
     * @param {Object} item - Current slide movie or series details object.
     */
    updateButtonHandlers(item) {
        const type = item.media_type || (item.name ? 'tv' : 'movie');
        if (this.playBtn) {
            this.playBtn.onclick = () => Router.loadPage('details', { id: item.id, type });
        }
        if (this.detailsBtn) {
            this.detailsBtn.onclick = () => Router.loadPage('details', { id: item.id, type });
        }
    }

    /**
     * Triggers auto-play interval to cycle through slides automatically.
     */
    startAutoPlay() {
        this.stopAutoPlay();
        if (this.isDestroyed) return;

        this.interval = setInterval(() => {
            this.next();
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
        if (this.isDestroyed) return;
        this.currentIndex = index;
        this.render(this.currentIndex);
    }

    /**
     * Truncates long overview descriptions with trailing ellipsis.
     * @param {string} str - Target string to truncate.
     * @param {number} n - Character limit.
     */
    truncate(str, n) {
        return (str && str.length > n) ? str.substr(0, n - 1) + '...' : str;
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

        if (this.container) {
            if (this.onMouseEnter) this.container.removeEventListener('mouseenter', this.onMouseEnter);
            if (this.onMouseLeave) this.container.removeEventListener('mouseleave', this.onMouseLeave);
            if (this.onTouchStart) this.container.removeEventListener('touchstart', this.onTouchStart);
            if (this.onTouchMove) this.container.removeEventListener('touchmove', this.onTouchMove);
            if (this.onTouchEnd) this.container.removeEventListener('touchend', this.onTouchEnd);
        }
        if (this.track && this.track.parentNode) {
            this.track.parentNode.removeChild(this.track);
        }
        if (this.indicatorsContainer && this.indicatorsContainer.parentNode) {
            this.indicatorsContainer.parentNode.removeChild(this.indicatorsContainer);
        }
    }
}
