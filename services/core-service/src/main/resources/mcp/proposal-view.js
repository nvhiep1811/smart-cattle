(() => {
  'use strict';
  const el = id => document.getElementById(id);
  const config = JSON.parse(el('config').textContent);
  const uuid = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/;
  const pending = new Map();
  const actions = { 'work_task.create': 'Giao công việc', 'feeding_schedule.create': 'Lập lịch cho ăn',
    'care_schedule.create': 'Lập lịch chăm sóc', 'vaccination_schedule.create': 'Lập lịch tiêm',
    'sale_plan.create': 'Lập kế hoạch bán', 'care_record.create': 'Ghi nhận chăm sóc',
    'feeding_log.create': 'Ghi nhận cho ăn', 'vaccination_record.create': 'Ghi nhận tiêm',
    'growth_record.create': 'Ghi nhận cân', 'cattle_movement.create': 'Điều chuyển bò' };
  const states = { PENDING: 'Chờ phê duyệt', CONFIRMED_PENDING_EXECUTION: 'Đã xác nhận; chờ thực thi',
    REJECTED: 'Đã từ chối', EXPIRED: 'Đã hết hạn' };
  let ready = false, disposed = false, peerOrigin = null, proposal = null, busy = false, initializeId = null;
  const post = data => window.parent.postMessage(data, peerOrigin && peerOrigin !== 'null' ? peerOrigin : '*');
  function request(method, params) {
    if (disposed || pending.size >= 8) return Promise.reject(new Error('Unavailable'));
    const id = crypto.randomUUID();
    if (method === 'ui/initialize') initializeId = id;
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => { pending.delete(id); reject(new Error('Timeout')); }, 10000);
      pending.set(id, { resolve, reject, timer });
      post({ jsonrpc: '2.0', id, method, params });
    });
  }
  function controls() {
    el('open').disabled = !ready || !proposal || busy || disposed;
    el('refresh').disabled = !ready || !proposal || busy || disposed;
  }
  function locator(value) {
    if (!value || !uuid.test(value.proposalId) || typeof value.approvalUrl !== 'string' || value.approvalUrl.length > 2048) return null;
    try {
      const url = new URL(value.approvalUrl);
      if (url.protocol !== 'https:' || url.username || url.password || url.search || url.hash) return null;
      return config.approvalPrefixes.some(prefix => new URL(prefix + value.proposalId).href === url.href) ? url.href : null;
    } catch { return null; }
  }
  function render(result) {
    const value = result?.structuredContent, url = !result?.isError && locator(value);
    if (!url || typeof value.executed !== 'boolean' || !Object.hasOwn(states, value.status)) {
      proposal = null; el('link').textContent = ''; el('link').removeAttribute?.('href');
      el('feedback').textContent = 'Chưa đọc được đề xuất hợp lệ. Hãy kiểm tra trên SmartCattle.';
      controls(); return;
    }
    proposal = { id: value.proposalId, url };
    el('action').textContent = actions[value.toolName] || 'Đề xuất nghiệp vụ';
    el('reference').textContent = value.proposalId;
    el('state').textContent = value.executed ? 'Đã thực thi'
      : value.executionStatus === 'EXPIRED' ? 'Đã hết hạn thực thi' : states[value.status];
    const expiry = typeof value.expiresAt === 'string' ? new Date(value.expiresAt) : null;
    el('expires').textContent = expiry && Number.isFinite(expiry.getTime())
      ? new Intl.DateTimeFormat('vi-VN', { dateStyle: 'short', timeStyle: 'short' }).format(expiry) : 'Kiểm tra trên SmartCattle';
    el('warning').hidden = value.reportedActualNotPhysicallyVerified !== true;
    el('link').textContent = url; el('link').href = url;
    el('feedback').textContent = 'Việc mở liên kết không xác nhận hoặc thực thi đề xuất.';
    controls();
    if (document.documentElement?.scrollHeight) post({ jsonrpc: '2.0', method: 'ui/notifications/size-changed',
      params: { height: Math.min(700, Math.max(240, document.documentElement.scrollHeight)) } });
  }
  function dispose() {
    disposed = true; ready = false;
    for (const item of pending.values()) { clearTimeout(item.timer); item.reject(new Error('Closed')); }
    pending.clear(); controls();
  }
  window.addEventListener('pagehide', dispose);
  window.addEventListener('message', event => {
    if (disposed || event.source !== window.parent) return;
    const data = event.data;
    try { if (!data || data.jsonrpc !== '2.0' || JSON.stringify(data).length > 16384) return; } catch { return; }
    if (!ready) {
      if (data.id !== initializeId || !pending.has(data.id) || data.result?.protocolVersion !== '2026-01-26') return;
      peerOrigin = event.origin; ready = true;
    } else if (event.origin !== peerOrigin) return;
    if (pending.has(data.id)) {
      const item = pending.get(data.id); pending.delete(data.id); clearTimeout(item.timer);
      if (data.error) item.reject(new Error('Host rejected request')); else item.resolve(data.result);
      return;
    }
    if (data.method === 'ui/notifications/tool-result') render(data.params);
    else if (data.method === 'ui/notifications/tool-cancelled') {
      el('feedback').textContent = 'Thao tác MCP đã dừng. Đề xuất không tự được phê duyệt.';
    } else if (data.method === 'ping' && data.id != null) post({ jsonrpc: '2.0', id: data.id, result: {} });
    else if (data.method === 'ui/resource-teardown' && data.id != null) {
      post({ jsonrpc: '2.0', id: data.id, result: {} }); dispose();
    } else if (data.id != null && data.method) post({ jsonrpc: '2.0', id: data.id,
      error: { code: -32601, message: 'Method not found' } });
  });
  el('open').addEventListener('click', async () => {
    if (!ready || !proposal || busy || disposed) return;
    busy = true; controls();
    try { await request('ui/open-link', { url: proposal.url }); }
    catch { el('feedback').textContent = 'Ứng dụng chưa mở được liên kết. Bạn có thể sao chép liên kết bên dưới.'; }
    finally { busy = false; controls(); }
  });
  el('refresh').addEventListener('click', async () => {
    if (!ready || !proposal || busy || disposed) return;
    busy = true; controls();
    try { render(await request('tools/call', { name: 'proposal_get_status', arguments: { proposalId: proposal.id } })); }
    catch { el('feedback').textContent = 'Chưa cập nhật được trạng thái. Hãy kiểm tra trên SmartCattle.'; }
    finally { busy = false; controls(); }
  });
  if (window.parent === window) { el('phase').textContent = 'Hãy mở bản xem trước từ ứng dụng MCP.'; return; }
  request('ui/initialize', { protocolVersion: '2026-01-26', appInfo: { name: 'SmartCattle proposals', version: '1' },
    appCapabilities: {} }).then(() => {
    post({ jsonrpc: '2.0', method: 'ui/notifications/initialized' });
    el('phase').textContent = 'Đã kết nối với ứng dụng MCP'; controls();
  }).catch(() => { el('phase').textContent = 'Ứng dụng chưa hỗ trợ bản xem trước; dùng liên kết SmartCattle.'; });
})();
