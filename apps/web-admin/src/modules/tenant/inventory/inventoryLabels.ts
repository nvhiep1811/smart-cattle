import { t } from '@lingui/core/macro';
import type { StockItem } from '@/api/tenant/inventory';

const DAY = 86_400_000;

/** Stock is planned to last this long; buying suggestions cover it. */
export const COVER_DAYS = 21;

export const daysBetween = (from: string, to: string) =>
  Math.round((Date.parse(to.slice(0, 10)) - Date.parse(from.slice(0, 10))) / DAY);

export const addDays = (date: string, days: number) =>
  new Date(Date.parse(date.slice(0, 10)) + days * DAY).toISOString().slice(0, 10);

const weekday = (day: number) => [t`CN`, t`T2`, t`T3`, t`T4`, t`T5`, t`T6`, t`T7`][day];

/** "2026-10-07" → "T4 07/10". */
export const dayLabel = (date: string) =>
  `${weekday(new Date(`${date.slice(0, 10)}T00:00:00Z`).getUTCDay())} ${date.slice(8, 10)}/${date.slice(5, 7)}`;

/** A quantity in the item's unit, Vietnamese style ("4.100", "4,9"). */
export const qty = (n: number | null | undefined, digits = 1) =>
  n == null ? '—' : n.toLocaleString('vi-VN', { maximumFractionDigits: digits });

export type Urgency = 'out' | 'soon' | 'watch' | 'ok' | 'unknown';

/**
 * How pressing an item is: used up, out within a week, within the cover period, enough beyond it, or no
 * stock or rate to tell.
 */
export const urgency = (item: StockItem, today: string): Urgency => {
  if (item.onHand == null || item.runsOutOn == null)
    return item.onHand != null && item.onHand <= 0 ? 'out' : 'unknown';
  const left = daysBetween(today, item.runsOutOn);
  if (item.onHand <= 0 || left <= 0) return 'out';
  if (left <= 7) return 'soon';
  if (left <= COVER_DAYS) return 'watch';
  return 'ok';
};

export const URGENCY_TEXT: Record<Urgency, string> = {
  out: 'text-[#d70015] dark:text-[#ff6961]',
  soon: 'text-[#d70015] dark:text-[#ff6961]',
  watch: 'text-[#c93400] dark:text-[#ffb340]',
  ok: 'text-brand-ink',
  unknown: 'text-ink-muted',
};

export const URGENCY_BAR: Record<Urgency, string> = {
  out: 'bg-[#ff3b30]',
  soon: 'bg-[#ff3b30]',
  watch: 'bg-[#ff9500]',
  ok: 'bg-brand',
  unknown: 'bg-surface-sunken',
};

/** "Hết T4 07/10", "Đã hết", "Đủ hơn 3 tuần", "Đủ cho lịch lô", or why it cannot tell. */
export const runOutText = (item: StockItem, today: string) => {
  const u = urgency(item, today);
  if (item.onHand == null) return t`Chưa có số tồn`;
  if (u === 'out') return t`Đã hết`;
  if (item.runsOutOn == null)
    return item.planNeed != null ? t`Đủ cho lịch lô` : t`Chưa có lịch dùng`;
  if (u === 'ok') return t`Đủ hơn 3 tuần`;
  return t`Hết ${{ runsOutOn: dayLabel(item.runsOutOn) }}`;
};

// Units, one rule everywhere: feed is counted in kg (or in its pack, "bao 50 kg", with the kg beside it); a medicine
// or vaccine in its own unit (ml, liều…). Plans give amounts a head ("bao/con", "ml/con"); stock, use and buying are
// in the item's unit.

/** "Thức ăn · tính bằng kg", "Thức ăn · bao 50 kg", "Thuốc, vắc-xin · tính bằng liều". */
export const unitLine = (item: StockItem) => {
  const kind = item.kind === 'FEED' ? t`Thức ăn` : t`Thuốc, vắc-xin`;
  const u = item.unit.trim();
  if (item.kind === 'FEED' && u.toLowerCase() !== 'kg' && item.kgPerUnit != null)
    return `${kind} · ${u} ${qty(item.kgPerUnit)} kg`;
  return t`${kind} · tính bằng ${u}`;
};

/** An amount in the item's unit, with the kg beside it for feed kept in packs: "12 bao (600 kg)". */
export const amount = (item: StockItem, n: number | null | undefined, digits = 1) => {
  if (n == null) return '—';
  const base = `${qty(n, digits)} ${item.unit}`;
  return item.kind === 'FEED' && item.unit.toLowerCase() !== 'kg' && item.kgPerUnit != null
    ? `${base} (${qty(n * item.kgPerUnit, 0)} kg)`
    : base;
};

type Consumer = StockItem['consumers'][number];

/**
 * How a lot's use is made up, from its care plan: "4 kg/con × 2 lần × 20 con = 160 kg" (feed) or "2 ml/con × 20 con
 * = 40 ml" (one jab). Null for a barn's daily schedule, which has only its daily amount.
 */
export const doseText = (item: StockItem, c: Consumer) => {
  if (c.perHead == null || c.heads == null) return null;
  // Units are stored as "bao/con"; only the per-head word is shown in the reader's language.
  const unit = (c.doseUnit ?? `${item.unit}/con`).replace(/\/con$/, `/${t`con`}`);
  const times = c.times && c.times > 1 ? t` × ${{ times: c.times }} lần` : '';
  const each = c.times && c.times > 1 ? c.perHead / c.times : c.perHead;
  const total = c.perHead * c.heads;
  const stockUnit = unit.split('/')[0] || item.unit;
  return t`${{ each: qty(each, 2) }} ${unit}${times} × ${{ heads: c.heads }} con = ${{ total: qty(total) }} ${stockUnit}`;
};

/** "Đang dùng": the day's use, or the plans' next use and when. */
export const usageText = (item: StockItem, today: string) => {
  if (item.dailyUse != null && item.dailyUse > 0)
    return t`${{ dailyUse: qty(item.dailyUse) }} ${{ unit: item.unit }}/ngày`;
  if (item.nextUseOn && item.nextUseOn !== today) {
    const next = item.consumers
      .filter((c) => c.nextUseOn === item.nextUseOn && c.perHead != null && c.heads != null)
      .reduce((n, c) => n + (c.perHead ?? 0) * (c.heads ?? 0), 0);
    return next
      ? `${qty(next)} ${item.unit} · ${dayLabel(item.nextUseOn)}`
      : t`Dùng ${{ nextUse: dayLabel(item.nextUseOn) }}`;
  }
  return '—';
};

/** How much of the cover period the stock reaches, 0–1, for the run-out bar. */
export const coverShare = (item: StockItem, today: string) =>
  item.runsOutOn == null
    ? 0
    : Math.max(0, Math.min(1, daysBetween(today, item.runsOutOn) / COVER_DAYS));

/**
 * What to buy, rounded up to a whole unit, and the day it is needed by (the run-out date). When lots' care plans use
 * the item, what they still need to their last day less the stock (plan: true); otherwise enough to last the cover
 * period at today's rate. Null when the stock already lasts, or there is no stock or rate to tell.
 */
export const suggestion = (item: StockItem, today: string) => {
  if (item.toBuy != null) {
    const need = Math.ceil(item.toBuy);
    return need > 0 ? { quantity: need, by: item.runsOutOn ?? today, plan: true } : null;
  }
  if (item.onHand == null || item.dailyUse == null || item.dailyUse <= 0) return null;
  const need = Math.ceil(item.dailyUse * COVER_DAYS - item.onHand);
  if (need <= 0) return null;
  return { quantity: need, by: item.runsOutOn ?? today, plan: false };
};

/**
 * Stock at the end of each of the next days, never below zero. An item used every day (feed) goes down at today's
 * rate; an item only used on plan days (a vaccine, a drug) drops on each lot's next use day by that day's doses, and
 * by whatever the lot's plan still needs after that on its last use day.
 */
export const projection = (item: StockItem, today: string, days = COVER_DAYS) => {
  if (item.onHand == null) return Array.from({ length: days }, () => 0);
  const onHand = item.onHand;
  if (item.dailyUse != null && item.dailyUse > 0)
    return Array.from({ length: days }, (_, i) => Math.max(0, onHand - item.dailyUse! * i));
  const drops = new Map<number, number>();
  const drop = (date: string | null | undefined, n: number) => {
    if (!date || n <= 0) return;
    const at = Math.max(0, daysBetween(today, date));
    drops.set(at, (drops.get(at) ?? 0) + n);
  };
  for (const c of item.consumers) {
    if (c.scope !== 'LOT') continue;
    const first = c.perHead != null && c.heads != null ? c.perHead * c.heads : 0;
    drop(c.nextUseOn, first);
    drop(c.lastUseOn ?? c.nextUseOn, (c.need ?? first) - first);
  }
  let left = onHand;
  return Array.from({ length: days }, (_, i) => {
    left -= drops.get(i) ?? 0;
    return Math.max(0, left);
  });
};

/** Whether the next days' stock changes at all: something draws on it every day or on plan days. */
export const hasProjection = (item: StockItem) =>
  item.onHand != null &&
  ((item.dailyUse != null && item.dailyUse > 0) ||
    item.consumers.some((c) => c.scope === 'LOT' && c.nextUseOn != null));

/** "/app/inventory?item=…&receive=…": the stock page with that item open and its receipt form filled in. */
export const receiveLink = (item: StockItem, quantity: number) =>
  `/app/inventory?item=${item.itemId}&receive=${Math.ceil(quantity)}`;
