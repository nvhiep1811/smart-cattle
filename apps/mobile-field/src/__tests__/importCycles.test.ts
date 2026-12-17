import assert from 'node:assert/strict';
import { readFileSync, readdirSync } from 'node:fs';
import { join, posix, sep } from 'node:path';
import test from 'node:test';
import ts from 'typescript';

const root = join(import.meta.dirname, '..');
const files = readdirSync(root, { recursive: true, encoding: 'utf8' })
  .map((file) => file.split(sep).join('/'))
  .filter(
    (file) => /\.tsx?$/.test(file) && !file.startsWith('__tests__/') && !file.endsWith('.d.ts'),
  );
const modules = new Map(files.map((file) => [file.replace(/\.tsx?$/, ''), file]));

function runtimeImports(file: string) {
  const source = ts.createSourceFile(
    file,
    readFileSync(join(root, file), 'utf8'),
    ts.ScriptTarget.Latest,
  );
  const imports = new Set<string>();
  for (const node of source.statements) {
    if (!ts.isImportDeclaration(node) && !ts.isExportDeclaration(node)) continue;
    const spec = node.moduleSpecifier;
    if (!spec || !ts.isStringLiteral(spec)) continue;
    const clause = ts.isImportDeclaration(node) ? node.importClause : node;
    if (clause?.isTypeOnly) continue;
    const names = ts.isImportDeclaration(node)
      ? node.importClause?.namedBindings
      : node.exportClause;
    if (
      names &&
      'elements' in names &&
      names.elements.length &&
      !(ts.isImportDeclaration(node) && node.importClause?.name) &&
      names.elements.every((item) => item.isTypeOnly)
    )
      continue;

    const path = spec.text;
    if (!path.startsWith('@/') && !path.startsWith('.')) continue;
    const target = (
      path.startsWith('@/') ? path.slice(2) : posix.join(posix.dirname(file), path)
    ).replace(/\.tsx?$/, '');
    const dependency = modules.get(target) ?? modules.get(target + '/index');
    if (dependency) imports.add(dependency);
  }
  return imports;
}

test('static runtime imports and re-exports have no cycles', () => {
  const path: string[] = [];
  const done = new Set<string>();
  function visit(file: string) {
    if (done.has(file)) return;
    const start = path.indexOf(file);
    if (start !== -1) assert.fail([...path.slice(start), file].join(' → '));
    path.push(file);
    for (const dependency of runtimeImports(file)) visit(dependency);
    path.pop();
    done.add(file);
  }
  for (const file of files) visit(file);
});
