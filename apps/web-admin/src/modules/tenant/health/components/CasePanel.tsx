import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React from 'react';
import { ExternalLink, Loader2 } from 'lucide-react';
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
  lookOf,
  temperatureText,
} from '../healthLabels';
import { CasePlanSection } from './CasePlanSection';
import { CaseCullSection } from './CaseCullSection';
import { CaseReturnSection } from './CaseReturnSection';
import { ReportPhotos } from './ReportPhotos';
import { ReadingsReview } from '@/modules/tenant/approvals/components/ReadingsReview';
import { SimilarCases } from './SimilarCases';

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
      ? t`Mở ${whenOf(c.openedAt, today)} · ${clock.text.toLowerCase()} để quyết`
      : c.status === 'CLOSED'
        ? t`Đóng ${whenOf(c.closedAt, today)}${c.closeNote ? ` · ${c.closeNote}` : ''}`
        : t`${clock.text} · mở ${whenOf(c.openedAt, today)}`;

  const navigate = useNavigate();
  const onDecide = (action: CaseChoice, input: { note: string | null; field: string | null }) =>
    action === 'READINGS'
      ? navigate(`/app/approvals?id=${c.awaitingTaskId}`)
      : decide.mutate(
          {
            id: item.id,
            body: { action, note: input.note, diagnosis: input.field, expectedVersion: c.version },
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
              aria-label={t`Mở hồ sơ bò ${c.cattleCode}`}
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

        {/* The case's readings whole, newest first: what was measured and seen, and the skin set. */}
        {(detail.data?.readings ?? []).map((id) => (
          <ReadingsReview key={id} taskId={id} inCase />
        ))}

        <IosSection title={t`Thông tin`}>
          <IosRow label={t`Mức độ`}>
            <span className={SEVERITY[c.severity ?? '']?.tone}>
              {SEVERITY[c.severity ?? '']?.label ?? '—'}
            </span>
          </IosRow>
          <IosRow label={t`Nguồn`}>{SOURCE[c.source] ?? c.source}</IosRow>
          <IosRow label={t`Nhiệt gần nhất`}>{temperatureText(c.lastTemperature) ?? '—'}</IosRow>
          <IosRow label={t`Báo cáo · điều trị`}>
            {c.reports} · {c.treatments}
          </IosRow>
          {c.isolated ? (
            <IosRow label={t`Vị trí`}>
              {goesBack ? (
                <span className="text-[#0369a1] dark:text-[#7dd3fc]">
                  <Trans>Còn ở</Trans> {c.barnName} <Trans>· chờ về</Trans>{' '}
                  {c.homeBarnName ?? t`chuồng`}
                </span>
              ) : (
                t`Cách ly · ${c.barnName}`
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
        {c.status === 'CLOSED' && c.outcome === 'CULLED' && (
          <CaseCullSection item={c} today={today} />
        )}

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
    </>
  );
};
