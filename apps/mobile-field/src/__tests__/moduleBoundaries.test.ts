import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { join, posix, sep } from 'node:path';
import test from 'node:test';
import ts from 'typescript';
import { colors } from '../constants/colors.ts';
import { InvariantViolationError } from '../lib/invariants.ts';
import { colors as themeColors } from '../theme/colors.ts';
import { invariant } from '../utils/invariants.ts';
import { withTimeout } from '../utils/timeout.ts';

test('legacy and current import paths share a single invariant error type', () => {
  assert.throws(() => invariant(false, 'invalid'), InvariantViolationError);
});

test('theme consumers read the canonical palette', () => {
  assert.equal(themeColors, colors);
});

test('label-first timeout preserves the 1800 ms default, override and rejection', async (t) => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const never = new Promise<string>(() => {});
  const fallback = withTimeout('boot', never, 'offline');
  t.mock.timers.tick(1799);
  assert.equal(await Promise.race([fallback, Promise.resolve('waiting')]), 'waiting');
  t.mock.timers.tick(1);
  assert.equal(await fallback, 'offline');
  const short = withTimeout('boot', never, 'slow', 5);
  t.mock.timers.tick(5);
  assert.equal(await short, 'slow');
  assert.equal(await withTimeout('boot', Promise.resolve('ok'), 'slow'), 'ok');
  await assert.rejects(withTimeout('boot', Promise.reject(new Error('disk')), 'slow'), /disk/);
});

test('routes and features use public feature entries; features never import the provider root', () => {
  const root = join(import.meta.dirname, '..');
  const violations: string[] = [];
  for (const entry of readdirSync(root, { recursive: true, encoding: 'utf8' })) {
    const file = entry.split(sep).join('/');
    if (!/^(app|features|components\/ui)\/.*\.tsx?$/.test(file)) continue;
    const source = readFileSync(join(root, file), 'utf8');
    const own = file.match(/^features\/([^/]+)\//)?.[1];
    for (const { fileName } of ts.preProcessFile(source).importedFiles) {
      if (!fileName.startsWith('.') && !fileName.startsWith('@/')) continue;
      const target = (
        fileName.startsWith('@/') ? fileName.slice(2) : posix.join(posix.dirname(file), fileName)
      )
        .replace(/\.tsx?$/, '')
        .replace(/\/index$/, '');
      const [, feature, internal] = target.match(/^features\/([^/]+)(\/.*)?$/) ?? [];
      if (
        (own && target === 'providers') ||
        (feature &&
          (file.startsWith('components/ui/') || (own === feature ? !internal : !!internal)))
      ) {
        violations.push(`${file} → ${fileName}`);
      }
    }
  }
  assert.deepEqual(violations, []);
});
