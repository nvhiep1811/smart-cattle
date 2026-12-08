import { useLingui, Trans } from '@lingui/react/macro';
import { t as tr } from '@lingui/core/macro';
import React, { useState } from 'react';
import { Link, useNavigate, useParams, useSearchParams } from 'react-router-dom';
import {
  Activity,
  Camera,
  ChevronDown,
  ChevronLeft,
  ChevronRight,
  ClipboardCheck,
  ClipboardPlus,
  Crosshair,
  Scale,
  TriangleAlert,
  ShieldPlus,
} from 'lucide-react';
import type { CattleTwin } from '@/api/tenant/cattleTwin';
import { QueryState } from '@/components/ui/QueryState';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useCattleTwin } from '@/hooks/queries/tenant/useCattleTwin';
import { HOLO_COLOR, SEX_LABEL, type Tone } from '../../barns/barnLabels';
import { LesionsTab } from '../twin/LesionsTab';
import {
  FeedPanel,
  GainPanel,
  HealthPanel,
  SkinScanPanel,
  TemperaturePanel,
  UpcomingPanel,
  VaccinePanel,
  WeightPanel,
} from '../twin/OverviewPanels';
import { PhotosTab } from '../twin/PhotosTab';
import { OwnerReadingDialog } from '../twin/OwnerReadingDialog';
import { HealthDialog, WeightDialog } from '../twin/RecordDialogs';
import { IndexStrip, StageTag, TwinStage } from '../twin/TwinStage';
import { TWIN_TONE_LABEL, fullDay, num, scanLabel, twinTone } from '../twin/twinLabels';
import { glowValue, heldValue } from '@/components/ui/waitingGlow';
import { waitGlow } from '@/components/ui/waitGlow';

// Design: "SmartCattle Cổng trang trại" · Bản sao số (CowTwin, CowTwinRisk, CowTwinPhotos, CowTwinLesion) —
// https://claude.ai/artifact/JChZ4szwARiAswdmpKQmQN. Skin scans, their photos and body locations come from the
// field app; this page only shows them.

type Tab = 'overview' | 'photos' | 'lesions';

const SEVERITY = {
  get MILD() {
    return tr`nhẹ`;
  },
  get MODERATE() {
    return tr`vừa`;
  },
  get SEVERE() {
    return tr`khẩn`;
  },
} as const;

const ghost =
  'inline-flex h-8 cursor-pointer items-center gap-1.5 whitespace-nowrap rounded-[9px] border border-line bg-surface px-3 text-xs font-bold text-ink hover:bg-surface-sunken focus-visible:outline-2 focus-visible:outline-focus';

const subtitle = (cow: CattleTwin) => {
  const slot = cow.slotNo != null ? String(cow.slotNo).padStart(2, '0') : null;
  const entered = cow.intake.entryDate ? fullDay(cow.intake.entryDate) : '';
  const intake =
    cow.intake.weightKg != null
      ? ` (${num(cow.intake.weightKg, 0)} kg${cow.intake.source ? `, ${cow.intake.source}` : ''})`
      : '';
  return [
    cow.breed,
    SEX_LABEL[cow.sex],
    cow.ageMonths != null ? tr`${cow.ageMonths} tháng` : null,
    cow.barn ? `${slot ? tr`Ô ${slot}` + ' ' : ''}${cow.barn.name}` : null,
    cow.intake.entryDate ? tr`nhập trại ${entered}` + intake : null,
    cow.daysOnFarm != null ? tr`${cow.daysOnFarm} ngày nuôi` : null,
  ]
    .filter(Boolean)
    .join(' · ');
};

const Overview: React.FC<{ twin: CattleTwin; tone: Tone; onPhotos: () => void }> = ({
  twin,
  tone,
  onPhotos,
}) => {
  const { t: tr } = useLingui();
  const lastWeight = twin.weights[twin.weights.length - 1];
  const temp = twin.temperatures[0];
  const scan = twin.scans[0];
  const latestCase = twin.cases[0];
  return (
    <div className="grid flex-[1_0_auto] gap-3.5 @[620px]:grid-cols-2 @[960px]:grid-cols-[260px_minmax(0,1fr)_260px] @[1160px]:grid-cols-[292px_minmax(0,1fr)_292px]">
      <div className="order-2 flex min-w-0 flex-col gap-3 @[960px]:order-1">
        <TemperaturePanel twin={twin} />
        <WeightPanel twin={twin} />
        <GainPanel twin={twin} />
        <FeedPanel twin={twin} />
      </div>
      <div className="relative order-1 flex min-h-[280px] min-w-0 flex-col @[620px]:col-span-2 @[620px]:min-h-[360px] @[960px]:order-2 @[960px]:col-span-1 @[960px]:min-h-[420px]">
        {twin.following && tone !== 'ok' && latestCase && (
          <div
            role="status"
            className="z-10 mx-auto flex w-full max-w-[540px] items-center gap-3 rounded-md border border-[color-mix(in_srgb,var(--c)_40%,transparent)] bg-[color-mix(in_srgb,var(--c)_12%,var(--color-surface))] px-3.5 py-2.5"
          >
            <TriangleAlert className="h-5 w-5 shrink-0 text-[var(--c)]" aria-hidden />
            <span className="flex min-w-0 flex-col">
              <strong className="truncate text-[13px] text-ink">{latestCase.symptoms}</strong>
              <span className="text-xs text-ink-muted">
                Ca {SEVERITY[latestCase.severity]} · {latestCase.recordedBy} ghi{' '}
                {fullDay(latestCase.observedAt)}
              </span>
            </span>
          </div>
        )}
        <div className="min-h-0 flex-1">
          <TwinStage
            tone={tone}
            label={tr`Mô hình hologram của bò ${twin.code}, ${TWIN_TONE_LABEL[tone].toLowerCase()}`}
          >
            <StageTag
              x={0.42}
              y={0.36}
              label={tr`Nặng`}
              value={
                // The latest readings waiting are the cow's state until the owner decides.
                waitGlow(twin, 'WEIGHT') && twin.waiting?.weightKg != null
                  ? `${num(twin.waiting.weightKg, 0)} kg`
                  : lastWeight
                    ? `${num(lastWeight.weightKg, 0)} kg`
                    : '—'
              }
              glow={twin.waiting?.weightKg != null ? waitGlow(twin, 'WEIGHT') : null}
            />
            <StageTag
              x={0.68}
              y={0.27}
              label={tr`Nhiệt`}
              value={
                waitGlow(twin, 'TEMPERATURE') && twin.waiting?.temperature != null
                  ? `${num(twin.waiting.temperature)}°C`
                  : temp
                    ? `${num(temp.celsius)}°C`
                    : '—'
              }
              glow={twin.waiting?.temperature != null ? waitGlow(twin, 'TEMPERATURE') : null}
            />
            <StageTag
              x={0.55}
              y={0.6}
              label="Da"
              value={
                waitGlow(twin, 'SKIN') && twin.waiting?.scanLabel
                  ? `${scanLabel(twin.waiting.scanLabel)} ${Math.round(twin.waiting.scanConfidence ?? 0)}%`
                  : scan
                    ? scanLabel(scan.label)
                    : tr`Chưa quét`
              }
              glow={twin.waiting?.scanLabel ? waitGlow(twin, 'SKIN') : null}
            />
          </TwinStage>
        </div>
        <span className="text-center font-mono text-[10px] font-bold uppercase tracking-[0.14em] text-ink-muted">
          <Trans>Dữ liệu từ hồ sơ trang trại · tự cập nhật mỗi 15 giây</Trans>
        </span>
      </div>
      <div className="order-3 flex min-w-0 flex-col gap-3">
        <SkinScanPanel twin={twin} />
        <HealthPanel twin={twin} onPhotos={onPhotos} />
        <VaccinePanel twin={twin} />
        <UpcomingPanel twin={twin} />
      </div>
    </div>
  );
};

export const CowTwinPage: React.FC = () => {
  const { t: tr } = useLingui();
  const { cattleId = '' } = useParams();
  const navigate = useNavigate();
  const [params, setParams] = useSearchParams();
  const tab = (params.get('tab') as Tab | null) ?? 'overview';
  const photo = params.get('photo');
  const twin = useCattleTwin(cattleId);
  const isOwner = useFarmSession().role === 'FARM_OWNER';
  const [dialog, setDialog] = useState<'reading' | 'weight' | 'health' | null>(null);
  const [actionsOpen, setActionsOpen] = useState(false);
  const [notice, setNotice] = useState<string | null>(null);
  const t = twin.data;
  const tone = t ? twinTone(t) : 'ok';
  const signsSeen = t?.waiting?.signs ?? '';

  const go = (next: Tab, photoId?: string) =>
    setParams(
      (p) => {
        const n = new URLSearchParams(p);
        if (next === 'overview') n.delete('tab');
        else n.set('tab', next);
        if (photoId) n.set('photo', photoId);
        else n.delete('photo');
        return n;
      },
      { replace: true },
    );

  const tabs: { key: Tab; label: string; icon?: React.ElementType; count?: number }[] = t
    ? [
        { key: 'overview', label: tr`Tổng quan` },
        { key: 'photos', label: tr`Ảnh hiện trường`, icon: Camera, count: t.scans.length },
        { key: 'lesions', label: tr`Vị trí bệnh`, icon: Crosshair, count: t.lesions.length },
      ]
    : [];

  return (
    <section
      aria-label={tr`Bản sao số`}
      className={`${HOLO_COLOR[tone]} @container flex h-full min-h-0 w-full min-w-0 flex-col gap-3 overflow-x-clip overflow-y-auto bg-ground bg-[linear-gradient(color-mix(in_srgb,var(--color-line)_55%,transparent)_1px,transparent_1px),linear-gradient(90deg,color-mix(in_srgb,var(--color-line)_55%,transparent)_1px,transparent_1px)] bg-[size:32px_32px] px-4 pb-5 pt-4 sm:px-6`}
    >
      <QueryState isLoading={twin.isLoading} error={twin.error} onRetry={() => void twin.refetch()}>
        {t && (
          <>
            <header className="flex shrink-0 flex-wrap items-end justify-between gap-x-4 gap-y-2.5 @[1160px]:flex-nowrap">
              <div className="flex min-w-0 flex-1 flex-col gap-1 @[480px]:min-w-[280px]">
                {t.barn ? (
                  <Link
                    to={`/app/barns/${t.barn.id}`}
                    className="inline-flex w-fit items-center gap-1 text-xs font-semibold text-ink-muted no-underline hover:text-ink focus-visible:outline-2 focus-visible:outline-focus"
                  >
                    <ChevronLeft className="h-3.5 w-3.5" aria-hidden />
                    {t.barn.name}
                  </Link>
                ) : (
                  <Link
                    to="/app/cattle"
                    className="inline-flex w-fit items-center gap-1 text-xs font-semibold text-ink-muted no-underline hover:text-ink"
                  >
                    <ChevronLeft className="h-3.5 w-3.5" aria-hidden />

                    <Trans>Hồ sơ đàn bò</Trans>
                  </Link>
                )}
                <div className="flex flex-wrap items-center gap-x-3 gap-y-1">
                  <span className="whitespace-nowrap font-mono text-[11px] font-bold uppercase tracking-[0.14em] text-ink-muted">
                    <Trans>Bản sao số</Trans>
                  </span>
                  <h1 className="m-0 whitespace-nowrap font-mono text-[24px] font-extrabold leading-8 tracking-[0.04em] text-ink @[640px]:text-[26px]">
                    {t.code}
                  </h1>
                  <span className="inline-flex items-center gap-1.5 whitespace-nowrap rounded-full border border-[color-mix(in_srgb,var(--c)_45%,transparent)] bg-[color-mix(in_srgb,var(--c)_14%,transparent)] py-0.5 pl-2 pr-2.5 text-xs font-bold text-[var(--c)]">
                    <span
                      aria-hidden
                      className="h-[7px] w-[7px] rounded-full bg-[var(--c)] shadow-[0_0_8px_var(--c)]"
                    />
                    {TWIN_TONE_LABEL[tone]}
                  </span>
                  {/* Kept apart, whatever the barn is for; the readings waiting for the owner blink below. */}
                  {t.isolation && (
                    <span className="inline-flex items-center gap-1 whitespace-nowrap text-xs font-bold text-danger">
                      <ShieldPlus className="h-3.5 w-3.5" aria-hidden />
                      {t.isolation === 'IN_PLACE' ? tr`Cách ly tại chỗ` : tr`Đang cách ly`}
                    </span>
                  )}
                  {t.waiting && (
                    <span
                      className={`inline-flex items-center gap-1 text-xs font-bold ${t.pending.length ? glowValue : heldValue}`}
                    >
                      {t.waiting.signs ? tr`Chờ duyệt · ${signsSeen}` : tr`Phiếu chờ duyệt`}
                    </span>
                  )}
                </div>
                <span
                  title={subtitle(t)}
                  className="line-clamp-2 max-w-[760px] text-xs text-ink-muted @[640px]:line-clamp-none @[640px]:truncate"
                >
                  {subtitle(t)}
                </span>
              </div>
              <div className="flex min-w-0 max-w-full flex-wrap items-center gap-2 @[1160px]:shrink-0">
                <div
                  role="tablist"
                  aria-label={tr`Chế độ xem`}
                  className="flex max-w-full gap-0.5 overflow-x-auto rounded-[9px] bg-surface-sunken p-[3px] [scrollbar-width:none] [&::-webkit-scrollbar]:hidden"
                >
                  {tabs.map((x) => {
                    const Icon = x.icon;
                    const on = tab === x.key;
                    return (
                      <button
                        key={x.key}
                        type="button"
                        role="tab"
                        aria-selected={on}
                        onClick={() => go(x.key)}
                        className={`inline-flex h-[30px] shrink-0 cursor-pointer items-center gap-1.5 whitespace-nowrap rounded-[7px] px-2.5 text-xs font-bold focus-visible:outline-2 focus-visible:outline-focus @[480px]:px-3 ${
                          on ? 'bg-surface text-ink shadow-sm' : 'text-ink-muted hover:text-ink'
                        }`}
                      >
                        {Icon && <Icon className="h-3.5 w-3.5 shrink-0" aria-hidden />}
                        {x.label}
                        {x.count != null && ` · ${x.count}`}
                      </button>
                    );
                  })}
                </div>
                <div className="flex flex-wrap items-center gap-2">
                  <button
                    type="button"
                    aria-label={tr`Con trước`}
                    disabled={!t.previousId}
                    onClick={() =>
                      t.previousId &&
                      navigate(
                        `/app/cattle/${t.previousId}${tab !== 'overview' ? `?tab=${tab}` : ''}`,
                      )
                    }
                    className={`${ghost} w-8 justify-center px-0 disabled:cursor-not-allowed disabled:opacity-40`}
                  >
                    <ChevronLeft className="h-4 w-4 shrink-0" aria-hidden />
                  </button>
                  <button
                    type="button"
                    aria-label={tr`Con tiếp theo`}
                    disabled={!t.nextId}
                    onClick={() =>
                      t.nextId &&
                      navigate(`/app/cattle/${t.nextId}${tab !== 'overview' ? `?tab=${tab}` : ''}`)
                    }
                    className={`${ghost} w-8 justify-center px-0 disabled:cursor-not-allowed disabled:opacity-40`}
                  >
                    <ChevronRight className="h-4 w-4 shrink-0" aria-hidden />
                  </button>
                  {t.status === 'ACTIVE' && (
                    <>
                      {isOwner && (
                        <Link
                          to={`/app/tasks?cow=${t.id}`}
                          className="inline-flex h-8 items-center gap-1.5 whitespace-nowrap rounded-lg bg-brand px-3 text-xs font-bold text-white no-underline hover:opacity-95 focus-visible:outline-2 focus-visible:outline-focus"
                        >
                          <ClipboardCheck className="h-3.5 w-3.5" aria-hidden />
                          <Trans>Giao việc</Trans>
                        </Link>
                      )}
                      <div className="relative">
                        <button
                          type="button"
                          aria-expanded={actionsOpen}
                          aria-haspopup="menu"
                          onClick={() => setActionsOpen((prev) => !prev)}
                          className={ghost}
                        >
                          <Trans>Thao tác</Trans>
                          <ChevronDown className="h-3.5 w-3.5" aria-hidden />
                        </button>
                        {actionsOpen && (
                          <div
                            role="menu"
                            aria-label={tr`Thao tác`}
                            className="absolute right-0 top-[calc(100%+6px)] z-40 flex w-[184px] flex-col rounded-xl border border-line bg-surface p-1 shadow-lg"
                          >
                            {isOwner && (
                              <button
                                type="button"
                                role="menuitem"
                                onClick={() => {
                                  setActionsOpen(false);
                                  setDialog('reading');
                                }}
                                className="flex h-9 w-full cursor-pointer items-center gap-2 rounded-lg border-0 bg-transparent px-2.5 text-left text-xs font-semibold text-ink hover:bg-surface-sunken"
                              >
                                <ClipboardPlus className="h-3.5 w-3.5 text-brand-ink" aria-hidden />
                                <Trans>Ghi thông số</Trans>
                              </button>
                            )}
                            <button
                              type="button"
                              role="menuitem"
                              onClick={() => {
                                setActionsOpen(false);
                                setDialog('weight');
                              }}
                              className="flex h-9 w-full cursor-pointer items-center gap-2 rounded-lg border-0 bg-transparent px-2.5 text-left text-xs font-semibold text-ink hover:bg-surface-sunken"
                            >
                              <Scale className="h-3.5 w-3.5 text-ink-muted" aria-hidden />
                              <Trans>Ghi cân nặng</Trans>
                            </button>
                            <button
                              type="button"
                              role="menuitem"
                              onClick={() => {
                                setActionsOpen(false);
                                setDialog('health');
                              }}
                              className="flex h-9 w-full cursor-pointer items-center gap-2 rounded-lg border-0 bg-transparent px-2.5 text-left text-xs font-semibold text-ink hover:bg-surface-sunken"
                            >
                              <Activity className="h-3.5 w-3.5 text-ink-muted" aria-hidden />
                              <Trans>Ghi sức khoẻ</Trans>
                            </button>
                          </div>
                        )}
                      </div>
                    </>
                  )}
                </div>
              </div>
            </header>

            {notice && (
              <div
                role="status"
                className="flex items-center justify-between gap-2 rounded-xl border border-line bg-surface px-4 py-2.5 text-xs font-semibold text-brand-ink"
              >
                <span>{notice}</span>
                <button
                  type="button"
                  onClick={() => setNotice(null)}
                  className="cursor-pointer border-0 bg-transparent text-ink-muted hover:text-ink"
                >
                  {tr`Đóng`}
                </button>
              </div>
            )}

            {tab === 'photos' ? (
              <PhotosTab key={`${t.id}-${photo ?? ''}`} twin={t} initial={photo} />
            ) : tab === 'lesions' ? (
              <LesionsTab key={t.id} twin={t} tone={tone} onOpenPhoto={(id) => go('photos', id)} />
            ) : (
              <Overview twin={t} tone={tone} onPhotos={() => go('photos')} />
            )}

            <IndexStrip index={t.healthIndex} />

            {dialog === 'reading' && (
              <OwnerReadingDialog
                cattleId={t.id}
                code={t.code}
                currentBarnId={t.barn?.id}
                onClose={() => setDialog(null)}
                onDone={(msg) => setNotice(msg)}
              />
            )}
            {dialog === 'weight' && (
              <WeightDialog cattleId={t.id} code={t.code} onClose={() => setDialog(null)} />
            )}
            {dialog === 'health' && (
              <HealthDialog cattleId={t.id} code={t.code} onClose={() => setDialog(null)} />
            )}
          </>
        )}
      </QueryState>
    </section>
  );
};
