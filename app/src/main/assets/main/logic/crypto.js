import { PersistentStorage } from './persistent-storage.js';
import { clearActiveAccountCache } from './account-helper.js';

// Firebase client keys identify the project; authenticated Security Rules authorize data access.
const FIREBASE_API_KEY = 'AIzaSyBj7YB_FW_04oST05Py-CS0ViiVTFfCr3Y';
const AUTH_URL = 'https://identitytoolkit.googleapis.com/v1/';
const TOKEN_URL = 'https://securetoken.googleapis.com/v1/token';
const DATABASE_URL = 'https://spreadsheet-95159-default-rtdb.europe-west1.firebasedatabase.app';
const SESSION_KEY = 'ivids-cloud-session';
const PROFILE_KEY = 'ivids-current-profile';
const SESSION_VERSION = 2;

let activeSession = null;
let sessionGeneration = 0;
let refreshPromise = null;

class AuthError extends Error {
    constructor(code) {
        super(code);
        this.code = code;
    }
}

/** Firebase requests go directly to fixed HTTPS endpoints without provider proxies, redirects or URL diagnostics. */
async function requestJson(url, options = {}) {
    const { timeoutMs = 8000, ...fetchOptions } = options;
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
        const response = await fetch(url, {
            ...fetchOptions,
            signal: controller.signal,
            cache: 'no-store',
            credentials: 'omit',
            redirect: 'error',
            referrerPolicy: 'no-referrer'
        });
        const data = await response.json();
        if (!response.ok) {
            const code = String(data?.error?.message || '').split(':')[0].trim();
            throw new AuthError(/^[A-Z_]{1,60}$/.test(code) ? code : `HTTP_${response.status}`);
        }
        return data;
    } catch (error) {
        if (error instanceof AuthError) throw error;
        throw new AuthError('NETWORK');
    } finally {
        clearTimeout(timer);
    }
}

function authRequest(action, data) {
    const headers = { 'Content-Type': 'application/json' };
    const locale = globalThis.window?.i18n?.currentLanguage;
    if (action === 'accounts:sendOobCode' && /^[a-z]{2}(?:-[A-Z]{2})?$/.test(locale || '')) headers['X-Firebase-Locale'] = locale;
    return requestJson(`${AUTH_URL}${action}?key=${FIREBASE_API_KEY}`, {
        method: 'POST',
        headers,
        body: JSON.stringify(data)
    });
}

function readStoredSession() {
    try {
        const session = JSON.parse(PersistentStorage.getItem(SESSION_KEY) || 'null');
        if (session?.version === SESSION_VERSION && typeof session.refreshToken === 'string' &&
            /^[A-Za-z0-9_-]{1,128}$/.test(session.pushId || '') && typeof session.username === 'string') {
            return session;
        }
    } catch { /* Invalid session metadata cannot grant cloud access. */ }
    return null;
}

function normalizeResponse(data, previous = {}) {
    const pushId = data.localId || data.user_id || previous.pushId;
    const idToken = data.idToken || data.id_token;
    const refreshToken = data.refreshToken || data.refresh_token || previous.refreshToken;
    const lifetime = Number(data.expiresIn || data.expires_in);
    if (!/^[A-Za-z0-9_-]{1,128}$/.test(pushId || '') || typeof idToken !== 'string' ||
        !idToken || typeof refreshToken !== 'string' || !refreshToken || !Number.isFinite(lifetime) || lifetime <= 0) {
        throw new AuthError('INVALID_SESSION');
    }
    return {
        version: SESSION_VERSION,
        pushId,
        idToken,
        refreshToken,
        expiresAt: Date.now() + lifetime * 1000,
        email: data.email || previous.email || '',
        username: data.displayName || previous.username || ''
    };
}

function persistSession(session) {
    const { idToken, expiresAt, ...metadata } = session;
    PersistentStorage.setItem(SESSION_KEY, JSON.stringify(metadata));
    PersistentStorage.setItem(PROFILE_KEY, JSON.stringify({ id: session.pushId, name: session.username }));
    clearActiveAccountCache();
}

function assertCurrent(generation) {
    if (generation !== sessionGeneration) throw new AuthError('CANCELLED');
}

async function getValidSession() {
    const stored = activeSession || readStoredSession();
    if (!stored) throw new AuthError('NO_SESSION');
    if (activeSession?.idToken && activeSession.expiresAt > Date.now() + 60000) return activeSession;
    if (refreshPromise) return refreshPromise;

    const generation = sessionGeneration;
    const pending = (async () => {
        const data = await requestJson(`${TOKEN_URL}?key=${FIREBASE_API_KEY}`, {
            method: 'POST',
            timeoutMs: 3000,
            headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
            body: new URLSearchParams({ grant_type: 'refresh_token', refresh_token: stored.refreshToken }).toString()
        });
        assertCurrent(generation);
        const session = normalizeResponse(data, stored);
        if (session.pushId !== stored.pushId) throw new AuthError('INVALID_SESSION');
        activeSession = session;
        persistSession(session);
        return session;
    })();
    refreshPromise = pending;
    try {
        return await pending;
    } finally {
        if (refreshPromise === pending) refreshPromise = null;
    }
}

/** A user token is sent only to its own Firebase database path over HTTPS. */
function accountRequest(session, field = '', options = {}) {
    if (!/^[A-Za-z0-9_-]{1,128}$/.test(session.pushId) || !['', 'profile'].includes(field)) {
        throw new AuthError('INVALID_ACCOUNT_PATH');
    }
    const suffix = field ? `/${field}` : '';
    const url = new URL(`${DATABASE_URL}/users/${encodeURIComponent(session.pushId)}${suffix}.json`);
    url.searchParams.set('auth', session.idToken);
    return requestJson(url.toString(), options);
}

function defaultName(email) {
    return email.split('@')[0].slice(0, 40) || 'User';
}

async function establishAccount(email, username, password, creating) {
    const generation = ++sessionGeneration;
    activeSession = null;
    refreshPromise = null;
    try {
        const data = await authRequest(creating ? 'accounts:signUp' : 'accounts:signInWithPassword', {
            email: email.trim().toLowerCase(), password, returnSecureToken: true
        });
        assertCurrent(generation);
        let session = normalizeResponse(data, { username: username || defaultName(email), email });
        let info = {};
        let verificationSent = false;
        if (creating) {
            session.username = username.trim().slice(0, 40);
            // Creating Auth succeeds independently of optional profile or verification network failures.
            try {
                const updated = await authRequest('accounts:update', {
                    idToken: session.idToken, displayName: session.username, returnSecureToken: true
                });
                assertCurrent(generation);
                session = normalizeResponse(updated, session);
            } catch (error) {
                if (error.code === 'CANCELLED') throw error;
            }
        }
        assertCurrent(generation);
        try {
            const remote = await accountRequest(session);
            if (remote && typeof remote === 'object' && !Array.isArray(remote)) info = remote;
            if (typeof info.profile?.name === 'string' && info.profile.name.trim()) {
                session.username = info.profile.name.slice(0, 40);
            } else {
                const profile = { name: session.username, color: '#46d369' };
                await accountRequest(session, 'profile', {
                    method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(profile)
                });
                info.profile = profile;
            }
        } catch { /* The local account remains usable during a temporary database outage. */ }
        assertCurrent(generation);
        if (creating) {
            try {
                await authRequest('accounts:sendOobCode', { requestType: 'VERIFY_EMAIL', idToken: session.idToken });
                verificationSent = true;
            } catch { /* A verification email can be requested again from the account flow. */ }
        }
        assertCurrent(generation);
        activeSession = session;
        persistSession(session);
        return { success: true, pushId: session.pushId, username: session.username, email: session.email, info, verificationSent };
    } catch (error) {
        const reason = error.code === 'EMAIL_EXISTS' ? 'already_registered' :
            ['INVALID_PASSWORD', 'INVALID_LOGIN_CREDENTIALS', 'EMAIL_NOT_FOUND', 'USER_DISABLED'].includes(error.code)
                ? 'invalid_credentials' : error.code === 'CANCELLED' ? 'cancelled' : 'network';
        return { success: false, reason };
    }
}

export function login(email, username, password) {
    return establishAccount(email, username, password, false);
}

export function register(email, username, password) {
    return establishAccount(email, username, password, true);
}

export async function resetPassword(email) {
    try {
        await authRequest('accounts:sendOobCode', { requestType: 'PASSWORD_RESET', email: email.trim().toLowerCase() });
        return true;
    } catch (error) {
        // Use the same result for unknown addresses to avoid account enumeration in the UI.
        if (['EMAIL_NOT_FOUND', 'USER_NOT_FOUND'].includes(error.code)) return true;
        return false;
    }
}

async function lookupVerification(session, generation) {
    const data = await authRequest('accounts:lookup', { idToken: session.idToken });
    assertCurrent(generation);
    const user = data.users?.find(candidate => candidate.localId === session.pushId);
    if (!user) throw new AuthError('INVALID_ACCOUNT');
    return { verified: user.emailVerified === true, email: user.email || session.email };
}

export async function getEmailVerificationStatus() {
    const generation = sessionGeneration;
    const session = await getValidSession();
    assertCurrent(generation);
    return lookupVerification(session, generation);
}

export async function resendVerificationEmail() {
    const generation = sessionGeneration;
    const session = await getValidSession();
    assertCurrent(generation);
    const verification = await lookupVerification(session, generation);
    if (verification.verified) return { ...verification, sent: false };
    await authRequest('accounts:sendOobCode', { requestType: 'VERIFY_EMAIL', idToken: session.idToken });
    assertCurrent(generation);
    return { ...verification, sent: true };
}

/** Restore only genuine Firebase sessions; preserve local data while offline and reject revoked credentials. */
export async function restoreSession() {
    const stored = readStoredSession();
    if (!stored) {
        if (PersistentStorage.getItem(SESSION_KEY)) clearSession();
        return;
    }
    if (typeof navigator !== 'undefined' && navigator.onLine === false) return;
    try {
        await getValidSession();
    } catch (error) {
        if (['INVALID_REFRESH_TOKEN', 'INVALID_GRANT', 'TOKEN_EXPIRED', 'USER_DISABLED', 'USER_NOT_FOUND', 'INVALID_SESSION'].includes(error.code)) {
            clearSession();
        }
    }
}

export function cancelPendingAuthentication() {
    sessionGeneration++;
}

export function clearSession() {
    sessionGeneration++;
    refreshPromise = null;
    activeSession = null;
    PersistentStorage.removeItem(SESSION_KEY);
    PersistentStorage.removeItem(PROFILE_KEY);
    clearActiveAccountCache();
}