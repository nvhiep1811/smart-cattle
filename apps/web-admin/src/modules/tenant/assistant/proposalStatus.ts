import { t } from '@lingui/core/macro';
import type { Proposal } from '@/api/tenant/agent';
import type { ProposalState } from './assistantFeedback';

// A local countdown can expire while execution is in flight. Only a server verdict settles it.
export const needsProposalCheck = (p: Proposal, unverified: ReadonlySet<string>) =>
  unverified.has(p.proposalId) &&
  !p.superseded &&
  p.executionStatus === 'NOT_EXECUTED' &&
  (p.confirmationStatus === 'PENDING' || p.confirmationStatus === 'CONFIRMED_PENDING_EXECUTION');

/** Shared by the conversation and the activity panel; confirmation isn't execution. */
export const proposalStatus = (proposal: Proposal, state: ProposalState, uncertain: boolean) => {
  const work = proposal.toolName === 'work_task.create';
  if (uncertain && state !== 'done') {
    return work ? t`Chưa xác minh đã giao hay chưa` : t`Chưa xác minh kết quả thực hiện`;
  }
  switch (state) {
    case 'pending':
      return work ? t`Bản nháp, chưa giao` : t`Đề xuất, chưa tạo gì`;
    case 'confirmed':
      return work ? t`Đã xác nhận, chưa giao` : t`Đã xác nhận, chưa tạo`;
    case 'done':
      return work ? t`Đã giao` : t`Đã tạo xong`;
    case 'rejected':
      return t`Bạn đã từ chối`;
    case 'superseded':
      return t`Đã thay bằng đề xuất mới`;
    case 'expired':
      return work ? t`Đề xuất đã hết hạn, chưa giao` : t`Hết hạn, chưa tạo gì`;
  }
};
