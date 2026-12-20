import { Router } from '../../js/router.js';

let _cachedHtml = null;
let responsiveNavMediaQuery = null;
let responsiveNavMediaHandler = null;

export const Sidebar = {
    /**
     * init method:
     * Initializes the Netflix-style global navigation rail.
     * It mounts the sidebar into the sidebar viewport container, fetches the sidebar HTML structure,
     * binds clicks and touch-focus listeners to nav links, applies translations,
     * and highlights the active route button.
     *
     * Note: Dynamic creation of a sidebar.css link element is commented out because
     * all sidebar styles are now merged into global.css to prevent loading delays.
     */
    init: async () => {
        console.log('Initializing Sidebar...');
        const container = document.getElementById('sidebar-container');
        if (!container) {
            console.error('Sidebar container not found');
            return;
        }

        // Sidebar CSS is loaded via global.css. Dynamic appending is disabled.
        /*
        // Load CSS
        const link = document.createElement('link');
        link.rel = 'stylesheet';
        link.href = 'components/sidebar/sidebar.css';
        document.head.appendChild(link);
        */

        // Load HTML
        try {
            let html;
            if (_cachedHtml) {
                html = _cachedHtml;
            } else {
                const response = await fetch('components/sidebar/sidebar.html?v=20261219-you');
                if (!response.ok) throw new Error('Failed to load sidebar HTML');
                html = await response.text();
                _cachedHtml = html;
            }
            container.innerHTML = `<nav class="nav-rail navbar" id="header">${html}</nav>`;

            Sidebar.setupResponsiveNavigation(container);

            // Initialize event listeners
            Sidebar.attachListeners();

            // Apply translations if available
            if (window.i18n && typeof window.i18n.applyTranslations === 'function') {
                window.i18n.applyTranslations();
            }

            // Highlight current route
            Sidebar.updateActiveLink(Router.currentPage);

        } catch (error) {
            console.error('Error loading sidebar:', error);
        }
    },

    /**
     * Keeps desktop utility links in their footer group and moves them into the shared mobile grid.
     * @param {HTMLElement} container - Mounted sidebar root.
     */
    setupResponsiveNavigation: (container) => {
        const links = container.querySelector('#nav-links');
        const utilities = container.querySelector('#nav-utilities');
        if (!links || !utilities || typeof window.matchMedia !== 'function') return;

        if (responsiveNavMediaQuery && responsiveNavMediaHandler) {
            if (typeof responsiveNavMediaQuery.removeEventListener === 'function') {
                responsiveNavMediaQuery.removeEventListener('change', responsiveNavMediaHandler);
            } else if (typeof responsiveNavMediaQuery.removeListener === 'function') {
                responsiveNavMediaQuery.removeListener(responsiveNavMediaHandler);
            }
        }

        const mediaQuery = window.matchMedia('(max-aspect-ratio: 1/1), (max-height: 500px) and (pointer: coarse), (max-width: 950px) and (max-height: 500px)');
        const syncGroups = (event) => {
            const destination = event.matches ? links : utilities;
            ['account', 'settings'].forEach(route => {
                const link = container.querySelector(`.nav-item[data-route="${route}"]`);
                if (link && link.parentElement !== destination) destination.appendChild(link);
            });
            const playlistLink = container.querySelector('.nav-item[data-route="playlists"]');
            if (playlistLink) {
                const key = event.matches ? 'nav.you' : 'nav.playlists';
                const fallback = event.matches ? 'You' : 'Playlists';
                const label = playlistLink.querySelector('.nav-item__label');
                const icon = playlistLink.querySelector('.nav-icon');
                const translated = window.i18n?.getTranslation(key) || fallback;
                if (label) {
                    label.dataset.i18n = key;
                    label.textContent = translated;
                }
                playlistLink.setAttribute('data-i18n-title', key);
                playlistLink.setAttribute('data-i18n-aria-label', key);
                playlistLink.setAttribute('title', translated);
                playlistLink.setAttribute('aria-label', translated);
                icon?.classList.toggle('account', event.matches);
                icon?.classList.toggle('playlists', !event.matches);
            }
            Sidebar.updateActiveLink(Router.currentPage);
        };

        responsiveNavMediaQuery = mediaQuery;
        syncGroups(mediaQuery);
        responsiveNavMediaHandler = syncGroups;
        if (typeof mediaQuery.addEventListener === 'function') {
            mediaQuery.addEventListener('change', responsiveNavMediaHandler);
        } else if (typeof mediaQuery.addListener === 'function') {
            mediaQuery.addListener(responsiveNavMediaHandler);
        }
    },

    /** Focus the content on browse pages so a selected rail item cannot keep the banner covered. */
    attachListeners: () => {
        document.querySelectorAll('#sidebar-container .nav-item').forEach(link => {
            link.addEventListener('click', (e) => {
                e.preventDefault();
                const route = e.currentTarget.dataset.route;
                if (route) {
                    const browse = ['home', 'movies', 'series'].includes(route);
                    Router.loadPage(route, {}, false, browse ? null : e.currentTarget);
                    Sidebar.updateActiveLink(route);
                }
            });
        });
    },

    updateActiveLink: (pageName) => {
        if (!pageName) return;
        if (responsiveNavMediaQuery?.matches && ['account', 'playlist-details'].includes(pageName)) pageName = 'playlists';
        document.querySelectorAll('.nav-item').forEach(link => {
            const isTarget = link.dataset.route === pageName;
            link.classList.toggle('is-active', isTarget);
            link.classList.toggle('active', isTarget);
            if (isTarget) {
                link.setAttribute('aria-current', 'page');
            } else {
                link.removeAttribute('aria-current');
            }
        });
    }
};
