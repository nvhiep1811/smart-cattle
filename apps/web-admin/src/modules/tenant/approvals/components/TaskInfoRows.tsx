import { useLingui } from '@lingui/react/macro';
import React from 'react';
import type { Readings, ReviewItem } from '@/api/tenant/taskAcceptance';
import { IosRow } from '@/components/ui/IosPanel';
import { Avatar } from '@/modules/tenant/staff/components/StaffBits';
import { REVIEW_LABEL } from '@/modules/tenant/tasks/taskLabels';
import { clockOf, doneOf, punctuality, sentLater, whenOf } from '../reviewLabels';
import { UrgencyRows } from './ReadingsReview';

/** Work nobody gave: the worker saw the need, did it and sent it on their own (a self-report, a cow's readings). */
const isSelfMade = (item: ReviewItem) =>
  item.events.some((e) => (e.event as string) === 'SELF_REPORT');

/**
 * The Thông tin rows every handed-in task shows, in the review queue and wherever its work is read again (a health
 * case): who did it, what they did when readings were urgent, when it was given (greyed for work nobody gave), when it
 * was started and handed in (early or late), and how it is reviewed.
 */
export const TaskInfoRows: React.FC<{
  item: ReviewItem;
  today: string;
  /** A cow's readings: the urgent choice sits beside who made it. */
  readings?: Readings | null;
  /** The cow's state and place said by the caller (a health case: where the cow is now), in place of the readings'. */
  place?: React.ReactNode;
}> = ({ item, today, readings, place }) => {
  const { t } = useLingui();
  const review = item.spec.review;
  const self = isSelfMade(item);
  const selfNote = self
    ? (item.description?.trim() ||
        item.events.find((e) => (e.event as string) === 'SELF_REPORT')?.note?.trim() ||
        item.events.find((e) => (e.event as string) === 'HAND_IN')?.note?.trim() ||
        null)
    : null;
  const when = self ? null : punctuality(item);
  // The phone had no signal: the hand-in reached the server well after the work was done.
  const sentLaterText = sentLater(review);
  const name = item.assigneeName ?? t`Nhân viên`;
  return (
    <>
      <IosRow label={t`Người làm`}>
        <span className="inline-flex items-center gap-2">
          <Avatar name={name} size={26} />
          {name}
        </span>
      </IosRow>
      {place}
      {readings && <UrgencyRows readings={readings} place={!place} />}
      {self ? (
        <div className="flex min-h-12 items-center justify-between gap-4 bg-surface-sunken px-4 py-2.5 text-[14.5px] text-ink-muted">
          <span className="shrink-0">{t`Giờ giao`}</span>
          <span className="min-w-0 text-right font-semibold">{t`Tự làm, không giao`}</span>
        </div>
      ) : (
        <IosRow label={t`Giờ giao`}>
          {whenOf(item.scheduledAt, today)}
          {item.dueAt ? ` – ${clockOf(item.dueAt)}` : ''}
        </IosRow>
      )}
      {selfNote && (
        <IosRow label={t`Nội dung`}>
          <span className="whitespace-pre-wrap text-right font-medium text-ink">{selfNote}</span>
        </IosRow>
      )}
      <IosRow label={t`Bắt đầu`}>{whenOf(item.startedAt, today)}</IosRow>
      {review.handedInAt && (
        <IosRow label={t`Nộp`}>
          <span className="inline-flex items-baseline gap-2">
            {when && (
              <span
                className={`text-[13px] font-semibold ${when.late ? 'text-warning' : 'text-brand-ink'}`}
              >
                {when.text}
              </span>
            )}
            {whenOf(doneOf(review), today)}
          </span>
        </IosRow>
      )}
      {sentLaterText && (
        <IosRow label={t`Gửi lên`}>
          <span className="inline-flex items-baseline gap-2">
            <span className="text-[13px] font-semibold text-ink-muted">{t`mất sóng ${sentLaterText}`}</span>
            {whenOf(review.handedInAt, today)}
          </span>
        </IosRow>
      )}
      <IosRow label={t`Mức duyệt`}>{REVIEW_LABEL[item.spec.reviewLevel]}</IosRow>
    </>
  );
};
