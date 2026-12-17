import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { Ban, ExternalLink, Loader2 } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { Link, useNavigate } from 'react-router-dom';
import { ApiError } from '@/api/http';
import type { CaseSummary, SimilarCase } from '@/api/tenant/healthCases';
import { glassIconButtonClass } from '@/components/ui/classes';
import { DecisionBar } from '@/components/ui/DecisionBar';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { PanelPager } from '@/components/ui/PanelPager';
import { StatusCard } from '@/components/ui/StatusCard';
import { useDecideHealthCase, useHealthCase } from '@/hooks/queries/tenant/useHealthCases';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { clockOf, whenOf } from '@/modules/tenant/approvals/reviewLabels';
import {
  ENTRY,
  SEVERITY,
  SOURCE,
  actionsFor,
  clockFor,
  type CaseChoice,
  dayMonth,
  isCulling,
  lookOf,
  temperatureText,
} from '../healthLabels';
import { CasePlanSection } from './CasePlanSection';
import { CaseCullSection } from './CaseCullSection';
import { CullGiving } from './CullGiving';
import { CaseReturnSection } from './CaseReturnSection';
import { ReportPhotos } from './ReportPhotos';
import { ReadingsReview, UrgencyRows } from '@/modules/tenant/approvals/components/ReadingsReview';
import { TaskInfoRows } from '@/modules/tenant/approvals/components/TaskInfoRows';
import { useReviewItem, useTaskReadings } from '@/hooks/queries/tenant/useTaskReviews';
import { SeverityRow } from './SeverityRow';
import { SimilarCases } from './SimilarCases';

/**
 * One of the case's readings, the way the review queue shows it: Thông tin (who, given or self-made, started, handed
 * in, review level, and what they did when urgent), then Số đo with the cow first.
 */
const CaseReadings: React.FC<{ taskId: string; today: string; place?: React.ReactNode }> = ({
  taskId,
  today,
  place,
}) => {
  const { t } = useLingui();
  const item = useReviewItem(taskId);
  const readings = useTaskReadings(taskId).data ?? null;
  const urgent =
    !!readings &&
    !!(readings.choice || readings.separated || readings.recheckOf || readings.recheckTaskId);
  return (
    <>
      {(item || urgent || place) && (
        <IosSection title={t`Thông tin`}>
          {item ? (
            <TaskInfoRows item={item} today={today} readings={readings} place={place} />
          ) : (
            <>
              {place}
              {readings && <UrgencyRows readings={readings} place={!place} />}
            </>
          )}
        </IosSection>
      )}
      <ReadingsReview taskId={taskId} urgencyElsewhere={!!item || urgent || !!place} />
    </>
  );
};

/**
 * Where a case's cow is now, said for every case alike: what the worker did when the readings came (sent at once,
 * held, kept apart otherwise, or not apart) and where the cow is kept apart: its isolation barn, the barn it was separated in, or
 * not apart at all (with the herd, said in amber so the owner sees it).
 */
const CasePlaceRows: React.FC<{
  c: CaseSummary;
  taskId: string | undefined;
  goesBack: boolean;
}> = ({ c, taskId, goesBack }) => {
  const { t } = useLingui();
  const choice = useTaskReadings(taskId ?? '').data?.choice ?? null;
  const apart = c.isolated || c.separatedInPlace;
  return (
    <>
      <IosRow label={t`Tách bò`}>
        {choice === 'SEND' ? (
          <span className="text-danger">{t`Đã tách ngay`}</span>
        ) : choice === 'HOLD' ? (
          <span className="text-warning">{t`Không gửi`}</span>
        ) : apart ? (
          <span className="text-danger">{t`Đã tách`}</span>
        ) : (
          <span className="font-normal text-ink-muted">{t`Chưa tách`}</span>
        )}
      </IosRow>
      <IosRow label={t`Vị trí cách ly`}>
        {goesBack ? (
          <span className="text-[#0369a1] dark:text-[#7dd3fc]">
            <Trans>Còn ở</Trans> {c.barnName} <Trans>· chờ về</Trans> {c.homeBarnName ?? t`chuồng`}
          </span>
        ) : apart ? (
          (c.barnName ?? '—')
        ) : (
          <span className="text-warning">
            {t`Chưa cách ly`}
            {c.barnName && <span className="font-normal text-ink-muted"> · {c.barnName}</span>}
          </span>
        )}
      </IosRow>
    </>
  );
};

const failText = (e: unknown) =>
  e instanceof ApiError && e.status === 409
    ? e.serverMessage.includes('under way')
      ? t`Còn việc điều trị đang làm hoặc chờ duyệt. Đợi xong (hoặc huỷ trong Việc hôm nay) rồi đóng ca.`
      : t`Ca vừa có cập nhật mới (báo cáo, điều trị hoặc quyết định khác) và đã được tải lại. Xem diễn biến rồi quyết lại.`
    : t`Chưa lưu được. Thử lại.`;

/**
 * One case (design: DiseaseLog, simplified v190, in the queue-board style): where it stands and by when the owner
 * should decide, the cow's facts, the case's log as a timestamped record (who reported what, temperature, drugs,
 * decisions), then the decisions this status allows.
 */
export const CasePanel: React.FC<{
  item: CaseSummary;
  position: string;
  now: string;
  today: string;
  onPrev?: () => void;
  onNext?: () => void;
  /** After a decision, with the case as it is now (the page keeps it or moves on when it left the tab). */
  onDecided: (now: CaseSummary) => void;
  /** Open another case of the book (an alike one). */
  onOpenCase: (c: SimilarCase) => void;
}> = ({ item, position, now, today, onPrev, onNext, onDecided, onOpenCase }) => {
  const { t } = useLingui();
  const detail = useHealthCase(item.id);
  // The case as the server has it now; the list row may be a minute old.
  const c = detail.data?.summary ?? item;
  const decide = useDecideHealthCase();
  const look = lookOf(item);
  const clock = clockFor(item, now, today);
  const withdrawal = dayMonth(c.withdrawalUntil);
  const holdsSale = !!c.withdrawalUntil && c.withdrawalUntil >= today;
  // Recovered, not sick, or closed before the book, but still in isolation: it goes back by a task (Về chuồng).
  const goesBack =
    c.status === 'CLOSED' &&
    c.isolated &&
    (!c.outcome || c.outcome === 'RECOVERED' || c.outcome === 'NOT_SICK');

  const sub =
    c.status === 'SUSPECTED'
      ? t`Mở ${{ openedAt: whenOf(c.openedAt, today) }} · ${{ status: clock.text.toLowerCase() }} để quyết`
      : isCulling(c)
        ? t`Quyết tiêu huỷ ${{ closedAt: whenOf(c.closedAt, today) }}${{ noteSuffix: c.closeNote ? ` · ${{ closeNote: c.closeNote }}` : '' }}`
        : c.status === 'CLOSED'
          ? t`Đóng ${{ closedAt: whenOf(c.closedAt, today) }}${{ noteSuffix: c.closeNote ? ` · ${{ closeNote: c.closeNote }}` : '' }}`
          : t`${{ status: clock.text }} · mở ${{ openedAt: whenOf(c.openedAt, today) }}`;

  const readingIds = detail.data?.readings ?? [];
  const navigate = useNavigate();
  // Tiêu huỷ goes straight to its giao-việc sheet: the case closes and the culling is handed out together.
  const [culling, setCulling] = useState<string | null>(null);
  const onDecide = (action: CaseChoice, input: { note: string | null; field: string | null }) =>
    action === 'READINGS'
      ? navigate(`/app/approvals?id=${c.awaitingTaskId}`)
      : action === 'CULL'
        ? setCulling(input.note ?? '')
        : decide.mutate(
            {
              id: item.id,
              body: {
                action,
                note: input.note,
                diagnosis: input.field,
                expectedVersion: c.version,
              },
            },
            { onSuccess: (d) => onDecided(d.summary) },
          );

  return (
    <>
      <CarePanelHeader
        tile={<look.icon className="h-[22px] w-[22px]" aria-hidden />}
        title={c.cattleCode}
        sub={[c.barnName, c.lotName].filter(Boolean).join(' · ') || t`Chưa xếp chuồng`}
        actions={
          <>
            <PanelPager
              position={position}
              prevLabel={t`Ca trước`}
              nextLabel="Ca sau"
              onPrev={onPrev}
              onNext={onNext}
            />
            <Link
              to={`/app/cattle/${c.cattleId}`}
              aria-label={t`Mở hồ sơ bò ${{ cattleCode: c.cattleCode }}`}
              title={t`Mở hồ sơ bò`}
              className={glassIconButtonClass}
            >
              <ExternalLink className="h-4 w-4" aria-hidden />
            </Link>
          </>
        }
      />

      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto p-4">
        <StatusCard
          icon={look.icon}
          color={look.color}
          title={c.diagnosis ? `${look.label} · ${c.diagnosis}` : look.label}
          sub={sub}
          subColor={
            clock.tone.includes('danger') ? 'var(--color-danger)' : 'var(--color-ink-muted)'
          }
        />

        {/* The case's readings, newest first, read as in the review queue: Thông tin, then Số đo. */}
        {readingIds.map((id, i) => (
          <CaseReadings
            key={id}
            taskId={id}
            today={today}
            // Where the cow is now goes with the newest readings; older ones keep what was done then.
            place={i === 0 ? <CasePlaceRows c={c} taskId={id} goesBack={goesBack} /> : undefined}
          />
        ))}

        <IosSection title={t`Ca bệnh`}>
          <SeverityRow
            label={t`Mức độ nghiêm trọng`}
            severity={c.severity}
            readingIds={readingIds}
          />
          <IosRow label={t`Nguồn`}>{SOURCE[c.source] ?? c.source}</IosRow>
          {/* The readings above already say the temperature; without any, the case's last one. */}
          {readingIds.length === 0 && (
            <IosRow label={t`Nhiệt gần nhất`}>{temperatureText(c.lastTemperature) ?? '—'}</IosRow>
          )}
          {c.reports > 0 && <IosRow label={t`Báo cáo`}>{c.reports}</IosRow>}
          {c.treatments > 0 && <IosRow label={t`Điều trị`}>{c.treatments}</IosRow>}
          {/* With readings, where the cow is sits in Thông tin above. */}
          {readingIds.length > 0 ? null : c.isolated ? (
            <IosRow label={t`Vị trí`}>
              {goesBack ? (
                <span className="text-[#0369a1] dark:text-[#7dd3fc]">
                  <Trans>Còn ở</Trans> {c.barnName} <Trans>· chờ về</Trans>{' '}
                  {c.homeBarnName ?? t`chuồng`}
                </span>
              ) : (
                t`Cách ly · ${{ barnName: c.barnName }}`
              )}
            </IosRow>
          ) : (
            c.separatedInPlace && (
              <IosRow label={t`Vị trí`}>
                <span className="text-[#0369a1] dark:text-[#7dd3fc]">
                  <Trans>Tách tại chỗ ·</Trans> {c.barnName} <Trans>· cần chuyển cách ly</Trans>
                </span>
              </IosRow>
            )
          )}
          {c.contagious && (
            <IosRow label={t`Dấu hiệu lây`}>
              <span className="text-danger">
                <Trans>Có · kiểm tra cả chuồng</Trans>
              </span>
            </IosRow>
          )}
          {withdrawal && (
            <IosRow label={t`Ngưng thuốc đến`}>
              <span className={holdsSale ? 'text-[#b45309] dark:text-[#fbbf24]' : ''}>
                {withdrawal}
                {holdsSale ? t` · chưa được bán` : ''}
              </span>
            </IosRow>
          )}
          {c.relapseCount > 0 && (
            <IosRow label={t`Tái phát`}>
              {c.relapseCount} <Trans>lần</Trans>
            </IosRow>
          )}
        </IosSection>

        {goesBack && <CaseReturnSection item={c} today={today} />}
        {c.status === 'CLOSED' && c.outcome === 'CULLED' && <CaseCullSection item={c} />}

        <CasePlanSection item={c} today={today} />

        <SimilarCases caseId={item.id} onOpen={onOpenCase} />

        <IosSection
          title={t`Diễn biến`}
          aside={
            <span>
              <Trans>Cũ nhất trước</Trans>
            </span>
          }
        >
          {detail.isLoading ? (
            <div className="flex min-h-14 items-center justify-center">
              <Loader2 className="h-4 w-4 animate-spin text-ink-muted" aria-hidden />
            </div>
          ) : detail.isError ? (
            <p className="m-0 px-4 py-3 text-[14px] text-danger">
              <Trans>Chưa tải được diễn biến.</Trans>
            </p>
          ) : (
            <ol className="m-0 list-none p-0">
              {(detail.data?.log ?? []).map((e, i) => {
                const kind = ENTRY[e.kind] ?? ENTRY.OPENED;
                const KIcon = kind.icon;
                const temp = temperatureText(e.temperature);
                return (
                  <li key={i} className="flex gap-3 border-b border-line px-4 py-3 last:border-b-0">
                    <span className="flex w-12 shrink-0 flex-col pt-0.5 text-[13px] font-semibold tabular-nums text-ink-muted">
                      {clockOf(e.at)}
                      {e.at.slice(0, 10) !== today && (
                        <span className="text-[11.5px] font-medium">
                          {dayMonth(e.at.slice(0, 10))}
                        </span>
                      )}
                    </span>
                    <KIcon
                      className="mt-0.5 h-[18px] w-[18px] shrink-0"
                      style={{ color: kind.color }}
                      aria-hidden
                    />
                    <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                      <span className="text-[14px] font-semibold text-ink">
                        {e.kind === 'REPORT' || e.kind === 'TREATMENT'
                          ? (e.title ?? kind.label)
                          : kind.label}
                      </span>
                      {(temp || e.severity) && (
                        <span className="text-[13px] tabular-nums">
                          {temp && (
                            <span
                              className={
                                (e.temperature ?? 0) >= 39.5 ? 'font-bold text-danger' : 'text-ink'
                              }
                            >
                              {temp}
                            </span>
                          )}
                          {temp && e.severity ? ' · ' : ''}
                          {e.severity && (
                            <span className={SEVERITY[e.severity]?.tone}>
                              {SEVERITY[e.severity]?.label}
                            </span>
                          )}
                        </span>
                      )}
                      {e.detail && <span className="text-[13px] text-ink-muted">{e.detail}</span>}
                      {e.by && <span className="text-[12px] text-ink-muted">{e.by}</span>}
                      {e.kind === 'REPORT' && e.recordId && (e.photos ?? 0) > 0 && (
                        <ReportPhotos recordId={e.recordId} />
                      )}
                    </span>
                  </li>
                );
              })}
            </ol>
          )}
        </IosSection>
      </div>

      {c.status !== 'CLOSED' && (
        <DecisionBar
          key={c.version}
          actions={actionsFor(c)}
          pending={decide.isPending}
          error={decide.isError ? failText(decide.error) : null}
          onDecide={onDecide}
        />
      )}
      {/* Decided as culled but nothing handed out (the hand-out failed): the footer, never the section, gives it. */}
      {isCulling(c) && !c.cullTaskId && (
        <footer className="shrink-0 border-t border-line px-4 py-3">
          <Button type="button" variant="brand" className="w-full" onClick={() => setCulling('')}>
            <Ban className="h-4 w-4" aria-hidden />
            {t`Giao tiêu huỷ`}
          </Button>
        </footer>
      )}
      {culling != null && (
        <CullGiving
          item={c}
          today={today}
          reason={isCulling(c) ? null : culling}
          onClose={() => setCulling(null)}
          onDone={onDecided}
        />
      )}
    </>
  );
};
