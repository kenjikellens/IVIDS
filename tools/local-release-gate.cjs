const fs = require('node:fs');
const path = require('node:path');
const os = require('node:os');
const { spawnSync } = require('node:child_process');
const assert = require('node:assert/strict');
const crypto = require('node:crypto');
const { ReleaseArtifactManifest: Inventory } = require('../release-artifact-manifest.js');

/** Builds only a fresh local candidate; never modifies or publishes the root release pair. */
class LocalReleaseGate {
    constructor(root) {
        this.root = root;
        this.package = require(path.join(root, 'package.json'));
        this.version = this.package.version;
        if (!/^\d+\.\d+\.\d+$/.test(this.version)) throw new Error('Invalid release version');
        this.directory = path.join(root, 'build', 'release-candidate-v' + this.version);
        const home = process.env.USERPROFILE;
        this.jdk = process.env.IVIDS_PACKAGING_JDK || process.env.JAVA_HOME || 'C:\\Program Files\\Java\\jdk-17';
        this.sdk = path.join(home, 'AppData', 'Local', 'Android', 'Sdk', 'build-tools', '35.0.0');
        this.cache = path.join(home, 'AppData', 'Local', 'electron-builder', 'Cache');
        this.environment = { ...process.env, JAVA_HOME: this.jdk, IVIDS_PACKAGING_JDK: this.jdk,
            ELECTRON_BUILDER_CACHE: this.cache, npm_config_offline: 'true', CSC_IDENTITY_AUTO_DISCOVERY: 'false',
            HTTP_PROXY: 'http://127.0.0.1:1', HTTPS_PROXY: 'http://127.0.0.1:1', ALL_PROXY: 'http://127.0.0.1:1', NO_PROXY: '' };
    }

    run(command, args, capture = false, verbatim = false) {
        const result = spawnSync(command, args, { cwd: this.root, env: this.environment,
            windowsVerbatimArguments: verbatim,
            encoding: capture ? null : 'utf8', stdio: capture ? 'pipe' : 'inherit', maxBuffer: 64 * 1024 * 1024 });
        if (result.status !== 0 || result.error) throw new Error('Release step failed: ' + path.basename(command));
        return result.stdout;
    }

    cmd(script, args, capture = false) {
        // All executable paths and arguments below originate from the fixed local build manifest.
        const quoted = [script, ...args].map(value => '"' + value.replaceAll('"', '""') + '"').join(' ');
        return this.run(process.env.ComSpec || 'cmd.exe', ['/d', '/s', '/c', '"' + quoted + '"'], capture, true);
    }

    source() {
        const files = ['package.json', 'package-lock.json', 'build.gradle.kts', 'settings.gradle.kts',
            'gradle.properties', 'gradlew.bat', 'app/build.gradle.kts', 'app/proguard-rules.pro',
            'composeApp/build.gradle.kts', 'main.js', 'preload.js', 'desktop-live-host.js',
            'desktop-vod-host.js', 'desktop-stream-proxy.js', 'desktop-live-transfer.js', 'desktop-live-fallback-host.js',
            'release-artifact-manifest.js', 'packaged-release-fixture.js', 'native-search-fixture.js', 'tools/local-release-gate.cjs'];
        const rows = files.map(file => ({ path: file, ...Inventory.file(path.join(this.root, file)) }));
        for (const directory of ['gradle', 'app/src', 'composeApp/src', 'tools', 'tests']) {
            for (const row of Inventory.tree(path.join(this.root, directory))) {
                const file = directory + '/' + row.path;
                if (!files.includes(file)) rows.push({ ...row, path: file });
            }
        }
        return Inventory.digest(JSON.stringify(rows.sort((a, b) => a.path < b.path ? -1 : a.path > b.path ? 1 : 0)));
    }

    original() {
        return { exe: Inventory.file(path.join(this.root, 'IVIDS.exe')), apk: Inventory.file(path.join(this.root, 'IVIDS.apk')) };
    }

    preflight() {
        if (process.platform !== 'win32') throw new Error('Windows portable packaging requires Windows');
        for (const file of [path.join(this.jdk, 'bin', 'jpackage.exe'), path.join(this.sdk, 'aapt.exe'),
            path.join(this.sdk, 'apksigner.bat'), path.join(this.root, 'node_modules', 'electron-builder', 'cli.js'),
            path.join(this.root, 'node_modules', 'electron', 'dist', 'electron.exe'),
            path.join(this.cache, 'nsis'), path.join(this.cache, 'winCodeSign')]) {
            if (!fs.existsSync(file)) throw new Error('Offline dependency unavailable: ' + path.basename(file));
        }
    }

    async stage() {
        this.preflight();
        this.run(process.execPath, ['validate-build-integrity.js']);
        const initial = { source: this.source(), original: this.original() };
        fs.mkdirSync(this.directory); // Refuse to overwrite any existing candidate.
        fs.writeFileSync(path.join(this.directory, 'stage-input.json'), JSON.stringify(initial, null, 2));
        this.cmd(path.join(this.root, 'gradlew.bat'), ['--offline', '--console=plain', '--max-workers=2',
            ':composeApp:desktopTest', ':composeApp:generateSourceEerd', ':composeApp:verifySourceEerd',
            ':composeApp:createDistributable', ':composeApp:verifyDesktopDistribution', ':app:assembleRelease']);
        this.run(process.execPath, [path.join(this.root, 'node_modules/electron-builder/cli.js'), '--win', 'portable',
            '--x64', '--publish', 'never', '--config.directories.output=' + this.directory,
            '--config.electronDist=' + path.join(this.root, 'node_modules/electron/dist'), '--config.npmRebuild=false']);
        const apk = path.join(this.root, 'app/build/outputs/apk/release/app-release.apk');
        fs.copyFileSync(apk, path.join(this.directory, 'IVIDS.apk'), fs.constants.COPYFILE_EXCL);
        await this.verify();
    }

    /** Index ASAR members by canonical name while retaining the separator required by Electron's API. */
    static asarMembers(members) {
        const byName = new Map();
        for (const member of members) {
            if (typeof member !== 'string') throw new Error('Invalid ASAR member path');
            const actual = member.replace(/^[/\\]/, '');
            const canonical = actual.replaceAll('\\', '/');
            if (!canonical || /[:\u0000]/.test(canonical) ||
                canonical.split('/').some(part => !part || part === '.' || part === '..')) {
                throw new Error('Invalid ASAR member path');
            }
            if (byName.has(canonical)) throw new Error('Duplicate ASAR member path');
            byName.set(canonical, actual);
        }
        return byName;
    }

    /** Validates membership and extracts bytes with the original archive member spelling. */
    static asarBytes(asar, filename, members, canonical) {
        assert.ok(members.has(canonical), 'Missing packaged asset: ' + canonical);
        return asar.extractFile(filename, members.get(canonical));
    }

    /** Validate exact normalized ZIP member names, uncompressed lengths and source byte hashes. */
    static async verifyApkAssets(entries, rows) {
        const byName = new Map();
        for (const entry of entries) {
            const name = entry.path;
            const canonical = typeof name === 'string' ? name.replace(/\/$/, '') : '';
            if (!canonical || /[\\:\u0000]/.test(canonical) || canonical.startsWith('/') ||
                canonical.split('/').some(part => !part || part === '.' || part === '..')) throw new Error('Invalid APK ZIP path');
            if (byName.has(canonical)) throw new Error('Duplicate APK ZIP entry');
            byName.set(canonical, entry);
        }
        for (const row of rows) {
            const name = 'assets/' + row.path;
            const entry = byName.get(name);
            assert.ok(entry && entry.type === 'File', 'Missing APK asset: ' + row.path);
            assert.equal(entry.uncompressedSize, row.bytes, 'APK asset length mismatch: ' + row.path);
            const hash = crypto.createHash('sha256');
            let bytes = 0;
            for await (const chunk of entry.stream()) {
                bytes += chunk.length;
                if (bytes > row.bytes) throw new Error('APK asset exceeds declared size');
                hash.update(chunk);
            }
            assert.equal(bytes, row.bytes, 'APK asset byte count differs: ' + row.path);
            assert.equal(hash.digest('hex'), row.sha256, 'APK asset digest mismatch: ' + row.path);
        }
    }

    async verify() {
        const input = JSON.parse(fs.readFileSync(path.join(this.directory, 'stage-input.json'), 'utf8'));
        assert.equal(this.source(), input.source, 'Release input sources changed during stage');
        assert.deepEqual(this.original(), input.original, 'Original release pair changed');
        const exes = fs.readdirSync(this.directory).filter(file => file.endsWith('.exe'));
        assert.equal(exes.length, 1, 'Expected exactly one staged portable executable');
        const exe = path.join(this.directory, exes[0]);
        const apk = path.join(this.directory, 'IVIDS.apk');
        const resources = path.join(this.directory, 'win-unpacked', 'resources');
        const asarPath = path.join(resources, 'app.asar');
        const asar = require('@electron/asar');
        const archived = LocalReleaseGate.asarMembers(asar.listPackage(asarPath, {}));
        const bytes = file => LocalReleaseGate.asarBytes(asar, asarPath, archived, file);
        const expected = this.package.build.files.filter(file => !file.includes('*') && !file.startsWith('!'));
        for (const file of expected) assert.equal(Inventory.digest(bytes(file)), Inventory.file(path.join(this.root, file)).sha256, file);
        for (const row of Inventory.tree(path.join(this.root, 'app/src/main/assets'), name => !name.endsWith('.map'))) {
            const file = 'app/src/main/assets/' + row.path;
            assert.equal(Inventory.digest(bytes(file)), row.sha256, file);
        }
        for (const file of archived.keys()) assert.ok(!/(^|\/)(?:keystore\.properties|local\.properties|[^/]+\.jks|\.env(?:\..*)?)$/i.test(file), 'Private build input packaged');
        const metadata = JSON.parse(bytes('package.json').toString('utf8'));
        assert.equal(metadata.version, this.version);
        const companion = path.join(resources, 'native-live');
        const stagedNative = path.join(this.root, 'composeApp/build/compose/binaries/main/app/IVIDS');
        assert.deepEqual(Inventory.tree(companion), Inventory.tree(stagedNative), 'Packaged native runtime differs from verified image');
        const nativeVersion = this.run('powershell.exe', ['-NoProfile', '-NonInteractive', '-Command',
            "(Get-Item -LiteralPath '" + path.join(companion, 'IVIDS.exe').replaceAll("'", "''") + "').VersionInfo.ProductVersion"], true)
            .toString('utf8').trim();
        assert.equal(nativeVersion, this.version, 'Native launcher version differs');
        const badging = this.run(path.join(this.sdk, 'aapt.exe'), ['dump', 'badging', apk], true).toString('utf8');
        const gradle = fs.readFileSync(path.join(this.root, 'app/build.gradle.kts'), 'utf8');
        const versionCode = Number(/versionCode\s*=\s*(\d+)/.exec(gradle)[1]);
        assert.ok(badging.includes("name='com.kenjigames.ivids' versionCode='" + versionCode + "' versionName='v" + this.version + "'"));
        assert.ok(badging.includes("sdkVersion:'21'"));
        const cert = this.cmd(path.join(this.sdk, 'apksigner.bat'), ['verify', '--print-certs', apk], true).toString('utf8');
        assert.ok(cert.includes('07c57859266118197ee5cdf1725b0b82da1ff93cd4bab6ae958bc3020dbd5994'), 'APK signing key differs');
        const zip = await require('unzipper').Open.file(apk);
        await LocalReleaseGate.verifyApkAssets(zip.files, Inventory.tree(path.join(this.root, 'app/src/main/assets')));
        const output = { version: this.version, versionCode, source: input.source, original: input.original,
            portable: { file: exes[0], ...Inventory.file(exe) }, android: Inventory.file(apk),
            asar: Inventory.file(asarPath).sha256, native: Inventory.treeDigest(companion),
            status: 'package-verified-interactive-acceptance-pending' };
        fs.writeFileSync(path.join(this.directory, 'release-manifest.json'), JSON.stringify(output, null, 2));
        console.log('IVIDS candidate package verified; actual portable and emulator acceptance still pending.');
    }

    acceptWindowsFixture(nonce) {
        assert.match(nonce || '', /^[a-f0-9]{32}$/);
        const fixture = path.join(os.tmpdir(), 'IVIDS-ReleaseProof', 'scratch', 'desktop-parity-' + nonce);
        assert.equal(fs.realpathSync(fixture), fixture);
        const manifestPath = path.join(this.directory, 'release-manifest.json');
        const manifest = JSON.parse(fs.readFileSync(manifestPath, 'utf8'));
        const input = JSON.parse(fs.readFileSync(path.join(this.directory, 'stage-input.json'), 'utf8'));
        this.validateCandidate(manifest, input);
        const result = JSON.parse(fs.readFileSync(path.join(fixture, 'result.json'), 'utf8'));
        assert.equal(result.status, 'passed');
        assert.equal(result.version, manifest.version);
        assert.equal(result.asar, manifest.asar);
        assert.equal(result.native, manifest.native);
        assert.equal(result.webPlaylists, 3);
        assert.equal(result.webDetailItems, 1);
        assert.equal(result.nativeMounted, true);
        assert.equal(result.ownerRestored, true);
        for (const name of ['web-playlists.png', 'web-playlist-detail.png', 'native-playlist-detail.png']) {
            const image = fs.readFileSync(path.join(fixture, name));
            assert.ok(image.length > 1024 && image.toString('ascii', 1, 4) === 'PNG');
        }
        manifest.status = 'windows-accepted-android-acceptance-pending';
        manifest.windowsFixture = nonce;
        fs.writeFileSync(manifestPath, JSON.stringify(manifest, null, 2));
        console.log('Actual portable ASAR and companion fixture accepted; Android acceptance remains pending.');
    }

    validateCandidate(manifest, input) {
        assert.equal(manifest.version, this.version, 'Candidate version differs');
        assert.equal(manifest.source, input.source, 'Candidate manifest source differs');
        assert.equal(this.source(), input.source, 'Candidate source has changed');
        assert.deepEqual(manifest.original, input.original, 'Candidate original manifest differs');
        assert.deepEqual(this.original(), input.original, 'Original release pair changed');
        assert.match(manifest.portable.file, /^[A-Za-z0-9._ -]+\.exe$/i);
        assert.deepEqual(Inventory.file(path.join(this.directory, manifest.portable.file)), {
            bytes: manifest.portable.bytes, sha256: manifest.portable.sha256 });
        assert.deepEqual(Inventory.file(path.join(this.directory, 'IVIDS.apk')), manifest.android, 'Candidate APK changed');
    }
}

if (require.main === module) {
    (async () => {
        const gate = new LocalReleaseGate(path.resolve(__dirname, '..'));
        if (process.argv[2] === '--stage') await gate.stage();
        else if (process.argv[2] === '--verify') await gate.verify();
        else if (process.argv[2] === '--accept-windows-fixture') gate.acceptWindowsFixture(process.argv[3]);
        else throw new Error('Use --stage, --verify or --accept-windows-fixture; no publication command exists.');
    })().catch(error => { console.error(error.message); process.exitCode = 1; });
}
module.exports = { LocalReleaseGate };
