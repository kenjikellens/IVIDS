import test from 'node:test';
import assert from 'node:assert/strict';
import { GuideDownloadBudget, indexGuide } from '../app/src/main/assets/main/logic/livetv/guide-work.js';
import { EpgManager as epg } from '../app/src/main/assets/main/logic/livetv/epg-manager.js';

const row = (id, title) => `<programme start="20990101090000 +0000" stop="20990101100000 +0000" channel="${id}"><title>${title}</title></programme>`;
const xml = '<tv>' + [row('alpha', 'One'),row('alpha','Two'),row('beta', 'Other'),row('alpha@be', 'Special &amp; More'), row('alpha', 'Five')].join('') + '</tv>';
const channelOf = tag => epg.normalizeTvgId(epg._decodeXmlEntities(epg._extractAttr(tag, 'channel')));
const turn = () => new Promise(resolve => setImmediate(resolve));

test('indexed guide matches sequential parser for grouped, interleaved, feed and absent channels', async () => {
    const signal = new AbortController().signal;
    const index = await indexGuide(xml, channelOf, signal);
    assert.equal(index.get('alpha').length, 4);
    for (const ids of [new Set(['alpha','alpha@be']), new Set(['beta']),new Set(['missing'])]) {
        assert.deepEqual(await epg.parsePrograms(xml,ids,signal,index),await epg.parsePrograms(xml,ids,signal));
    }
    const selected = await epg.parsePrograms(xml,new Set(['alpha','alpha@be']),signal,index);
    assert.deepEqual(selected.map(p=>p.title), ['One','Two','Special & More','Five']);
});

test('exceeding either metadata cap falls back to the original parser; cancelled index is not cached', async () => {
    const controller = new AbortController();
    assert.equal(await indexGuide(xml,channelOf,controller.signal,1,100),null);
    assert.equal(await indexGuide(xml,channelOf,controller.signal,100,1),null);
    controller.abort();
    const record = {xml};
    assert.equal(await epg.indexRecord(record,controller.signal),null);
    assert.equal(Object.hasOwn(record,'index'),false);
    const signal = new AbortController().signal;
    const [a,b] = await Promise.all([epg.indexRecord(record,signal),epg.indexRecord(record,signal)]);
    assert.ok(a instanceof Map); assert.equal(a,b); assert.equal(a,record.index);
    assert.equal(await epg.indexRecord(record,signal),a);
});

for (const limit of [1,2]) test('download budget ' + limit + ': aborted queued jobs never start; slots last until cleanup', async () => {
    const queue = new GuideDownloadBudget();
    const started = [], release = [], controllers = Array.from({length:5},()=>new AbortController());
    const jobs = controllers.map((c,i)=>queue.run(c.signal,limit,()=>new Promise(resolve=>{started.push(i);release[i]=()=>resolve(String(i));})));
    await turn(); assert.deepEqual(started,Array.from({length:limit},(_,i)=>i));
    controllers[0].abort(); controllers[3].abort();
    assert.equal(await jobs[3],''); await turn(); assert.equal(started.length,limit);
    while(started.length < 4) {
        const next = release.findIndex(fn=>fn); assert.notEqual(next,-1);
        release[next]();release[next] = null;await turn();
    }
    for(const fn of release) if(fn) fn();
    await Promise.all(jobs); await turn();
    assert.deepEqual(started,[0,1,2,4]); assert.equal(queue.active,0); assert.equal(queue.waiting.length,0);
});

test('guide UI API: different selected channels share fetch and index; entity errors do not hide guide',async t=>{
    const url = 'https://fixture.invalid/list.xml';
    const oldWindow = globalThis.window;
    globalThis.window = {location:{hostname:'fixture.invalid',protocol:'https:'}};
    t.after(()=>{epg.clearGuideCache();epg.channelProgramCache.clear();epg.guideLookup.clear();epg.initialized=false;if(oldWindow===undefined)delete globalThis.window;else globalThis.window=oldWindow;});
    epg.initialized = true;
    const guide = id => ({channelId:id,urls:[url]});
    epg.guideLookup.set('alpha',guide('alpha'));epg.guideLookup.set('beta',guide('beta'));
    let requests=0;
    t.mock.method(globalThis,'fetch',async target=>{assert.equal(String(target),url);requests++;return new Response(xml.replace('Other','Local &#99999999; title'));});
    const [a,b] = await Promise.all([epg.getChannelEpgBundle('','','alpha',4),epg.getChannelEpgBundle('','','beta',4)]);
    assert.equal(requests,1);assert.deepEqual(a.upcoming.map(p=>p.title),['One','Two','Five']);
    assert.equal(b.upcoming[0].title,'Local &#99999999; title');
    const record = epg.guideCache.get(url);assert.ok(record.index instanceof Map);
    epg.cancelPendingGuideRequests();assert.equal(await epg.indexRecord(record,epg.getGuideSignal()),record.index);
    assert.equal(await epg.fetchGuideXml(url),xml.replace('Other','Local &#99999999; title'));assert.equal(requests,1);
});

