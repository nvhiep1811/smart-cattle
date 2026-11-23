import { useLingui } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo, useState } from 'react';
import { ApiError } from '@/api/http';
import type { CaseSummary } from '@/api/tenant/healthCases';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { useGiveCaseCull } from '@/hooks/queries/tenant/useHealthCases';
import { usePlanDay } from '@/hooks/queries/tenant/useTaskPlan';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { PersonPicker } from '@/modules/tenant/tasks/components/PersonPicker';
import { peopleOf } from '@/modules/tenant/tasks/dayModel';

const pad = (n: number) => String(n).padStart(2, '0');
/** Culling one cow is planned to take about this long (as the server plans it). */
const MINUTES = 60;

const fieldClass =
  'h-9 rounded-[9px] border-0 bg-surface-sunken px-2.5 text-[14px] text-ink outline-none focus-visible:outline-2 focus-visible:outline-focus';

const failText = (e: unknown) =>
  e instanceof ApiError && e.code === 'WORK_TASK_TIME_CONFLICT'
    ? t`Người này đã có việc trùng giờ. Chọn người hoặc giờ khác.`
    : e instanceof ApiError && e.status === 409
      ? t`Ca vừa thay đổi. Tải lại rồi thử lại.`
      : t`Chưa giao được. Thử lại.`;

/**
 * Tiêu huỷ: a case closed as culled leaves its cow on the farm, waiting. The owner hands the culling to a person
 * (strict: the vet's record and photos); the cow leaves the farm only when the owner accepts the handed-in work, and
 * stays if it is returned. Once handed out: who, when and where it stands; then that the cow has left.
 */
export const CaseCullSection: React.FC<{ item: CaseSummary; today: string }> = ({
  item,
  today,
}) => {
  const { t } = useLingui();
  const give = useGiveCaseCull();
  const { work } = usePlanDay(today);
  const workers = useWorkers();
  const people = useMemo(
    () => peopleOf(workers.data?.items ?? [], work.data ?? []),
    [workers.data, work.data],
  );
  const now = new Date();
  const soon = Math.ceil((now.getHours() * 60 + now.getMinutes() + 1) / 15) * 15;
  const [time, setTime] = useState(`${pad(Math.floor(soon / 60) % 24)}:${pad(soon % 60)}`);
  const from = Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5));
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
        <IosRow label={t`Tiêu huỷ ${item.cattleCode}`}>
          {item.cullAssignee ?? '—'} · {item.cullAt?.slice(11, 16)} · {state}
        </IosRow>
      ) : (
        <div className="flex min-h-14 flex-wrap items-center gap-3 px-4 py-2.5">
          <span className="flex min-w-0 flex-1 flex-col">
            <span className="truncate text-[14.5px] font-semibold text-ink">{t`Chờ tiêu huỷ`}</span>
            <span className="text-[12.5px] text-ink-muted">{t`Cần biên bản thú y và ảnh`}</span>
          </span>
          <input
            type="time"
            value={time}
            onChange={(e) => setTime(e.target.value)}
            aria-label={t`Giờ tiêu huỷ`}
            className={fieldClass}
          />
          <PersonPicker
            people={people}
            suggestedId={null}
            from={from}
            to={from + MINUTES}
            nowMin={now.getHours() * 60 + now.getMinutes()}
            primary
            busy={give.isPending}
            label={t`Giao tiêu huỷ ${item.cattleCode} lúc ${time}`}
            onPick={(membershipId) =>
              give.mutate({ id: item.id, body: { at: `${today}T${time}:00`, membershipId } })
            }
          />
        </div>
      )}
      {give.isError && (
        <p className="m-0 px-4 py-2 text-[13px] font-semibold text-danger">
          {failText(give.error)}
        </p>
      )}
    </IosSection>
  );
};
