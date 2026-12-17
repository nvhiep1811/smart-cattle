import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo, useState } from 'react';
import { ApiError } from '@/api/http';
import type { CaseSummary } from '@/api/tenant/healthCases';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { Select } from '@/components/ui/Select';
import { useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useGiveCaseReturn } from '@/hooks/queries/tenant/useHealthCases';
import { usePlanDay } from '@/hooks/queries/tenant/useTaskPlan';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { PersonPicker } from '@/modules/tenant/tasks/components/PersonPicker';
import { peopleOf } from '@/modules/tenant/tasks/dayModel';

const pad = (n: number) => String(n).padStart(2, '0');
const STATUS: Record<string, string> = {
  get PLANNED() {
    return t`Đã giao`;
  },
  get IN_PROGRESS() {
    return t`Đang đưa về`;
  },
};
/** Walking one cow back takes about this long (as the server plans it). */
const MINUTES = 15;

const fieldClass =
  'h-9 rounded-[9px] border-0 bg-surface-sunken px-2.5 text-[14px] text-ink outline-none focus-visible:outline-2 focus-visible:outline-focus';

const failText = (e: unknown) =>
  e instanceof ApiError && e.code === 'WORK_TASK_TIME_CONFLICT'
    ? t`Người này đã có việc trùng giờ. Chọn người hoặc giờ khác.`
    : e instanceof ApiError && e.status === 409
      ? e.serverMessage.includes('full') || e.serverMessage.includes('use')
        ? t`Chuồng đích đang đầy hoặc ngừng dùng.`
        : t`Ca vừa thay đổi. Tải lại rồi thử lại.`
      : t`Chưa giao được. Thử lại.`;

/**
 * Về chuồng (design: luồng làm việc, mục 10): a cow that recovered, or was not sick, still stands in isolation. It
 * goes back to its lot's barn (one lot, one barn), else to a barn the owner picks; the walk back is handed to a
 * person like any task, and the cow moves only when they hand it in. Once handed out, who and when.
 */
export const CaseReturnSection: React.FC<{ item: CaseSummary; today: string }> = ({
  item,
  today,
}) => {
  const { t } = useLingui();
  const give = useGiveCaseReturn();
  const overview = useBarnOverview();
  const { work } = usePlanDay(today);
  const workers = useWorkers();
  const people = useMemo(
    () => peopleOf(workers.data?.items ?? [], work.data ?? []),
    [workers.data, work.data],
  );
  // A cow without a lot's barn goes to one the owner picks: in use, not for isolation, with room.
  const choices = (overview.data?.barns ?? []).filter(
    (b) => b.status === 'ACTIVE' && b.layout.purpose !== 'ISOLATION' && b.occupancy < b.capacity,
  );
  const [picked, setPicked] = useState('');
  const barnId = item.homeBarnId ?? picked;
  const now = new Date();
  const soon = Math.ceil((now.getHours() * 60 + now.getMinutes() + 1) / 15) * 15;
  const [time, setTime] = useState(`${pad(Math.floor(soon / 60) % 24)}:${pad(soon % 60)}`);
  const from = Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5));
  const live = item.returnTaskId && item.returnStatus !== 'COMPLETED';

  return (
    <IosSection title={t`Về chuồng`}>
      {live ? (
        <IosRow
          label={
            item.homeBarnName ? t`Đưa về ${{ homeBarn: item.homeBarnName }}` : t`Đưa về chuồng`
          }
        >
          {item.returnAssignee ?? '—'} · {item.returnAt?.slice(11, 16)} ·{' '}
          {item.returnReview === 'SUBMITTED'
            ? t`đã đưa về, chờ bạn duyệt`
            : (STATUS[item.returnStatus ?? ''] ?? item.returnStatus)}
        </IosRow>
      ) : (
        <div className="flex min-h-14 flex-wrap items-center gap-3 px-4 py-2.5">
          {item.homeBarnId ? (
            <span className="flex min-w-0 flex-1 flex-col">
              <span className="truncate text-[14.5px] font-semibold text-ink">
                <Trans>Về</Trans> {item.homeBarnName}
              </span>
              <span className="text-[12.5px] text-ink-muted">
                <Trans>Chuồng của lô</Trans> {item.lotName}
              </span>
            </span>
          ) : (
            <Select
              value={picked}
              onChange={setPicked}
              aria-label={t`Chuồng đưa về`}
              className="min-w-0 flex-1"
              placeholder={t`Chọn chuồng`}
              options={choices.map((b) => ({
                value: b.id,
                label: b.name,
                description: t`còn ${{ available: b.capacity - b.occupancy }} chỗ`,
              }))}
            />
          )}
          <input
            type="time"
            value={time}
            onChange={(e) => setTime(e.target.value)}
            aria-label={t`Giờ đưa về`}
            className={fieldClass}
          />
          {barnId ? (
            <PersonPicker
              people={people}
              suggestedId={null}
              from={from}
              to={from + MINUTES}
              nowMin={now.getHours() * 60 + now.getMinutes()}
              primary
              busy={give.isPending}
              label={t`Giao đưa ${{ cattleCode: item.cattleCode }} về chuồng lúc ${time}`}
              onPick={(membershipId) =>
                give.mutate({
                  id: item.id,
                  body: { toBarnId: barnId, at: `${today}T${time}:00`, membershipId },
                })
              }
            />
          ) : null}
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
