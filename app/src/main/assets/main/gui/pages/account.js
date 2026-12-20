import { Router } from '../js/router.js';
import { SpatialNav } from '../js/spatial-nav.js';
import { applyAccentColorTheme } from '../js/utils/ui-helper.js';
import { getActiveAccount, clearActiveAccountCache } from '../../logic/account-helper.js';
import { PersistentStorage } from '../../logic/persistent-storage.js';
// Import session clearing logic to reset cloud credentials on logout
import { clearSession, getEmailVerificationStatus, resendVerificationEmail } from '../../logic/crypto.js?v=20261219-email-address';

/**
 * Initializes the account page details, displays current profile state,
 * and sets up authentication handlers for signing in and out.
 */
export async function init() {
    initializeAccountControls();
    SpatialNav.focusFirst();
}

/** Binds the shared profile controls in Account and the mobile You library. */
export function initializeAccountControls(returnPage = 'account') {
    disposeAccountControls();

    const account = getActiveAccount();
    const isYou = returnPage === 'playlists';
    const avatarEl = document.getElementById('current-profile-avatar');
    const nameEl = document.getElementById('current-profile-name');
    const sectionTitle = document.getElementById('account-section-title');
    
    const signInBtn = document.getElementById('account-sign-in-btn');
    const createAccBtn = document.getElementById('account-create-acc-btn');
    const signOutBtn = document.getElementById('account-sign-out-btn');
    const settingsBtn = document.getElementById('account-settings-btn');
    avatarEl?.classList.toggle('hidden', isYou && !account);

    if (settingsBtn) {
        /**
         * Opens Settings from the mobile You profile and restores You on Back.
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
        if (nameEl) {
            const guestKey = isYou ? 'account.anonymousMode' : 'account.notLoggedIn';
            nameEl.textContent = window.i18n?.getTranslation(guestKey) || (isYou ? 'Guest Mode' : 'Not Signed In');
        }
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

    if (account?.isCloud) initializeVerificationControls(account.id);

    // Apply translations
    if (window.i18n && typeof window.i18n.applyTranslations === 'function') {
        window.i18n.applyTranslations();
    }

    // Handlers
    if (signInBtn) {
        signInBtn.onclick = () => {
            Router.loadPage('login', returnPage === 'playlists' ? { returnTo: 'playlists' } : {});
        };
    }

    if (createAccBtn) {
        createAccBtn.onclick = () => {
            Router.loadPage('login', { mode: 'register', ...(returnPage === 'playlists' ? { returnTo: 'playlists' } : {}) });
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
            Router.loadPage(returnPage, {}, false);
        };
    }

}

let verificationController;
let lastResend = { uid: null, at: 0 };

export function disposeAccountControls() {
    verificationController?.abort();
}

export const destroy = disposeAccountControls;

function initializeVerificationControls(uid) {
    const status = document.getElementById('account-email-status');
    const address = document.getElementById('account-email-address');
    const button = document.getElementById('account-resend-verification-btn');
    if (!status || !address || !button || !button.closest('.account-section')?.getClientRects().length) return;
    const controller = new AbortController();
    verificationController = controller;
    const { signal } = controller;
    let pending = false;
    let verified = false;
    let email = "";
    let cooldownTimer;
    const render = (key, fallback) => {
        if (signal.aborted || !status.isConnected) return;
        status.textContent = (window.i18n?.t(key) || fallback).replace('{email}', () => email);
        address.textContent = email;
        address.classList.toggle('hidden', !email);
        status.classList.remove('hidden');
        if (verified && button.classList.contains('focused')) {
            SpatialNav.setFocus(document.getElementById('account-sign-out-btn'));
        }
        button.classList.toggle('hidden', verified);
    };
    const updateButton = () => {
        const remaining = lastResend.uid === uid ? Math.max(0, lastResend.at + 60000 - Date.now()) : 0;
        button.disabled = pending || remaining > 0;
        clearTimeout(cooldownTimer);
        if (remaining) cooldownTimer = setTimeout(updateButton, remaining);
    };
    signal.addEventListener('abort', () => clearTimeout(cooldownTimer), { once: true });
    const refresh = async () => {
        if (pending || signal.aborted) return;
        pending = true;
        updateButton();
        try {
            const result = await getEmailVerificationStatus();
            verified = result.verified;
            email = result.email || email;
            if (signal.aborted) return;
            if (verified) render('account.emailVerified', 'Email verified');
            else if (lastResend.uid === uid && Date.now() - lastResend.at < 60000) render('account.verificationRequested', 'Verification email requested for {email}. Check your inbox and spam.');
            else render('account.emailUnverified', 'Email not verified');
        } catch {
            render('login.errorNetwork', 'Could not reach the server. Check your connection.');
        } finally {
            pending = false;
            if (!signal.aborted) updateButton();
        }
    };
    button.onclick = async () => {
        if (pending || button.disabled || signal.aborted) return;
        pending = true;
        updateButton();
        try {
            const result = await resendVerificationEmail();
            if (signal.aborted) return;
            verified = result.verified;
            email = result.email || email;
            if (result.sent) lastResend = { uid, at: Date.now() };
            if (verified) render('account.emailVerified', 'Email verified');
            else render('account.verificationRequested', 'Verification email requested for {email}. Check your inbox and spam.');
        } catch {
            render('login.errorNetwork', 'Could not reach the server. Check your connection.');
        } finally {
            pending = false;
            if (!signal.aborted) updateButton();
        }
    };
    window.addEventListener('focus', refresh, { signal });
    refresh();
}
