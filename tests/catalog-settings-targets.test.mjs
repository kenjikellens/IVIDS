import assert from 'node:assert/strict';
import test from 'node:test';
import { readFileSync } from 'node:fs';
import { catalogSettingsSelector } from '../app/src/main/assets/main/gui/js/catalog-settings-targets.js';

const directory = readFileSync(new URL('../composeApp/src/commonMain/kotlin/com/kenjigames/ivids/home/MobileSettingsDirectory.kt', import.meta.url), 'utf8');
const legacy = readFileSync(new URL('../app/src/main/assets/main/gui/pages/settings.html', import.meta.url), 'utf8');

test('the native phone directory matches every real legacy settings entry in the same order', () => {
    const targets = Array.from(directory.matchAll(/^\s+\w+\("(\w+)", "settings[_.]/gm), match => match[1]);
    const legacyMobile = legacy.slice(0, legacy.indexOf('<!-- Category 1:'));
    const selectors = Array.from(legacyMobile.matchAll(/ (data-settings-modal|data-category-section)="([\w-]+)"/g),
        match => `[${match[1]}="${match[2]}"]`);
    assert.equal(targets.length, 9);
    assert.deepEqual(targets.map(catalogSettingsSelector), selectors);
});

test('native settings targets never interpret arbitrary selectors or destinations', () => {
    assert.equal(catalogSettingsSelector('https://example.test/'), null);
    assert.equal(catalogSettingsSelector('#account-sign-out-btn'), null);
    assert.equal(catalogSettingsSelector('__proto__'), null);
    assert.equal(catalogSettingsSelector({ id: 'updates' }), null);
});
