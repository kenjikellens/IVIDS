const fs = require('node:fs');
const path = require('node:path');
const net = require('node:net');
const crypto = require('node:crypto');
const { spawn } = require('node:child_process');

/** Provides one authenticated, memory-only connection to the packaged video player. */
class DesktopVodHost {
    /** Resolves the fixed launcher independently of renderer input. */
    constructor(app) {
        this.executable = app.isPackaged
            ? path.join(process.resourcesPath, 'native-live', 'IVIDS.exe')
            : path.join(__dirname, 'composeApp', 'build', 'compose', 'binaries', 'main', 'app', 'IVIDS', 'IVIDS.exe');
        this.active = null;
    }

    /** Limits the payload to HTTP candidates, server labels and episode metadata. */
    validate(request) {
        if (!request || !Array.isArray(request.sources) || !request.sources.length ||
            !Array.isArray(request.servers) || !Number.isInteger(request.index) ||
            request.index < 0 || request.index >= request.sources.length) return false;
        if (request.requestId !== undefined && (typeof request.requestId !== 'string' || !/^[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i.test(request.requestId))) return false;
        if (JSON.stringify(request).length > 2 * 1024 * 1024) return false;
        return request.sources.every(url => typeof url === 'string' && /^https?:\/\//i.test(url)) &&
            request.servers.every(server => typeof server?.id === 'string' && typeof server.name === 'string');
    }

    /** Starts the native window and restores its owner when playback ends. */
    open(window, request) {
        if (this.active || process.platform !== 'win32' || !fs.existsSync(this.executable) ||
            !this.validate(request)) return null;
        return new Promise(resolve => {
            const token = crypto.randomBytes(32).toString('hex');
            const server = net.createServer();
            const session = { window, server, child: null, socket: null, ready: false, result: null, exitCode: null,
                requestId: request.requestId ?? null, exitObserved: false, socketEnded: false,
                directDigests: new Set(request.sources.map(DesktopVodHost.digestSource)) };
            let drainTimer = null;
            this.active = session;
            /** Releases the process and IPC channel exactly once. */
            const finish = () => {
                if (this.active !== session) return;
                this.active = null;
                clearTimeout(timer);
                clearTimeout(drainTimer);
                window.removeListener('closed', finish);
                server.close();
                session.socket?.destroy();
                if (session.child?.exitCode === null) session.child.kill();
                if (session.ready && !window.isDestroyed()) {
                    window.show();
                    window.focus();
                }
                resolve(this.finishedResult(session));
            };
            const finishDrained = () => {
                if (this.active !== session) return;
                // An authenticated normal exit with a missing terminal receipt must not invent a selection.
                if (session.exitCode === 0 && session.socket && !session.result) session.result = { action: 'direct-web-rejected' };
                finish();
            };
            session.finish = finish;
            const timer = setTimeout(finish, 25000);
            window.once('closed', finish);
            server.once('error', finish);
            server.on('connection', socket => {
                socket.setEncoding('utf8');
                socket.on('error', () => socket.destroy());
                const markEnded = () => {
                    if (session.socket !== socket || session.socketEnded) return;
                    session.socketEnded = true;
                    if (session.exitObserved) finishDrained();
                };
                socket.once('end', markEnded);
                socket.once('close', markEnded);
                let pending = '';
                socket.on('data', chunk => {
                    if (this.active !== session) return socket.destroy();
                    pending += chunk;
                    if (pending.length > 8192) return socket.destroy();
                    const lines = pending.split('\n');
                    pending = lines.pop();
                    for (const line of lines) {
                        if (session.socket !== socket) {
                            if (session.socket || line !== token || this.active !== session) return socket.destroy();
                            session.socket = socket;
                            server.close();
                            socket.write(JSON.stringify(request) + '\n');
                            continue;
                        }
                        if (line === 'ready') {
                            clearTimeout(timer);
                            session.ready = true;
                            if (!session.exitObserved && !window.isDestroyed()) window.hide();
                        } else if (line === 'refresh' || /^refresh:[1-9]\d{0,11}$/.test(line)) {
                            this.requestRefresh(session, line === 'refresh' ? null : Number(line.slice(8)));
                        } else if (line === 'web-direct' || line.startsWith('web-direct:')) {
                            this.acceptDirectResult(session, line);
                        } else if (!session.result && (line === 'next' || line === 'back')) {
                            session.result = { action: line };
                        } else if (!session.result && line.startsWith('web:')) {
                            const id = line.slice(4);
                            if (request.servers.some(item => item.id === id)) session.result = { action: 'web', id };
                        }
                    }
                });
            });
            server.listen(0, '127.0.0.1', () => {
                if (this.active !== session) return;
                const bounds = window.getBounds();
                session.child = spawn(this.executable, ['--vod'], {
                    stdio: 'ignore', windowsHide: true,
                    env: { ...process.env, IVIDS_VOD_TOKEN: token, IVIDS_VOD_PORT: String(server.address().port),
                        IVIDS_VOD_BOUNDS: [bounds.x, bounds.y, bounds.width, bounds.height].join(',') }
                });
                session.child.once('error', finish);
                session.child.once('exit', code => {
                    session.exitCode = code;
                    session.exitObserved = true;
                    if (code !== 0 || !session.socket || session.socketEnded) finishDrained();
                    else drainTimer = setTimeout(finishDrained, 1000);
                });
            });
        });
    }

    static digestSource(url) { return crypto.createHash('sha256').update(url, 'utf8').digest('hex'); }

    /** Terminal native receipt from the authenticated socket; never accepts a URL or foreign digest. */
    acceptDirectResult(session, line) {
        if (this.active !== session || session.result) return false;
        const digest = /^web-direct:([a-f0-9]{64})$/.exec(line)?.[1];
        if (!session.socket || (line !== 'web-direct' && (!session.ready || !digest || !session.directDigests.has(digest)))) {
            session.result = { action: 'direct-web-rejected' };
            return false;
        }
        session.result = { action: 'direct-web', ...(digest ? { digest } : {}) };
        return true;
    }

    /** A successful decoder handoff is committed only after the actual native process exits normally. */
    finishedResult(session) {
        if (session.result?.action === 'direct-web' && (session.exitCode !== 0 || session.window.isDestroyed()))
            return { action: 'direct-web-rejected' };
        return session.result;
    }

    /** Associates the native attempt with the authorized renderer's new resolver request. */
    requestRefresh(session, attempt) {
        if (this.active !== session || session.window.isDestroyed()) return;
        session.refreshId = crypto.randomUUID();
        session.refreshAttempt = attempt;
        session.window.webContents.send('vod:refresh', session.refreshId, session.requestId ?? null);
    }

    /** Delivers only the current lookup's results to the owning session. */
    refresh(id, links) {
        const session = this.active;
        if (!session?.socket || session.refreshId !== id) return;
        session.refreshId = null;
        const valid = Array.isArray(links) && links.every(url => typeof url === 'string' && /^https?:\/\//i.test(url));
        const packet = items => JSON.stringify(session.refreshAttempt == null ? items : { id: session.refreshAttempt, links: items });
        const reply = packet(valid ? links : []);
        const admitted = valid && reply.length <= 2 * 1024 * 1024;
        session.socket.write((admitted ? reply : packet([])) + '\n');
        if (admitted && session.directDigests) for (const url of links) session.directDigests.add(DesktopVodHost.digestSource(url));
    }

    /** Cancels the child when its originating page is destroyed. */
    cancel(requestId) {
        const session = this.active;
        if (session && session.requestId === (requestId ?? null)) session.finish();
    }
}

module.exports = { DesktopVodHost };
