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

test('real XMLTV parser certifies known empty channels but not absent, malformed or cancelled feeds', async t => {
    const url = 'https://fixture.invalid/partial.xml';
    const malformedUrl = 'https://fixture.invalid/malformed.xml';
    const partial = '<tv><channel id="known-empty"><display-name>Empty</display-name></channel>' +
        '<!-- <channel id="comment-only"/> -->' + row('actual', 'Actual show') +
        '<programme channel="invalid-programme" start="not-a-date" stop="20990101100000"><title>Invalid</title></programme></tv>';
    const oldWindow = globalThis.window;
    globalThis.window = {location:{hostname:'fixture.invalid',protocol:'https:'}};
    t.after(() => {epg.clearGuideCache();epg.channelProgramCache.clear();epg.guideLookup.clear();epg.initialized=false;if(oldWindow===undefined)delete globalThis.window;else globalThis.window=oldWindow;});
    epg.initialized = true;
    for (const id of ['absent','known-empty','actual','invalid-programme','comment-only']) epg.guideLookup.set(id,{channelId:id,urls:[url]});
    epg.guideLookup.set('malformed',{channelId:'malformed',urls:[malformedUrl]});
    t.mock.method(globalThis,'fetch',async target => {
        if (String(target) === url) return new Response(partial);
        assert.equal(String(target), malformedUrl);
        return new Response('<tv><channel id="malformed"/><unclosed></tv>');
    });
    const bundle = id => epg.getChannelEpgBundle('', '', id);
    assert.equal((await bundle('absent')).resolved,false);
    assert.equal((await bundle('known-empty')).resolved,true);
    assert.equal((await bundle('actual')).resolved,true);
    assert.equal((await bundle('actual')).upcoming[0].title,'Actual show');
    assert.equal((await bundle('invalid-programme')).resolved,false);
    assert.equal((await bundle('comment-only')).resolved,false);
    assert.equal((await bundle('malformed')).resolved,false);
    // Both legacy arrays remain empty; repeat selects prove explicit status survives cache hits.
    assert.deepEqual(await epg.getProgramsForChannel('absent'),[]);
    assert.deepEqual(await epg.getProgramsForChannel('known-empty'),[]);
    assert.equal((await bundle('absent')).resolved,false);
    assert.equal((await bundle('known-empty')).resolved,true);
    const controller = new AbortController(); controller.abort();
    const record = {xml:partial};
    assert.equal(await epg.certifyRecord(record,controller.signal),null);
    assert.equal(Object.hasOwn(record,'certifiedChannels'),false);
});

test('XML certificate rejects invalid declarations, processing instructions and forbidden characters', async () => {
    const body = '<tv><channel id="known-empty"/></tv>';
    const signal = new AbortController().signal;
    const certify = xml => epg.certifyRecord({xml}, signal);
    const declaration = '<?xml version="1.0" encoding="UTF-8" standalone="yes"?>';
    for (const xml of [
        `<tv><?xml version="1.0"?><channel id="known-empty"/></tv>`,
        `<tv><??><channel id="known-empty"/></tv>`,
        `<??>${body}`,
        `<?xml encoding="UTF-8" version="1.0"?>${body}`,
        `<?xml version="1.0"?>${declaration}${body}`,
        ` ${declaration}${body}`,
        `${body}<?other instruction?>`,
        '<tv><channel id="known-empty"/>\uD800</tv>',
        '<tv><channel id="known-empty" code="\uDC00"/></tv>',
        '<tv><channel id="known-empty"/>\uFFFE</tv>',
        '<tv><channel id="known-empty"/><!--\uFFFF--></tv>',
        '<tv><channel id="known-empty"/><![CDATA[\uD800]]></tv>'
    ]) assert.equal(await certify(xml), null, JSON.stringify(xml));
    for (const xml of [body, `\uFEFF${declaration}\n${body}`, `\uFEFF  \n${body}`,
        '<tv><channel id="known-empty"><display-name>Valid \uD83D\uDE80</display-name></channel></tv>']) {
        const ids = await certify(xml);
        assert.ok(ids?.has('known-empty'), JSON.stringify(xml));
    }
});

