import { useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import { ApiError } from '@/api/http';
import { Select } from '@/components/ui/Select';
import type { CarePlanEdit } from '@/api/tenant/careTemplates';
import { useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useCarePlanMutations, useCarePlans } from '@/hooks/queries/tenant/useCareTemplates';
import { useRunningLots } from '@/hooks/queries/tenant/useIntake';
import { useLotKeepers, useRunningLotKeepers } from '@/hooks/queries/tenant/useTaskPlan';
import { ForkNameDialog } from '@/modules/tenant/lots/components/ForkNameDialog';
import { PlanTaskSheet, sheetField } from '@/modules/tenant/lots/components/PlanTaskSheet';
import { toCareTask } from '@/modules/tenant/lots/careCalendar';
import { dayMonth } from '@/modules/tenant/lots/lotLabels';
import { clock, type Person } from '../dayModel';
import { PersonMark } from './TeamFreePanel';
import { freeLotBarns } from '../intakeBarns';
import { lotBarnIds } from '@/api/tenant/herd';

const DAY = 86_400_000;

/**
 * Giao việc chăm lô on Việc hôm nay: the lot calendar's own sheet, from this day on (Từ = Đến = today unless the owner
 * stretches it). The work is written into the lot's plan, so the plan and the day agree, and the plan hands it to the
 * lot's keepers. The first change to a lot's cow work while it follows a shared method names its own method
 * (ForkNameDialog, as on the calendar); later changes write through to that method. Work of another type
 * (picked cows, intake, moves, repairs…) goes back to "Việc mới" (onOther).
 */
export const DayPlanSheet: React.FC<{
  date: string;
  nowMin: number | null;
  people: Person[];
  /** The person it was opened for: the lot they keep comes first. */
  workerId?: string;
  type: string;
  onOther: (type: string) => void;
  onClose: () => void;
  onDone?: (text: string) => void;
}> = ({ date, nowMin, people, workerId, type, onOther, onClose, onDone }) => {
  const { t } = useLingui();
  const plans = useCarePlans().data;
  const running = useRunningLots().data;
  const barns = useBarnOverview().data?.barns ?? [];
  const { edit } = useCarePlanMutations();

  // The running lots whose plan covers the date.
  const lots = [...(running?.values() ?? [])].flatMap((l) => {
    const plan = plans?.get(l.id);
    const homes = lotBarnIds(l);
    if (!plan || homes.length === 0) return [];
    const day = Math.round((Date.parse(date) - Date.parse(plan.startDate)) / DAY) + 1;
    if (day < 1) return [];
    const heads = barns.filter((b) => homes.includes(b.id)).reduce((n, b) => n + b.occupancy, 0);
    return [{ id: l.id, name: l.name, barnIds: homes, heads, plan, day }];
  });
  // The lot the person keeps (one worker, one lot), from the lots' keepers rather than barns given to people.
  const keeping = useRunningLotKeepers().data;
  const mine = workerId
    ? lots.find((l) =>
        keeping?.some((k) => k.membershipId === workerId && k.productionBatchId === l.id),
      )
    : undefined;
  const [lotId, setLotId] = useState<string | null>(null);
  const lot = lots.find((l) => l.id === lotId) ?? mine ?? lots[0];
  // Who keeps the lot on that day, the primary first: the plan hands the work to them.
  const lotKeepers = useLotKeepers(lot?.id).data;
  const keepers = (lotKeepers ?? [])
    .filter((k) => k.fromDate <= date && (!k.toDate || k.toDate >= date))
    .sort((a, b) => (a.role === b.role ? 0 : a.role === 'PRIMARY' ? -1 : 1))
    .flatMap((k) => people.filter((p) => p.id === k.membershipId));
  const [fork, setFork] = useState<CarePlanEdit[] | null>(null);
  const [error, setError] = useState<string | null>(null);

  const earliest =
    nowMin != null ? clock(Math.min(Math.ceil(nowMin / 15) * 15, 23 * 60 + 45)) : undefined;
  const label = nowMin != null ? t`Hôm nay · ${{ date: dayMonth(date) }}` : dayMonth(date);

  // One edit per time of day, in turn; the first that splits the lot off asks for the new method's name.
  const send = async (changes: CarePlanEdit[], newMethodName?: string) => {
    if (!lot) return;
    setError(null);
    for (let i = 0; i < changes.length; i++) {
      try {
        await edit.mutateAsync({
          lotId: lot.id,
          ...changes[i],
          newMethodName: newMethodName ?? null,
        });
      } catch (e) {
        if (e instanceof ApiError && e.code === 'CARE_PLAN_NEW_METHOD_NAME_REQUIRED') {
          setFork(changes.slice(i));
          return;
        }
        setFork(null);
        setError(e instanceof ApiError ? e.message : t`Chưa lưu được. Thử lại sau.`);
        return;
      }
    }
    setFork(null);
    const title = changes[0]?.task?.title ?? '';
    const lotName = lot.name;
    const on = dayMonth(date);
    onDone?.(t`Đã thêm “${title}” vào lịch ${lotName} hôm ${on}.`);
    document.querySelector<HTMLDialogElement>('dialog[open]')?.close();
  };

  const lotField = (
    <Select
      value={lot?.id ?? ''}
      onChange={setLotId}
      aria-label={t`Lô`}
      className="w-full"
      disabled={lots.length === 0}
      placeholder={lots.length === 0 ? t`Chưa có lô nào theo lịch` : t`Chọn lô`}
      options={lots.map((l) => ({ value: l.id, label: l.name }))}
    />
  );
  const whoField = (
    <span className={`flex w-full items-center gap-2 bg-surface-sunken px-3 ${sheetField}`}>
      {keepers.length ? (
        <>
          <span className="flex shrink-0 -space-x-1.5">
            {keepers.map((p) => (
              <PersonMark key={p.id} person={p} size={24} />
            ))}
          </span>
          <span className="min-w-0 flex-1 truncate text-[15px] text-ink">
            {keepers.map((p) => p.name).join(', ')}
          </span>
          <span className="shrink-0 text-[13px] text-ink-muted">{t`người trông lô`}</span>
        </>
      ) : (
        // Still reading the lot's keepers: nothing is said yet rather than a wrong "nobody".
        lotKeepers && <span className="text-[15px] text-danger">{t`Lô chưa có người trông`}</span>
      )}
    </span>
  );

  return (
    <>
      <PlanTaskSheet
        lotName={lot?.name ?? ''}
        heads={lot?.heads ?? 0}
        startDate={lot?.plan.startDate ?? date}
        lengthDays={lot?.plan.lengthDays ?? 1}
        today={lot?.day ?? 1}
        from={lot?.day ?? 1}
        to={lot?.day ?? 1}
        initialType={type}
        day={{
          label,
          lot: lotField,
          who: whoField,
          earliest,
          onOther,
          freeBarns: freeLotBarns(barns, running).length,
        }}
        busy={edit.isPending || !lot}
        error={error}
        onSave={(tasks) =>
          void send(
            tasks.map((x) => ({
              slot: null,
              fromDay: x.fromDay,
              toDay: x.toDay,
              task: toCareTask(x),
            })),
          )
        }
        onClose={onClose}
      />
      {fork && lot && (
        <ForkNameDialog
          method={lot.plan.templateName}
          suggested={lot.plan.newMethodName ?? lot.plan.templateName}
          busy={edit.isPending}
          onSave={(name) => void send(fork, name)}
          onClose={() => setFork(null)}
        />
      )}
    </>
  );
};
