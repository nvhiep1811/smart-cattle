import { useLingui } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React from 'react';
import { CalendarDays, Layers, Trash2 } from 'lucide-react';
import { Link } from 'react-router-dom';
import { CardStat } from '@/components/ui/CardStat';
import { brandHeaderClass, glassIconButtonClass, panelClass } from '@/components/ui/classes';
import { MedicalStatusIcon } from '@/components/ui/MedicalStatusIcon';
import { Tooltip } from '@/components/ui/Tooltip';
import type { LotMoney } from '@/hooks/queries/tenant/useLots';
import { GAIN_TARGET, decimal, type LotInfo } from '@/modules/tenant/barns/barnLabels';
import { PlanShortageMenu } from '@/modules/tenant/inventory/components/PlanShortageCard';
import { addDays, dayMonth, money, type LotRow } from '../lotLabels';
import { LotBarns } from './LotBarns';
import { LotKeepers } from './LotKeepers';
import { LotPapers } from './LotPapers';
import { SaleMark } from './SaleMark';

interface LotCardProps {
  row: LotRow;
  info: LotInfo | undefined;
  report: LotMoney | undefined;
  /** Money is the owner's; workers see FCR in its place. */
  owner: boolean;
  /** Owner only, on an active lot with 0 cows: delete if unused or complete if it has history. */
  onDelete?: () => void;
}

const num = (n: number) => n.toLocaleString('vi-VN', { maximumFractionDigits: 0 });

/** When the lot ships: a date, "còn N ngày" near the end, overdue, or not set. */
const shipping = ({ left, lot, length, done }: LotRow) => {
  const end = lot.expectedEndDate;
  if (done) return end ? t`xuất ${{ endDate: dayMonth(end) }}` : t`đã xong`;
  if (left == null) return t`chưa hẹn ngày xuất`;
  if (left < 0) return t`quá ${{ daysOver: -left }} ngày`;
  if (left === 0) return t`xuất hôm nay`;
  if (left <= 45) return t`còn ${left} ngày`;
  return t`xuất ${{ endDate: dayMonth(end ?? addDays(lot.startDate ?? '', length ?? 0)) }}`;
};

/**
 * One lot of the list (same build as a barn card): a green head band with the lot's colour tile, name and its
 * glass buttons, its day of raising on a progress line, keepers, the barns one per line, then four numbers pinned to
 * the bottom so cards side by side line up.
 */
export const LotCard: React.FC<LotCardProps> = ({ row, info, report, owner, onDelete }) => {
  const { t } = useLingui();
  const { lot, done, day, length, left } = row;
  const lotName = lot.name ?? '';
  const fin = report?.financial;
  const fcr = report?.fcr?.fcr;
  const overdue = left != null && left < 0 && !done;

  return (
    <article
      aria-label={lot.name}
      style={{ '--cl': info?.color[0], '--cd': info?.color[1] } as React.CSSProperties}
      // The stock inbox drops down out of the card: no clipping, and an open card rises above the next ones.
      className={`${panelClass} relative isolate flex min-w-0 flex-col overflow-visible! bg-surface has-[details[open]]:z-40 ${done ? 'opacity-80' : ''}`}
    >
      {/* Signature brand green head band with white type; the tile carries the lot's own colour. */}
      <header
        className={`flex items-center gap-3 rounded-t-2xl py-3 pl-6 pr-5 ${brandHeaderClass}`}
      >
        <span
          aria-hidden
          className="flex h-10 w-10 shrink-0 items-center justify-center rounded-[11px] bg-[var(--cl)] text-[14px] font-extrabold text-white shadow-[inset_0_1px_0_rgba(255,255,255,.3),0_0_0_1.5px_rgba(255,255,255,.35)] dark:bg-[var(--cd)] dark:text-[#10161c]"
        >
          {row.code}
        </span>
        {/* The name already says kind · intake day; the days and the barns are in the card body below. */}
        <h3 className="m-0 min-w-0 flex-1 truncate text-[16px] font-extrabold leading-6 text-white">
          {row.barnIds.length > 0 ? (
            <Link
              to={`/app/barns?lot=${lot.id}`}
              title={t`Xem các chuồng của lô`}
              className="text-inherit no-underline hover:underline focus-visible:outline-2 focus-visible:outline-white"
            >
              {lot.name}
            </Link>
          ) : (
            lot.name
          )}
        </h3>
        <span className="flex shrink-0 items-center gap-2">
          {!done && (
            <MedicalStatusIcon
              glass
              status={row.awaitingCases > 0 ? 'urgent' : row.cases > 0 ? 'sick' : 'healthy'}
              size={16}
              label={
                row.awaitingCases > 0
                  ? t`${{ awaitingCases: row.awaitingCases }} ca chờ duyệt`
                  : row.cases > 0
                    ? t`${{ cases: row.cases }} ca đang theo dõi`
                    : t`Lô khoẻ mạnh`
              }
            />
          )}
          {/* What the lot's plan is short of in the stock, with filled-in receipts (owner only). */}
          {owner && lot.id && !done && <PlanShortageMenu lotId={lot.id} />}
          {/* The lot's papers (tủ hồ sơ): the purchase papers of the intakes accepted into it. */}
          {owner && lot.id && <LotPapers lotId={lot.id} lotName={lot.name} />}
          {/* An open sale ticket: the truck and the buyer's day. */}
          {owner && lot.id && !done && <SaleMark lotId={lot.id} />}
          {owner && lot.id && !done && row.heads === 0 && onDelete && (
            <Tooltip label={t`Xoá hoặc kết thúc lô trống`} align="end">
              <button
                type="button"
                onClick={onDelete}
                aria-label={t`Xoá lô ${lotName}`}
                className={glassIconButtonClass}
              >
                <Trash2 className="h-[17px] w-[17px]" aria-hidden />
              </button>
            </Tooltip>
          )}
          {done ? (
            // A finished lot has no plan left to run: its cows' records instead (each sold or gone).
            <Tooltip label={t`Hồ sơ đàn bò của lô`} align="end">
              <Link
                to={`/app/cattle?tab=sold&lot=${lot.id}`}
                aria-label={t`Hồ sơ đàn bò của ${{ lotName: lot.name }}`}
                className={glassIconButtonClass}
              >
                <Layers className="h-[18px] w-[18px]" aria-hidden />
              </Link>
            </Tooltip>
          ) : (
            // The lot's care calendar (the template it runs on, and which day it is at).
            <Link
              to={`/app/lots/plan/${lot.id}`}
              aria-label={t`Lịch chăm sóc của ${{ lotName: lot.name }}`}
              title={t`Lịch chăm sóc`}
              className={glassIconButtonClass}
            >
              <CalendarDays className="h-[18px] w-[18px]" aria-hidden />
            </Link>
          )}
        </span>
      </header>

      <div className="flex flex-col gap-2 border-b border-line py-4 pl-6 pr-5">
        <div className="flex items-baseline justify-between gap-3">
          <strong className="text-[22px] font-bold leading-7 tracking-[-0.02em] text-ink tabular-nums">
            {done ? t`Đã xong` : t`Ngày ${day}`}
            {!done && length != null && (
              <span className="text-[14px] font-semibold tracking-normal text-ink-muted">
                /{length}
              </span>
            )}
          </strong>
          <span
            className={`text-[13px] ${overdue ? 'font-semibold text-[#c93400] dark:text-[#ffb340]' : 'text-ink-muted'}`}
          >
            {shipping(row)}
          </span>
        </div>
        <span className="block h-1.5 overflow-hidden rounded-full bg-surface-sunken">
          <span
            className="block h-full rounded-full bg-[var(--cl)] dark:bg-[var(--cd)]"
            style={{ width: `${done ? 100 : length ? Math.min(100, (day / length) * 100) : 0}%` }}
          />
        </span>
      </div>

      {!done && lot.id && <LotKeepers lotId={lot.id} lotName={lot.name} owner={owner} />}
      {!done && lot.id && <LotBarns lot={lot} owner={owner} />}

      <dl className="m-0 mt-auto grid grid-cols-4">
        <CardStat
          first
          label={t`Số con`}
          note={
            done
              ? row.heads > 0
                ? t`còn ${{ heads: row.heads }} đang nuôi`
                : t`đã xuất hết`
              : t`nhập ${{ intake: row.intake }}`
          }
        >
          {done ? row.intake : row.heads} {t`con`}
        </CardStat>
        <CardStat
          label={t`Cân TB`}
          note={
            row.gainKg != null
              ? t`${{ sign: row.gainKg >= 0 ? '+' : '−' }}${{ gain: num(Math.abs(row.gainKg)) }} kg từ lúc nhập`
              : undefined
          }
        >
          {row.avgKg != null ? `${num(row.avgKg)} kg` : '—'}
        </CardStat>
        <CardStat
          label={t`Tăng trọng`}
          note={t`mục tiêu ${{ targetGain: decimal(GAIN_TARGET) }}`}
          tone={
            row.adg == null
              ? 'text-ink-muted'
              : row.adg >= GAIN_TARGET
                ? 'text-brand-ink'
                : 'text-[#c93400] dark:text-[#ffb340]'
          }
        >
          {/* The lot's growth & FCR report: the same number, cow by cow. */}
          <Link
            to={`/app/reports?lot=${lot.id}`}
            className="text-inherit no-underline hover:underline focus-visible:outline-2 focus-visible:outline-focus"
          >
            {row.adg != null ? t`${{ dailyGain: decimal(row.adg) }} kg/ngày` : t`Chưa đủ cân`}
          </Link>
        </CardStat>
        {owner ? (
          <CardStat
            label="Thu − chi"
            note={
              !fin
                ? undefined
                : fin.identifiedExpenses > 0 && row.intake > 0
                  ? t`chi ${{ costPerHead: money(fin.identifiedExpenses / row.intake) }}/con`
                  : t`chưa ghi chi`
            }
            tone={fin && fin.periodDifference > 0 ? 'text-brand-ink' : 'text-ink'}
          >
            {!fin
              ? '…'
              : fin.revenue === 0 && fin.identifiedExpenses === 0
                ? '—'
                : money(fin.periodDifference, true)}
          </CardStat>
        ) : (
          <CardStat label="FCR" note={t`kg thức ăn / kg tăng`}>
            {report ? (fcr != null ? decimal(fcr, 1) : '—') : '…'}
          </CardStat>
        )}
      </dl>
    </article>
  );
};
