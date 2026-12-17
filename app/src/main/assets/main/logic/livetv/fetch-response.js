/** Fetch and consume a Live TV response within one deadline, with optional caller cancellation. */
export async function fetchLiveResponse(url, read, timeoutMs, signal) {
    const controller = new AbortController();
    /** Stop the network request if the owning page releases it. */
    const abort = () => controller.abort();
    const timeout = setTimeout(abort, timeoutMs);
    signal?.addEventListener('abort', abort, { once: true });
    try {
        if (signal?.aborted) abort();
        const response = await fetch(url, { signal: controller.signal });
        if (!response.ok) {
            throw new Error(`HTTP ${response.status}`);
        }
        return await read(response);
    } finally {
        controller.abort();
        clearTimeout(timeout);
        signal?.removeEventListener('abort', abort);
    }
}

/** Decode a UTF-8 response with a byte ceiling, cancelling the body if it exceeds the limit. */
export async function readLiveText(response, maxBytes) {
    const size = Number(response.headers.get('content-length'));
    if (size > maxBytes) {
        await response.body?.cancel().catch(() => {});
        throw new RangeError('Live TV response exceeds its size limit');
    }

    const decoder = new TextDecoder('utf-8');
    if (typeof response.body?.getReader !== 'function') {
        const encoding = response.headers.get('content-encoding');
        if (!Number.isSafeInteger(size) || size <= 0 || (encoding && encoding !== 'identity')) {
            throw new RangeError('Unable to verify Live TV response size');
        }
        const buffer = await response.arrayBuffer();
        if (buffer.byteLength > maxBytes) throw new RangeError('Live TV response exceeds its size limit');
        return decoder.decode(buffer);
    }

    const reader = response.body.getReader();
    const parts = [];
    let bytes = 0;
    try {
        while (true) {
            const { done, value } = await reader.read();
            if (done) break;
            bytes += value.byteLength;
            if (bytes > maxBytes) {
                await reader.cancel().catch(() => {});
                throw new RangeError('Live TV response exceeds its size limit');
            }
            parts.push(decoder.decode(value, { stream: true }));
        }
        parts.push(decoder.decode());
        return parts.join('');
    } finally {
        reader.releaseLock();
    }
}
