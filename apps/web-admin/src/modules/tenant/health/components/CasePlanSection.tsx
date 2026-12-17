import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo } from 'react';
import { Link } from 'react-router-dom';
import { Loader2 } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { CareTemplate } from '@/api/tenant/careTemplates';
import type { CaseSummary } from '@/api/tenant/healthCases';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { useCareTemplates } from '@/hooks/queries/tenant/useCareTemplates';
import {
  useApplyTreatmentPlan,
  useAssignTreatmentTask,
  useHealthSigns,
  useTreatmentDay,
} from '@/hooks/queries/tenant/useHealthCases';
import { usePlanDay } from '@/hooks/queries/tenant/useTaskPlan';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { PersonPicker } from '@/modules/tenant/tasks/components/PersonPicker';
import { peopleOf } from '@/modules/tenant/tasks/dayModel';

/** Minutes of the day from "07:00:00". */
const minuteOf = (time: string) => Number(time.slice(0, 2)) * 60 + Number(time.slice(3, 5));
const daysBetween = (from: string, to: string) =>
  Math.round(
    (new Date(`${to}T00:00:00`).getTime() - new Date(`${from}T00:00:00`).getTime()) / 86_400_000,
  );
const STATUS: Record<string, string> = {
  get PLANNED() {
    return t`Đã giao`;
  },
  get IN_PROGRESS() {
    return t`Đang làm`;
  },
  COMPLETED: 'Xong',
};

const failText = (e: unknown) =>
  e instanceof ApiError && e.status === 409
    ? e.serverMessage.includes('Weigh')
      ? t`Phác đồ tính liều theo cân: cân con bò trước khi áp.`
      : e.serverMessage.includes('under way')
        ? t`Còn việc của phác đồ cũ đang làm hoặc chờ duyệt. Đợi xong rồi áp phác đồ mới.`
        : t`Ca vừa thay đổi hoặc việc đã được giao. Tải lại rồi thử lại.`
    : t`Chưa lưu được. Thử lại.`;

/**
 * Phác đồ of a case (design: luồng làm việc, mục 10, sơ đồ B). Without one: the farm's protocols, those fitting the
 * case's diagnosis and reported signs first, each applied from today. With one: which day of it, when the case is
 * judged, and today's tasks with their dose for this cow, each handed out with the same Giao as Việc hôm nay.
 */
export const CasePlanSection: React.FC<{ item: CaseSummary; today: string }> = ({
  item,
  today,
}) => {
  const { t } = useLingui();
  const open = item.status !== 'CLOSED';
  const protocols = useCareTemplates('CATTLE');
  const signList = useHealthSigns().data;
  const apply = useApplyTreatmentPlan();
  const assign = useAssignTreatmentTask();
  const day = useTreatmentDay(item.id, today, open && !!item.planName);
  const { work } = usePlanDay(today);
  const workers = useWorkers();
  const people = useMemo(
    () => peopleOf(workers.data?.items ?? [], work.data ?? []),
    [workers.data, work.data],
  );
  const now = new Date();
  const nowMin = now.getHours() * 60 + now.getMinutes();

  // Protocols for this case first: the same disease, then the reported signs they fit.
  const ranked = useMemo(() => {
    const signs = signList ?? [];
    const said = (item.lastSymptoms ?? '').toLocaleLowerCase('vi');
    const diagnosis = (item.diagnosis ?? '').toLocaleLowerCase('vi');
    const score = (p: CareTemplate) =>
      (p.protocol?.disease && diagnosis && p.protocol.disease.toLocaleLowerCase('vi') === diagnosis
        ? 10
        : 0) +
      (p.protocol?.signs ?? []).filter((code) => {
        const label = signs.find((s) => s.code === code)?.label;
        return label && said.includes(label.toLocaleLowerCase('vi').split(',')[0]);
      }).length;
    return [...(protocols.data ?? [])].sort((a, b) => score(b) - score(a)).slice(0, 4);
  }, [protocols.data, signList, item.lastSymptoms, item.diagnosis]);

  const manage = (
    <Link
      to="/app/lots/methods?scope=CATTLE"
      className="font-semibold text-brand-ink no-underline hover:underline"
    >
      <Trans>Quản lý phác đồ</Trans>
    </Link>
  );

  if (item.planName && item.planStart && item.planLength) {
    const d = daysBetween(item.planStart, today) + 1;
    const judge = item.assessDay != null && d >= item.assessDay;
    return (
      <IosSection title={t`Phác đồ`} aside={manage}>
        <IosRow label={item.planName}>
          <span className={judge ? 'text-[#b45309] dark:text-[#fbbf24]' : ''}>
            {d > item.planLength ? t`Đã hết` : t`Ngày ${d}/${{ planLength: item.planLength }}`}
            {item.assessDay != null
              ? judge
                ? t` · đến ngày đánh giá`
                : t` · đánh giá ngày ${{ assessmentDay: item.assessDay }}`
              : ''}
          </span>
        </IosRow>
        {open &&
          (day.isLoading ? (
            <div className="flex min-h-12 items-center justify-center">
              <Loader2 className="h-4 w-4 animate-spin text-ink-muted" aria-hidden />
            </div>
          ) : (
            (day.data ?? []).map((t) => {
              const from = minuteOf(t.time);
              return (
                <div key={t.slot} className="flex min-h-14 items-center gap-3 px-4 py-2.5">
                  <span className="w-11 shrink-0 text-[13.5px] font-bold tabular-nums text-ink">
                    {t.time.slice(0, 5)}
                  </span>
                  <span className="flex min-w-0 flex-1 flex-col">
                    <span className="truncate text-[14.5px] font-semibold text-ink">{t.title}</span>
                    {t.quantity != null && (
                      <span className="truncate text-[12.5px] text-ink-muted">
                        {t.quantity.toLocaleString('vi-VN')} {t.unit}
                        {t.medicationName ? ` ${t.medicationName}` : ''}
                      </span>
                    )}
                  </span>
                  {t.workTaskId ? (
                    <span className="shrink-0 text-right text-[12.5px]">
                      <span className="block font-semibold text-ink">{t.assigneeName ?? '—'}</span>
                      <span className="text-ink-muted">{STATUS[t.status ?? ''] ?? t.status}</span>
                    </span>
                  ) : (
                    <PersonPicker
                      people={people}
                      suggestedId={null}
                      from={from}
                      to={from + t.durationMinutes}
                      nowMin={nowMin}
                      primary
                      busy={assign.isPending}
                      label={`Giao ${t.title}`}
                      onPick={(membershipId) =>
                        assign.mutate({
                          id: item.id,
                          body: { date: today, slot: t.slot, membershipId },
                        })
                      }
                    />
                  )}
                </div>
              );
            })
          ))}
        {assign.isError && (
          <p className="m-0 px-4 py-2 text-[13px] font-semibold text-danger">
            {failText(assign.error)}
          </p>
        )}
      </IosSection>
    );
  }

  if (!open) return null;
  return (
    <IosSection title={t`Áp phác đồ`} aside={manage}>
      {protocols.isLoading ? (
        <div className="flex min-h-12 items-center justify-center">
          <Loader2 className="h-4 w-4 animate-spin text-ink-muted" aria-hidden />
        </div>
      ) : ranked.length === 0 ? (
        <p className="m-0 px-4 py-3 text-[14px] text-ink-muted">
          <Trans>
            Trại chưa có phác đồ nào. Tạo trong Phương pháp chăm sóc, loại Phác đồ điều trị.
          </Trans>
        </p>
      ) : (
        ranked.map((p) => (
          <div key={p.id} className="flex min-h-14 items-center gap-3 px-4 py-2.5">
            <span className="flex min-w-0 flex-1 flex-col">
              <span className="truncate text-[14.5px] font-semibold text-ink">{p.name}</span>
              <span className="truncate text-[12.5px] text-ink-muted">
                {/* The plan's name already says the illness it treats; the line says how long. */}
                {p.lengthDays} <Trans>ngày</Trans>
                {p.protocol?.contagious ? t` · lây` : ''}
              </span>
            </span>
            <button
              type="button"
              disabled={apply.isPending}
              onClick={() =>
                apply.mutate({
                  id: item.id,
                  body: { templateId: p.id, startDate: today, expectedVersion: item.version },
                })
              }
              className="inline-flex h-9 shrink-0 cursor-pointer items-center rounded-[9px] border-0 bg-brand px-3.5 text-[13.5px] font-bold text-on-brand hover:bg-brand-hover disabled:opacity-60"
            >
              <Trans>Áp từ hôm nay</Trans>
            </button>
          </div>
        ))
      )}
      {apply.isError && (
        <p className="m-0 px-4 py-2 text-[13px] font-semibold text-danger">
          {failText(apply.error)}
        </p>
      )}
    </IosSection>
  );
};
