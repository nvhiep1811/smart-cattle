import assert from 'node:assert/strict';
import { test } from 'node:test';
import { shouldHideFieldTabs } from '../lib/fieldNavigation.ts';

test('forms and camera hide the main tabs even with the keyboard closed', () => {
  for (const path of ['/ask', '/change-password', '/support/new', '/self', '/report/42', '/scan']) {
    assert.equal(shouldHideFieldTabs(path, false), true, path);
  }
});

test('main tabs and browse screens stay reachable except while typing', () => {
  for (const path of [
    '/home',
    '/herd',
    '/support',
    '/me',
    '/month',
    '/history',
    '/cow/42',
    '/support/42',
    '/points',
  ]) {
    assert.equal(shouldHideFieldTabs(path, false), false, path);
    assert.equal(shouldHideFieldTabs(path, true), true, path);
  }
});
