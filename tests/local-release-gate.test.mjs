import { test } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { spawnSync } from 'node:child_process';
import crypto from 'node:crypto';
import { Readable } from 'node:stream';
import manifestModule from '../release-artifact-manifest.js';
import fixtureModule from '../packaged-release-fixture.js';
import gateModule from '../tools/local-release-gate.cjs';
import searchModule from '../native-search-fixture.js';

const { ReleaseArtifactManifest } = manifestModule;
const { PackagedReleaseFixture, NativeLiveFixture, LiveProofWitness } = fixtureModule;
const { LocalReleaseGate } = gateModule;

test('fixture mode cannot select arbitrary path or operate on a development profile', () => {
    assert.equal(PackagedReleaseFixture.create({ isPackaged: false }, []), null);
    for (const arg of ['--ivids-release-fixture=C:/Users/real-user', '--ivids-release-fixture=../../profile',
        '--ivids-release-fixture=' + 'a'.repeat(32)]) {
        assert.throws(() => PackagedReleaseFixture.create({ isPackaged: false }, [arg]), /Invalid packaged/);
    }
    assert.throws(() => PackagedReleaseFixture.create({ isPackaged: true }, ['--ivids-release-fixture=../../profile']), /Invalid packaged/);
});

test('normal packaged playlist fixture keeps the original gate and distinct typed move rows', () => {
    const seed = PackagedReleaseFixture.playlistSeed();
    assert.deepEqual(seed[0],{id:'fixture-a',name:'Fixture Films',createdAt:42,items:[
        {id:1,title:'Fixture Film',name:'Fixture Film',media_type:'movie',addedAt:42,timestamp:42}
    ]});
    assert.equal(seed.length,2);
    assert.equal(seed[1].id,'fixture-b');
    assert.deepEqual(seed[1].items.map(item=>`${item.media_type}:${item.id}`),
        ['movie:1','tv:1','tv:2','movie:2','movie:3','tv:3','movie:4']);
    assert.equal(new Set(seed[1].items.map(item=>`${item.media_type}:${item.id}`)).size,7);
    assert.ok(seed[1].items.every(item=>Object.keys(item).sort().join(',')==='addedAt,id,media_type,name,timestamp,title'));
    seed[1].items.reverse();
    assert.equal(PackagedReleaseFixture.playlistSeed()[1].items[0].title,'Fixture Movie One');
});

test('fixed live proof media never forwards arbitrary URLs or enables normal runtime', async () => {
    assert.throws(() => PackagedReleaseFixture.create({isPackaged:true}, ['--ivids-live-proof']), /nonce/);
    const fixture = new PackagedReleaseFixture({getAppPath:()=>path.resolve(import.meta.dirname,'..')}, 'not-used', true);
    const normal = new PackagedReleaseFixture({}, 'not-used', false);
    const request = target => ({method:'GET',url:'ivids://app/proxy?url='+encodeURIComponent(target)});
    assert.equal(normal.mediaResponse(request('https://fixture.invalid/segment.ts')).status,403);
    for (const target of ['http://127.0.0.1/','https://fixture.invalid/other','https://example.test/'])
        assert.equal(fixture.mediaResponse(request(target)).status,403);
    const media = fixture.mediaResponse(request('https://fixture.invalid/segment.ts'));
    assert.equal(media.status,200);
    assert.equal(ReleaseArtifactManifest.digest(Buffer.from(await media.arrayBuffer())), 'f3ff67f303b641769a16a0adca37e80b8968150d10d0037ab5ef21b5076b5cc3');
    assert.equal(fixture.mediaResponse(request('https://fixture.invalid/channels.m3u')).status,200);
    assert.equal(fixture.mediaResponse(request('https://fixture.invalid/channel.m3u8')).status,200);
    assert.deepEqual(fixture.liveWitness.snapshot().counts,{playlist:1,manifest:1,segment:1,denied:3});
    assert.equal(normal.liveWitness,null);
    assert.equal(fixture.takeLiveIntent('foreign'),'web');
    assert.equal(fixture.takeLiveIntent('anon').rowId,'live_x3zq0w');
    assert.equal(fixture.takeLiveIntent('anon'),'web');
});

test('live fixture witness keeps bounded fixed observations and never records supplied URL or profile strings', async () => {
    const witness = new LiveProofWitness();
    for (let i=0;i<5000;i++) witness.count('segment');
    witness.count('https://private.invalid');
    await witness.observe({webContents:{executeJavaScript:async()=>({route:'private account',searchExact:true,ready:99,frames:999999,url:'private',token:'secret'})}},'failure');
    const result = witness.snapshot();
    assert.equal(result.counts.segment,4096); assert.equal(Object.keys(result.counts).length,4);
    assert.equal(result.stages.failure.route,'other'); assert.equal(result.stages.failure.ready,4); assert.equal(result.stages.failure.frames,100000);
    assert.equal(result.stages.failure.searchExact,true); assert.equal(JSON.stringify(result).includes('secret'),false);
    assert.equal(JSON.stringify(result).includes('private'),false);
});

test('native button proof cannot substitute the decoder-only simulated intent or arbitrary guide', () => {
    assert.throws(()=>PackagedReleaseFixture.create({isPackaged:true},['--ivids-live-native-proof']),/nonce/);
    assert.throws(()=>PackagedReleaseFixture.create({isPackaged:true},['--ivids-live-native-proof','--ivids-live-proof']),/one live proof/);
    assert.throws(()=>PackagedReleaseFixture.create({isPackaged:false},['--ivids-live-native-proof','--ivids-release-fixture='+'a'.repeat(32)]),/Invalid packaged/);
    const proof = new PackagedReleaseFixture({}, 'not-used', false, true);
    assert.equal(proof.takeLiveIntent('anon'),'web');
    assert.equal(proof.nativeFixture.openGuide('anon','not-used'),null);
    const root=path.join(os.tmpdir(),'IVIDS-ReleaseProof','scratch');
    fs.mkdirSync(root,{recursive:true});
    const dir=path.join(root,'desktop-parity-'+crypto.randomBytes(16).toString('hex'));
    fs.mkdirSync(dir);
    const marker=path.join(dir,'guest-fixture.marker'),guide=path.join(dir,'native-live-guide.json');
    try {
        const native=new NativeLiveFixture(dir);
        assert.equal(native.openGuide('anon',dir),null);
        fs.writeFileSync(marker,'synthetic data only\n',{flag:'wx'});
        assert.equal(native.openGuide('foreign',dir),null);
        assert.equal(native.openGuide('anon',root),null);
        assert.equal(native.openGuide('anon',dir),guide);
        assert.equal(ReleaseArtifactManifest.digest(fs.readFileSync(guide)),'fbd4f3c9d6a4fa2dd3fb128efe2b0ec8ea625cab2f70935e38522d99f69c3ff3');
        assert.equal(native.openGuide('anon',dir),null);
        assert.equal(native.accepts({...NativeLiveFixture.expected,owner:'foreign'}),false);
        assert.equal(native.accepts({...NativeLiveFixture.expected,url:'https://fixture.invalid/channel.m3u8'}),false);
        assert.equal(native.accepts(NativeLiveFixture.expected),true);
        assert.equal(native.acceptHostResult(NativeLiveFixture.expected),'back'); // no actual accessibility action and PNG
        assert.equal(fs.existsSync(path.join(dir,'native-host-receipt.json')),false);
        fs.appendFileSync(guide,' ');
        assert.equal(native.accepts(NativeLiveFixture.expected),false);
    } finally { fs.rmSync(guide,{force:true});fs.rmSync(marker,{force:true});fs.rmdirSync(dir); }
});

test('content manifest is deterministic and detects changed packaged bytes', () => {
    const root = fs.mkdtempSync(path.join(os.tmpdir(), 'ivids-manifest-'));
    try {
        fs.writeFileSync(path.join(root, 'b.txt'), 'second');
        fs.writeFileSync(path.join(root, 'a.txt'), 'first');
        const first = ReleaseArtifactManifest.treeDigest(root);
        assert.deepEqual(ReleaseArtifactManifest.tree(root).map(row => row.path), ['a.txt', 'b.txt']);
        assert.equal(ReleaseArtifactManifest.treeDigest(root), first);
        fs.writeFileSync(path.join(root, 'a.txt'), 'changed');
        assert.notEqual(ReleaseArtifactManifest.treeDigest(root), first);
    } finally { fs.rmSync(root, { recursive: true, force: true }); }
});

test('Electron manifest hashes physical staged ASAR, native launcher and APK with ordinary Node parity',
    { skip: !process.env.IVIDS_TEST_RELEASE_ARTIFACTS }, () => {
    const root = path.resolve(process.env.IVIDS_TEST_RELEASE_ARTIFACTS);
    const files = [path.join(root, 'win-unpacked', 'resources', 'app.asar'),
        path.join(root, 'win-unpacked', 'resources', 'native-live', 'IVIDS.exe'),
        path.join(root, 'IVIDS.apk')];
    const expected = files.map(file => ReleaseArtifactManifest.file(file));
    const electron = path.resolve('node_modules/electron/dist/electron.exe');
    const modulePath = path.resolve('release-artifact-manifest.js');
    const script = 'const { ReleaseArtifactManifest:M }=require(' + JSON.stringify(modulePath) +
        ');console.log(JSON.stringify(' + JSON.stringify(files) + '.map(file=>M.file(file))))';
    const result = spawnSync(electron, ['-e', script], {
        env: { ...process.env, ELECTRON_RUN_AS_NODE: '1' }, encoding: 'utf8', windowsHide: true
    });
    assert.equal(result.status, 0, 'Electron physical artifact hashing failed');
    assert.deepEqual(JSON.parse(result.stdout.trim()), expected);
});

test('release gate cannot accept a path instead of a fixed fixture nonce', () => {
    assert.throws(() => LocalReleaseGate.prototype.acceptWindowsFixture.call({}, '../real-profile'), /regular expression/);
});

test('Windows ASAR paths retain native extraction separators and reject ambiguous paths', () => {
    const members = LocalReleaseGate.asarMembers(['\\app', '\\app\\src', '\\app\\src\\config.xml', '/package.json']);
    const expected = Buffer.from('synthetic asset');
    const asar = {
        extractFile(filename, member) {
            assert.equal(filename, 'fixture.asar');
            assert.equal(member, 'app\\src\\config.xml');
            return expected;
        }
    };
    assert.deepEqual(LocalReleaseGate.asarBytes(asar, 'fixture.asar', members, 'app/src/config.xml'), expected);
    assert.throws(() => LocalReleaseGate.asarBytes(asar, 'fixture.asar', members, 'app/missing'), /Missing packaged asset/);
    assert.throws(() => LocalReleaseGate.asarMembers(['\\app\\a', '/app/a']), /Duplicate/);
    assert.throws(() => LocalReleaseGate.asarMembers(['\\app\\..\\a']), /Invalid/);
    assert.throws(() => LocalReleaseGate.asarMembers(['\\\\server\\a']), /Invalid/);
});

test('desktop native package version is derived from synchronized app version, not a stale literal', () => {
    const root = path.resolve(import.meta.dirname, '..');
    const version = JSON.parse(fs.readFileSync(path.join(root, 'package.json'), 'utf8')).version;
    const android = fs.readFileSync(path.join(root, 'app/build.gradle.kts'), 'utf8');
    const compose = fs.readFileSync(path.join(root, 'composeApp/build.gradle.kts'), 'utf8');
    assert.equal(/versionName\s*=\s*"v?([^"]+)"/.exec(android)[1], version);
    assert.match(compose, /packageVersion\s*=\s*synchronizedDesktopVersion/);
    assert.match(compose, /require\(androidDisplayVersion == synchronizedDesktopVersion\)/);
    assert.doesNotMatch(compose, /packageVersion\s*=\s*"/);
});

test('APK byte verification rejects same-name corruption, duplicate names and ambiguous paths', async () => {
    const bytes = Buffer.from('same length');
    const rows = [{ path: 'a.txt', bytes: bytes.length, sha256: ReleaseArtifactManifest.digest(bytes) }];
    const member = (name, value = bytes) => ({ path: name, type: 'File', uncompressedSize: value.length,
        stream: () => Readable.from([value]) });
    await LocalReleaseGate.verifyApkAssets([member('assets/a.txt')], rows);
    await assert.rejects(() => LocalReleaseGate.verifyApkAssets([member('assets/a.txt', Buffer.from('wrong bytes'))], rows), /digest mismatch/);
    await assert.rejects(() => LocalReleaseGate.verifyApkAssets([member('assets/a.txt'), member('assets/a.txt')], rows), /Duplicate/);
    await assert.rejects(() => LocalReleaseGate.verifyApkAssets([member('assets/a.txt'), member('assets/../assets/a.txt')], rows), /Invalid APK ZIP path/);
});

test('candidate acceptance rejects changed APK bytes and stale source', () => {
    const directory = fs.mkdtempSync(path.join(os.tmpdir(), 'ivids-candidate-fixture-'));
    try {
        const exe = path.join(directory, 'fixture.exe'), apk = path.join(directory, 'IVIDS.apk');
        fs.writeFileSync(exe, 'synthetic portable');
        fs.writeFileSync(apk, 'synthetic APK');
        const original = { exe: 'old', apk: 'old' };
        const manifest = { version: '0.6.8', source: 'source', original,
            portable: { file: 'fixture.exe', ...ReleaseArtifactManifest.file(exe) }, android: ReleaseArtifactManifest.file(apk) };
        const input = { source: 'source', original };
        const gate = { directory, version: '0.6.8', original: () => original, source: () => 'source' };
        const verify = LocalReleaseGate.prototype.validateCandidate;
        verify.call(gate, manifest, input);
        fs.writeFileSync(apk, 'modified APK');
        assert.throws(() => verify.call(gate, manifest, input), /Candidate APK changed/);
        fs.writeFileSync(apk, 'synthetic APK');
        gate.source = () => 'stale';
        assert.throws(() => verify.call(gate, manifest, input), /Candidate source has changed/);
    } finally { fs.rmSync(directory, { recursive: true, force: true }); }
});


test('native search fixture requires separate nonce, exact guest, route and one issued grant',()=> {
    assert.throws(()=>PackagedReleaseFixture.create({isPackaged:true},['--ivids-search-native-proof']),/nonce/);
    assert.throws(()=>PackagedReleaseFixture.create({isPackaged:true},['--ivids-search-native-proof','--ivids-live-native-proof']),/one proof mode/);
    assert.throws(()=>PackagedReleaseFixture.create({isPackaged:false},['--ivids-search-native-proof','--ivids-release-fixture='+'a'.repeat(32)]),/Invalid packaged/);
    const root=path.join(os.tmpdir(),'IVIDS-ReleaseProof','scratch');fs.mkdirSync(root,{recursive:true});
    const dir=path.join(root,'desktop-parity-'+crypto.randomBytes(16).toString('hex'));fs.mkdirSync(dir);
    const marker=path.join(dir,'guest-fixture.marker'),library=path.join(dir,'library-v1.json'),grant=path.join(dir,'native-search-grant.json');
    const proof=new searchModule.NativeSearchFixture(dir),settings={account:null,resume:{section:'Search',query:''}},session=crypto.randomUUID();
    try {
        assert.equal(proof.issue(settings,dir,session,'anon',()=>true),null);
        fs.writeFileSync(marker,'synthetic data only\n');fs.writeFileSync(library,JSON.stringify({activeId:'foreign',profiles:[{id:'foreign'}]}));
        assert.equal(proof.issue(settings,dir,session,'anon',()=>true),null);
        fs.writeFileSync(library,JSON.stringify({activeId:'anon',profiles:[{id:'anon'}]}));
        assert.equal(proof.issue({...settings,account:'foreign'},dir,session,'anon',()=>true),null);
        assert.equal(proof.issue({...settings,resume:{section:'Search',query:'private'}},dir,session,'anon',()=>true),null);
        assert.equal(proof.issue(settings,root,session,'anon',()=>true),null);
        assert.equal(proof.issue(settings,dir,session,'foreign',()=>true),null);
        assert.equal(proof.issue(settings,dir,session,'anon',()=>false),null);
        const env=proof.issue(settings,dir,session,'anon',()=>true);assert.equal(env.IVIDS_NATIVE_SEARCH_PROOF,'fixed-v1');
        assert.equal(JSON.parse(fs.readFileSync(grant,'utf8')).tokenDigest,crypto.createHash('sha256').update(env.IVIDS_SEARCH_TOKEN).digest('hex'));
        assert.equal(proof.issue(settings,dir,session,'anon',()=>true),null);assert.equal(proof.accept(0,'',true,null,'anon',()=>true),false);
        assert.equal(proof.accept(0,'',false,null,'anon',()=>true),false);
        assert.equal(proof.accept(0,'',true,'fixture-timeout','anon',()=>true),false);
        assert.equal(proof.accept(0,'',true,null,'anon',()=>false),false);
    } finally {for(const file of [marker,library,grant])fs.rmSync(file,{force:true});fs.rmdirSync(dir);}
});
