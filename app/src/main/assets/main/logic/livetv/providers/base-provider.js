/**
 * BaseStreamProvider Abstract Strategy
 * =====================================
 * Establishes the contract and common lifecycle for all IPTV stream providers.
 * Enforces timeout boundaries, safe network execution, and Channel model normalization.
 */

import { Channel } from '../core/channel.js';
import { fetchLiveResponse } from '../fetch-response.js';

export class BaseStreamProvider {
    /**
     * Initializes the base provider.
     * 
     * @param {string} id - Unique provider key.
     * @param {string} name - Human-readable provider name.
     * @param {Object} [options] - Configuration options.
     */
    constructor(id, name, options = {}) {
        if (new.target === BaseStreamProvider) {
            throw new TypeError('Cannot construct BaseStreamProvider instances directly (abstract class).');
        }
        this.id = id;
        this.name = name;
        this.category = options.category || 'General';
        this.priority = typeof options.priority === 'number' ? options.priority : 50;
        this.enabled = options.enabled !== false;
        this.timeoutMs = options.timeoutMs || 10000;
    }

    /**
     * Abstract method to fetch and return an array of Channel instances.
     * 
     * @returns {Promise<Array<Channel>>} List of resolved channels.
     */
    async fetchChannels() {
        throw new Error(`fetchChannels() must be implemented by concrete subclass ${this.constructor.name}`);
    }

    /**
     * Helper to instantiate a normalized Channel object with provider defaults.
     * 
     * @param {Object} rawData - Channel attributes.
     * @returns {Channel} Standardized Channel entity.
     */
    createChannel(rawData = {}) {
        return new Channel({
            ...rawData,
            sourceName: this.name,
            sourcePriority: this.priority
        });
    }

    /**
     * Fetches provider data within one deadline for the request and its response body.
     * 
     * @param {string} url - Target URL.
     * @param {Function} read - Consumes the successful response body.
     * @returns {Promise<*>} Parsed response body.
     */
    fetchWithTimeout(url, read) {
        return fetchLiveResponse(url, read, this.timeoutMs);
    }
}
