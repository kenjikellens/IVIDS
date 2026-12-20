import { Router } from '../js/router.js';
import { SpatialNav } from '../js/spatial-nav.js';
import { applyAccentColorTheme } from '../js/utils/ui-helper.js';
import { Toast } from '../js/toast.js';
import { login, register, resetPassword, cancelPendingAuthentication } from '../../logic/crypto.js?v=20261219-email-address';
import { PersistentStorage } from '../../logic/persistent-storage.js';

const RATE_LIMIT_KEY = 'ivids-login-rate-limit';
const EMAIL_RE = /^[^\s@]+@[^\s@]+\.[^\s@]+$/;

let mode = 'signin';
let successRoute = 'home';
let submissionPending = false;
let pageVersion = 0;
let countdownTimer = null;
let resetEmailDraft = "";

/**
 * Initializes the login page elements, binds events for form submission and tabs,
 * and sets up spatial navigation focus.
 * @param {Object} [params] - Route parameters including active mode.
 */
export function init(params = {}) {
    pageVersion++;
    submissionPending = false;
    mode = ['register', 'reset'].includes(params.mode) ? params.mode : 'signin';
    successRoute = params.returnTo === 'playlists' ? 'playlists' : 'home';

    const form = document.getElementById('login-form');
    const emailInput = document.getElementById('login-email');
    const usernameInput = document.getElementById('login-username');
    const passwordInput = document.getElementById('login-password');
    const submitBtn = document.getElementById('login-submit');
    const backBtn = document.getElementById('login-back');
    const circleBackBtn = document.getElementById('login-circle-back');
    const tabs = Array.from(document.querySelectorAll('.tab-bar .btn, .tab-btn, .login-tab'));

    enableNativeMobileInputs([emailInput, usernameInput, passwordInput]);

    tabs.forEach(tab => {
        tab.onclick = () => setMode(tab.dataset.mode || 'signin');
    });

    const resetBtn = document.getElementById('login-forgot-password');
    const returnParams = successRoute === 'playlists' ? { returnTo: 'playlists' } : {};
    if (resetEmailDraft) emailInput.value = resetEmailDraft;
    resetEmailDraft = '';
    resetBtn.onclick = () => {
        if (submissionPending) return;
        resetEmailDraft = emailInput.value.trim();
        Router.loadPage('login', { ...returnParams, mode: 'reset' });
    };
    const backFromReset = () => {
        resetEmailDraft = emailInput.value.trim();
        Router.goBack('login', { ...returnParams, mode: 'signin' });
    };
    document.getElementById('login-reset-back').onclick = backFromReset;

    form.onsubmit = event => {
        event.preventDefault();
        handleSubmit();
    };

    if (backBtn) {
        backBtn.onclick = () => {
            if (mode === 'reset') backFromReset(); else Router.goBack();
        };
    }

    if (circleBackBtn) {
        circleBackBtn.onclick = () => {
            if (mode === 'reset') backFromReset(); else Router.goBack();
        };
    }

    [emailInput, usernameInput].forEach(input => {
        input.onchange = () => {
            input.value = input.value.trim();
        };
    });

    setMode(mode);
    updateCooldownMessage();
    if (window.i18n) window.i18n.applyTranslations();
    SpatialNav.focusFirst();
}

/**
 * Enables the native on-screen keyboard for touch mobile users while retaining TV input behavior.
 * The desktop and TV flow keeps its existing readonly fields and remote keyboard integration.
 * @param {Array<HTMLInputElement|null>} inputs - Login fields to configure for touch entry.
 */
function enableNativeMobileInputs(inputs) {
    const isTouchMobile = window.matchMedia?.('(pointer: coarse) and (max-width: 950px)').matches;
    if (!isTouchMobile) return;

    inputs.filter(Boolean).forEach(input => {
        input.removeAttribute('readonly');
        input.inputMode = input.id === 'login-email' ? 'email' : 'text';
    });
}

function t(key, fallback, replacements = {}) {
    const translated = window.i18n?.t(key);
    let value = translated && translated !== key ? translated : fallback;
    Object.entries(replacements).forEach(([name, replacement]) => {
        value = value.replace(`{${name}}`, () => String(replacement));
    });
    return value;
}

/**
 * Sets the active login mode ('signin' or 'register'), updates UI visibility,
 * and dynamically translates the page header titles and button texts.
 */
function setMode(nextMode) {
    if (submissionPending) return;
    mode = ['register', 'reset'].includes(nextMode) ? nextMode : 'signin';
    document.querySelectorAll('.tab-bar .btn, .tab-btn, .login-tab').forEach(tab => {
        const isMatch = tab.dataset.mode === mode;
        tab.classList.toggle('is-active', isMatch);
        tab.classList.toggle('active', isMatch);
    });

    const passwordInput = document.getElementById('login-password');
    if (passwordInput) passwordInput.autocomplete = mode === 'register' ? 'new-password' : 'current-password';
    document.getElementById('login-forgot-password')?.classList.toggle('hidden', mode !== 'signin');
    document.getElementById('login-password-field').classList.toggle('hidden', mode === 'reset');
    document.getElementById('login-tabs').classList.toggle('hidden', mode === 'reset');
    document.getElementById('login-reset-back').classList.toggle('hidden', mode !== 'reset');
    document.getElementById('login-back').classList.toggle('hidden', mode === 'reset');
    document.getElementById('login-password-hint').classList.toggle('hidden', mode !== 'register');
    const usernameField = document.getElementById('username-field');
    if (usernameField) {
        usernameField.classList.toggle('hidden', mode !== 'register');
    }

    const titleEl = document.getElementById('login-title');
    if (titleEl) {
        titleEl.dataset.i18n = mode === 'reset' ? 'login.resetTitle' : mode === 'register' ? 'login.registerTitle' : 'login.signInTitle';
        titleEl.textContent = t(titleEl.dataset.i18n, mode === 'reset' ? 'Reset password' : mode === 'register' ? 'Register' : 'Sign In');
        const mobileTitle = document.getElementById('mobile-top-header-title');
        if (mobileTitle) mobileTitle.textContent = titleEl.textContent;
    }

    const subtitleEl = document.getElementById('login-subtitle');
    if (subtitleEl) {
        subtitleEl.dataset.i18n = mode === 'reset' ? 'login.resetSubtitle' : mode === 'register' ? 'login.registerSubtitle' : 'login.signInSubtitle';
        subtitleEl.textContent = t(subtitleEl.dataset.i18n, mode === 'reset' ? 'Enter your email to receive a reset link.' : mode === 'register' ? 'Register your account' : 'Log in to your account');
    }

    const submitBtn = document.getElementById('login-submit');
    if (submitBtn) {
        submitBtn.dataset.i18n = mode === 'reset' ? 'login.sendResetEmail' : mode === 'register' ? 'login.registerBtn' : 'login.signInBtn';
        submitBtn.textContent = t(submitBtn.dataset.i18n, mode === 'reset' ? 'Send reset email' : mode === 'register' ? 'Create Account' : 'Sign In');
    }

    setMessage('');
}

/**
 * Retrieves the password value from the single login-password input field.
 * Returns the entered password.
 */
function getPassword() {
    return document.getElementById('login-password')?.value || '';
}

/**
 * Validates the email, password, and conditionally the username input fields.
 * The username validation is only enforced in registration mode.
 */
function validate(email, username, password) {
    if (!EMAIL_RE.test(email)) return t('login.errorInvalidEmail', 'Please enter a valid email');
    if (mode === 'register' && !username) return t('login.errorEmptyUsername', 'Username is required');
    if (password.length < (mode === 'register' ? 8 : 1) || password.length > 128) return t('login.errorPasswordLength', 'Enter a password of at least 8 characters.');
    return null;
}

function getRateState() {
    try {
        return JSON.parse(sessionStorage.getItem(RATE_LIMIT_KEY)) || { attempts: 0, lockedUntil: 0 };
    } catch (error) {
        return { attempts: 0, lockedUntil: 0 };
    }
}

function setRateState(state) {
    sessionStorage.setItem(RATE_LIMIT_KEY, JSON.stringify(state));
}

function getCooldownMs(attempts) {
    if (attempts >= 10) return 30 * 60 * 1000;
    if (attempts >= 6) return 5 * 60 * 1000;
    if (attempts >= 3) return 30 * 1000;
    return 0;
}

function isLocked() {
    const state = getRateState();
    return state.lockedUntil && state.lockedUntil > Date.now();
}

function incrementFailures() {
    const state = getRateState();
    state.attempts = (state.attempts || 0) + 1;
    const cooldown = getCooldownMs(state.attempts);
    if (cooldown) {
        state.lockedUntil = Date.now() + cooldown;
    }
    setRateState(state);
    updateCooldownMessage();
}

function clearFailures() {
    sessionStorage.removeItem(RATE_LIMIT_KEY);
    if (countdownTimer) {
        clearInterval(countdownTimer);
        countdownTimer = null;
    }
}

function updateCooldownMessage() {
    if (countdownTimer) clearInterval(countdownTimer);

    const tick = () => {
        const state = getRateState();
        const remaining = Math.ceil(((state.lockedUntil || 0) - Date.now()) / 1000);
        if (remaining > 0) {
            setMessage(t('login.errorRateLimit', 'Too many attempts. Try again in {seconds}s.', { seconds: String(remaining) }), 'error');
            return;
        }
        if (countdownTimer) {
            clearInterval(countdownTimer);
            countdownTimer = null;
        }
        if (state.lockedUntil) {
            state.lockedUntil = 0;
            setRateState(state);
            setMessage('');
        }
    };

    if (isLocked()) {
        tick();
        countdownTimer = setInterval(tick, 1000);
    }
}

function setMessage(message, type = '') {
    const messageEl = document.getElementById('login-message');
    if (!messageEl) return;
    messageEl.textContent = message;
    messageEl.classList.toggle('error', type === 'error');
    messageEl.classList.toggle('success', type === 'success');
}

function setLoading(loading) {
    const submitBtn = document.getElementById('login-submit');
    if (!submitBtn) return;
    submitBtn.disabled = loading;
    submitBtn.classList.toggle('loading', loading);
    if (loading) {
        submitBtn.textContent = '...';
    } else {
        submitBtn.textContent = mode === 'reset' ? t('login.sendResetEmail', 'Send reset email') : mode === 'register'
            ? t('login.registerBtn', 'Create Account')
            : t('login.signInBtn', 'Sign In');
    }
}

/**
 * Hydrates active cloud/local session tokens and namespaced user stores inside PersistentStorage
 * so SharedPreferences and account caches remain synchronized after login or registration.
 *
 * @param {object} sessionPayload - Authenticated account payload returned by CloudAuthClient.
 */
function hydrateSession({ pushId, info }) {
    const ns = `ivids-acc-${pushId}`;
    // Only read recognized cloud data. Never overwrite local collections when remote data is absent.
    if (Array.isArray(info?.playlists)) PersistentStorage.setItem(`${ns}-user_playlists`, JSON.stringify(info.playlists.slice(0, 50)));
    if (Array.isArray(info?.recentlyWatched)) PersistentStorage.setItem(`${ns}-recentlyWatched`, JSON.stringify(info.recentlyWatched.slice(0, 20)));
    const settings = info?.settings;
    if (settings && typeof settings === 'object' && !Array.isArray(settings)) {
        let local = {};
        try { local = JSON.parse(PersistentStorage.getItem(`${ns}-settings`) || '{}') || {}; } catch { /* Keep defaults. */ }
        const safe = {};
        if (typeof settings.accentColor === 'string' && /^#[0-9a-f]{6}$/i.test(settings.accentColor)) safe.accentColor = settings.accentColor;
        if (typeof settings.includeAdult === 'boolean') safe.includeAdult = settings.includeAdult;
        if (typeof settings.dataSaver === 'boolean') safe.dataSaver = settings.dataSaver;
        PersistentStorage.setItem(`${ns}-settings`, JSON.stringify({ ...local, ...safe }));
        if (safe.accentColor) applyAccentColorTheme(safe.accentColor);
    }
}

/**
 * Clears active cooldown interval timers when navigating away from the login screen.
 * Prevents orphaned timers from updating unmounted DOM elements.
 */
export function destroy() {
    pageVersion++;
    cancelPendingAuthentication();
    if (countdownTimer) {
        clearInterval(countdownTimer);
        countdownTimer = null;
    }
}

/**
 * Processes the login or registration form submission.
 * Derives cryptographic keys to authenticate or register the user with Firebase.
 */
async function handleSubmit() {
    if (submissionPending) return;
    if (isLocked()) {
        updateCooldownMessage();
        return;
    }

    const email = document.getElementById('login-email').value.trim().toLowerCase();
    if (mode === 'reset') {
        if (!EMAIL_RE.test(email)) {
            setMessage(t('login.errorInvalidEmail', 'Please enter a valid email'), 'error');
            return;
        }
        const version = pageVersion;
        submissionPending = true;
        setLoading(true);
        setMessage('');
        try {
            const sent = await resetPassword(email);
            if (version === pageVersion) setMessage(sent ? t('login.passwordResetSent', 'If an account exists for {email}, a reset email has been sent. Check your inbox and spam.', { email }) : t('login.errorNetwork', 'Could not reach the server. Check your connection.'), sent ? 'success' : 'error');
        } finally {
            if (version === pageVersion) { submissionPending = false; setLoading(false); }
        }
        return;
    }
    const username = mode === 'register' ? document.getElementById('login-username').value.trim() : '';
    const password = getPassword();
    const validationError = validate(email, username, password);

    if (validationError) {
        setMessage(validationError, 'error');
        return;
    }

    const version = pageVersion;
    const submittingMode = mode;
    submissionPending = true;
    setLoading(true);
    setMessage('');

    try {
        const result = submittingMode === 'register'
            ? await register(email, username, password)
            : await login(email, '', password);
        if (version !== pageVersion) return;

        if (!result.success) {
            if (result.reason === 'already_registered') {
                setMessage(t('login.errorAlreadyRegistered', 'This account already exists. Try signing in.'), 'error');
            } else if (result.reason === 'invalid_credentials') {
                setMessage(t('login.errorLoginFailed', 'Invalid credentials. Please try again.'), 'error');
                incrementFailures();
            } else if (result.reason !== 'cancelled') {
                setMessage(t('login.errorNetwork', 'Could not reach the server. Check your connection.'), 'error');
            }
            return;
        }

        clearFailures();
        const finalUsername = result.username;
        hydrateSession(result);
        setMessage(
            submittingMode === 'register'
                ? t('login.successRegistered', 'Account created!')
                : t('login.successLoggedIn', 'Welcome back, {name}!', { name: finalUsername }),
            'success'
        );
        if (result.verificationSent) Toast.show(t('login.verificationSent', 'Verification email requested for {email}. Check your inbox and spam.', { email: result.email || email }), { duration: 9000 });
        if (successRoute === 'playlists') Router.goBack('playlists');
        else Router.loadPage('home');
    } catch (error) {
        if (version === pageVersion) setMessage(t('login.errorNetwork', 'Could not reach the server. Check your connection.'), 'error');
    } finally {
        if (version === pageVersion) { submissionPending = false; setLoading(false); }
    }
}
