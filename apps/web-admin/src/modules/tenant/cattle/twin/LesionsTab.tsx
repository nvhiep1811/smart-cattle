import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { Crosshair, MapPin, ScanLine, Smartphone, Send, Hand } from 'lucide-react';
import type { CattleTwin, LesionLocation, TwinLesion } from '@/api/tenant/cattleTwin';
import type { Tone } from '../../barns/barnLabels';
import { ScanChip, ScanPhoto } from './PhotosTab';
import { TwinPanel } from './TwinPanel';
import { TwinStage } from './TwinStage';
import { placeOf, shortWhen } from './twinLabels';

const two = (n: number) => String(n).padStart(2, '0');

const STEPS = [
  {
    icon: Smartphone,
    get title() {
      return t`Chụp bằng app hiện trường`;
    },
    get note() {
      return t`Camera trong app, giờ máy chủ`;
    },
  },
  {
    icon: Hand,
    get title() {
      return t`Chạm vào chỗ vừa chụp`;
    },
    get note() {
      return t`Trên hình bò, chọn sườn trái hoặc phải`;
    },
  },
  {
    icon: Send,
    get title() {
      return t`Gửi`;
    },
    get note() {
      return t`AI quét da, hologram hiện chấm đúng chỗ`;
    },
  },
];

/** Where the scans were taken, marked on the hologram; one mark per lesion (side + body region). */
export const LesionsTab: React.FC<{
  twin: CattleTwin;
  tone: Tone;
  onOpenPhoto: (scanId: string) => void;
}> = ({ twin, tone, onOpenPhoto }) => {
  const { t } = useLingui();
  const lesions = twin.lesions;
  const [side, setSide] = useState<LesionLocation['side']>(lesions[0]?.side ?? 'LEFT');
  const [picked, setPicked] = useState<number | null>(lesions[0]?.number ?? null);
  const onSide = lesions.filter((l) => l.side === side);
  const active = lesions.find((l) => l.number === picked) ?? null;
  const count = (s: LesionLocation['side']) => lesions.filter((l) => l.side === s).length;

  const pick = (l: TwinLesion) => {
    setSide(l.side);
    setPicked(l.number);
  };

  return (
    <div className="grid flex-[1_0_auto] gap-3.5 @[960px]:grid-cols-[minmax(0,1fr)_280px] @[1160px]:grid-cols-[minmax(0,1fr)_300px]">
      <section
        aria-label={t`Vị trí trên hologram`}
        className="relative flex min-h-[300px] min-w-0 flex-col @[620px]:min-h-[380px] @[960px]:min-h-[420px]"
      >
        <div
          role="radiogroup"
          aria-label={t`Sườn`}
          className="flex gap-1 self-center rounded-[10px] bg-surface-sunken p-1"
        >
          {(['LEFT', 'RIGHT'] as const).map((s) => (
            <button
              key={s}
              type="button"
              role="radio"
              aria-checked={side === s}
              onClick={() => setSide(s)}
              className={`h-8 cursor-pointer rounded-lg px-3 text-xs font-bold focus-visible:outline-2 focus-visible:outline-focus ${
                side === s ? 'bg-surface text-ink shadow-sm' : 'text-ink-muted hover:text-ink'
              }`}
            >
              <Trans>Sườn</Trans> {s === 'LEFT' ? t`trái` : t`phải`} · {count(s)}
            </button>
          ))}
        </div>
        <div className="relative min-h-0 flex-1">
          <TwinStage
            tone={tone}
            mirrored={side === 'RIGHT'}
            label={
              side === 'LEFT'
                ? t`Hologram bò ${{ twinCode: twin.code }}, sườn trái, ${{ sideCount: onSide.length }} vị trí bệnh`
                : t`Hologram bò ${{ twinCode: twin.code }}, sườn phải, ${{ sideCount: onSide.length }} vị trí bệnh`
            }
          >
            {onSide.map((l) => {
              const x = side === 'RIGHT' ? 1 - l.x : l.x;
              const on = l.number === picked;
              return (
                <button
                  key={l.number}
                  type="button"
                  onClick={() => setPicked(l.number)}
                  aria-label={t`Vết ${{ number: two(l.number) }}, ${{ location: placeOf(l) }}`}
                  aria-pressed={on}
                  className="absolute h-7 w-7 -translate-x-1/2 -translate-y-1/2 cursor-pointer rounded-full focus-visible:outline-2 focus-visible:outline-focus"
                  style={{ left: `${x * 100}%`, top: `${l.y * 100}%` }}
                >
                  <span className="absolute inset-0 rounded-full border-2 border-[#e11d48] motion-safe:animate-ping" />
                  <span
                    className={`absolute inset-1 flex items-center justify-center rounded-full border-2 border-surface font-mono text-[9px] font-black text-white shadow ${on ? 'bg-[#be123c]' : 'bg-[#e11d48]'}`}
                  >
                    {l.number}
                  </span>
                </button>
              );
            })}
          </TwinStage>
          {active && active.side === side && (
            <figure
              className="m-0 mt-3 flex w-full flex-col gap-2 rounded-md border-2 border-[#e11d48] bg-surface p-2.5 shadow-lg @[620px]:absolute @[620px]:bottom-4 @[620px]:mt-0 @[620px]:w-[220px]"
              style={{
                [(side === 'RIGHT' ? 1 - active.x : active.x) > 0.5 ? 'right' : 'left']: '16px',
              }}
            >
              <figcaption className="flex items-center justify-between font-mono text-[10px] font-bold uppercase tracking-[0.12em] text-[#be123c] dark:text-[#fda4af]">
                <span>
                  <Trans>Vết</Trans> {two(active.number)} · {placeOf(active)}
                </span>
                <span className="text-ink-muted">
                  {active.scanCount} <Trans>ảnh</Trans>
                </span>
              </figcaption>
              <button
                type="button"
                onClick={() => onOpenPhoto(active.latestScanId)}
                aria-label={t`Mở ảnh trong tab Ảnh hiện trường`}
                className="relative cursor-pointer overflow-hidden rounded focus-visible:outline-2 focus-visible:outline-focus"
              >
                <ScanPhoto scanId={active.latestScanId} alt="" className="h-[110px] w-full" />
                <span className="absolute left-1.5 top-1.5">
                  <ScanChip scan={active} small />
                </span>
              </button>
              <span className="text-[11px] text-ink-muted">
                {shortWhen(active.latestAt)} · {active.recordedBy}
              </span>
            </figure>
          )}
        </div>
        <span className="text-center font-mono text-[10px] font-bold uppercase tracking-[0.14em] text-ink-muted">
          <Trans>Đang xem sườn</Trans> {side === 'LEFT' ? t`trái` : t`phải`}{' '}
          <Trans>· bấm nút trên để xem sườn</Trans> {side === 'LEFT' ? t`phải` : t`trái`}
        </span>
      </section>

      <div className="flex min-h-0 flex-col gap-3.5">
        <TwinPanel
          icon={Crosshair}
          title={t`Vị trí bệnh · ${{ lesionCount: lesions.length }} vùng`}
        >
          {lesions.length === 0 ? (
            <span className="text-sm text-ink-muted">
              <Trans>
                Chưa có vị trí nào. Nhân viên đánh dấu trên app hiện trường khi quét da.
              </Trans>
            </span>
          ) : (
            <ul className="m-0 flex list-none flex-col p-0">
              {lesions.map((l) => (
                <li key={l.number} className="border-b border-line last:border-b-0">
                  <button
                    type="button"
                    onClick={() => pick(l)}
                    aria-pressed={l.number === picked}
                    className={`flex w-full cursor-pointer items-center gap-3 rounded-md px-1 py-2.5 text-left focus-visible:outline-2 focus-visible:outline-focus ${l.number === picked ? 'bg-surface-sunken' : 'hover:bg-surface-sunken'}`}
                  >
                    <ScanPhoto
                      scanId={l.latestScanId}
                      alt=""
                      className="h-12 w-16 shrink-0 rounded"
                    />
                    <span className="flex min-w-0 flex-col gap-0.5">
                      <span className="text-[13px] font-bold text-ink">
                        <span className="mr-1.5 font-mono text-[10px] text-[#be123c] dark:text-[#fda4af]">
                          <Trans>VẾT</Trans> {two(l.number)}
                        </span>
                        {placeOf(l)}
                      </span>
                      <span className="text-[11px] text-ink-muted">
                        {l.scanCount} <Trans>ảnh · mới nhất</Trans> {shortWhen(l.latestAt)}
                      </span>
                      <ScanChip scan={l} small />
                    </span>
                  </button>
                </li>
              ))}
            </ul>
          )}
        </TwinPanel>
        <TwinPanel icon={MapPin} title={t`Nhân viên đánh dấu thế nào`}>
          <ol className="m-0 flex list-none flex-col gap-2.5 p-0">
            {STEPS.map((s, i) => {
              const Icon = s.icon;
              return (
                <li key={s.title} className="flex items-start gap-2.5">
                  <span className="flex h-6 w-6 shrink-0 items-center justify-center rounded-full bg-surface-sunken font-mono text-[11px] font-bold text-ink">
                    {i + 1}
                  </span>
                  <span className="flex min-w-0 flex-col">
                    <strong className="flex items-center gap-1.5 text-[13px] text-ink">
                      <Icon className="h-3.5 w-3.5 text-[var(--c)]" aria-hidden />
                      {s.title}
                    </strong>
                    <span className="text-[11px] text-ink-muted">{s.note}</span>
                  </span>
                </li>
              );
            })}
          </ol>
          <span className="flex items-center gap-1.5 text-[11px] text-ink-muted">
            <ScanLine className="h-3.5 w-3.5" aria-hidden />

            <Trans>Quét da chỉ làm trên app hiện trường</Trans>
          </span>
        </TwinPanel>
      </div>
    </div>
  );
};
