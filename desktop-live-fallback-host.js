const crypto = require('node:crypto');
const net = require('node:net');

/** One owner-bound control message, never a media proxy or a route supplied by the child. */
class DesktopLiveFallbackHost {
    constructor(owner, fixturePhase = null) {
        this.fixturePhase = fixturePhase;
        this.owner = owner;
        this.token = crypto.randomBytes(32).toString('hex');
        this.server = net.createServer();
        this.sockets = new Set();
        this.pending = null;
        this.catalogue = null;
        this.catalogueTimer = null;
        this.lastOperationId = 0;
        this.closed = false;
        this.server.on('connection', socket => this.receive(socket));
    }

    static validate(value, owner) {
        if (!value || Array.isArray(value) || typeof value !== 'object' ||
            Object.keys(value).sort().join(',') !== 'action,category,owner,rowId,search,selectedIndex,urlDigest') return null;
        const {action, category, search, rowId, urlDigest, selectedIndex} = value;
        if (typeof owner !== 'string' || !/^[A-Za-z0-9_-]{1,100}$/.test(owner) || value.owner !== owner || action !== 'webLive' ||
            typeof category !== 'string' || !/^(?:all|favorites|sports|(?:country|genre):[a-z ]{1,100})$/.test(category) ||
            typeof search !== 'string' || search.length > 512 || /[\u0000-\u001f]/.test(search) ||
            typeof rowId !== 'string' || !/^(?:live_|sport_|xtream_)[A-Za-z0-9_.-]{1,128}$/.test(rowId) ||
            typeof urlDigest !== 'string' || !/^[a-f0-9]{64}$/.test(urlDigest) ||
            !Number.isInteger(selectedIndex) || selectedIndex < 0 || selectedIndex > 100000) return null;
        return Object.freeze({action, owner, category, search, rowId, urlDigest, selectedIndex});
    }

    /** The normal native child may consume one exact bounded catalogue in memory, never on disk. */
    offerCatalogue(bytes, session, ownerIsCurrent) {
        if (this.closed || this.catalogue || this.catalogueTimer || !Buffer.isBuffer(bytes) ||
            !bytes.length || bytes.length > 32 * 1024 * 1024 || !ownerIsCurrent()) return null;
        const sha = crypto.createHash('sha256').update(bytes).digest('hex');
        this.catalogue = { bytes, session, ownerIsCurrent, expires: performance.now() + 25000 };
        this.catalogueTimer = setTimeout(() => { this.catalogue = null; }, 25000);
        this.catalogueTimer.unref?.();
        return sha;
    }

    takeCatalogue(packet) {
        const offer = this.catalogue;
        if (!offer) return null;
        if (performance.now() >= offer.expires || !offer.ownerIsCurrent()) {
            this.catalogue = null;
            return null;
        }
        if (Object.keys(packet).sort().join(',') !== 'owner,phase,session' ||
            packet.session !== offer.session || packet.owner !== this.owner) return null;
        this.catalogue = null;
        return offer.bytes;
    }

    /** Bind only the ephemeral loopback control socket, token passed to the owned child environment. */
    async bind() {
        await new Promise((resolve, reject) => {
            this.server.once('error', reject);
            this.server.listen(0, '127.0.0.1', () => {
                this.server.removeListener('error', reject);
                this.server.on('error', () => this.close());
                resolve();
            });
        });
        return { IVIDS_LIVE_FALLBACK_PORT: String(this.server.address().port), IVIDS_LIVE_FALLBACK_TOKEN: this.token };
    }

    receive(socket) {
        if (this.closed || socket.remoteAddress !== '127.0.0.1' || this.sockets.size >= 4) return socket.destroy();
        this.sockets.add(socket);
        socket.setTimeout(2_000, () => socket.destroy());
        socket.on('error', () => socket.destroy());
        socket.once('close', () => this.sockets.delete(socket));
        let pending = Buffer.alloc(0);
        socket.on('data', chunk => {
            if (this.closed || pending.length + chunk.length > 8192) return socket.destroy();
            pending = Buffer.concat([pending, chunk]);
            const first = pending.indexOf(10), last = first >= 0 ? pending.indexOf(10, first + 1) : -1;
            if (first < 0 || last < 0) return;
            if (last !== pending.length - 1 || first !== 64 || !crypto.timingSafeEqual(pending.subarray(0, first), Buffer.from(this.token))) return socket.destroy();
            try {
                const packet = JSON.parse(pending.subarray(first + 1, last).toString('utf8'));
                if (packet?.phase === 'catalogue') {
                    const bytes = this.takeCatalogue(packet);
                    if (!bytes) return socket.destroy();
                    const size = Buffer.alloc(4);
                    size.writeUInt32BE(bytes.length);
                    socket.write(size);
                    socket.end(bytes);
                    return;
                }
                if (!this.apply(packet)) return socket.destroy();
                this.fixturePhase?.(packet.phase);
                socket.end('ok\n');
            } catch { socket.destroy(); }
        });
    }

    /** A monotonic, session-local id bounds replay state without retaining historical intents. */
    apply(packet) {
        if (!packet || Array.isArray(packet) || typeof packet !== 'object') return false;
        const {operationId: id, phase} = packet;
        if (!Number.isInteger(id) || id < 1 || id > 1_000_000_000) return false;
        const keys = Object.keys(packet).sort().join(',');
        if (phase === 'prepare') {
            if (keys !== 'intent,operationId,phase' || this.pending || id <= this.lastOperationId) return false;
            const intent = DesktopLiveFallbackHost.validate(packet.intent, this.owner);
            if (!intent) return false;
            this.lastOperationId = id;
            this.pending = {id, intent, committed:false};
            return true;
        }
        if (keys !== 'operationId,phase') return false;
        if (phase === 'cancel') {
            if (this.pending?.id === id) { this.pending = null; return true; }
            // Lost prepare/cancel replies can be retried; never cancel a different operation.
            if (!this.pending && id >= this.lastOperationId) { this.lastOperationId = id; return true; }
            return id < this.lastOperationId;
        }
        if (phase === 'commit' && this.pending?.id === id) {
            this.pending.committed = true;
            return true;
        }
        return false;
    }

    /** The process exit marker and a committed operation, not a received packet alone, authorize navigation. */
    consume(marker, exitCode) {
        const accepted = marker === 'fallback' && exitCode === 0 && this.pending?.committed ? this.pending.intent : null;
        this.close();
        return accepted;
    }

    close() {
        if (this.closed) return;
        this.closed = true;
        this.pending = null;
        this.catalogue = null;
        if (this.catalogueTimer !== null) clearTimeout(this.catalogueTimer);
        this.catalogueTimer = null;
        this.token = '';
        this.server.close();
        for (const socket of this.sockets) socket.destroy();
        this.sockets.clear();
    }
}
module.exports = { DesktopLiveFallbackHost };
