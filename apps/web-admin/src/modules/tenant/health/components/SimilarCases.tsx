import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Loader2 } from 'lucide-react';
import type { SimilarCase } from '@/api/tenant/healthCases';
import { IosSection } from '@/components/ui/IosPanel';
import { useSimilarCases } from '@/hooks/queries/tenant/useHealthCases';
import { OUTCOME, STATUS } from '../healthLabels';

/** How many alike cases the panel shows (design: top 2). */
const SHOWN = 2;

/** "03/10/2025" from a local date-time. */
const dayOf = (local: string) => `${local.slice(8, 10)}/${local.slice(5, 7)}/${local.slice(0, 4)}`;

const percentTone = (p: number) =>
  p >= 70
    ? 'bg-[color-mix(in_srgb,var(--color-brand)_14%,var(--color-surface))] text-brand-ink'
    : p >= 45
      ? 'bg-[#b45309]/10 text-[#b45309] dark:text-[#fbbf24]'
      : 'bg-surface-sunken text-ink-muted';

/**
 * Giống ca cũ (design: DiseaseLog v190): the older cases that looked most like this one, with how they were diagnosed
 * and ended; why they match is in the tooltip. A row opens that case. Reference only: the vet decides.
 */
export const SimilarCases: React.FC<{ caseId: string; onOpen: (c: SimilarCase) => void }> = ({
  caseId,
  onOpen,
}) => {
  const { t } = useLingui();
  const similar = useSimilarCases(caseId);
  const cases = (similar.data?.cases ?? []).slice(0, SHOWN);
  const common = similar.data?.commonDiagnosis;

  return (
    <IosSection
      title={t`Giống ca cũ`}
      aside={
        <span>
          <Trans>Tham khảo</Trans>
        </span>
      }
    >
      {similar.isLoading ? (
        <div className="flex min-h-14 items-center justify-center">
          <Loader2 className="h-4 w-4 animate-spin text-ink-muted" aria-hidden />
        </div>
      ) : cases.length === 0 ? (
        <p className="m-0 px-4 py-3 text-[14px] text-ink-muted">
          <Trans>Chưa có ca cũ nào giống ca này.</Trans>
        </p>
      ) : (
        <>
          {cases.map((c) => {
            const end = c.status === 'CLOSED' ? OUTCOME[c.outcome ?? ''] : STATUS[c.status];
            const why = c.reasons.join(' · ');
            return (
              <button
                key={c.id}
                type="button"
                title={why}
                aria-label={`${t`${{ percent: c.percent }}% giống: bò ${{ cattleCode: c.cattleCode }}`}, ${c.diagnosis ?? t`chưa chẩn đoán`}. ${why}`}
                onClick={() => onOpen(c)}
                className="flex w-full cursor-pointer items-center gap-3 border-0 border-b border-line bg-transparent px-4 py-2.5 text-left last:border-b-0 hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus"
              >
                <span
                  className={`inline-flex h-9 w-12 shrink-0 items-center justify-center rounded-lg text-[13.5px] font-extrabold tabular-nums ${percentTone(c.percent)}`}
                >
                  {c.percent}%
                </span>
                <span className="flex min-w-0 flex-1 flex-col">
                  <span className="truncate text-[14.5px] font-semibold text-ink">
                    {c.diagnosis ?? t`Chưa chẩn đoán`}
                  </span>
                  <span className="truncate text-[12.5px] text-ink-muted">
                    {c.cattleCode} · {dayOf(c.openedAt)}
                  </span>
                </span>
                {end && (
                  <span
                    className="shrink-0 rounded-md px-1.5 py-0.5 text-[11.5px] font-bold"
                    style={{
                      color: end.color,
                      background: `color-mix(in srgb, ${end.color} 12%, var(--color-surface))`,
                    }}
                  >
                    {end.label}
                  </span>
                )}
              </button>
            );
          })}
          {common && (
            <p className="m-0 border-t border-line px-4 py-2.5 text-[13px] text-ink-muted">
              {similar.data!.commonCount}/{similar.data!.cases.length}{' '}
              <Trans>ca giống được chẩn đoán</Trans> <b className="text-ink">{common}</b>
              <Trans>. Thú y quyết định chẩn đoán.</Trans>
            </p>
          )}
        </>
      )}
    </IosSection>
  );
};
