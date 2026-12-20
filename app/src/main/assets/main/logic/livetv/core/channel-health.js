import { Channel } from './channel.js';
import { StreamOptimizer } from './stream-optimizer.js';

// Health is advisory; no endpoint is persisted or placed in the DOM. Classification
// is done in short batches with native crypto instead of blocking the guide thread.
const bytes = new TextEncoder();
const hex = Array.from({length: 256}, (_, i) => i.toString(16).padStart(2, '0'));
export const isHealthId = id => typeof id === 'string' && /^ch1_[0-9a-f]{64}$/.test(id);

export async function healthId(value) {
    const key = typeof value === 'string' ? Channel.normalizeUrl(value) : '';
    if (!key || !globalThis.crypto?.subtle) return null;
    const digest = new Uint8Array(await globalThis.crypto.subtle.digest('SHA-256', bytes.encode(key)));
    return 'ch1_' + Array.from(digest, b => hex[b]).join('');
}

export async function getBrokenProviderUrls(channels, known, active = () => true) {
    const rejected = new Set();
    if (!Array.isArray(channels) || !known.size || !globalThis.crypto?.subtle) return rejected;
    for (let i = 0; i < channels.length && active(); i += 32) {
        const part = channels.slice(i, i + 32);
        await Promise.all(part.map(async item => {
            const raw = item?.url;
            const key = typeof raw === 'string' ? Channel.normalizeUrl(raw) : '';
            if (!key) return;
            const optimized = Channel.normalizeUrl(StreamOptimizer.optimizeStreamUrl(raw) || key);
            if (known.has(await healthId(key)) || (optimized !== key && known.has(await healthId(optimized)))) {
                rejected.add(optimized);
            }
        }));
    }
    return rejected;
}
