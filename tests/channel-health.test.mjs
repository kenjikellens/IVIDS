import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { healthId, isHealthId, getBrokenProviderUrls } from '../app/src/main/assets/main/logic/livetv/core/channel-health.js';

const sample = 'HTTPS://EXAMPLE.INVALID/Demo/Stream.TS/';
const normalized = 'example.invalid/demo/stream.ts';
const id = 'ch1_' + createHash('sha256').update(normalized).digest('hex');
test('opaque ID interoperates with the scanner and scheme-less legacy list',async()=>{
    assert.equal(await healthId(sample),id);
    assert.equal(await healthId(normalized),id);
    assert.equal(isHealthId(id),true);
    assert.equal(isHealthId(sample),false);
});
test('advisory filter recognises source URLs after format normalization, never unrelated channels',async()=>{
    const known = new Set([await healthId('https://example.invalid/demo/stream.ts')]);
    const channels = [{url:'https://example.invalid/demo/stream.ts'},{url:'https://other.invalid/demo.m3u8'}];
    const rejected = await getBrokenProviderUrls(channels, known);
    assert.deepEqual([...rejected],['example.invalid/demo/stream.m3u8']);
    assert.equal((await getBrokenProviderUrls(channels,known,()=>false)).size,0);
    assert.equal((await getBrokenProviderUrls(channels,new Set())).size,0);
});
test('release assets contain only unique opaque channel status IDs',async()=>{
    for(const name of ['working','broken']) {
        const path = new URL('../app/src/main/assets/main/logic/livetv/'+name+'-channels.json',import.meta.url);
        const entries=JSON.parse(await readFile(path,'utf8'));
        assert.ok(entries.length>0);
        // Assert a boolean; never print an offending legacy URL.
        assert.ok(entries.every(isHealthId), name+' status list contained a non-opaque entry');
        assert.equal(new Set(entries).size,entries.length);
    }
});

