import assert from 'node:assert/strict';
import { test } from 'node:test';
import { DesktopVodEligibility, DesktopVodDirectReceipt } from '../app/src/main/assets/main/logic/vod/desktop-vod-eligibility.js';

test('native eligibility accepts entire original ordered progressive queue without rewriting',()=>{
    const queue=Object.freeze(['https://owned.invalid/a.MP4?signature=opaque','http://owned.invalid/b.m4v','https://owned.invalid/a.MP4?signature=opaque']);
    const original=[...queue];
    assert.equal(DesktopVodEligibility.allows(queue,queue[1]),true);
    assert.deepEqual(queue,original);
    assert.equal(DesktopVodEligibility.allows(queue,'https://owned.invalid/absent.mp4'),false);
});
test('any mixed HLS, unknown or invalid candidate keeps the whole queue in the existing renderer',()=>{
    const progressive='https://owned.invalid/a.mp4';
    for (const url of ['https://owned.invalid/channel.m3u8','https://owned.invalid/redirect?id=x','https://owned.invalid/file.mkv','ftp://owned.invalid/a.mp4','https://user:pass@owned.invalid/a.mp4','https:owned.invalid/a.mp4',' https://owned.invalid/a.mp4',null,undefined]) {
        assert.equal(DesktopVodEligibility.allows([progressive,url],progressive),false);
    }
    assert.equal(DesktopVodEligibility.allows([],progressive),false);
    assert.equal(DesktopVodEligibility.allows([progressive,,progressive],progressive),false);
    assert.equal(DesktopVodEligibility.allows([progressive],undefined),false);
});

test('manual browser receipt matches exact current descriptor, never a different URL or stale async result',async()=>{
    const {createHash,webcrypto}=await import('node:crypto');
    const rows=[{rawUrl:'https://owned.invalid/a.mp4',url:'/proxy?a'},{rawUrl:'https://owned.invalid/b.mp4',url:'/proxy?b'}];
    const hash=createHash('sha256').update(rows[1].rawUrl).digest('hex');
    const result=await DesktopVodDirectReceipt.find(rows,hash,()=>true,webcrypto.subtle);
    assert.equal(result.index,1);assert.equal(result.stream,rows[1]);
    assert.equal(await DesktopVodDirectReceipt.find(rows,'0'.repeat(64),()=>true,webcrypto.subtle),null);
    let current=true;
    const stale={async digest(...args){const result=await webcrypto.subtle.digest(...args);current=false;return result;}};
    assert.equal(await DesktopVodDirectReceipt.find(rows,hash,()=>current,stale),null);
    const replacing={async digest(...args){const result=await webcrypto.subtle.digest(...args);rows[1]={rawUrl:'https://owned.invalid/new.mp4',url:'/proxy?new'};return result;}};
    assert.equal(await DesktopVodDirectReceipt.find(rows,hash,()=>true,replacing),null);
});
