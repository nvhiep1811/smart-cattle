import { t } from '@lingui/core/macro';
import type { AdminPlan } from '@/api/admin/servicePlans';
import type { CardAction, CardLimits, PriceItem } from '@/components/domain/PriceCard';

// Pure reads of the admin catalogue for the Gói dịch vụ board. Every plan is priced by its formula (yearly, by herd
// size). Text is built at render time, after a locale is active.

/** What a card shows a plan allows: cattle, workers and the monthly AI allowances. */
export type Limits = CardLimits;

/** The default plan leads, then cheaper first (catalog price = yearly price at the plan's smallest herd). */
export const byPrice = (a: AdminPlan, z: AdminPlan) =>
  Number(z.plan.defaultPlan) - Number(a.plan.defaultPlan) ||
  a.plan.price - z.plan.price ||
  a.plan.name.localeCompare(z.plan.name, 'vi');

export type Shelf = 'ON_SALE' | 'OFF_SALE';

/** On sale (ACTIVE, the default plan included) or not (drafts and stopped plans: the API tells them apart only by
 *  whether a draft edit is accepted). */
export const shelfOf = (p: AdminPlan): Shelf => (p.status === 'ACTIVE' ? 'ON_SALE' : 'OFF_SALE');

/** "Tiêu chuẩn · năm" → TIEU_CHUAN_NAM; the same cleaning applies to a code typed by hand. */
export const cleanCode = (v: string) =>
  v
    .normalize('NFD')
    .replace(/[̀-ͯ]/g, '')
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'D')
    .toUpperCase()
    .replace(/[^A-Z0-9_]+/g, '_')
    .replace(/_+/g, '_')
    .slice(0, 50);

export const codeFromName = (name: string) => cleanCode(name).replace(/^_+|_+$/g, '');

/** Why a code cannot be used (the server's rule: [A-Z][A-Z0-9_]{1,49}, unique), and a free one to use instead. */
export const codeProblem = (
  code: string,
  taken: Set<string>,
): { error: string; suggestion?: string } | null => {
  if (code.length < 2) return { error: t`Cần ít nhất 2 ký tự` };
  if (!/^[A-Z]/.test(code)) return { error: t`Bắt đầu bằng chữ cái` };
  if (taken.has(code)) {
    for (let n = 2; n < 100; n++) {
      const next = `${code.slice(0, 47)}_${n}`;
      if (!taken.has(next)) return { error: t`Mã này đã có`, suggestion: next };
    }
    return { error: t`Mã này đã có` };
  }
  return null;
};

/** A plan as its price card; under the name, the code. */
export const itemOf = (
  p: AdminPlan,
  name = p.plan.name,
  price = p.plan.price,
  months = p.plan.billingPeriodMonths,
): PriceItem => ({
  id: p.plan.id,
  name,
  sub: p.plan.code,
  price,
  billingPeriodMonths: months,
  // Filled from the formula's quote by the board; a draft without a formula has none yet.
  limits: null,
  chip: p.plan.defaultPlan ? t`Mặc định` : p.status === 'ACTIVE' ? undefined : t`Chưa bán`,
  muted: p.status !== 'ACTIVE',
});

/** What owners will read on the card's button; in the admin it is only a preview. */
export const previewAction = (item: PriceItem): CardAction => {
  const name = item.name;
  return { label: item.price > 0 ? t`Chọn ${name}` : t`Bắt đầu miễn phí` };
};
