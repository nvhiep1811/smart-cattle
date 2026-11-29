const { test } = require('node:test');
const assert = require('node:assert/strict');
const { readFileSync, existsSync } = require('node:fs');
const { resolve } = require('node:path');
const vm = require('node:vm');
const { webcrypto } = require('node:crypto');

const view = resolve(__dirname, '../../../services/core-service/src/main/resources/mcp/proposal-view.js');
const source = existsSync(view) ? readFileSync(view, 'utf8') : ''; // Missing implementation must fail the handshake behavior.
const id = '11111111-1111-4111-8111-111111111111';
const tick = () => new Promise(setImmediate);

function fixture(t) {
  const sent = [], handlers = new Map(), elements = new Map();
  const element = name => {
    if (!elements.has(name)) elements.set(name, { textContent: '', disabled: true, hidden: false, href: '',
      addEventListener(event, handler) { this[event] = handler; } });
    return elements.get(name);
  };
  element('config').textContent = JSON.stringify({ approvalPrefixes: ['https://core.example.test/api/v1/approvals/mcp/',
    'https://core.example.test/api/v1/approvals/delegated/'] });
  const parent = { postMessage(message, origin) { sent.push({ message, origin }); } };
  const window = { parent, addEventListener(name, handler) { handlers.set(name, handler); } };
  const sandbox = { window, document: { getElementById: element }, URL, crypto: webcrypto, setTimeout, clearTimeout,
    console, Intl, Date, Map, Set, Promise, JSON };
  vm.runInNewContext(source, sandbox, { timeout: 1000 });
  t.after(() => handlers.get('pagehide')?.());
  const emit = (data, origin = 'https://host.example.test', sender = parent) => handlers.get('message')?.({ data, origin, source: sender });
  async function initialize() {
    assert.equal(sent[0]?.message.method, 'ui/initialize');
    emit({ jsonrpc: '2.0', id: sent[0].message.id, result: { protocolVersion: '2026-01-26',
      hostInfo: { name: 'Fixture', version: '1' }, hostCapabilities: {}, hostContext: {} } });
    await tick();
    assert.ok(sent.some(item => item.message.method === 'ui/notifications/initialized'));
  }
  const result = (url = `https://core.example.test/api/v1/approvals/mcp/${id}`) => ({ jsonrpc: '2.0',
    method: 'ui/notifications/tool-result', params: { isError: false, structuredContent: { proposalId: id,
      toolName: 'care_schedule.create', status: 'PENDING', executionStatus: 'NOT_EXECUTED', approvalUrl: url,
      expiresAt: '2026-10-18T12:00:00Z', executed: false, preview: { kind: 'CATTLE', id }, approvalMode: 'SELF' } } });
  return { sent, emit, initialize, element, result, parent };
}

test('standard handshake enables only canonical navigation and bounded status refresh', async t => {
  const f = fixture(t); await f.initialize(); f.emit(f.result());
  assert.equal(f.element('open').disabled, false);
  const pending = f.element('open').click(); await tick();
  const open = f.sent.find(item => item.message.method === 'ui/open-link');
  assert.equal(open.message.params.url, `https://core.example.test/api/v1/approvals/mcp/${id}`);
  assert.equal(open.origin, 'https://host.example.test');
  f.emit({ jsonrpc: '2.0', id: open.message.id, result: {} }); await pending;
  const refresh = f.element('refresh').click(); await tick();
  const call = f.sent.find(item => item.message.method === 'tools/call');
  assert.equal(call.message.params.name, 'proposal_get_status');
  assert.equal(call.message.params.arguments.proposalId, id);
  f.emit({ jsonrpc: '2.0', id: call.message.id, result: f.result().params }); await refresh;
  assert.ok(f.sent.every(item => !/approve|execute|confirm|reject/.test(item.message.method)));
});

test('messages from a different frame or changed origin cannot replace the displayed proposal', async t => {
  const f = fixture(t); await f.initialize(); f.emit(f.result());
  const url = f.element('link').textContent;
  const spoof = f.result('https://evil.example/phish');
  f.emit(spoof, 'https://host.example.test', {}); f.emit(spoof, 'https://evil.example');
  assert.equal(f.element('link').textContent, url); assert.equal(f.element('open').disabled, false);
});

for (const bad of ['javascript:alert(1)', 'https://evil.example/phish',
  `https://core.example.test/api/v1/approvals/mcp/${id}?token=secret`,
  'https://core.example.test/api/v1/approvals/mcp/22222222-2222-4222-8222-222222222222']) {
  test(`untrusted approval locator is not made actionable: ${bad}`, async t => {
    const f = fixture(t); await f.initialize(); f.emit(f.result(bad));
    assert.equal(f.element('open').disabled, true);
    assert.equal(f.element('link').textContent, '');
  });
}

test('an Accept notification is not a business decision or a server tool call', async t => {
  const f = fixture(t); await f.initialize(); f.emit(f.result()); const count = f.sent.length;
  f.emit({ jsonrpc: '2.0', method: 'ui/approve', params: { action: 'accept', proposalId: id } });
  assert.equal(f.sent.length, count); assert.equal(f.element('state').textContent, 'Chờ phê duyệt');
});

test('Owner delegation uses the actual delegated approval route without adding an inline decision', async t => {
  const f = fixture(t); await f.initialize();
  const expected = `https://core.example.test/api/v1/approvals/delegated/${id}`;
  f.emit(f.result(expected));
  assert.equal(f.element('open').disabled, false); assert.equal(f.element('link').textContent, expected);
  assert.equal(f.element('state').textContent, 'Chờ phê duyệt');
});

test('confirmed but execution-expired proposal is not shown as still waiting to execute', async t => {
  const f = fixture(t); await f.initialize();
  const expired = f.result();
  Object.assign(expired.params.structuredContent, { status: 'CONFIRMED_PENDING_EXECUTION', executionStatus: 'EXPIRED' });
  f.emit(expired);
  assert.equal(f.element('state').textContent, 'Đã hết hạn thực thi');
  assert.equal(f.element('open').disabled, false); // Existing human result/link remains readable, never actionable here.
});

test('durably executed result remains executed after the original approval window', async t => {
  const f = fixture(t); await f.initialize();
  const completed = f.result();
  Object.assign(completed.params.structuredContent, { status: 'CONFIRMED_PENDING_EXECUTION', executionStatus: 'SUCCEEDED', executed: true });
  f.emit(completed);
  assert.equal(f.element('state').textContent, 'Đã thực thi');
});
