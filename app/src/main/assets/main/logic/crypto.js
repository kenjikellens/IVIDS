import { PersistentStorage } from './persistent-storage.js';
import { clearActiveAccountCache } from './account-helper.js';

const FIREBASE_CONFIG = {
    databaseURL: 'https://spreadsheet-95159-default-rtdb.europe-west1.firebasedatabase.app'
};

let _cachedKey = null;

const textEncoder = new TextEncoder();
const textDecoder = new TextDecoder();
const LEGACY_KDF_ITERATIONS = 100000;
const CURRENT_KDF_ITERATIONS = 600000;

// Pre-generated Lookup Table (LUT) to avoid array allocations during bytesToHex
const byteToHexLUT = [];
for (let i = 0; i < 256; i++) {
    byteToHexLUT.push(i.toString(16).padStart(2, '0'));
}

export function bytesToHex(buf) {
    const bytes = new Uint8Array(buf);
    let hex = '';
    for (let i = 0; i < bytes.length; i++) {
        hex += byteToHexLUT[bytes[i]];
    }
    return hex;
}

/**
 * Generates a SHA-256 hash of the normalized email to use as a secure, unique Firebase path.
 * @param {string} email
 * @returns {Promise<string>}
 */
async function getEmailHash(email) {
    const msgBuffer = textEncoder.encode(email.trim().toLowerCase());
    const hashBuffer = await window.crypto.subtle.digest('SHA-256', msgBuffer);
    const hashArray = Array.from(new Uint8Array(hashBuffer));
    let hex = '';
    for (let i = 0; i < hashArray.length; i++) {
        hex += byteToHexLUT[hashArray[i]];
    }
    return hex;
}

export function hexToBytes(hex) {
    if (!/^[0-9a-f]*$/i.test(hex) || hex.length % 2 !== 0) {
        throw new Error('Invalid hex value');
    }
    const bytes = new Uint8Array(hex.length / 2);
    for (let i = 0; i < bytes.length; i++) {
        bytes[i] = parseInt(hex.slice(i * 2, i * 2 + 2), 16);
    }
    return bytes;
}

export function generateSalt() {
    const salt = window.crypto.getRandomValues(new Uint8Array(16));
    return bytesToHex(salt);
}

/** Derives a versioned encryption key while retaining compatibility with existing encrypted accounts. */
export async function deriveKey(email, pin, saltHex, iterations = LEGACY_KDF_ITERATIONS) {
    if (![LEGACY_KDF_ITERATIONS, CURRENT_KDF_ITERATIONS].includes(iterations)) throw new Error('Unsupported key derivation parameters');
    const password = textEncoder.encode(`${email.trim().toLowerCase()}${pin}`);
    const salt = hexToBytes(saltHex);
    const keyMaterial = await window.crypto.subtle.importKey(
        'raw',
        password,
        'PBKDF2',
        false,
        ['deriveKey']
    );

    return window.crypto.subtle.deriveKey(
        { name: 'PBKDF2', salt, iterations, hash: 'SHA-256' },
        keyMaterial,
        { name: 'AES-GCM', length: 256 },
        false,
        ['encrypt', 'decrypt']
    );
}

export async function encrypt(key, plaintext) {
    const iv = window.crypto.getRandomValues(new Uint8Array(12));
    const encoded = textEncoder.encode(plaintext);
    const ciphertext = await window.crypto.subtle.encrypt({ name: 'AES-GCM', iv }, key, encoded);
    return { iv: bytesToHex(iv), ct: bytesToHex(ciphertext) };
}

export async function decrypt(key, ivHex, ctHex) {
    const iv = hexToBytes(ivHex);
    const ciphertext = hexToBytes(ctHex);
    const decrypted = await window.crypto.subtle.decrypt({ name: 'AES-GCM', iv }, key, ciphertext);
    return textDecoder.decode(decrypted);
}

/** Retrieves Firebase account data through the existing REST endpoint. */
async function firebaseJson(path, options = {}) {
    const response = await fetch(`${FIREBASE_CONFIG.databaseURL}${path}`, options);
    if (!response.ok) {
        throw new Error(`Firebase request failed: ${response.status}`);
    }
    return response.json();
}

function isValidRecord(record) {
    return Boolean(
        record &&
        typeof record.salt === 'string' && /^[a-f0-9]{32}$/i.test(record.salt) &&
        (record.kdfIterations === undefined || [LEGACY_KDF_ITERATIONS, CURRENT_KDF_ITERATIONS].includes(record.kdfIterations)) &&
        record.user &&
        typeof record.user.iv === 'string' &&
        typeof record.user.ct === 'string' &&
        record.info &&
        typeof record.info.iv === 'string' &&
        typeof record.info.ct === 'string'
    );
}

function getDefaultInfo(username) {
    return {
        profile: {
            name: username,
            color: '#E50914'
        },
        settings: {
            accentColor: '#46d369',
            language: 'en'
        },
        playlists: [],
        recentlyWatched: [],
        watchProgress: {}
    };
}

/**
 * CloudAuthClient
 * ===============
 * Manages end-to-end encrypted Firebase cloud profiles, fail-closed account registration,
 * and synchronized credential cache cleanup via PersistentStorage.
 */
export class CloudAuthClient {
    /**
     * Initializes an isolated cloud authentication client with no cached decryption key.
     */
    constructor() {
        this._cachedKey = null;
    }

    /**
     * Authenticates an account against Firebase by deriving the PBKDF2 key from email + PIN
     * and verifying AES-GCM decryption of both username and cloud profile payload.
     *
     * @param {string} email - User email address.
     * @param {string} username - Optional expected display username.
     * @param {string} pin - User numeric PIN secret.
     * @returns {Promise<object>} Result object containing `{ success, info, pushId, key, username }` on success.
     */
    async login(email, username, pin) {
        const normalizedEmail = email.trim().toLowerCase();
        const normalizedUsername = username ? username.trim() : '';
        const emailHash = await getEmailHash(normalizedEmail);

        try {
            const record = await firebaseJson(`/users/${emailHash}.json`);
            if (!record || !isValidRecord(record)) {
                return { success: false };
            }

            const key = await deriveKey(normalizedEmail, pin, record.salt, record.kdfIterations ?? LEGACY_KDF_ITERATIONS);
            const decryptedUser = await decrypt(key, record.user.iv, record.user.ct);

            if (!normalizedUsername || decryptedUser === normalizedUsername) {
                const decryptedInfo = await decrypt(key, record.info.iv, record.info.ct);
                const info = JSON.parse(decryptedInfo);
                this._cachedKey = key;
                _cachedKey = key;
                return { success: true, info, pushId: emailHash, key, username: decryptedUser };
            }
        } catch (error) {
            // Fall through to failure on validation/decryption error
        }

        return { success: false };
    }

    /**
     * Registers a new encrypted cloud account after verifying fail-closed that no record already
     * exists at the target email hash path in Firebase.
     *
     * @param {string} email - User email address.
     * @param {string} username - Chosen display username.
     * @param {string} pin - User numeric PIN secret.
     * @returns {Promise<object>} Result object indicating registration success or `'already_registered'`.
     */
    async register(email, username, pin) {
        const normalizedEmail = email.trim().toLowerCase();
        const normalizedUsername = username.trim();
        const emailHash = await getEmailHash(normalizedEmail);

        const existingRecord = await firebaseJson(`/users/${emailHash}.json`);
        if (existingRecord !== null && existingRecord !== undefined) {
            return { success: false, reason: 'already_registered' };
        }

        const saltHex = generateSalt();
        const key = await deriveKey(normalizedEmail, pin, saltHex, CURRENT_KDF_ITERATIONS);
        const userBlob = await encrypt(key, normalizedUsername);
        const info = getDefaultInfo(normalizedUsername);
        const infoBlob = await encrypt(key, JSON.stringify(info));

        try {
            await firebaseJson(`/users/${emailHash}.json`, {
                method: 'PUT',
                headers: { 'Content-Type': 'application/json', 'If-Match': 'null_etag' },
                body: JSON.stringify({ salt: saltHex, kdfIterations: CURRENT_KDF_ITERATIONS, user: userBlob, info: infoBlob })
            });
        } catch (error) {
            if (error.message === 'Firebase request failed: 412') return { success: false, reason: 'already_registered' };
            throw error;
        }

        this._cachedKey = key;
        _cachedKey = key;
        return { success: true, pushId: emailHash, key, info };
    }

    /**
     * Encrypts and persists updated cloud user info under the authenticated email-hash record.
     *
     * @param {string} pushId - Email hash record identifier.
     * @param {CryptoKey} key - Derived AES-GCM encryption key.
     * @param {object} info - Profile, settings, playlists, and watch progress payload.
     */
    async syncInfo(pushId, key, info) {
        if (!pushId || !key) {
            throw new Error('Missing cloud session key');
        }

        const infoBlob = await encrypt(key, JSON.stringify(info));
        await firebaseJson(`/users/${encodeURIComponent(pushId)}/info.json`, {
            method: 'PUT',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify(infoBlob)
        });
    }

    /**
     * Returns the currently cached AES-GCM CryptoKey for the active cloud session.
     *
     * @returns {CryptoKey|null} Active session encryption key, or null if signed out.
     */
    getCachedKey() {
        return this._cachedKey;
    }

    /**
     * Clears the in-memory derived encryption key along with PersistentStorage session state
     * and cached active account metadata so logout leaves zero residual cloud credentials.
     */
    clearSession() {
        this._cachedKey = null;
        _cachedKey = null;
        PersistentStorage.removeItem('ivids-cloud-session');
        PersistentStorage.removeItem('ivids-current-profile');
        clearActiveAccountCache();
    }
}

const defaultAuthClient = new CloudAuthClient();

/**
 * Authenticates an existing cloud user via the default CloudAuthClient singleton.
 *
 * @param {string} email - User email address.
 * @param {string} username - Optional expected username.
 * @param {string} pin - User PIN secret.
 * @returns {Promise<object>} Authentication outcome payload.
 */
export async function login(email, username, pin) {
    return defaultAuthClient.login(email, username, pin);
}

/**
 * Registers a new encrypted cloud profile after fail-closed collision checking.
 *
 * @param {string} email - User email address.
 * @param {string} username - Display username.
 * @param {string} pin - User PIN secret.
 * @returns {Promise<object>} Registration outcome payload.
 */
export async function register(email, username, pin) {
    return defaultAuthClient.register(email, username, pin);
}

/**
 * Encrypts and uploads updated account metadata to Firebase for the active session.
 *
 * @param {string} pushId - Cloud user identifier.
 * @param {CryptoKey} key - Derived session encryption key.
 * @param {object} info - Encrypted account info payload.
 */
export async function syncInfo(pushId, key, info) {
    return defaultAuthClient.syncInfo(pushId, key, info);
}

/**
 * Retrieves the cached session CryptoKey from the default CloudAuthClient instance.
 *
 * @returns {CryptoKey|null} Active CryptoKey or null.
 */
export function getCachedKey() {
    return defaultAuthClient.getCachedKey();
}

/**
 * Clears cloud credentials from memory, PersistentStorage, and account helper caches.
 */
export function clearSession() {
    defaultAuthClient.clearSession();
}
