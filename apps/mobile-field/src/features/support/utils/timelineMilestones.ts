import { translate } from '@smartcattle/i18n';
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
  {
    key: 'send',
    get label() {
      return translate(/*i18n*/ { id: 'field.timelineMilestones.sent', message: 'Đã gửi yêu cầu' });
    },
    defaultTimestamp: '11:58 24-09',
  },
  {
    key: 'processing',
    get label() {
      return translate(
        /*i18n*/ { id: 'field.timelineMilestones.processing', message: 'Đang xử lý' },
      );
    },
    defaultTimestamp: '12:04 24-09',
  },
  {
    key: 'resolved',
    get label() {
      return translate(
        /*i18n*/ { id: 'field.timelineMilestones.resolved', message: 'Đã giải quyết' },
      );
    },
    defaultTimestamp: '14:30 24-09',
  },
  {
    key: 'confirm',
    get label() {
      return translate(
        /*i18n*/ { id: 'field.timelineMilestones.confirm', message: 'Bạn xác nhận' },
      );
    },
    get defaultTimestamp() {
      return translate(
        /*i18n*/ { id: 'field.timelineMilestones.deadline', message: 'trước 28-09' },
      );
    },
  },
  {
    key: 'closed',
    get label() {
      return translate(/*i18n*/ { id: 'field.timelineMilestones.closed', message: 'Đã đóng' });
    },
    defaultTimestamp: '',
  },
];
