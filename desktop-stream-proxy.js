const http = require('node:http');
const https = require('node:https');
const dns = require('node:dns/promises');
const net = require('node:net');
const { Readable } = require('node:stream');

const deniedIPv4 = new net.BlockList();
const deniedIPv6 = new net.BlockList();
for (const [network, bits] of [
    ['0.0.0.0', 8], ['10.0.0.0', 8], ['100.64.0.0', 10], ['127.0.0.0', 8],
    ['169.254.0.0', 16], ['172.16.0.0', 12], ['192.0.0.0', 24], ['192.0.2.0', 24],
    ['192.168.0.0', 16], ['198.18.0.0', 15], ['198.51.100.0', 24], ['203.0.113.0', 24], ['224.0.0.0', 3]
]) deniedIPv4.addSubnet(network, bits, 'ipv4');
for (const [network, bits] of [['::', 96], ['::ffff:0:0', 96], ['2001::', 23], ['2001:db8::', 32], ['2002::', 16], ['fc00::', 7], ['fe80::', 10], ['ff00::', 8]]) {
    deniedIPv6.addSubnet(network, bits, 'ipv6');
}
const publicIPv6 = new net.BlockList();
publicIPv6.addSubnet('2000::', 3, 'ipv6');

/** Classifies numeric upstream addresses before opening a network connection. */
function isPublicAddress(address) {
    const family = net.isIP(address);
    if (family === 4) return !deniedIPv4.check(address, 'ipv4');
    if (family === 6) return publicIPv6.check(address, 'ipv6') && !deniedIPv6.check(address, 'ipv6');
    return false;
}

/** Resolves a stream URL once and supplies its vetted addresses directly to the network lookup callback. */
async function openUpstream(rawUrl, headers, signal, redirects = 0) {
    if (redirects > 5 || signal.aborted) throw new Error('Stream request cancelled or redirected too often');
    const target = new URL(rawUrl);
    if (!['http:', 'https:'].includes(target.protocol) || target.username || target.password) throw new Error('Forbidden stream URL');
    const hostname = target.hostname.replace(/^\[|\]$/g, '');
    const literalFamily = net.isIP(hostname);
    const addresses = literalFamily ? [{ address: hostname, family: literalFamily }] : await dns.lookup(hostname, { all: true });
    if (!addresses.length || addresses.some(entry => !isPublicAddress(entry.address))) throw new Error('Forbidden upstream address');
    const transport = target.protocol === 'https:' ? https : http;
    const response = await new Promise((resolve, reject) => {
        const upstream = transport.request(target, {
            headers, signal, agent: false,
            lookup: (host, options, callback) => {
                if (options.all) callback(null, addresses);
                else callback(null, addresses[0].address, addresses[0].family);
            }
        }, resolve);
        upstream.setTimeout(8000, () => upstream.destroy(new Error('Upstream timeout')));
        upstream.on('error', reject);
        upstream.end();
    });
    if ([301, 302, 303, 307, 308].includes(response.statusCode) && response.headers.location) {
        response.destroy();
        return openUpstream(new URL(response.headers.location, target).href, headers, signal, redirects + 1);
    }
    return { response, target };
}

/** Rewrites playlist entries and URI attributes through the same validated media route. */
function rewriteManifest(text, target, requestUrl) {
    const query = new URLSearchParams(requestUrl.search);
    query.delete('raw');
    const proxied = value => {
        const absolute = new URL(value, target);
        if (!['http:', 'https:'].includes(absolute.protocol)) return value;
        query.set('url', absolute.href);
        return '/proxy?' + query.toString();
    };
    return text.split(/\r?\n/).map(line => {
        const trimmed = line.trim();
        if (!trimmed) return line;
        if (trimmed.startsWith('#')) return line.replace(/URI="([^"]+)"/g, (match, uri) => `URI="${proxied(uri)}"`);
        return proxied(trimmed);
    }).join('\n');
}

/** Serves remote media and metadata with bounded manifest buffering and no executable response types. */
async function handleDesktopStreamRequest(request) {
    const requestUrl = new URL(request.url);
    if (request.method !== 'GET' || !requestUrl.searchParams.has('url')) return new Response('Invalid stream request', { status: 400 });
    const headers = { 'User-Agent': 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0.0.0 Safari/537.36', Accept: '*/*', 'Accept-Encoding': 'identity' };
    for (const [key, name] of [['referer', 'Referer'], ['origin', 'Origin'], ['user-agent', 'User-Agent']]) {
        const value = requestUrl.searchParams.get(key);
        if (value && value.length < 2048 && !/[\r\n]/.test(value)) headers[name] = value;
    }
    const range = request.headers.get('range');
    if (range) headers.Range = range;
    let response;
    try {
        const upstream = await openUpstream(requestUrl.searchParams.get('url'), headers, request.signal);
        response = upstream.response;
        const status = response.statusCode || 502;
        const type = String(response.headers['content-type'] || 'application/octet-stream');
        const resultHeaders = new Headers({
            'Content-Type': /^(video\/|audio\/|application\/(?:octet-stream|json|gzip|vnd\.apple\.mpegurl|x-mpegurl)|text\/(?:plain|vtt))/i.test(type) ? type : 'text/plain; charset=utf-8',
            'Cache-Control': 'no-store', 'X-Content-Type-Options': 'nosniff', 'Content-Security-Policy': "sandbox; default-src 'none'"
        });
        for (const key of ['content-length', 'content-range', 'accept-ranges', 'content-encoding', 'retry-after']) {
            if (response.headers[key]) resultHeaders.set(key, String(response.headers[key]));
        }
        if (status === 204 || status === 304) {
            response.destroy();
            return new Response(null, { status, headers: resultHeaders });
        }
        if (status >= 200 && status < 300 && status !== 206 && requestUrl.searchParams.get('raw') !== '1' && (/\.m3u8$/i.test(upstream.target.pathname) || /mpegurl/i.test(type))) {
            const chunks = [];
            let size = 0;
            for await (const chunk of response) {
                size += chunk.length;
                if (size > 8 * 1024 * 1024) throw new Error('Manifest too large');
                chunks.push(chunk);
            }
            const text = Buffer.concat(chunks).toString('utf8');
            const manifest = /#EXT-X-/i.test(text) ? rewriteManifest(text, upstream.target, requestUrl) : text;
            resultHeaders.set('Content-Type', 'application/vnd.apple.mpegurl');
            resultHeaders.delete('Content-Length');
            resultHeaders.delete('Content-Encoding');
            return new Response(manifest, { status, headers: resultHeaders });
        }
        return new Response(Readable.toWeb(response), { status, headers: resultHeaders });
    } catch (error) {
        response?.destroy();
        return new Response('Stream request unavailable', { status: request.signal.aborted ? 499 : 502, headers: { 'Content-Type': 'text/plain', 'Cache-Control': 'no-store' } });
    }
}

module.exports = { handleDesktopStreamRequest, isPublicAddress };
