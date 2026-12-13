import assert from 'node:assert/strict';
import { test } from 'node:test';
import * as support from './index.ts';
import {
  DESK_STATUS,
  TICKET_CATEGORY,
  TICKET_STATUS,
  awaitingMember,
  inScope,
  initialsOf,
  matchesQuery,
  quotaLeft,
  supportErrorText,
  ticketCode,
  ticketStage,
} from './index.ts';

test('one opening with a photo, even when the author later repeats the same text', () => {
  const photo: support.TicketAttachment = {
    id: 'file',
    fileName: 'cow.jpg',
    mediaType: 'image/jpeg',
    sizeBytes: 123,
    state: 'BOUND',
    downloadPath: '/api/v1/attachments/file/content',
  };
  const opening: support.TicketMessage = {
    ticketId: 'ticket',
    id: 'opening',
    senderUserId: 'member',
    sequence: 0,
    createdAt: '2026-12-13T02:49:00Z',
    kind: 'REPLY',
    content: 'Ảnh chụp',
    attachments: [photo],
  };
  const reply = { ...opening, id: 'reply', sequence: 2, attachments: [] };
  const later = { ...reply, id: 'again', sequence: 5, kind: 'REOPEN_REASON' as const };
  const thread = support.buildTicketThread([photo], [opening, reply, later]);
  assert.deepEqual(thread.openingFiles, [photo]);
  assert.deepEqual(thread.replies, [reply, later]);
  assert.deepEqual(support.buildTicketThread([], [opening]).openingFiles, [photo]);
  assert.deepEqual(support.buildTicketThread([], [reply]).replies, [reply]);
  assert.deepEqual(support.buildTicketThread([photo], []).openingFiles, [photo]);
});

test('ticket code is the first six hex digits, upper case, with a hash', () => {
  assert.equal(ticketCode('7c21d0e4-1111-2222-3333-444455556666'), '#7C21D0');
});

test('initials take the last two words of a Vietnamese name', () => {
  assert.equal(initialsOf('Nguyễn Văn Hùng'), 'VH');
  assert.equal(initialsOf('  '), 'K');
});

test('every status and category has a Vietnamese label', () => {
  assert.equal(TICKET_STATUS.RESOLVED.label, 'Đã giải quyết');
  assert.equal(DESK_STATUS.RESOLVED.label, 'Chờ xác nhận');
  assert.equal(TICKET_CATEGORY.TECHNICAL, 'Kỹ thuật');
});

test('stage follows the five steps Gửi → Xử lý → Giải quyết → Xác nhận → Đóng', () => {
  assert.deepEqual(ticketStage('OPEN'), { index: 0, label: 'Gửi', total: 5 });
  assert.deepEqual(ticketStage('IN_PROGRESS'), { index: 1, label: 'Xử lý', total: 5 });
  // RESOLVED: the fix is in, the member still has to confirm.
  assert.deepEqual(ticketStage('RESOLVED'), { index: 3, label: 'Xác nhận', total: 5 });
  assert.deepEqual(ticketStage('CLOSED'), { index: 4, label: 'Đóng', total: 5 });
});

test('only a resolved ticket waits for the member', () => {
  assert.equal(awaitingMember('RESOLVED'), true);
  assert.equal(awaitingMember('IN_PROGRESS'), false);
});

test('open scope is everything but closed; history is closed only', () => {
  assert.equal(inScope('RESOLVED', 'open'), true);
  assert.equal(inScope('CLOSED', 'open'), false);
  assert.equal(inScope('CLOSED', 'closed'), true);
});

test('search matches the title or the short code, with or without hash', () => {
  const t = { id: '7c21d0e4-1111-2222-3333-444455556666', title: 'Face ID không mở được app' };
  assert.equal(matchesQuery(t, 'face id'), true);
  assert.equal(matchesQuery(t, '#7c21'), true);
  assert.equal(matchesQuery(t, '7C21D0'), true);
  assert.equal(matchesQuery(t, 'máng'), false);
  assert.equal(matchesQuery(t, '  '), true);
});

test('quota left is the tighter of the active and daily limits', () => {
  assert.deepEqual(quotaLeft({ activeCount: 1, activeLimit: 3, createdToday: 1, dailyLimit: 5 }), {
    left: 2,
    canCreate: true,
    blockedBy: null,
  });
  assert.deepEqual(quotaLeft({ activeCount: 3, activeLimit: 3, createdToday: 3, dailyLimit: 5 }), {
    left: 0,
    canCreate: false,
    blockedBy: 'active',
  });
  assert.deepEqual(quotaLeft({ activeCount: 1, activeLimit: 3, createdToday: 5, dailyLimit: 5 }), {
    left: 0,
    canCreate: false,
    blockedBy: 'daily',
  });
});

test('error text branches on status and code, never on the server message', () => {
  assert.match(
    supportErrorText({ status: 409, code: 'SUPPORT_TICKET_QUOTA_EXCEEDED' }),
    /giới hạn yêu cầu/,
  );
  assert.match(supportErrorText({ status: 409 }), /vừa được cập nhật/);
  assert.match(supportErrorText({ status: 429 }), /quá nhanh/);
  assert.match(supportErrorText({ status: 400 }), /chưa hợp lệ/);
  assert.match(supportErrorText({ status: 401 }), /đăng nhập/);
  assert.match(supportErrorText(new Error('boom')), /Không kết nối/);
  assert.match(supportErrorText(undefined), /Không kết nối/);
});
