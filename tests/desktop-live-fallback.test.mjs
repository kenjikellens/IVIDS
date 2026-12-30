import test from 'node:test';
import assert from 'node:assert/strict';
import crypto from 'node:crypto';
import net from 'node:net';
import host from '../desktop-live-fallback-host.js';
import { DesktopLiveFallback } from '../app/src/main/assets/main/logic/desktop-live-fallback.js';

const { DesktopLiveFallbackHost } = host;
const digest = async value => crypto.createHash('sha256').update(value).digest('hex');
async function intent() {
    return {action:'webLive',owner:'anon',category:'genre:news',search:'Fixture',rowId:'live_same',
        urlDigest: await digest('https://fixture.invalid/right'),selectedIndex:42};
}

test('native fallback validates exact schema with no URL, headers or stale owner', async () => {
    const value = await intent();
    assert.deepEqual(DesktopLiveFallbackHost.validate(value,'anon'),value);
    const xtream = {...value,rowId:'xtream_12345'};
    assert.deepEqual(DesktopLiveFallbackHost.validate(xtream,'anon'),xtream);
    assert.equal(DesktopLiveFallbackHost.validate({...xtream,rowId:'xtream_'+'x'.repeat(129)},'anon'),null);
    for (const bad of [{...value,owner:'foreign'},{...value,url:'https://fixture.invalid/'},
        {...value,headers:{}},{...value,rowId:'https://user:pass@fixture.invalid/'},{...value,urlDigest:'not-a-digest'},{...value,action:'other'},
        {...value,search:'x'.repeat(513)},{...value,selectedIndex:-1}]) assert.equal(DesktopLiveFallbackHost.validate(bad,'anon'),null);
});

test('authoritative catalog exact variant, pending batch and no changed endpoint autoplay', async () => {
    const value = await intent();
    const wrong = {id:'live_same',url:'https://fixture.invalid/wrong'};
    const sameUrlDifferentId = {id:'live_another',url:'https://fixture.invalid/right'};
    const right = {id:'live_same',url:'https://fixture.invalid/right'};
    const resolver = new DesktopLiveFallback(value,'anon',digest);
    assert.equal((await resolver.match([wrong,sameUrlDifferentId],false,()=>true)).state,'pending');
    const result = await resolver.match([wrong,right],true,()=>true);
    assert.equal(result.state,'matched'); assert.equal(result.row,right);
    assert.equal(resolver.claimMatched(right,()=>true),true);
    assert.equal((await resolver.match([right],true,()=>true)).state,'pending');
    assert.equal((await new DesktopLiveFallback(value,'anon',digest).match([wrong],true,()=>true)).state,'missing');
    assert.equal((await new DesktopLiveFallback(value,'foreign',digest).match([right],true,()=>true)).state,'pending');
});

test('late digest cannot open a retired route or changed account', async () => {
    const value = await intent(); let finish;
    const resolver = new DesktopLiveFallback(value,'anon',()=>new Promise(resolve=>{finish=resolve}));
    let active = true;
    const pending = resolver.match([{id:'live_same',url:'https://fixture.invalid/right'}],true,()=>active);
    active = false; finish(value.urlDigest);
    assert.deepEqual(await pending,{state:'cancelled'});
});

test('pending native category survives delayed/programmatic focus but yields to real input', async () => {
    const value = await intent();
    const exact = {id:value.rowId,url:'https://fixture.invalid/right'};
    const pending = new DesktopLiveFallback(value,'anon',digest);
    let category = value.category;
    const activate = key => { if (pending.allowsCategoryActivation(key)) category = key; };
    const delayedFocus = () => activate('all');
    pending.cancelFromInput({type:'keydown',isTrusted:false});
    pending.cancelFromInput({type:'focus',isTrusted:true});
    delayedFocus();
    assert.equal(category,value.category);
    assert.equal(pending.intent.rowId,value.rowId);
    activate(value.category);
    assert.equal((await pending.match([exact],true,()=>true)).state,'matched');
    assert.equal(pending.claimMatched(exact,()=>true),true);

    const manual = new DesktopLiveFallback(value,'anon',digest);
    assert.equal(manual.allowsCategoryActivation('all'),false);
    manual.cancelFromInput({type:'pointerdown',isTrusted:true});
    assert.equal(manual.intent,null);
    assert.equal(manual.allowsCategoryActivation('all'),true);
    assert.equal((await manual.match([exact],true,()=>true)).state,'pending');
    assert.equal(new DesktopLiveFallback(value,'other',digest).allowsCategoryActivation('all'),true);
});

test('absolute deadline cancels a never-settling digest and releases lock; late digest cannot play', async () => {
    const value = await intent(); const row = {id:value.rowId,url:'https://fixture.invalid/right'};
    let now = 0, expire, finish, cleared = 0;
    const timing = {now:()=>now,timeoutMs:30_000,schedule:(fn,delay)=>{assert.equal(delay,30000);expire=fn;return 1},clear:()=>cleared++};
    const pending = new DesktopLiveFallback(value,'anon',()=>new Promise(resolve=>{finish=resolve}),timing);
    const match = pending.match([row],true,()=>true);
    await Promise.resolve();
    assert.equal(pending.pending,true);
    now=30000; expire();
    assert.deepEqual(await match,{state:'cancelled'});
    assert.equal(pending.pending,false); assert.equal(pending.intent,null); assert.equal(cleared,1);
    finish(value.urlDigest); await Promise.resolve();
    assert.equal(pending.claimMatched(row,()=>true),false);
});

test('delayed exact digest and delayed matched claim both fail after original deadline even with a late timer', async () => {
    const value = await intent(); const row = {id:value.rowId,url:'https://fixture.invalid/right'};
    let now=0, finish;
    const timing={now:()=>now,timeoutMs:30_000,schedule:()=>1,clear:()=>{}};
    const late = new DesktopLiveFallback(value,'anon',()=>new Promise(resolve=>{finish=resolve}),timing);
    const match = late.match([row],true,()=>true); await Promise.resolve();
    now=30001; finish(value.urlDigest);
    assert.deepEqual(await match,{state:'cancelled'}); assert.equal(late.pending,false);
    now=0;
    const claimed = new DesktopLiveFallback(value,'anon',digest,timing);
    assert.equal((await claimed.match([row],true,()=>true)).state,'matched');
    now=30000;
    assert.equal(claimed.claimMatched(row,()=>true),false);
});

test('trusted accessibility click or input between digest and claim wins over autoplay', async () => {
    const value = await intent(); const row = {id:value.rowId,url:'https://fixture.invalid/right'};
    for (const type of ['click','input','keydown','pointerdown']) {
        const fallback = new DesktopLiveFallback(value,'anon',digest);
        assert.equal((await fallback.match([row],true,()=>true)).state,'matched');
        fallback.cancelFromInput({type,isTrusted:true});
        assert.equal(fallback.claimMatched(row,()=>true),false);
    }
    const refreshed = new DesktopLiveFallback(value,'anon',digest);
    assert.equal((await refreshed.match([row],true,()=>true)).state,'matched');
    refreshed.discardMatched(row);
    const replacement = {...row};
    assert.equal((await refreshed.match([replacement],true,()=>true)).state,'matched');
    refreshed.cancelFromInput({type:'click',isTrusted:false});
    assert.equal(refreshed.claimMatched(replacement,()=>true),true);
});

test('browser Window timer APIs keep their required receiver on exact matched claim', async () => {
    const value = await intent(); const row = {id:value.rowId,url:'https://fixture.invalid/right'};
    const realSet=globalThis.setTimeout, realClear=globalThis.clearTimeout;
    let callback, clears=0;
    try {
        globalThis.setTimeout=function(fn) { assert.equal(this,globalThis); callback=fn; return 42; };
        globalThis.clearTimeout=function(id) { assert.equal(this,globalThis); assert.equal(id,42); clears++; };
        const fallback = new DesktopLiveFallback(value,'anon',()=>value.urlDigest);
        assert.equal((await fallback.match([row],true,()=>true)).state,'matched');
        assert.equal(fallback.claimMatched(row,()=>true),true);
        assert.equal(clears,1); assert.equal(fallback.intent,null); assert.equal(fallback.expiry,null);
        callback(); // even a late callback after clear cannot cancel or re-open a completed claim
        assert.equal(clears,1);
    } finally { globalThis.setTimeout=realSet; globalThis.clearTimeout=realClear; }
});

test('timer cleanup failure cannot break cancellation race or accepted exact claim', async () => {
    const value = await intent(), row={id:value.rowId,url:'https://fixture.invalid/right'};
    const timing={schedule:()=>7,clear:()=>{throw new TypeError('Illegal invocation')}};
    const claimed=new DesktopLiveFallback(value,'anon',()=>value.urlDigest,timing);
    assert.equal((await claimed.match([row],true,()=>true)).state,'matched');
    assert.equal(claimed.claimMatched(row,()=>true),true);
    assert.equal(claimed.expiry,null); assert.equal(claimed.intent,null);
    const pending=new DesktopLiveFallback(value,'anon',()=>new Promise(()=>{}),timing);
    const match=pending.match([row],true,()=>true);
    pending.cancel();
    assert.deepEqual(await match,{state:'cancelled'});
    assert.equal(pending.pending,false); assert.equal(pending.expiry,null);
});

/** Actual bounded control transport; not a media/network proxy test. */
async function send(port, token, value) {
    return new Promise((resolve,reject)=>{
        const socket = net.createConnection({host:'127.0.0.1',port:Number(port)});
        let reply = '';
        socket.setTimeout(3000,()=>socket.destroy());
        socket.on('connect',()=>socket.write(token+'\n'+JSON.stringify(value)+'\n'));
        socket.on('data',chunk=>{reply+=chunk});
        socket.on('error',error=>{ if(error.code === 'ECONNRESET') resolve(reply); else reject(error); });
        socket.on('close',()=>resolve(reply));
    });
}

test('owner control requires token, committed operation, and normal child exit marker', async () => {
    const value = await intent();
    const witnessed = [];
    const channel = new DesktopLiveFallbackHost('anon', phase => witnessed.push(phase));
    const prepare = (id, payload=value) => ({phase:'prepare',operationId:id,intent:payload});
    const command = (phase,id) => ({phase,operationId:id});
    try {
        const env = await channel.bind();
        const request = packet => send(env.IVIDS_LIVE_FALLBACK_PORT,env.IVIDS_LIVE_FALLBACK_TOKEN,packet);
        assert.equal(await send(env.IVIDS_LIVE_FALLBACK_PORT,'0'.repeat(64),prepare(1)),'');
        assert.equal(await request(prepare(1,{...value,owner:'other'})),'');
        assert.equal(await request(prepare(1)),'ok\n');
        assert.equal(await request(prepare(2)),''); // no packet overwrite
        assert.equal(await request(command('commit',2)),'');
        assert.equal(await request(command('commit',1)),'ok\n');
        assert.equal(await request(command('cancel',1)),'ok\n'); // stale after commit receipt
        assert.equal(await request(command('cancel',1)),'ok\n'); // lost cancel acknowledgement
        assert.equal(await request(prepare(1)),''); // replay denied
        assert.equal(await request(prepare(2)),'ok\n');
        assert.equal(await request(command('cancel',1)),'ok\n'); // late stale cancel cannot retire 2
        assert.equal(await request(command('commit',2)),'ok\n');
        assert.deepEqual(witnessed,['prepare','commit','cancel','cancel','prepare','cancel','commit']);
        assert.deepEqual(channel.consume('fallback',0),value);
        assert.equal(channel.consume('fallback',0),null);
    } finally {channel.close()}
    for (const [phase, marker, code] of [['prepare','fallback',0],['commit','back',0],['commit','fallback',1]]) {
        const failed = new DesktopLiveFallbackHost('anon');
        try {
            const env = await failed.bind();
            const request = packet => send(env.IVIDS_LIVE_FALLBACK_PORT,env.IVIDS_LIVE_FALLBACK_TOKEN,packet);
            assert.equal(await request(prepare(1)),'ok\n');
            if (phase === 'commit') assert.equal(await request(command('commit',1)),'ok\n');
            assert.equal(failed.consume(marker,code),null);
        } finally {failed.close()}
    }
});


test('canonical catalogue transport is owner-bound, bounded, authenticated and single-use', async () => {
    const host = new DesktopLiveFallbackHost('anon');
    const bytes = Buffer.from('{"channels":[{"id":"xtream_12345","url":"https://fixture.invalid/private"}]}');
    const session = 'one-session';
    let current = true;
    try {
        const env = await host.bind();
        const sha = host.offerCatalogue(bytes, session, () => current);
        assert.equal(sha, await digest(bytes.toString('utf8')));
        const sendCatalogue = (packet, token = env.IVIDS_LIVE_FALLBACK_TOKEN) => new Promise((resolve,reject) => {
            const socket = net.createConnection({host:'127.0.0.1',port:Number(env.IVIDS_LIVE_FALLBACK_PORT)});
            const chunks = [];
            socket.setTimeout(3000,()=>socket.destroy());
            socket.on('connect',()=>socket.write(token+'\n'+JSON.stringify(packet)+'\n'));
            socket.on('data',chunk=>chunks.push(chunk));
            socket.on('error',error=>{ if(error.code === 'ECONNRESET') resolve(Buffer.concat(chunks)); else reject(error); });
            socket.on('close',()=>resolve(Buffer.concat(chunks)));
        });
        const request = {phase:'catalogue',owner:'anon',session};
        assert.equal((await sendCatalogue(request,'0'.repeat(64))).length,0);
        assert.equal((await sendCatalogue({...request,owner:'other'})).length,0);
        assert.equal((await sendCatalogue({...request,session:'other'})).length,0);
        const result = await sendCatalogue(request);
        assert.equal(result.readUInt32BE(),bytes.length);
        assert.deepEqual(result.subarray(4),bytes);
        assert.equal((await sendCatalogue(request)).length,0);
        assert.equal(host.offerCatalogue(bytes, session, () => true),null);
    } finally { host.close(); }
    const stale = new DesktopLiveFallbackHost('anon');
    try {
        assert.ok(stale.offerCatalogue(bytes, session, () => current));
        current = false;
        assert.equal(stale.takeCatalogue({phase:'catalogue',owner:'anon',session}),null);
        current = true;
        assert.equal(stale.takeCatalogue({phase:'catalogue',owner:'anon',session}),null);
    } finally { stale.close(); }
});
