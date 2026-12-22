import { Trans, useLingui } from '@lingui/react/macro';
import React, { useState } from 'react';
import {
  ChevronDown,
  Clock,
  Hand,
  Loader2,
  RotateCcw,
  ScanEye,
  SearchX,
  TriangleAlert,
  Truck,
  type LucideIcon,
} from 'lucide-react';
import { ApiError, newIdempotencyKey } from '@/api/http';
import type { Delivery, DeliveryCow } from '@/api/tenant/sales';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { useDeliver, useDeliveryOfTask } from '@/hooks/queries/tenant/useSales';
import { useReviewTask } from '@/hooks/queries/tenant/useTaskReviews';
import { kgOf, moneyOf } from '@/modules/tenant/lots/lotProfit';
import { decimal } from '../../barns/barnLabels';
import { ReadingsReview } from './ReadingsReview';

/** "06:42" of a local business time. */
const hm = (at: string | null | undefined) => (at ? at.slice(11, 16) : '');
/** "28/11" of a local business time. */
const dm = (at: string | null | undefined) => (at ? `${at.slice(8, 10)}/${at.slice(5, 7)}` : '');

const OUTCOME: Record<string, { icon: LucideIcon; cls: string }> = {
  BOARDED: { icon: Truck, cls: 'text-brand-ink' },
  HELD: { icon: TriangleAlert, cls: 'text-danger' },
  KEPT: { icon: Hand, cls: 'text-warning' },
  NOT_FOUND: { icon: SearchX, cls: 'text-ink-muted' },
  LEFT: { icon: Clock, cls: 'text-ink-placeholder' },
  SOLD: { icon: Truck, cls: 'text-ink-muted' },
};

/** The cows on the truck first, then those held back, kept, not found, and the ones never reached. */
const ORDER = ['BOARDED', 'HELD', 'KEPT', 'NOT_FOUND', 'LEFT', 'SOLD'];

/** Red from high fever (40.0 °C), amber for fever (39.5–39.9 °C). */
const tempTone = (c: number) =>
  c >= 40 ? 'text-danger' : c >= 39.5 ? 'text-[#b45309] dark:text-[#fbbf24]' : 'text-ink';

/**
 * Cân & giao bò as the owner reviews it (Duyệt kết quả): the deal and its tạm tính, then every cow of the ticket with its
 * full readings — nhiệt, cân, tình trạng, quét da — what became of it, and whether it may go (a withdrawal still
 * running stops the delivery). A cow on the truck glows green and one held back red while their readings wait; a row
 * opens the cow's readings and photos in place.
 */
export const SaleReview: React.FC<{ taskId: string }> = ({ taskId }) => {
  const delivery = useDeliveryOfTask(taskId);
  return delivery.data ? <DeliveryView d={delivery.data} /> : null;
};

/** A ticket's delivery as it stands: the deal and its tạm tính, then every cow with its full readings. */
export const DeliveryView: React.FC<{ d: Delivery }> = ({ d }) => {
  const { t } = useLingui();
  const [open, setOpen] = useState<string | null>(null);
  const cows = [...d.cows].sort((a, b) => ORDER.indexOf(a.outcome) - ORDER.indexOf(b.outcome));
  const going = d.cows.filter((c) => c.outcome === 'BOARDED' || c.outcome === 'SOLD').length;
  const total = d.cows.length;
  const pending = d.reviewState === 'SUBMITTED';
  // Nothing left on the truck: the rows sold on this run say what they came to instead of a tạm tính.
  const sold = d.cows.filter((c) => c.outcome === 'SOLD');
  const after = d.boarded === 0 && sold.length > 0;
  const kg = after ? sold.reduce((s, c) => s + (c.readings?.weightKg ?? 0), 0) : d.totalWeightKg;
  const money = after ? sold.reduce((s, c) => s + (c.amount ?? 0), 0) : d.totalAmount;
  return (
    <>
      <IosSection title={t`Thông tin xuất bán`}>
        <IosRow label={t`Khách`}>{d.buyer ?? '—'}</IosRow>
        <IosRow label={t`Giá/kg`}>
          <span className="tabular-nums">{d.pricePerKg != null ? moneyOf(d.pricePerKg) : '—'}</span>
        </IosRow>
        <IosRow label={t`Lên xe`}>
          <span className="inline-flex items-center gap-1.5 tabular-nums">
            <Truck className="h-4 w-4 text-brand-ink" aria-hidden />
            {going}/{total}
          </span>
        </IosRow>
        <IosRow label={t`Tổng cân`}>
          <span className="tabular-nums">{kgOf(kg)} kg</span>
        </IosRow>
        <IosRow label={after ? t`Đã bán` : t`Tạm tính`}>
          <span className="text-[16px] font-bold tabular-nums">{moneyOf(money)}</span>
        </IosRow>
      </IosSection>

      <IosSection title={t`Số lượng bò · ${total}`}>
        {cows.map((c) => (
          <CowRow
            key={c.cattleId}
            cow={c}
            pending={pending}
            open={open === c.cattleId}
            onToggle={() => setOpen(open === c.cattleId ? null : c.cattleId)}
          />
        ))}
      </IosSection>
    </>
  );
};

/** One cow: its outcome, boarding time, full readings, tạm tính and withdrawal tag; opens its readings in place. */
const CowRow: React.FC<{
  cow: DeliveryCow;
  pending: boolean;
  open: boolean;
  onToggle: () => void;
}> = ({ cow, pending, open, onToggle }) => {
  const { t } = useLingui();
  const look = OUTCOME[cow.outcome] ?? OUTCOME.LEFT;
  const Icon = look.icon;
  const r = cow.readings;
  const signs = r ? [...r.signLabels, ...r.otherSigns] : [];
  const lsd = r?.scans?.some((s) => s.label === 'LSD') ?? false;
  const blocked = cow.clearance && !cow.clearance.safe;
  const awaitingReview = cow.clearance?.reasonCode === 'URGENT_HEALTH_REVIEW_PENDING';
  // Waiting readings glow: green for a cow on the truck, red for one held back.
  const glow =
    pending && r?.state === 'PENDING'
      ? cow.outcome === 'BOARDED'
        ? 'bg-brand shadow-[0_0_0_4px_color-mix(in_srgb,var(--color-brand)_25%,transparent)]'
        : cow.outcome === 'HELD'
          ? 'bg-danger shadow-[0_0_0_4px_color-mix(in_srgb,var(--color-danger)_25%,transparent)]'
          : ''
      : '';
  const word: Record<string, string> = {
    BOARDED: t`Lên xe`,
    HELD: t`Có dấu hiệu`,
    KEPT: t`Giữ lại`,
    NOT_FOUND: t`Không thấy`,
    LEFT: t`Chưa làm`,
    SOLD: t`Đã bán`,
  };
  const code = cow.code;
  return (
    <div className="@container">
      <button
        type="button"
        onClick={r ? onToggle : undefined}
        aria-expanded={r ? open : undefined}
        aria-label={t`Thông số ${code}`}
        title={cow.note ?? word[cow.outcome]}
        className={`grid w-full grid-cols-[22px_minmax(0,1fr)_auto_16px] items-center gap-x-2 gap-y-1 @md:grid-cols-[22px_minmax(84px,1fr)_44px_58px_64px_22px_22px_minmax(84px,auto)_16px] border-0 bg-transparent px-4 py-2.5 text-left ${r ? 'cursor-pointer hover:bg-surface-sunken' : 'cursor-default'} focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus`}
      >
        <span className="relative inline-flex h-5 w-5 items-center justify-center">
          <Icon className={`h-[18px] w-[18px] ${look.cls}`} aria-hidden />
          {glow && (
            <span
              aria-hidden
              className={`absolute -top-0.5 -right-0.5 h-2 w-2 animate-pulse rounded-full ${glow}`}
            />
          )}
        </span>
        <span className="flex min-w-0 flex-col">
          <span className="truncate text-[15px] font-bold text-ink tabular-nums">{cow.code}</span>
          {blocked && (
            <span
              title={awaitingReview ? t`Chờ duyệt báo cáo khẩn` : t`Còn phân rã thuốc`}
              className="inline-flex items-center gap-1 text-[12px] font-semibold text-danger tabular-nums"
            >
              <Clock className="h-3 w-3" aria-hidden />
              {awaitingReview
                ? t`Chờ duyệt báo cáo khẩn`
                : cow.clearance?.clearAt
                  ? dm(cow.clearance.clearAt)
                  : t`chưa rõ`}
            </span>
          )}
        </span>
        {/* Narrow (a side panel): the readings go on a second line under the tag; wide, each is a column. */}
        <span className="col-span-3 col-start-2 row-start-2 grid grid-cols-[40px_52px_60px_22px_22px] items-center gap-2 @md:contents">
          <span className="text-[13px] text-ink-muted tabular-nums" title={t`Giờ lên xe`}>
            {hm(cow.boardedAt)}
          </span>
          <span
            title={t`Nhiệt`}
            className={`text-right text-[14px] font-semibold tabular-nums ${r?.temperature != null ? tempTone(r.temperature) : 'text-ink-placeholder'}`}
          >
            {r?.temperature != null ? `${decimal(r.temperature, 1)}°` : '—'}
          </span>
          <span
            title={t`Cân`}
            className="text-right text-[14px] font-semibold text-ink tabular-nums"
          >
            {r?.weightKg != null ? `${kgOf(r.weightKg, 1)}` : '—'}
          </span>
          <span
            title={signs.length ? signs.join(', ') : r?.healthy ? t`Khoẻ` : t`Tình trạng`}
            className={`h-2.5 w-2.5 justify-self-center rounded-full ${!r ? 'bg-line' : signs.length || r.healthy === false ? 'bg-danger' : 'bg-brand'}`}
          />
          <span title={lsd ? t`AI nghi nốt` : t`Quét da`} className="justify-self-center">
            <ScanEye
              className={`h-4 w-4 ${!r ? 'text-ink-placeholder' : lsd ? 'text-danger' : 'text-brand-ink'}`}
              aria-hidden
            />
          </span>
        </span>
        <span
          title={t`Tạm tính`}
          className="col-start-3 row-start-1 text-right text-[14px] font-semibold text-ink tabular-nums @md:col-start-auto @md:row-start-auto"
        >
          {cow.amount != null ? moneyOf(cow.amount) : ''}
        </span>
        {r ? (
          <ChevronDown
            className={`col-start-4 row-start-1 h-4 w-4 text-ink-placeholder transition-transform @md:col-start-auto @md:row-start-auto ${open ? 'rotate-180' : ''}`}
            aria-hidden
          />
        ) : (
          <span className="col-start-4 row-start-1 @md:col-start-auto @md:row-start-auto" />
        )}
      </button>
      {open && cow.readingsTaskId && (
        <div className="flex flex-col gap-4 bg-surface-sunken px-2 py-3">
          <ReadingsReview taskId={cow.readingsTaskId} inCase />
        </div>
      )}
    </div>
  );
};

/**
 * The run's two decisions, pinned at the foot: Làm lại (with what to redo; the cows on the truck and those skipped are
 * done again) or Xác nhận đã giao (readings into the record, then the cows sold). Cows not delivered leave the ticket
 * unless kept for a later run.
 */
export const SaleReviewFooter: React.FC<{
  taskId: string;
  name: string;
  onDecided: () => void;
}> = ({ taskId, name, onDecided }) => {
  const { t } = useLingui();
  const delivery = useDeliveryOfTask(taskId);
  const deliver = useDeliver();
  const decide = useReviewTask();
  const [writing, setWriting] = useState(false);
  const [note, setNote] = useState('');
  const [keepRest, setKeepRest] = useState(false);
  const d = delivery.data;
  if (!d || d.reviewState !== 'SUBMITTED') return null;
  const going = d.cows.filter((c) => c.outcome === 'BOARDED');
  const n = going.length;
  const rest = d.cows.filter((c) => c.outcome !== 'BOARDED' && c.outcome !== 'SOLD').length;
  const blocked = going.some((c) => c.clearance && !c.clearance.safe);
  const pendingHealth = going.some(
    (c) => c.clearance?.reasonCode === 'URGENT_HEALTH_REVIEW_PENDING',
  );
  const healthNotice = t`Duyệt báo cáo sức khỏe khẩn trước khi xác nhận giao bò.`;
  const busy = deliver.isPending || decide.isPending;
  // A lost reply may follow a committed sale. Replay only the exact command the owner saw.
  const attempt = deliver.variables;
  const sameTicket = attempt?.planId === d.salePlanId && attempt?.expectedVersion === d.planVersion;
  const error = (sameTicket && deliver.error) || decide.error;
  const status = error instanceof ApiError ? error.status : 0;
  const retry =
    sameTicket && deliver.isError && (status < 400 || status === 408 || status >= 500)
      ? attempt
      : undefined;
  const failText = retry
    ? t`Chưa xác minh được kết quả giao bò. Thử lại để gửi đúng yêu cầu cũ.`
    : status === 409
      ? t`Phiếu có thể đã thay đổi hoặc bò chưa đủ điều kiện bán. Kiểm tra lại phiếu.`
      : t`Chưa lưu được. Thử lại.`;
  return (
    <footer className="flex shrink-0 flex-col gap-3 border-t border-line bg-surface p-4">
      {writing ? (
        <>
          <label className="flex flex-col gap-1.5">
            <span className="text-[13px] font-semibold text-ink-muted">
              <Trans>Cần làm lại gì?</Trans>
            </span>
            <textarea
              rows={2}
              autoFocus
              value={note}
              maxLength={500}
              onChange={(e) => setNote(e.target.value)}
              placeholder={t`Nhập việc cần làm lại`}
              className="resize-none rounded-[10px] border-0 bg-surface-sunken px-3 py-2 text-[14.5px] text-ink outline-none focus:shadow-[0_0_0_1.5px_var(--color-brand)]"
            />
          </label>
          <span className="grid grid-cols-[auto_1fr] gap-2">
            <button
              type="button"
              onClick={() => setWriting(false)}
              className="h-11 cursor-pointer rounded-[10px] border-0 bg-transparent px-4 text-[14.5px] font-semibold text-ink-muted hover:bg-surface-sunken"
            >
              <Trans>Quay lại</Trans>
            </button>
            <button
              type="button"
              disabled={!note.trim() || busy}
              onClick={() =>
                decide.mutate(
                  { taskId, body: { decision: 'RETURN', note: note.trim(), redoDueAt: null } },
                  { onSuccess: onDecided },
                )
              }
              className="inline-flex h-11 cursor-pointer items-center justify-center gap-2 rounded-[10px] border-0 bg-danger px-4 text-[14.5px] font-bold text-white disabled:cursor-default disabled:opacity-50"
            >
              {decide.isPending && <Loader2 className="h-4 w-4 animate-spin" aria-hidden />}
              {t`Gửi trả lại cho ${name}`}
            </button>
          </span>
        </>
      ) : (
        <>
          {rest > 0 && n > 0 && (
            <label className="flex cursor-pointer items-center justify-between gap-3 text-[14px] text-ink">
              <span>{t`Giữ ${rest} con còn lại cho đợt sau`}</span>
              <input
                type="checkbox"
                checked={keepRest}
                disabled={busy || !!retry}
                onChange={(e) => setKeepRest(e.target.checked)}
                className="h-5 w-5 cursor-pointer accent-[var(--color-brand)]"
              />
            </label>
          )}
          <span className="grid grid-cols-[auto_1fr] gap-2">
            <button
              type="button"
              onClick={() => setWriting(true)}
              disabled={busy || !!retry}
              className="inline-flex h-11 cursor-pointer items-center justify-center gap-2 rounded-[10px] border-0 bg-surface-sunken px-4 text-[14.5px] font-bold text-ink hover:bg-[color-mix(in_srgb,var(--color-ink)_8%,var(--color-surface-sunken))]"
            >
              <RotateCcw className="h-4 w-4" aria-hidden />
              <Trans>Làm lại</Trans>
            </button>
            <button
              type="button"
              disabled={busy || n === 0 || blocked}
              title={
                pendingHealth
                  ? healthNotice
                  : blocked
                    ? t`Có con còn phân rã thuốc`
                    : n === 0
                      ? t`Chưa có con nào lên xe`
                      : undefined
              }
              onClick={() =>
                deliver.mutate(
                  retry ?? {
                    planId: d.salePlanId,
                    expectedVersion: d.planVersion,
                    keepRest,
                    idempotencyKey: newIdempotencyKey(),
                  },
                  { onSuccess: onDecided },
                )
              }
              className="inline-flex h-11 cursor-pointer items-center justify-center gap-2 rounded-[10px] border-0 bg-brand text-[14.5px] font-bold text-white hover:bg-brand-hover disabled:cursor-default disabled:opacity-50"
            >
              {deliver.isPending ? (
                <Loader2 className="h-4 w-4 animate-spin" aria-hidden />
              ) : (
                <Truck className="h-4 w-4" aria-hidden />
              )}
              {retry ? t`Thử lại yêu cầu cũ` : t`Xác nhận đã giao ${n} con`}
            </button>
          </span>
        </>
      )}
      {pendingHealth && !writing ? (
        <p role="status" className="m-0 text-[13px] font-semibold text-danger">
          {healthNotice}
        </p>
      ) : (
        error && (
          <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
            {failText}
          </p>
        )
      )}
    </footer>
  );
};
