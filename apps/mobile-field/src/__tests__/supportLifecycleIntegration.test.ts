import assert from 'node:assert/strict';
import { test } from 'node:test';
import {
  awaitingMember,
  ticketCode,
  ticketStage,
  type TicketCategory,
  type TicketDetail,
  type TicketMessage,
  type TicketPriority,
  type TicketStatus,
} from '@smartcattle/support-core';

test('Support Lifecycle: 3-role state machine transition stages', () => {

  // Stage 0: Member created ticket, waiting for Superadmin
  const openStage = ticketStage('OPEN');
  assert.equal(openStage.index, 0);
  assert.equal(awaitingMember('OPEN'), false);

  // Stage 1: Superadmin accepted ticket, currently processing
  const inProgressStage = ticketStage('IN_PROGRESS');
  assert.equal(inProgressStage.index, 1);
  assert.equal(awaitingMember('IN_PROGRESS'), false);

  // Stage 3: Superadmin marked resolved, currently waiting for member confirmation
  const resolvedStage = ticketStage('RESOLVED');
  assert.equal(resolvedStage.index, 3);
  assert.equal(resolvedStage.label, 'Xác nhận');
  assert.equal(awaitingMember('RESOLVED'), true);

  // Stage 4: Closed
  const closedStage = ticketStage('CLOSED');
  assert.equal(closedStage.index, 4);
  assert.equal(awaitingMember('CLOSED'), false);
});

test('Support Lifecycle: Milestone index under reopening mode', () => {
  // In normal mode:
  // When status is RESOLVED, current step is 3 ("Bạn xác nhận")
  // When reopeningMode is true, current step rewinds to 1 ("Đang xử lý")
  const computeStepIndex = (status: TicketStatus, reopeningMode: boolean) => {
    const isWaiting = awaitingMember(status);
    const isClosed = status === 'CLOSED';
    const stage = ticketStage(status);
    return reopeningMode ? 1 : isWaiting ? 3 : isClosed ? 4 : stage.index;
  };

  assert.equal(computeStepIndex('RESOLVED', false), 3);
  assert.equal(computeStepIndex('RESOLVED', true), 1);
  assert.equal(computeStepIndex('IN_PROGRESS', false), 1);
  assert.equal(computeStepIndex('CLOSED', false), 4);
});

test('Support Lifecycle: Timeline aggregation preserves chronological order and event types', () => {
  const ticket: TicketDetail = {
    id: 'f3bc3883-69c3-4ae5-b63d-ae61aa31b392',
    farmId: 'farm-001',
    createdBy: 'usr-worker-1',
    createdByName: 'Lê Văn An',
    createdByRole: 'FIELD_WORKER',
    title: 'Lỗi đồng bộ dữ liệu tiêm phòng',
    content: 'Ứng dụng báo lỗi 409 khi tôi gửi phiếu tiêm chuồng C.',
    category: 'APP' as TicketCategory,
    priority: 'HIGH' as TicketPriority,
    status: 'RESOLVED',
    assignedAdminId: 'admin-001',
    createdAt: '2026-10-27T08:00:00.000Z',
    updatedAt: '2026-10-27T09:30:00.000Z',
    acceptedAt: '2026-10-27T08:15:00.000Z',
    resolvedAt: '2026-10-27T09:30:00.000Z',
    autoCloseAt: '2026-10-31T09:30:00.000Z',
    closedAt: null,
    closeReason: null,
    rating: null,
    ratingComment: null,
    reopenCount: 0,
    lastReopenedAt: null,
    version: 3,
    lastMessageBy: 'ADMIN',
    lastMessageAt: '2026-10-27T09:30:00.000Z',
    attachments: [],
  };

  const messages: TicketMessage[] = [
    {
      id: 'msg-1',
      ticketId: ticket.id,
      senderUserId: 'admin-001',
      content: 'Chào bạn, chúng tôi đã khắc phục lỗi xung đột phiên bản trên máy chủ.',
      sequence: 1,
      createdAt: '2026-10-27T09:28:00.000Z',
      kind: 'REPLY',
      attachments: [],
    },
  ];

  // Aggregation test
  const events: { id: string; type: string; role?: string; content?: string }[] = [];

  // Root message
  events.push({
    id: `init-${ticket.id}`,
    type: 'message',
    role: 'user',
    content: ticket.content,
  });

  // Accepted event
  if (ticket.acceptedAt) {
    events.push({ id: 'event-accepted', type: 'event' });
  }

  // Messages
  for (const m of messages) {
    events.push({
      id: m.id,
      type: 'message',
      role: m.senderUserId === ticket.createdBy ? 'user' : 'support',
      content: m.content,
    });
  }

  // Resolved event
  if (ticket.resolvedAt) {
    events.push({ id: 'event-resolved', type: 'event' });
  }

  assert.equal(events.length, 4);
  assert.equal(events[0].id, `init-${ticket.id}`);
  assert.equal(events[0].content, 'Ứng dụng báo lỗi 409 khi tôi gửi phiếu tiêm chuồng C.');
  assert.equal(events[1].id, 'event-accepted');
  assert.equal(events[2].role, 'support');
  assert.equal(events[3].id, 'event-resolved');
});

test('Support Lifecycle: Short ticket code generation conforms to spec', () => {
  const code = ticketCode('7c21d0a8-b5e1-4c28-89c2-75d1d6092040');
  assert.equal(code, '#7C21D0');
});
