import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useLayoutEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { Check, ChevronDown, ChevronLeft, ChevronRight, Plus, ShieldAlert, X } from 'lucide-react';
import type { IntakeLine, IntakeOrder } from '@/api/tenant/intake';
import { useAddHealthSign, useHealthSigns } from '@/hooks/queries/tenant/useHealthCases';
import { useIntakeDocuments } from '@/hooks/queries/tenant/useLotDocuments';
import { PaperList } from '@/components/domain/PaperList';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useIntakeScanImage, useTaskIntake } from '@/hooks/queries/tenant/useIntake';
import { ScanThumb } from '@/modules/tenant/intake/ScanThumb';
import { VERDICT_TONE, scanVerdict, useSkinWords, worstScan } from '@/modules/tenant/intake/skin';

const kg = (n: number | null | undefined) =>
  n == null ? '—' : n.toLocaleString('vi-VN', { maximumFractionDigits: 1 });
const deg = (n: number | null | undefined) =>
  n == null ? '—' : `${n.toLocaleString('vi-VN', { maximumFractionDigits: 1 })}°`;

type Signal = { key: string; strength: string; value: string };
const comma = (v: string) => v.replace('.', ',');

/** A sign of illness the server saw that is no sign of the list: the temperature or the AI's suspicion. */
const signalChip = (g: Signal) => {
  const celsius = comma(g.value);
  const percent = g.value;
  return g.key === 'FEVER'
    ? Number(g.value) >= 40
      ? t`Sốt cao ${celsius} °C`
      : t`Sốt ${celsius} °C`
    : g.key === 'AI'
      ? t`AI nghi LSD ${percent}%`
      : null;
};

/** A cow the owner should look at: not healthy, put in isolation, or a skin to look at again. */
const flagged = (l: IntakeLine) => {
  const w = worstScan(l.scans);
  return l.healthy === false || l.isolation || (!!w && scanVerdict(w) !== 'clear');
};

/**
 * Nhập bò under review (canvas "Duyệt kết quả · đối soát"): the reconciliation folded into one line (tags, weight,
 * money), then the cows by barn — those the workers put into isolation first — one line each; a line opens the cow's
 * frame beside the panel.
 */
export const IntakeReview: React.FC<{ taskId: string }> = ({ taskId }) => {
  const { t } = useLingui();
  const intake = useTaskIntake(taskId);
  // The purchase papers kept with the intake (tủ hồ sơ): the lot's once the intake is accepted.
  const papers = useIntakeDocuments(taskId).data ?? [];
  const [open, setOpen] = useState<number | null>(null);
  const anchor = useRef<HTMLDivElement>(null);
  const order = intake.data;
  const lines = useMemo(() => order?.lines ?? [], [order]);

  if (!order) return null;
  const weights = lines.map((l) => l.weightKg).filter((w): w is number => w != null);
  const total = weights.reduce((a, b) => a + b, 0);
  const look = lines.filter(flagged).length;
  const groups = [
    ...new Set(lines.map((l) => (l.isolation ? `iso:${l.barnName}` : `pen:${l.barnName}`))),
  ]
    .sort((a, b) => Number(b.startsWith('iso')) - Number(a.startsWith('iso')))
    .map((key) => {
      const rows = lines
        .filter((l) => (l.isolation ? `iso:${l.barnName}` : `pen:${l.barnName}`) === key)
        .sort((a, b) => Number(flagged(b)) - Number(flagged(a)));
      const iso = key.startsWith('iso');
      const who = [...new Set(rows.map((r) => r.recordedByName).filter(Boolean))].join(', ');
      return {
        key,
        iso,
        title: iso ? t`Cách ly` : (rows[0]?.barnName ?? order.barnName ?? ''),
        sub: iso
          ? t`${{ rowCount: rows.length }} · ${who} chuyển`
          : rows.every((r) => r.barnId === order.barnId)
            ? t`${{ rowCount: rows.length }} · như phiếu`
            : `${rows.length}`,
        rows,
      };
    });
  const ordered = groups.flatMap((g) => g.rows);
  const price = order.pricePerHead ?? null;
  const codes = order.lines.map((l) => l.earTagCode).filter((c): c is string => !!c);
  const first = codes[0];
  const last = codes[codes.length - 1];
  const ownTags = order.lines.filter((l) => l.tagSource === 'ON_COW').length;
  // A cow that arrived with its own tag is marked so, beside one given a tag of the stock.
  const tagName = (l: (typeof order.lines)[number]) => l.earTagCode ?? t`Chưa có số`;

  return (
    <div ref={anchor} className="flex flex-col gap-5">
      <details className="group rounded-xl bg-surface shadow-[0_0_0_1px_var(--color-line)]">
        <summary className="flex h-12 cursor-pointer list-none items-center gap-2.5 px-4 [&::-webkit-details-marker]:hidden">
          <strong className="text-[14.5px] text-ink">
            <Trans>Đối soát</Trans>
          </strong>
          <span className="min-w-0 flex-1 truncate text-[13.5px] text-ink-muted tabular-nums">
            {t`${{ lineCount: lines.length }}/${{ lineCount: lines.length }} thẻ`}{' '}
            <span className="font-extrabold text-brand-ink">✓</span>
            {` · ${kg(total)} kg`}
            {price != null
              ? ` · ${Math.round((price * lines.length) / 1e6).toLocaleString('vi-VN')} ${t`tr`}`
              : ''}
          </span>
          <ChevronDown
            className="h-4 w-4 text-ink-muted transition-transform group-open:rotate-180"
            aria-hidden
          />
        </summary>
        <div className="border-t border-line">
          {[
            [
              t`Thẻ tai`,
              ownTags > 0
                ? t`${{ missingTags: order.lines.length - ownTags }} thẻ kho · ${ownTags} thẻ có sẵn`
                : `${first} → ${last}`,
              t`${{ lineCount: lines.length }}/${{ lineCount: lines.length }} ✓`,
            ],
            [
              t`Tổng cân`,
              t`${{ totalWeight: kg(total) }} kg · TB ${{ averageWeight: kg(weights.length ? Math.round(total / weights.length) : null) }}`,
              weights.length ? `${kg(Math.min(...weights))} – ${kg(Math.max(...weights))}` : '',
            ],
            ...(price != null
              ? [
                  [
                    t`Tiền`,
                    t`${{ lineCount: lines.length }} × ${{ priceMillions: kg(price / 1e6) }} tr = ${{ totalPrice: (price * lines.length).toLocaleString('vi-VN') }} đ`,
                    '',
                  ],
                ]
              : []),
          ].map(([k, v, side], i) => (
            <div
              key={k}
              className={`flex min-h-11 items-center gap-2.5 px-4 text-[14px] ${i ? 'border-t border-line' : ''}`}
            >
              <span className="w-24 shrink-0 text-ink-muted">{k}</span>
              <span className="min-w-0 flex-1 truncate text-ink tabular-nums">{v}</span>
              <span
                className={`text-[13px] tabular-nums ${i === 0 ? 'font-extrabold text-brand-ink' : 'text-ink-muted'}`}
              >
                {side}
              </span>
            </div>
          ))}
          <div className="flex flex-col gap-2 border-t border-line px-4 py-2.5 text-[14px]">
            <span className="flex items-center gap-2.5">
              <span className="w-24 shrink-0 text-ink-muted">
                <Trans>Chứng từ</Trans>
              </span>
              <span className={papers.length ? 'text-ink' : 'text-ink-muted'}>
                {papers.length ? t`${{ paperCount: papers.length }} tài liệu` : t`Chưa có tài liệu`}
              </span>
            </span>
            {papers.length > 0 && (
              <div className="-mx-4">
                <PaperList papers={papers} />
              </div>
            )}
          </div>
        </div>
      </details>

      <section className="flex flex-col gap-1.5">
        <div className="flex justify-between px-4 text-[13px] font-semibold text-ink-muted">
          <span>{t`${{ lineCount: lines.length }} con`}</span>
          {look > 0 && <span className="text-danger">{t`${look} cần xem`}</span>}
        </div>
        <div
          role="listbox"
          aria-label={t`${{ lineCount: lines.length }} con`}
          className="overflow-hidden rounded-xl bg-surface shadow-[0_0_0_1px_var(--color-line)]"
        >
          {groups.map((g, gi) => (
            <React.Fragment key={g.key}>
              <div
                className={`flex h-[34px] items-center gap-2 bg-surface-sunken px-3 text-[13px] ${gi ? 'border-t border-line' : ''}`}
              >
                <span
                  className={`h-2 w-2 rounded-full ${g.iso ? 'bg-danger' : 'bg-brand'}`}
                  aria-hidden
                />
                <b className={g.iso ? 'text-danger' : 'text-ink'}>{g.title}</b>
                <span className="text-ink-muted">{g.sub}</span>
              </div>
              {g.rows.map((l) => {
                const w = worstScan(l.scans);
                const v = w ? scanVerdict(w) : null;
                const state =
                  v === 'lsd'
                    ? t`Nghi LSD`
                    : v === 'retake'
                      ? t`Ảnh mờ`
                      : l.healthy === false
                        ? [...l.signs, ...l.otherSigns].length > 0
                          ? t`Có triệu chứng`
                          : t`Không khoẻ`
                        : t`Khoẻ`;
                const tone =
                  v === 'lsd' || (l.healthy === false && l.isolation)
                    ? 'text-danger'
                    : v === 'retake' || l.healthy === false
                      ? 'text-[#b45309] dark:text-[#fbbf24]'
                      : 'text-brand-ink';
                return (
                  <button
                    key={l.position}
                    type="button"
                    role="option"
                    aria-selected={open === l.position}
                    onClick={() => setOpen(l.position)}
                    className={`flex h-[50px] w-full cursor-pointer items-center gap-2.5 border-0 border-t border-line pr-2.5 pl-3 text-left first:border-t-0 ${open === l.position ? 'bg-[color-mix(in_srgb,var(--color-brand)_10%,var(--color-surface))]' : 'bg-transparent hover:bg-surface-sunken'}`}
                  >
                    <ScanThumb scan={w} size={34} />
                    <b
                      title={l.tagSource === 'ON_COW' ? t`Thẻ có sẵn trên bò` : t`Thẻ kho`}
                      className={`w-[78px] shrink-0 truncate text-[14px] tabular-nums ${l.earTagCode ? 'text-ink' : 'font-semibold text-ink-muted'}`}
                    >
                      {tagName(l)}
                    </b>
                    <span className="w-[52px] shrink-0 text-right text-[13.5px] text-ink tabular-nums">
                      {kg(l.weightKg)}
                    </span>
                    <span
                      className={`w-[44px] shrink-0 text-right text-[13.5px] tabular-nums ${(l.temperature ?? 0) >= 39.5 ? 'text-danger' : 'text-ink'}`}
                    >
                      {deg(l.temperature)}
                    </span>
                    <span
                      className={`min-w-0 flex-1 truncate text-right text-[12.5px] font-extrabold ${tone}`}
                    >
                      {state}
                    </span>
                    <ChevronRight
                      className="h-3.5 w-3.5 shrink-0 text-ink-placeholder"
                      aria-hidden
                    />
                  </button>
                );
              })}
            </React.Fragment>
          ))}
        </div>
      </section>

      {open != null && (
        <CowFrame
          anchor={anchor}
          order={order}
          lines={ordered}
          position={open}
          onMove={setOpen}
          onClose={() => setOpen(null)}
        />
      )}
    </div>
  );
};

/**
 * One cow of the intake (canvas "khung chi tiết"): docked to the left of the review panel, the skin photos large with
 * ‹ › and a strip, the AI's verdict and words, the numbers, and the cows before and after it.
 */
const CowFrame: React.FC<{
  anchor: React.RefObject<HTMLDivElement | null>;
  order: IntakeOrder;
  lines: IntakeLine[];
  position: number;
  onMove: (position: number) => void;
  onClose: () => void;
}> = ({ anchor, order, lines, position, onMove, onClose }) => {
  const { t } = useLingui();
  const words = useSkinWords();
  const signs = useHealthSigns().data;
  const [box, setBox] = useState<{ top: number; bottom: number; right: number } | null>(null);
  const [shot, setShot] = useState<{ cow: number; at: number }>({ cow: position, at: 0 });
  const at = lines.findIndex((l) => l.position === position);
  const line = lines[at];
  const index = shot.cow === position ? shot.at : 0;
  const scan = line?.scans[Math.min(index, (line?.scans.length ?? 1) - 1)] ?? null;
  // The 480 thumbnail at once, the whole photo as soon as it is read.
  const quick = useIntakeScanImage(scan?.id ?? null, 480);
  const whole = useIntakeScanImage(scan?.id ?? null);
  const image = whole.url ? whole : quick;

  useLayoutEffect(() => {
    const place = () => {
      const aside = anchor.current?.closest('aside');
      if (!aside) return;
      const r = aside.getBoundingClientRect();
      setBox({
        top: r.top,
        bottom: window.innerHeight - r.bottom,
        right: window.innerWidth - r.left + 12,
      });
    };
    place();
    window.addEventListener('resize', place);
    return () => window.removeEventListener('resize', place);
  }, [anchor]);

  if (!line || !box) return null;
  // A plain photo is shown as taken: the AI said nothing of it.
  const said = scan && scan.kind === 'AI' ? words(scan) : null;
  const signLabel = (code: string) => signs?.find((s) => s.code === code);
  const prev = lines[(at - 1 + lines.length) % lines.length];
  const next = lines[(at + 1) % lines.length];
  const go = (l: IntakeLine) => {
    setShot({ cow: l.position, at: 0 });
    onMove(l.position);
  };
  const shift = (d: number) =>
    line.scans.length &&
    setShot({ cow: position, at: (index + d + line.scans.length) % line.scans.length });
  const round =
    'absolute top-1/2 -mt-[18px] inline-flex h-9 w-9 cursor-pointer items-center justify-center rounded-full border-0 bg-white/90 text-ink shadow-[0_2px_8px_rgba(0,0,0,0.18)]';
  const glass =
    'inline-flex h-[34px] w-[34px] cursor-pointer items-center justify-center rounded-full border-0 bg-white/18 text-white';

  return createPortal(
    <>
      <div aria-hidden className="fixed inset-0 z-40 bg-black/15" onClick={onClose} />
      <section
        role="dialog"
        aria-label={line.earTagCode ?? t`Chưa có số`}
        className="fixed z-50 flex w-[564px] max-w-[calc(100vw-32px)] flex-col overflow-hidden rounded-2xl bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))] shadow-[0_24px_60px_-18px_rgba(0,0,0,0.45),0_0_0_1px_var(--color-line)]"
        style={{ top: box.top, bottom: box.bottom, right: box.right }}
      >
        <header className="flex h-20 shrink-0 items-center gap-3 bg-brand pr-3.5 pl-[18px] text-white">
          <ScanThumb
            scan={scan}
            size={46}
            radius={13}
            dot={false}
            className="ring-2 ring-white/35"
          />
          <span className="flex min-w-0 flex-1 flex-col">
            <strong className="text-[20px] font-extrabold tabular-nums">
              {line.earTagCode ?? t`Chưa có số`}
            </strong>
            <span className="truncate text-[13px] text-white/85">
              {t`Con ${{ position: line.position + 1 }} / ${{ orderSize: order.lines.length }}`}
              {` · ${line.tagSource === 'ON_COW' ? t`thẻ có sẵn` : t`thẻ kho`}`}
              {line.recordedAt ? ` · ${t`ghi`} ${line.recordedAt.slice(11, 16)}` : ''}
              {line.recordedByName ? ` · ${line.recordedByName}` : ''}
            </span>
          </span>
          <button
            type="button"
            aria-label={t`Con trước`}
            onClick={() => go(prev)}
            className={glass}
          >
            <ChevronLeft className="h-[18px] w-[18px]" aria-hidden />
          </button>
          <button type="button" aria-label={t`Con sau`} onClick={() => go(next)} className={glass}>
            <ChevronRight className="h-[18px] w-[18px]" aria-hidden />
          </button>
          <button type="button" aria-label={t`Đóng`} onClick={onClose} className={glass}>
            <X className="h-4 w-4" aria-hidden />
          </button>
        </header>

        <div className="flex min-h-0 flex-1 flex-col gap-3.5 overflow-y-auto p-4">
          {line.scans.length > 0 ? (
            <div className="flex flex-col gap-2">
              <div className="relative h-[280px] overflow-hidden rounded-xl bg-surface-sunken">
                {image.url && (
                  <img
                    src={image.url}
                    alt={t`Ảnh da ${{ earTag: line.earTagCode }}`}
                    className="h-full w-full object-cover"
                  />
                )}
                <span className="absolute top-3 left-3 inline-flex h-[26px] items-center rounded-lg bg-white/90 px-2.5 text-[12.5px] font-extrabold text-ink tabular-nums">
                  {`${index + 1} / ${line.scans.length}`}
                </span>
                {line.scans.length > 1 && (
                  <>
                    <button
                      type="button"
                      aria-label={t`Ảnh trước`}
                      onClick={() => shift(-1)}
                      className={`${round} left-3`}
                    >
                      <ChevronLeft className="h-[18px] w-[18px]" aria-hidden />
                    </button>
                    <button
                      type="button"
                      aria-label={t`Ảnh sau`}
                      onClick={() => shift(1)}
                      className={`${round} right-3`}
                    >
                      <ChevronRight className="h-[18px] w-[18px]" aria-hidden />
                    </button>
                  </>
                )}
              </div>
              <div className="flex gap-2">
                {line.scans.map((s, i) => (
                  <button
                    key={s.id}
                    type="button"
                    aria-label={t`Ảnh ${{ number: i + 1 }}`}
                    onClick={() => setShot({ cow: position, at: i })}
                    className={`cursor-pointer rounded-[10px] border-2 bg-transparent p-0.5 ${i === index ? VERDICT_TONE[scanVerdict(s)].border : 'border-transparent'}`}
                  >
                    <ScanThumb scan={s} size={56} radius={7} dot={false} />
                  </button>
                ))}
              </div>
            </div>
          ) : (
            <div className="rounded-xl bg-surface p-4 text-[14px] text-ink-muted shadow-[0_0_0_1px_var(--color-line)]">
              <Trans>Chưa có ảnh da.</Trans>
            </div>
          )}

          {scan && scan.kind === 'PHOTO' && (
            <div className="flex items-center gap-2 rounded-xl bg-surface px-4 py-3 shadow-[0_0_0_1px_var(--color-line)]">
              <strong className="text-[15px] text-ink">
                <Trans>Ảnh thường</Trans>
              </strong>
              <span className="ml-auto text-[12.5px] text-ink-muted tabular-nums">
                {t`ảnh ${{ index: index + 1 }} · ${{ scanTime: scan.takenAt.slice(11, 16) }}`}
              </span>
            </div>
          )}
          {said && scan && (
            <div className="flex flex-col gap-1.5">
              <div className="flex flex-col gap-1.5 rounded-xl bg-surface px-4 py-3 shadow-[0_0_0_1px_var(--color-line)]">
                <div className="flex items-center gap-2">
                  <span
                    className={`inline-flex h-[22px] items-center rounded-md px-2 text-[12px] font-extrabold text-white ${VERDICT_TONE[said.v].bg}`}
                  >
                    {`AI ${Math.round(scan.confidence)}%`}
                  </span>
                  <strong className={`text-[15.5px] ${VERDICT_TONE[said.v].text}`}>
                    {said.title}
                  </strong>
                  <span className="ml-auto text-[12.5px] text-ink-muted tabular-nums">
                    {t`ảnh ${{ index: index + 1 }} · ${{ scanTime: scan.takenAt.slice(11, 16) }}`}
                  </span>
                </div>
                <p className="m-0 text-[14.5px] leading-[1.45] text-ink">{said.body}</p>
              </div>
              <p className="m-0 px-4 text-[12.5px] text-ink-muted">
                <Trans>Chưa loại trừ bệnh khác.</Trans>
              </p>
            </div>
          )}

          <div className="overflow-hidden rounded-xl bg-surface shadow-[0_0_0_1px_var(--color-line)]">
            <div className="flex min-h-[46px] items-center gap-3 px-4 text-[14.5px]">
              <span className="w-[92px] shrink-0 text-ink-muted">
                <Trans>Cân</Trans>
              </span>
              <b className="tabular-nums">{t`${{ weight: kg(line.weightKg) }} kg`}</b>
            </div>
            <div className="flex min-h-[46px] items-center gap-3 border-t border-line px-4 text-[14.5px]">
              <span className="w-[92px] shrink-0 text-ink-muted">
                <Trans>Nhiệt độ</Trans>
              </span>
              <b className={`tabular-nums ${(line.temperature ?? 0) >= 39.5 ? 'text-danger' : ''}`}>
                {`${kg(line.temperature)} °C`}
              </b>
              {(line.temperature ?? 0) >= 39.5 && (
                <span className="ml-auto text-[13px] text-danger">
                  <Trans>sốt</Trans>
                </span>
              )}
            </div>
            <div className="flex min-h-[46px] items-start gap-3 border-t border-line px-4 py-2 text-[14.5px]">
              <span className="w-[92px] shrink-0 pt-1 text-ink-muted">
                <Trans>Tình trạng</Trans>
              </span>
              <span className="flex flex-wrap gap-1.5">
                {line.healthy !== false ? (
                  <span className="inline-flex h-7 items-center gap-1 rounded-lg bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))] px-2.5 text-[13.5px] font-semibold text-brand-ink">
                    <Check className="h-3.5 w-3.5" aria-hidden />
                    <Trans>Khoẻ</Trans>
                  </span>
                ) : (
                  <>
                    {line.signs.map((c) => {
                      const s = signLabel(c);
                      return (
                        <span
                          key={c}
                          className={`inline-flex h-7 items-center rounded-lg px-2.5 text-[13.5px] font-semibold ${s?.contagious ? 'bg-[color-mix(in_srgb,var(--color-danger)_10%,var(--color-surface))] text-danger' : 'bg-surface-sunken text-ink'}`}
                        >
                          {s?.label ?? c}
                          {s?.contagious ? ` · ${t`dễ lây`}` : ''}
                        </span>
                      );
                    })}
                    {line.otherSigns.map((x) => (
                      <TypedSign key={x} label={x} taskId={order.workTaskId} />
                    ))}
                    {/* The signs of illness the server saw besides the signs: the fever, the AI's suspicion. */}
                    {(line.signals ?? []).flatMap((g) => {
                      const words = signalChip(g);
                      return words
                        ? [
                            <span
                              key={`${g.key}-${g.value}`}
                              className="inline-flex h-7 items-center rounded-lg bg-[color-mix(in_srgb,var(--color-danger)_10%,var(--color-surface))] px-2.5 text-[13.5px] font-semibold text-danger"
                            >
                              {words}
                            </span>,
                          ]
                        : [];
                    })}
                  </>
                )}
              </span>
            </div>
            <div className="flex min-h-[46px] items-center gap-3 border-t border-line px-4 text-[14.5px]">
              <span className="w-[92px] shrink-0 text-ink-muted">
                <Trans>Chuồng</Trans>
              </span>
              {line.isolation ? (
                <>
                  <b className="inline-flex items-center gap-1.5 text-danger">
                    <ShieldAlert className="h-4 w-4" aria-hidden />
                    <Trans>Cách ly</Trans>
                  </b>
                  <span className="ml-auto truncate text-[13px] text-ink-muted">
                    {t`${{ recorder: line.recordedByName ?? '' }} chuyển · phiếu là ${{ barnName: order.barnName ?? '' }}`}
                  </span>
                </>
              ) : (
                <b>{line.barnName ?? order.barnName}</b>
              )}
            </div>
          </div>
        </div>

        <footer className="grid shrink-0 grid-cols-[1fr_1.4fr] gap-2 border-t border-line bg-surface px-4 py-3.5">
          <button
            type="button"
            onClick={() => go(prev)}
            className="inline-flex h-[46px] cursor-pointer items-center justify-center gap-2 rounded-[10px] border-0 bg-surface-sunken text-[14.5px] font-bold text-ink"
          >
            <ChevronLeft className="h-4 w-4" aria-hidden />
            <Trans>Con trước</Trans>
          </button>
          <button
            type="button"
            onClick={() => go(next)}
            className="inline-flex h-[46px] cursor-pointer items-center justify-center gap-2 rounded-[10px] border-0 bg-ink text-[14.5px] font-extrabold text-surface"
          >
            {t`Con sau · ${{ nextTag: next.earTagCode ?? t`chưa có số` }}`}
            <ChevronRight className="h-4 w-4" aria-hidden />
          </button>
        </footer>
      </section>
    </>,
    document.body,
  );
};

/**
 * A sign a worker typed for a cow (not on the farm's list): the owner can put it on the list, spreading or not, and the
 * intake's cows that showed it take the listed sign.
 */
const TypedSign: React.FC<{ label: string; taskId: string }> = ({ label, taskId }) => {
  const { t } = useLingui();
  const owner = useFarmSession().role === 'FARM_OWNER';
  const add = useAddHealthSign();
  const chip =
    'inline-flex h-7 items-center gap-1 rounded-lg bg-[color-mix(in_srgb,#d97706_12%,var(--color-surface))] px-2.5 text-[13.5px] font-semibold text-[#b45309] dark:text-[#fbbf24]';
  if (!owner) return <span className={chip}>{label}</span>;
  return (
    <details className="relative">
      <summary
        title={t`Nhân viên thêm, chưa có trong danh sách`}
        className={`${chip} cursor-pointer list-none [&::-webkit-details-marker]:hidden`}
      >
        {label}
        <Plus className="h-3.5 w-3.5" aria-hidden />
      </summary>
      <div
        role="menu"
        aria-label={t`Vào danh sách triệu chứng`}
        className="absolute top-8 left-0 z-10 flex w-[240px] flex-col gap-0.5 rounded-xl bg-surface p-1.5 shadow-[0_12px_32px_-8px_rgba(0,0,0,0.28),0_0_0_1px_var(--color-line)]"
      >
        <span className="px-2.5 pt-1.5 pb-1 text-[12px] font-semibold text-ink-muted">
          {t`Vào danh sách triệu chứng của trại`}
        </span>
        {[false, true].map((contagious) => (
          <button
            key={String(contagious)}
            type="button"
            role="menuitem"
            disabled={add.isPending}
            onClick={() => add.mutate({ label, contagious, intakeTaskId: taskId })}
            className="flex h-9 cursor-pointer items-center gap-2 rounded-lg border-0 bg-transparent px-2.5 text-left text-[14px] text-ink hover:bg-surface-sunken disabled:opacity-50"
          >
            <Plus className="h-4 w-4 text-brand-ink" aria-hidden />
            {contagious ? (
              <span>
                {t`Thêm · `}
                <b className="text-danger">{t`dễ lây`}</b>
              </span>
            ) : (
              t`Thêm · không lây`
            )}
          </button>
        ))}
        {add.isError && (
          <span role="alert" className="px-2.5 pb-1 text-[12.5px] font-semibold text-danger">
            {t`Chưa thêm được. Thử lại.`}
          </span>
        )}
      </div>
    </details>
  );
};
