import { t } from '@lingui/core/macro';
import type { PlanQuoteResult } from '@/api/tenant/account';
import type { ServicePlan } from '@/api/tenant/subscription';
import type { PriceItem } from '@/components/domain/PriceCard';
import {
  isValidCows,
  quotePlan,
  type PlanQuote as FormulaQuote,
} from '@/modules/platform/plans/planFormulaModel';
import { formatNumber } from '@/utils/format';

/** A plan's card for the herd size in `quote`: price and limits come from the server's quote, never from the page. */
export const itemOf = (
  plan: ServicePlan,
  quote: PlanQuoteResult | undefined,
  currentId: string | undefined,
  failed = false,
): PriceItem => {
  const q = quote?.quote;
  const cows = q ? formatNumber(q.cows) : '';
  if (failed)
    // The server refused this plan for this account (not enough room for its farms or staff): say so, quote nothing.
    return {
      id: plan.id,
      name: plan.name,
      sub: t`Chưa đủ chỗ cho trại hoặc nhân viên đang có`,
      price: plan.price,
      billingPeriodMonths: plan.billingPeriodMonths,
      limits: null,
      chip: plan.id === currentId ? t`Đang dùng` : undefined,
      muted: true,
    };
  return {
    id: plan.id,
    name: plan.name,
    sub: q ? t`Cho ${cows} con` : '',
    price: q?.priceVnd ?? 0,
    // Every plan is bought once for 12 months, so the card reads "/ năm".
    billingPeriodMonths: 12,
    limits: q && {
      activeCattle: q.cows,
      workerSeats: q.staffSeats,
      aiAgentMonthly: q.aiAgentMonthly ?? 0,
      aiVisionMonthly: q.aiVisionMonthly ?? 0,
    },
    chip: plan.id === currentId ? t`Đang dùng` : plan.defaultPlan ? t`Miễn phí` : undefined,
    muted: !q,
  };
};

/**
 * What a plan gives at `cows`, worked out from its published formula (catalog `formula`). Without a herd, or when
 * `cows` is not a size this plan sells, it reads the herd the plan starts from: its free cows when it has some (so
 * Cơ bản shows the 50 cows it covers, not 1), otherwise the smallest herd the catalog priced it at.
 */
export const formulaQuote = (plan: ServicePlan, cows?: number | null): FormulaQuote | null => {
  const f = plan.formula;
  if (!f) return null;
  if (cows && isValidCows(f, cows)) return quotePlan(f, cows);
  const start = f.freeCows > 0 ? f.freeCows : (plan.minCows ?? f.stepCows);
  return isValidCows(f, start) ? quotePlan(f, start) : null;
};

/** The smallest herd this plan sells that holds `need` cows (51 cows on a 50-cow step → 100). */
export const herdFor = (plan: ServicePlan, need: number): number | null => {
  const f = plan.formula;
  if (!f) return null;
  const want = Math.max(1, need);
  if (want <= f.freeCows) return want;
  if (f.stepCows <= 0) return null;
  return f.freeCows + Math.ceil((want - f.freeCows) / f.stepCows) * f.stepCows;
};

const reportLine = (q: Pick<FormulaQuote, 'fcrReport' | 'lotProfit'>) =>
  q.fcrReport && q.lotProfit
    ? t`Báo cáo FCR và lời lỗ theo lô`
    : q.fcrReport
      ? t`Báo cáo FCR`
      : q.lotProfit
        ? t`Lời lỗ theo lô`
        : null;

/** Staff, farms, AI allowances and reports of a quote, one line each (price-list cards). */
export const limitLines = (q: FormulaQuote): string[] => {
  const { staffSeats, farms, aiVisionMonthly, aiAgentMonthly } = q;
  const report = reportLine(q);
  return [
    t`${staffSeats} tài khoản nhân viên`,
    t`${farms} trại`,
    ...(aiVisionMonthly != null ? [t`${aiVisionMonthly} lượt quét da AI / tháng`] : []),
    ...(aiAgentMonthly != null ? [t`${aiAgentMonthly} lượt hỏi trợ lý AI / tháng`] : []),
    ...(report ? [report] : []),
  ];
};

/** Only what `next` adds over `current` at the same herd, reports first (upgrade suggestion). */
export const gainLines = (next: FormulaQuote, current: FormulaQuote | null): string[] => {
  const { staffSeats, farms, aiVisionMonthly, aiAgentMonthly } = next;
  const report = reportLine({
    fcrReport: next.fcrReport && !current?.fcrReport,
    lotProfit: next.lotProfit && !current?.lotProfit,
  });
  const more = (a: number | null, b: number | null | undefined) => a != null && a > (b ?? 0);
  return [
    ...(report ? [report] : []),
    ...(farms > (current?.farms ?? 0) ? [t`${farms} trại`] : []),
    ...(staffSeats > (current?.staffSeats ?? 0) ? [t`${staffSeats} tài khoản nhân viên`] : []),
    ...(more(aiVisionMonthly, current?.aiVisionMonthly)
      ? [t`${aiVisionMonthly} lượt quét da AI / tháng`]
      : []),
    ...(more(aiAgentMonthly, current?.aiAgentMonthly)
      ? [t`${aiAgentMonthly} lượt hỏi trợ lý AI / tháng`]
      : []),
  ];
};
