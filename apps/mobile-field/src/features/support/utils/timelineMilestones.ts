/**
 * Support Ticket Timeline Milestones - Pure domain definitions
 * Decoupled from React Native runtime for testability and portability.
 */

export interface MilestoneStepDefinition {
  key: 'send' | 'processing' | 'resolved' | 'confirm' | 'closed';
  label: string;
  defaultTimestamp: string;
}

export const TICKET_MILESTONE_DEFINITIONS: MilestoneStepDefinition[] = [
  { key: 'send', label: 'Đã gửi yêu cầu', defaultTimestamp: '11:58 24-09' },
  { key: 'processing', label: 'Đang xử lý', defaultTimestamp: '12:04 24-09' },
  { key: 'resolved', label: 'Đã giải quyết', defaultTimestamp: '14:30 24-09' },
  { key: 'confirm', label: 'Bạn xác nhận', defaultTimestamp: 'trước 28-09' },
  { key: 'closed', label: 'Đã đóng', defaultTimestamp: '' },
];

