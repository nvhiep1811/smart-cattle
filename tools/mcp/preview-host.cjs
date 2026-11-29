// Loopback-only MCP Apps host fixture. Never loads .env, credentials or a real backend.
const http = require('node:http');
const { readFileSync } = require('node:fs');
const { resolve } = require('node:path');
const root = resolve(__dirname, '../../services/core-service/src/main/resources/mcp');
const nonce = 'smartcattle-local-fixture';
const config = JSON.stringify({ approvalPrefixes: ['https://core.example.test/api/v1/approvals/mcp/',
  'https://core.example.test/api/v1/approvals/delegated/'] });
const script = readFileSync(resolve(root, 'proposal-view.js'), 'utf8');
const view = readFileSync(resolve(root, 'proposal-view.html'), 'utf8').replaceAll('__NONCE__', nonce)
  .replace('__CONFIG__', config).replace('__SCRIPT__', script);
const source = JSON.stringify(view).replaceAll('<', '\\u003c');
const page = `<!doctype html><html lang="vi"><meta charset="utf-8"><title>SmartCattle — isolated Apps host fixture</title>
<body style="font-family:system-ui;margin:20px;background:#edf2ef"><h1 style="font-size:18px">MCP Apps host fixture — dữ liệu giả</h1>
<iframe title="SmartCattle proposal view" sandbox="allow-scripts" style="background:white;border:1px solid #c9d8d0;width:min(100%,720px);height:540px"></iframe>
<p id="receipt" role="status">Chưa có thao tác điều hướng.</p>
<script nonce="${nonce}">
const frame=document.querySelector('iframe');
const fixture={calls:[],opened:[],initialized:false}; window.fixture=fixture;
const id='11111111-1111-4111-8111-111111111111';
const proposal={proposalId:id,toolName:'care_schedule.create',status:'PENDING',executionStatus:'NOT_EXECUTED',
approvalUrl:'https://core.example.test/api/v1/approvals/mcp/'+id,expiresAt:'2026-10-18T12:00:00Z',executed:false,
preview:{kind:'CATTLE',id},approvalMode:'SELF',reportedActualNotPhysicallyVerified:false};
if (${process.argv.includes('--expired')}) { proposal.status='CONFIRMED_PENDING_EXECUTION'; proposal.executionStatus='EXPIRED'; }
const result={isError:false,structuredContent:proposal};
const send=data=>frame.contentWindow.postMessage(data,'*');
window.addEventListener('message',event=>{
if(event.source!==frame.contentWindow||!event.data||event.data.jsonrpc!=='2.0')return;
const message=event.data; fixture.calls.push(message.method||'response');
if(message.method==='ui/initialize')send({jsonrpc:'2.0',id:message.id,result:{protocolVersion:'2026-01-26',
hostInfo:{name:'SmartCattle fixture',version:'1'},hostCapabilities:{},hostContext:{}}});
else if(message.method==='ui/notifications/initialized'){
fixture.initialized=true;send({jsonrpc:'2.0',method:'ui/notifications/tool-input',params:{arguments:{proposalId:id}}});
send({jsonrpc:'2.0',method:'ui/notifications/tool-result',params:result});
}else if(message.method==='ui/open-link'){
fixture.opened.push(message.params.url);document.getElementById('receipt').textContent='Đã yêu cầu mở link chuẩn; fixture không truy cập website bên ngoài.';
send({jsonrpc:'2.0',id:message.id,result:{}});
}else if(message.method==='tools/call'&&message.params.name==='proposal_get_status')send({jsonrpc:'2.0',id:message.id,result});
else if(message.method==='ui/notifications/size-changed')frame.style.height=Math.min(700,message.params.height)+'px';
});
frame.srcdoc=${source};
</script></body></html>`;
const server = http.createServer((request, response) => {
  if (request.method !== 'GET' || request.url !== '/') { response.writeHead(404).end(); return; }
  response.writeHead(200, { 'Content-Type': 'text/html; charset=utf-8', 'Cache-Control': 'no-store',
    'Content-Security-Policy': `default-src 'none'; script-src 'nonce-${nonce}'; style-src 'unsafe-inline'; frame-src 'self'; base-uri 'none'` });
  response.end(page);
});
server.listen(0, '127.0.0.1', () => console.log(`Fixture: http://127.0.0.1:${server.address().port}/`));
const stop = () => server.close(() => process.exit(0));
process.on('SIGINT', stop); process.on('SIGTERM', stop);
process.stdin.on('data', value => { if (value.toString().trim() === 'stop') stop(); });
