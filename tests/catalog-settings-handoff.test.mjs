import assert from 'node:assert/strict';
import test from 'node:test';
import { CatalogSettingsHandoff } from '../app/src/main/assets/main/logic/catalog-settings-handoff.js';

test('only the current catalog revision can save once to the profile that opened it', () => {
    const handoff = new CatalogSettingsHandoff();
    const abandoned = handoff.begin('first');
    const current = handoff.begin('second');
    assert.equal(handoff.claim(abandoned, 'first'), false);
    assert.equal(handoff.claim(current, 'second'), true);
    assert.equal(handoff.claim(current, 'second'), false);
    const changed = handoff.begin('second');
    assert.equal(handoff.claim(changed, 'first'), false);
    assert.equal(handoff.claim(changed, 'second'), false);
});
