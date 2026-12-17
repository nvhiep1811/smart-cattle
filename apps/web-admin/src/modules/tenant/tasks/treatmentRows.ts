import { t } from '@lingui/core/macro';
import type { TreatmentWork } from '@/api/tenant/healthCases';
import type { CatchUp, PlanDayItem } from '@/api/tenant/taskAcceptance';

/** The tab of Việc hôm nay that gathers every treated cow's tasks (design: luồng làm việc, mục 10, sơ đồ B). */
export const TREATMENT_TAB = 'treatment';
export const TREATMENT_TONE = '#be123c';

/** A row of the day's board: a lot's plan item, a treated cow's task with its case, or catch-up doses of a vaccine. */
export type DayRow = PlanDayItem & { case?: TreatmentWork; catchUp?: CatchUp[] };

/** When catch-up doses are given unless the owner picks another time: mid-morning, after the feeds. */
export const CATCH_UP_TIME = '09:00';

/**
 * The cows that missed a lot's vaccine while sick and are due now, one row per vaccine (and per task once handed out),
 * in the sick cows' tab: "Tiêm bù · <vaccine>", the cows' codes where a lot's name goes.
 */
export const catchUpRows = (list: CatchUp[], evidence: PlanDayItem['evidence']): DayRow[] => {
  const groups = new Map<string, CatchUp[]>();
  for (const c of list) {
    const k = `${c.title}|${c.workTaskId ?? ''}`;
    groups.set(k, [...(groups.get(k) ?? []), c]);
  }
  return [...groups.values()].map((cows) => {
    const first = cows[0];
    return {
      productionBatchId: TREATMENT_TAB,
      lotName: cows.map((c) => c.cattleCode).join(', '),
      day: 1,
      lengthDays: 1,
      phase: t`Tiêm bù`,
      slot: `catch-up|${first.title}|${first.workTaskId ?? ''}`,
      kind: 'VACCINE',
      title: t`Tiêm bù · ${{ firstTitle: first.title }}`,
      time: CATCH_UP_TIME,
      durationMinutes: Math.max(15, 5 * cows.length),
      quantity: first.quantity ?? null,
      unit: first.unit ?? null,
      itemName: first.itemName ?? null,
      heads: cows.length,
      barnIds: [],
      taskType: 'vacc',
      reviewLevel: 'verify',
      evidence,
      suggestedMembershipId: first.assignedMembershipId ?? null,
      workTaskId: first.workTaskId ?? null,
      assignedMembershipId: first.assignedMembershipId ?? null,
      status: first.status ?? null,
      catchUp: cows,
    };
  });
};

/**
 * A treated cow's task in the shape of a plan item, so the board's ring, filter, people view and "Giao hết theo gợi ý"
 * take it as they are: the cow's code in the title, its barn where a lot's name goes, the protocol as the phase.
 */
export const treatmentRow = (w: TreatmentWork): DayRow => ({
  productionBatchId: TREATMENT_TAB,
  lotName: w.barnName ?? t`Chưa xếp chuồng`,
  day: w.day,
  lengthDays: w.lengthDays,
  phase: w.planName ?? null,
  slot: w.slot,
  kind: 'CARE',
  title: `${w.title} · ${w.cattleCode}`,
  time: w.time,
  durationMinutes: w.durationMinutes,
  quantity: w.quantity ?? null,
  unit: w.unit ?? null,
  itemName: w.medicationName ?? null,
  heads: 1,
  barnIds: [],
  taskType: w.type,
  reviewLevel: w.reviewLevel,
  evidence: w.evidence,
  suggestedMembershipId: w.suggestedMembershipId ?? null,
  workTaskId: w.workTaskId ?? null,
  assignedMembershipId: w.assignedMembershipId ?? null,
  status: w.status ?? null,
  case: w,
});

/** A row's key on the board: cases share the tab, so their slots are told apart by the case. */
export const rowKey = (i: DayRow) =>
  i.case
    ? `case:${i.case.caseId}|${i.slot}`
    : i.catchUp
      ? i.slot
      : `${i.productionBatchId}|${i.slot}`;
