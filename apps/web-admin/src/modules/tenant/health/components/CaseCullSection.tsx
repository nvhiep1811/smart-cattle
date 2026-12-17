import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { Link } from 'react-router-dom';
import type { CaseSummary } from '@/api/tenant/healthCases';
import { IosRow, IosSection } from '@/components/ui/IosPanel';

/**
 * Tiêu huỷ, as it stands: the culling is handed out with the decision (the footer's Tiêu huỷ opens CullTaskSheet), so
 * this section only shows who does it, when and where it stands. The cow leaves the farm only when the owner
 * accepts the handed-in work, and stays if it is returned. Once handed out: who, when and where it stands; then that
 * the cow has left.
 */
export const CaseCullSection: React.FC<{ item: CaseSummary }> = ({ item }) => {
  const { t } = useLingui();
  const live = item.cullTaskId && item.cullStatus !== 'COMPLETED';
  const state =
    item.cullReview === 'SUBMITTED'
      ? t`đã làm, chờ bạn duyệt`
      : item.cullReview === 'RETURNED'
        ? t`bạn đã trả lại`
        : item.cullStatus === 'IN_PROGRESS'
          ? t`đang làm`
          : t`đã giao`;

  return (
    <IosSection title={t`Tiêu huỷ`}>
      {item.exited ? (
        <IosRow label={t`Bò`}>{t`Đã rời trại`}</IosRow>
      ) : live ? (
        <div className="flex min-h-14 items-center gap-3 px-4 py-2.5">
          <span className="flex min-w-0 flex-1 flex-col">
            <span className="truncate text-[14.5px] font-semibold text-ink">
              {item.cullAssignee ?? '—'} · {item.cullAt?.slice(11, 16)}
            </span>
            <span className="text-[12.5px] text-ink-muted">{state}</span>
          </span>
          {/* Handed in: the owner reviews it in Duyệt kết quả; accepted, the cow leaves and the case ends. */}
          {item.cullReview === 'SUBMITTED' && (
            <Link
              to={`/app/approvals?id=${item.cullTaskId}`}
              className="inline-flex h-9 shrink-0 items-center rounded-[10px] bg-brand px-4 text-[14px] font-bold text-on-brand no-underline hover:bg-brand-hover"
            >
              {t`Duyệt`}
            </Link>
          )}
        </div>
      ) : (
        // Only after a hand-out failed: the case's footer offers Giao tiêu huỷ (never a button here).
        <IosRow label={t`Tiêu huỷ ${{ cattleCode: item.cattleCode }}`}>{t`Chưa giao`}</IosRow>
      )}
    </IosSection>
  );
};
