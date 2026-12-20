import assert from 'node:assert/strict';
import { test } from 'node:test';

const values = new Map();
globalThis.window = globalThis;
globalThis.localStorage = {
    getItem: key => values.get(key) ?? null,
    setItem: (key, value) => values.set(key, String(value)),
    removeItem: key => values.delete(key)
};

const { PersistentStorage } = await import('../app/src/main/assets/main/logic/persistent-storage.js');
const auth = await import('../app/src/main/assets/main/logic/crypto.js');
const sessionKey = 'ivids-cloud-session';
const uid = 'fixture-user';
const token = { localId: uid, idToken: 'fixture-id-token', refreshToken: 'fixture-refresh-token', expiresIn: '3600', email: 'test@example.invalid' };
const json = (body, status = 200) => new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

function mockFetch(handlers) {
    const queue = [...handlers];
    globalThis.fetch = async (input, options) => {
        const url = new URL(input);
        assert.equal(options.redirect, 'error');
        assert.equal(options.credentials, 'omit');
        assert.equal(options.referrerPolicy, 'no-referrer');
        assert.equal(options.cache, 'no-store');
        const handler = queue.shift();
        assert.ok(handler, 'unexpected network request');
        return handler(url, options);
    };
    return () => assert.equal(queue.length, 0);
}

test('Firebase registration and login use owner-scoped HTTPS and store refresh credentials only', async () => {
    auth.clearSession();
    const check = mockFetch([
        (url, options) => {
            assert.equal(url.origin, 'https://identitytoolkit.googleapis.com');
            assert.equal(url.pathname, '/v1/accounts:signUp');
            assert.equal(JSON.parse(options.body).password, 'example-password');
            return json(token);
        },
        (url, options) => {
            assert.equal(url.pathname, '/v1/accounts:update');
            assert.equal(JSON.parse(options.body).displayName, 'Fixture');
            return json({ ...token, displayName: 'Fixture' });
        },
        (url, options) => {
            assert.equal(url.origin, 'https://spreadsheet-95159-default-rtdb.europe-west1.firebasedatabase.app');
            assert.equal(url.pathname, `/users/${uid}.json`);
            assert.equal(url.searchParams.get('auth'), token.idToken);
            assert.equal(options.method, undefined);
            return json(null);
        },
        (url, options) => {
            assert.equal(url.pathname, `/users/${uid}/profile.json`);
            assert.equal(url.searchParams.get('auth'), token.idToken);
            assert.deepEqual(JSON.parse(options.body), { name: 'Fixture', color: '#46d369' });
            return json({ name: 'Fixture' });
        },
        (url, options) => {
            assert.equal(url.pathname, '/v1/accounts:sendOobCode');
            assert.equal(JSON.parse(options.body).requestType, 'VERIFY_EMAIL');
            return json({ email: token.email });
        }
    ]);
    const result = await auth.register(token.email, 'Fixture', 'example-password');
    assert.equal(result.success, true);
    assert.equal(result.verificationSent, true);
    const stored = JSON.parse(PersistentStorage.getItem(sessionKey));
    assert.equal(stored.pushId, uid);
    assert.equal(stored.refreshToken, token.refreshToken);
    assert.equal(stored.idToken, undefined);
    assert.equal(stored.password, undefined);
    check();

    const restored = await import('../app/src/main/assets/main/logic/crypto.js?restart-fixture');
    const refresh = mockFetch([(url, options) => {
        assert.equal(url.origin, 'https://securetoken.googleapis.com');
        assert.equal(new URLSearchParams(options.body).get('refresh_token'), token.refreshToken);
        return json({ user_id: uid, id_token: 'fresh-token', refresh_token: 'new-refresh-token', expires_in: '3600' });
    }]);
    await restored.restoreSession();
    refresh();
    assert.equal(JSON.parse(PersistentStorage.getItem(sessionKey)).refreshToken, 'new-refresh-token');
    restored.clearSession();
    assert.equal(PersistentStorage.getItem(sessionKey), null);
    auth.clearSession();
});

test('invalid credentials and password reset never return server details or identify unknown accounts', async () => {
    const check = mockFetch([
        url => { assert.equal(url.pathname, '/v1/accounts:signInWithPassword'); return json({ error: { message: 'INVALID_LOGIN_CREDENTIALS' } }, 400); },
        (url, options) => { assert.equal(url.pathname, '/v1/accounts:sendOobCode'); assert.equal(JSON.parse(options.body).requestType, 'PASSWORD_RESET'); return json({ error: { message: 'EMAIL_NOT_FOUND' } }, 400); }
    ]);
    assert.deepEqual(await auth.login(token.email, '', 'wrong-password'), { success: false, reason: 'invalid_credentials' });
    assert.equal(await auth.resetPassword(token.email), true);
    assert.equal(PersistentStorage.getItem(sessionKey), null);
    check();
});

test('leaving login before a request finishes cannot establish a cancelled session', async () => {
    let complete;
    const check = mockFetch([() => new Promise(resolve => { complete = resolve; })]);
    const pending = auth.login(token.email, '', 'example-password');
    auth.cancelPendingAuthentication();
    complete(json(token));
    assert.deepEqual(await pending, { success: false, reason: 'cancelled' });
    assert.equal(PersistentStorage.getItem(sessionKey), null);
    check();
});

test('native storage failure keeps the refresh token out of localStorage', () => {
    window.ElectronAPI = { getStoredPreference: () => null, setStoredPreference: () => false, removeStoredPreference: () => true };
    try {
        PersistentStorage.setItem(sessionKey, 'fixture-session');
        assert.equal(localStorage.getItem(sessionKey), null);
        assert.equal(PersistentStorage.getItem(sessionKey), 'fixture-session');
    } finally {
        auth.clearSession();
        delete window.ElectronAPI;
    }
});
test('verification status checks the authenticated user and sends only for unverified accounts', async () => {
    auth.clearSession();
    const check = mockFetch([
        () => json(token),
        () => json({ profile: { name: 'Fixture' } }),
        (url, options) => {
            assert.equal(url.pathname, '/v1/accounts:lookup');
            assert.equal(JSON.parse(options.body).idToken, token.idToken);
            return json({ users: [{ localId: uid, emailVerified: false }] });
        },
        () => json({ users: [{ localId: uid, emailVerified: false }] }),
        (url, options) => {
            assert.equal(url.pathname, '/v1/accounts:sendOobCode');
            assert.equal(JSON.parse(options.body).requestType, 'VERIFY_EMAIL');
            return json({ email: token.email });
        },
        () => json({ users: [{ localId: uid, emailVerified: true }] })
    ]);
    assert.equal((await auth.login(token.email, '', 'fixture-password')).success, true);
    assert.deepEqual(await auth.getEmailVerificationStatus(), { verified: false, email: token.email });
    assert.deepEqual(await auth.resendVerificationEmail(), { verified: false, email: token.email, sent: true });
    assert.deepEqual(await auth.resendVerificationEmail(), { verified: true, email: token.email, sent: false });
    check();
    auth.clearSession();
});
