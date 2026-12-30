const fs = require('node:fs');
const path = require('node:path');
const crypto = require('node:crypto');
const { spawnSync } = require('node:child_process');

/** Publishes only the active profile's Live TV settings under Windows user protection. */
class DesktopLiveTransfer {
    /** Binds the exporter to the Electron application's own secure preference reader. */
    constructor(directory, read) {
        this.directory = directory;
        this.read = read;
    }

    /** Restricts the migration payload to the fields consumed by Live TV. */
    collect(owner) {
        const key = owner === 'anon' ? 'ivids-anon-settings' : 'ivids-acc-' + owner + '-settings';
        const settings = { ...this.read('ivids-settings'), ...this.read(key) };
        const lists = Array.isArray(settings.m3uPlaylists) ? settings.m3uPlaylists : [];
        const urls = (lists.length ? lists.map(item => item?.url) : [settings.m3uUrl])
            .filter(value => typeof value === 'string' && value.trim()).map(value => value.trim());
        const { xtreamServer, xtreamUser, xtreamPassword } = settings;
        const xtream = [xtreamServer, xtreamUser, xtreamPassword].every(v => typeof v === 'string' && v.trim())
            ? { server: xtreamServer, user: xtreamUser, password: xtreamPassword } : null;
        return { owner, urls: [...new Set(urls)], xtream };
    }

    /** Sends bytes through an anonymous pipe to Windows DPAPI without command-line secrets. */
    protect(payload) {
        const executable = path.join(process.env.SystemRoot, 'System32', 'WindowsPowerShell', 'v1.0', 'powershell.exe');
        const command = [
            "$ErrorActionPreference='Stop'",
            'Add-Type -AssemblyName System.Security',
            '$data = New-Object System.IO.MemoryStream',
            '[Console]::OpenStandardInput().CopyTo($data)',
            '$bytes = [Security.Cryptography.ProtectedData]::Protect($data.ToArray(),$null,[Security.Cryptography.DataProtectionScope]::CurrentUser)',
            '[Console]::OpenStandardOutput().Write($bytes,0,$bytes.Length)'
        ].join(';');
        const input = Buffer.from(JSON.stringify(payload));
        try {
            const result = spawnSync(executable, ['-NoProfile', '-NonInteractive', '-Command', command],
                { input, windowsHide: true, timeout: 5000, maxBuffer: 12 * 1024 * 1024 });
            if (result.status !== 0 || !result.stdout?.length) throw new Error('Live TV transfer unavailable');
            return result.stdout;
        } finally {
            input.fill(0);
        }
    }

    /** Replaces the encrypted sidecar and binds it to one particular library export. */
    publish(owner) {
        const data = this.collect(owner);
        const target = path.join(this.directory, 'live-v1.dpapi');
        if (!data.urls.length && !data.xtream) {
            fs.rmSync(target, { force: true });
            return null;
        }
        const transferId = crypto.randomUUID();
        const temporary = target + '.' + transferId + '.tmp';
        try {
            fs.writeFileSync(temporary, this.protect({ ...data, transferId }), { flag: 'wx', mode: 0o600 });
            fs.renameSync(temporary, target);
            return transferId;
        } finally {
            fs.rmSync(temporary, { force: true });
        }
    }
}

module.exports = { DesktopLiveTransfer };
