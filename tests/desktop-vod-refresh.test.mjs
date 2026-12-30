import assert from 'node:assert/strict';
import test from 'node:test';
import { DesktopVodHost } from '../desktop-vod-host.js';

/** Supplies an isolated protocol fixture without opening a socket or starting the executable. */
function fixture() {
    const sent = [];
    const replies = [];
    const host = new DesktopVodHost({ isPackaged: false });
    host.active = {
        window: { isDestroyed: () => false, webContents: { send: (...args) => sent.push(args) } },
        socket: { write: raw => replies.push(JSON.parse(raw)) }
    };
    return { host, sent, replies };
}

test('only the current desktop resolver request can reply to its correlated native attempt', () => {
    const { host, sent, replies } = fixture();
    host.requestRefresh(host.active, 1);
    host.requestRefresh(host.active, 2);
    host.refresh(sent[0][1], ['https://example.test/old']);
    assert.deepEqual(replies, []);
    host.refresh(sent[1][1], ['https://example.test/current']);
    assert.deepEqual(replies, [{ id: 2, links: ['https://example.test/current'] }]);
    host.refresh(sent[1][1], ['https://example.test/replay']);
    assert.equal(replies.length, 1);
});

test('invalid resolver replies keep their attempt identity and old packaged clients still receive arrays', () => {
    const { host, sent, replies } = fixture();
    host.requestRefresh(host.active, 3);
    host.refresh(sent[0][1], ['file:///unavailable']);
    host.requestRefresh(host.active, null);
    host.refresh(sent[1][1], ['https://example.test/legacy']);
    assert.deepEqual(replies, [{ id: 3, links: [] }, ['https://example.test/legacy']]);
});

test('native direct-web receipt is one-shot, exact queue-bound and requires normal process exit',()=>{
    const {host}=fixture();const session=host.active;session.ready=true;session.result=null;session.exitCode=null;
    const first='https://owned.invalid/a.mp4',second='https://owned.invalid/b.mp4';
    session.directDigests=new Set([DesktopVodHost.digestSource(first)]);
    host.requestRefresh(session,1);host.refresh(session.refreshId,[second]);
    const digest=DesktopVodHost.digestSource(second);
    assert.equal(host.acceptDirectResult(session,'web-direct:'+digest),true);
    assert.equal(host.acceptDirectResult(session,'web-direct'),false);
    assert.deepEqual(host.finishedResult(session),{action:'direct-web-rejected'});
    session.exitCode=0;assert.deepEqual(host.finishedResult(session),{action:'direct-web',digest});
    const stale={...session,result:null};assert.equal(host.acceptDirectResult(stale,'web-direct'),false);
});
test('foreign manual digest cannot silently fall back; fixed automatic result needs only authenticated socket',()=>{
    const {host}=fixture();const session=host.active;session.ready=true;session.result=null;session.exitCode=0;
    session.directDigests=new Set([DesktopVodHost.digestSource('https://owned.invalid/a.mp4')]);
    assert.equal(host.acceptDirectResult(session,'web-direct:'+DesktopVodHost.digestSource('https://foreign.invalid/a.mp4')),false);
    assert.deepEqual(host.finishedResult(session),{action:'direct-web-rejected'});
    session.result=null;session.ready=false;
    assert.equal(host.acceptDirectResult(session,'web-direct'),true);assert.deepEqual(host.finishedResult(session),{action:'direct-web'});
    session.window.isDestroyed=()=>true;assert.deepEqual(host.finishedResult(session),{action:'direct-web-rejected'});
});
