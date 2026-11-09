// Wraps Vietnamese UI text in Lingui macros when a module moves to i18n (docs/architecture/i18n.md).
// Usage, from an app folder: node ../../tools/i18n/codemod.cjs "$(node -p "require.resolve('typescript')")" $(find src/modules/x -name '*.ts*')
//   JSX text → <Trans>; strings in components/hooks → t`` from useLingui (hook inserted); strings in helpers →
//   t`` from @lingui/core/macro; module-level object properties → getters. Values (comparisons, map keys, members
//   of a literal type) stay. Prints a JSON report of what a person must finish: 'module' strings outside any
//   function, 'shadow' (a local `t` hides the macro), 'nested' Vietnamese inside ${}, 'param-default', 'data'.
// Always review the diff, then: pnpm i18n, fill en.po, pnpm i18n:check, and add the folder to i18n-lint.config.js.
const ts = require(process.argv[2]);
const fs = require('fs');
const VN = /[À-ỹ]/;
const INLINE = new Set(['strong', 'b', 'em', 'i', 'span', 'code', 'br', 'a', 'Link', 'small', 'kbd', 'u']);
const SKIP_CALLS = new Set(['includes', 'startsWith', 'endsWith', 'indexOf', 'lastIndexOf', 'localeCompare', 'test',
  'match', 'matchAll', 'replace', 'replaceAll', 'split', 'get', 'has', 'set', 'delete', 'getItem', 'setItem',
  'removeItem', 'querySelector', 'error', 'warn', 'log', 'info', 'debug']);
const report = [];

const esc = (s) => s.replace(/\\/g, '\\\\').replace(/`/g, '\\`').replace(/\$\{/g, '\\${');

for (const file of process.argv.slice(3)) {
  const text = fs.readFileSync(file, 'utf8');
  const sf = ts.createSourceFile(file, text, ts.ScriptTarget.Latest, true, file.endsWith('x') ? ts.ScriptKind.TSX : ts.ScriptKind.TS);
  const edits = [];
  const hookFns = new Set();
  let usesTrans = false, usesReactT = false, usesCoreT = false;
  const wrappedJsxParents = new Set();

  const fnName = (fn) => {
    if (fn.name && ts.isIdentifier(fn.name)) return fn.name.text;
    const p = fn.parent;
    if (p && ts.isVariableDeclaration(p) && ts.isIdentifier(p.name)) return p.name.text;
    if (p && ts.isCallExpression(p) && p.parent && ts.isVariableDeclaration(p.parent) && ts.isIdentifier(p.parent.name)) return p.parent.name.text; // memo/forwardRef
    return null;
  };
  const isFn = (n) => ts.isFunctionDeclaration(n) || ts.isArrowFunction(n) || ts.isFunctionExpression(n) || ts.isMethodDeclaration(n);
  const isComponentOrHook = (fn) => { const n = fnName(fn); return !!n && (/^[A-Z]/.test(n) || /^use[A-Z]/.test(n)); };
  // Nearest component/hook ancestor (strings in its closures use its hook), else 'helper' if inside any function.
  const scopeOf = (node) => {
    let p = node.parent, inFn = false;
    while (p) {
      if (isFn(p)) { inFn = true; if (isComponentOrHook(p)) return p; }
      p = p.parent;
    }
    return inFn ? 'helper' : null;
  };
  const isDataUse = (node) => {
    const p = node.parent;
    if (!p) return false;
    if ((ts.isStringLiteral(node) || ts.isNoSubstitutionTemplateLiteral(node)) && typeValues.has(node.text)) return true;
    if (ts.isImportDeclaration(p) || ts.isExportDeclaration(p) || ts.isLiteralTypeNode(p)) return true;
    if (ts.isBinaryExpression(p) && [ts.SyntaxKind.EqualsEqualsEqualsToken, ts.SyntaxKind.ExclamationEqualsEqualsToken,
      ts.SyntaxKind.EqualsEqualsToken, ts.SyntaxKind.ExclamationEqualsToken].includes(p.operatorToken.kind)) return true;
    if (ts.isCaseClause(p)) return true;
    if (ts.isElementAccessExpression(p) && p.argumentExpression === node) return true;
    if (ts.isPropertyAssignment(p) && p.name === node) return true;
    if (ts.isCallExpression(p) && p.arguments.includes(node)) {
      const c = p.expression;
      const name = ts.isPropertyAccessExpression(c) ? c.name.text : ts.isIdentifier(c) ? c.text : '';
      if (SKIP_CALLS.has(name) || name === 'RegExp') return true;
    }
    if (ts.isNewExpression(p) && ts.isIdentifier(p.expression) && /Error$|RegExp/.test(p.expression.text)) return true;
    if (ts.isArrayLiteralExpression(p) && p.parent && ts.isCallExpression(p.parent)) {
      const c = p.parent.expression;
      if (ts.isPropertyAccessExpression(c) && SKIP_CALLS.has(c.name.text)) return true;
    }
    return false;
  };
  const shadowsT = (node) => {
    for (let p = node.parent; p; p = p.parent) {
      if (isFn(p) && p.parameters.some((q) => ts.isIdentifier(q.name) && q.name.text === 't')) return true;
      if (ts.isVariableDeclaration(p) && ts.isIdentifier(p.name) && p.name.text === 't') return true;
    }
    return false;
  };
  const tFor = (node) => {
    if (shadowsT(node)) return 'shadow';
    const scope = scopeOf(node);
    if (scope === null) return null;
    if (scope === 'helper') { usesCoreT = true; return 'core'; }
    hookFns.add(scope); usesReactT = true; return 'react';
  };
  const literalBody = (node) => {
    if (ts.isStringLiteral(node) || ts.isNoSubstitutionTemplateLiteral(node)) return esc(node.text);
    // Template with ${expr}: keep the raw source between the backticks.
    return text.slice(node.getStart(sf) + 1, node.getEnd() - 1);
  };

  const wrapped = [];
  // Strings that are also members of a literal type in this file are values (type Kind = 'Vỗ béo' | …), not text.
  const typeValues = new Set();
  const scanTypes = (n) => { if (ts.isLiteralTypeNode(n) && ts.isStringLiteral(n.literal)) typeValues.add(n.literal.text); ts.forEachChild(n, scanTypes); };
  scanTypes(sf);
  const visit = (node) => {
    if (wrapped.some(([a, b]) => node.getStart(sf, true) >= a && node.getEnd() <= b)) return;
    // JSX text: wrap the whole inline run of a parent once in <Trans>, else just the text.
    if (ts.isJsxText(node) && VN.test(node.text)) {
      const parent = node.parent;
      if (ts.isJsxElement(parent) && !wrappedJsxParents.has(parent)) {
        const kids = parent.children;
        const tagOf = (el) => ts.isJsxElement(el) ? el.openingElement.tagName.getText(sf) : ts.isJsxSelfClosingElement(el) ? el.tagName.getText(sf) : '';
        const inlineOnly = kids.every((k) => ts.isJsxText(k) || (ts.isJsxExpression(k) && (!k.expression || ts.isIdentifier(k.expression) || ts.isStringLiteral(k.expression)))
          || ((ts.isJsxElement(k) || ts.isJsxSelfClosingElement(k)) && INLINE.has(tagOf(k)) && (ts.isJsxSelfClosingElement(k) || k.children.every((g) => ts.isJsxText(g) || (ts.isJsxExpression(g) && g.expression && ts.isIdentifier(g.expression))))));
        const parentTag = parent.openingElement.tagName.getText(sf);
        if (inlineOnly && parentTag !== 'Trans') {
          wrappedJsxParents.add(parent);
          const first = kids[0], last = kids[kids.length - 1];
          const inner = text.slice(first.getStart(sf, true), last.getEnd());
          const lead = inner.match(/^\s*/)[0], trail = inner.match(/\s*$/)[0];
          edits.push([first.getStart(sf, true), last.getEnd(), lead + '<Trans>' + inner.trim() + '</Trans>' + trail]);
          wrapped.push([first.getStart(sf, true), last.getEnd()]);
          usesTrans = true;
          return;
        }
      }
      if (!(ts.isJsxElement(parent) && wrappedJsxParents.has(parent))) {
        const raw = node.text; const lead = raw.match(/^\s*/)[0], trail = raw.match(/\s*$/)[0];
        const body = raw.trim().replace(/\s+/g, ' ');
        edits.push([node.getStart(sf, true), node.getEnd(), lead + '<Trans>' + body + '</Trans>' + trail]);
        usesTrans = true;
      }
      return;
    }
    if ((ts.isStringLiteral(node) || ts.isNoSubstitutionTemplateLiteral(node) || ts.isTemplateExpression(node)) && VN.test(node.getText(sf))) {
      if (node.parent && ts.isTaggedTemplateExpression(node.parent)) return; // already t``/msg``
      if (ts.isTemplateExpression(node) && node.templateSpans.some((sp) => VN.test(sp.expression.getText(sf)))) {
        report.push({ file, line: sf.getLineAndCharacterOfPosition(node.getStart(sf)).line + 1, kind: 'nested', text: node.getText(sf).slice(0, 80) });
        return;
      }
      if (isDataUse(node)) { report.push({ file, line: sf.getLineAndCharacterOfPosition(node.getStart(sf)).line + 1, kind: 'data', text: node.getText(sf).slice(0, 80) }); return; }
      if (node.parent && ts.isParameter(node.parent) && node.parent.initializer === node) { report.push({ file, line: sf.getLineAndCharacterOfPosition(node.getStart(sf)).line + 1, kind: 'param-default', text: node.getText(sf).slice(0, 80) }); return; }
      if (node.parent && ts.isBindingElement(node.parent) && node.parent.initializer === node) { report.push({ file, line: sf.getLineAndCharacterOfPosition(node.getStart(sf)).line + 1, kind: 'param-default', text: node.getText(sf).slice(0, 80) }); return; }
      const kind = tFor(node);
      if (kind === 'shadow') { report.push({ file, line: sf.getLineAndCharacterOfPosition(node.getStart(sf)).line + 1, kind: 'shadow', text: node.getText(sf).slice(0, 80) }); return; }
      if (!kind) {
        // Module-level object property: a getter translates on every read, so the type stays string.
        const pa = node.parent;
        if (pa && ts.isPropertyAssignment(pa) && pa.initializer === node && (ts.isIdentifier(pa.name) || ts.isStringLiteral(pa.name))) {
          usesCoreT = true;
          const key = ts.isIdentifier(pa.name) ? pa.name.text : JSON.stringify(pa.name.text);
          edits.push([pa.getStart(sf), pa.getEnd(), 'get ' + key + '() { return t`' + literalBody(node) + '`; }']);
          return;
        }
        report.push({ file, line: sf.getLineAndCharacterOfPosition(node.getStart(sf)).line + 1, kind: 'module', text: node.getText(sf).slice(0, 80) }); return;
      }
      const macro = 't`' + literalBody(node) + '`';
      const inAttr = node.parent && ts.isJsxAttribute(node.parent);
      edits.push([node.getStart(sf), node.getEnd(), inAttr ? '{' + macro + '}' : macro]);
      return;
    }
    ts.forEachChild(node, visit);
  };
  visit(sf);
  if (!edits.length) continue;

  // Hooks at the top of each component/hook that now uses t (arrow bodies without braces get a block).
  for (const fn of hookFns) {
    const body = fn.body;
    if (!body || /useLingui\(\)/.test(body.getText(sf))) continue;
    if (ts.isBlock(body)) edits.push([body.getStart(sf) + 1, body.getStart(sf) + 1, '\n  const { t } = useLingui();']);
    else {
      edits.push([body.getStart(sf), body.getStart(sf), '{\n  const { t } = useLingui();\n  return ']);
      edits.push([body.getEnd(), body.getEnd(), ';\n}']);
    }
  }
  edits.sort((a, b) => b[0] - a[0] || b[1] - a[1]);
  let out = text;
  for (const [s, e, r] of edits) out = out.slice(0, s) + r + out.slice(e);
  const imports = [];
  const react = [usesReactT && 'useLingui', usesTrans && 'Trans'].filter(Boolean);
  if (react.length) imports.push(`import { ${react.join(', ')} } from '@lingui/react/macro';`);
  if (usesCoreT) imports.push(`import { t } from '@lingui/core/macro';`);
  out = imports.join('\n') + (imports.length ? '\n' : '') + out;
  fs.writeFileSync(file, out);
}
console.log(JSON.stringify(report, null, 1));
