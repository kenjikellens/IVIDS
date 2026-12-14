import { Router } from '../js/router.js';
import { SpatialNav } from '../js/spatial-nav.js';
import { applyAccentColorTheme } from '../js/utils/ui-helper.js';
import { getActiveAccount, clearActiveAccountCache } from '../../logic/account-helper.js';
import { PersistentStorage } from '../../logic/persistent-storage.js';
// Import session clearing logic to reset cloud credentials on logout
import { clearSession } from '../../logic/crypto.js';

/**
 * Initializes the account page details, displays current profile state,
 * and sets up authentication handlers for signing in and out.
 */
export async function init() {
    console.log('Account page initialized');

    const account = getActiveAccount();
    const avatarEl = document.getElementById('current-profile-avatar');
    const nameEl = document.getElementById('current-profile-name');
    const sectionTitle = document.getElementById('account-section-title');
    
    const signInBtn = document.getElementById('account-sign-in-btn');
    const createAccBtn = document.getElementById('account-create-acc-btn');
    const signOutBtn = document.getElementById('account-sign-out-btn');
    const settingsBtn = document.getElementById('account-settings-btn');

    if (settingsBtn) {
        /**
         * Navigates directly from the mobile Account header into Settings.
         */
        settingsBtn.onclick = () => {
            Router.loadPage('settings', {}, true);
        };
    }

    // Hide all actions first
    if (signInBtn) {
        signInBtn.style.display = 'none';
        signInBtn.classList.add('hidden');
    }
    if (createAccBtn) {
        createAccBtn.style.display = 'none';
        createAccBtn.classList.add('hidden');
    }
    if (signOutBtn) {
        signOutBtn.style.display = 'none';
        signOutBtn.classList.add('hidden');
    }

    if (account) {
        // Logged In state
        if (sectionTitle) sectionTitle.textContent = window.i18n?.t('account.currentProfile') || 'Current Account';
        if (nameEl) nameEl.textContent = account.name;
        if (avatarEl) {
            avatarEl.style.backgroundColor = account.color || '#E50914';
            avatarEl.textContent = account.name.charAt(0).toUpperCase();
        }

        if (signOutBtn) {
            signOutBtn.style.display = 'inline-block';
            signOutBtn.classList.remove('hidden');
        }
    } else {
        // Anonymous (Logged Out) state
        if (sectionTitle) sectionTitle.textContent = window.i18n?.t('account.anonymousMode') || 'Guest Mode';
        if (nameEl) nameEl.textContent = window.i18n?.t('account.notLoggedIn') || 'Not Signed In';
        if (avatarEl) {
            avatarEl.style.backgroundColor = '#2a2a2a';
            avatarEl.textContent = '?';
        }

        if (signInBtn) {
            signInBtn.style.display = 'inline-block';
            signInBtn.classList.remove('hidden');
        }
        if (createAccBtn) {
            createAccBtn.style.display = 'inline-block';
            createAccBtn.classList.remove('hidden');
        }
    }

    // Apply translations
    if (window.i18n && typeof window.i18n.applyTranslations === 'function') {
        window.i18n.applyTranslations();
    }

    // Handlers
    if (signInBtn) {
        signInBtn.onclick = () => {
            Router.loadPage('login');
        };
    }

    if (createAccBtn) {
        createAccBtn.onclick = () => {
            Router.loadPage('login', { mode: 'register' });
        };
    }

    if (signOutBtn) {
        /**
         * Signs out the active cloud/local profile, purges PersistentStorage credentials,
         * restores default accent styling, and reloads the account view.
         */
        signOutBtn.onclick = () => {
            PersistentStorage.removeItem('ivids-current-profile');
            PersistentStorage.removeItem('ivids-cloud-session');
            clearActiveAccountCache();
            clearSession();

            const savedSettings = PersistentStorage.getItem('ivids-settings');
            let globalSettings = {};
            if (savedSettings) {
                try {
                    globalSettings = JSON.parse(savedSettings) || {};
                } catch (parseErr) {
                    console.warn('Account: Failed to parse ivids-settings during sign out:', parseErr);
                }
            }
            applyAccentColorTheme(globalSettings.accentColor || '#46d369');

            // Reset Router's current page to force reload the account view
            Router.currentPage = null;
            Router.loadPage('account');
        };
    }

    SpatialNav.focusFirst();
}
