import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import {
  CircleAlert,
  CircleCheck,
  CircleX,
  Clock,
  Loader2,
  RotateCcw,
  Sparkles,
  Undo2,
  type LucideIcon,
} from 'lucide-react';
import { ApiError } from '@/api/http';
import type { ReviewItem, TaskCatalog } from '@/api/tenant/taskAcceptance';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { PanelPager } from '@/components/ui/PanelPager';
import { StatusCard } from '@/components/ui/StatusCard';
import {
  useReviewTask,
  useStepPhotos,
  useTaskReadings,
} from '@/hooks/queries/tenant/useTaskReviews';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { Avatar } from '@/modules/tenant/staff/components/StaffBits';
import {
  EVIDENCE_ICON,
  EVIDENCE_LABEL,
  REVIEW_LABEL,
  TYPE_ICON,
  typeLook,
} from '@/modules/tenant/tasks/taskLabels';
import { CHECK_LABEL, clockOf, punctuality, valueText, whenOf } from '../reviewLabels';
import { useIntakeHead, useIntakeSplit } from '../intakeSplit';
import { HerdCheckReview } from './HerdCheckReview';
import { IntakeReview } from './IntakeReview';
import { ReadingsReview } from './ReadingsReview';
import { SaleReview, SaleReviewFooter } from './SaleReview';
import { StepPhotoStrip } from './StepPhotoStrip';

const EVENT: Record<string, { label: string; icon: LucideIcon; tone: string }> = {
  // Work nobody gave: the worker saw it, did it and sent it on their own.
  SELF_REPORT: {
    get label() {
      return t`Tự làm`;
    },
    icon: Sparkles,
    tone: 'text-brand-ink',
  },
  HAND_IN: {
    get label() {
      return t`Nộp kết quả`;
    },
    icon: CircleCheck,
    tone: 'text-brand-ink',
  },
  AUTO_ACCEPT: {
    get label() {
      return t`Tự qua`;
    },
    icon: CircleCheck,
    tone: 'text-brand-ink',
  },
  ACCEPT: {
    get label() {
      return t`Đạt`;
    },
    icon: CircleCheck,
    tone: 'text-brand-ink',
  },
  ACCEPT_ANYWAY: {
    get label() {
      return t`Vẫn đạt`;
    },
    icon: CircleCheck,
    tone: 'text-[#b45309] dark:text-[#fbbf24]',
  },
  RETURN: {
    get label() {
      return t`Trả lại`;
    },
    icon: Undo2,
    tone: 'text-danger',
  },
};

const failText = (e: unknown) =>
  e instanceof ApiError && e.status === 409
    ? t`Việc này vừa được xử lý ở nơi khác. Tải lại hàng chờ.`
    : t`Chưa lưu được. Thử lại.`;

/** "07:24" for an instant. */
const clockAt = (at: string) => {
  const d = new Date(at);
  return `${String(d.getHours()).padStart(2, '0')}:${String(d.getMinutes()).padStart(2, '0')}`;
};

/**
 * One handed-in task (designs FieldReview + TaskReview): when it was handed in against its due time, who did it, what
 * was turned in item by item, its review history, then Đạt or Cần làm lại with a reason and an optional redo time.
 */
export const ReviewPanel: React.FC<{
  item: ReviewItem;
  catalog: TaskCatalog | undefined;
  position: string;
  today: string;
  onPrev?: () => void;
  onNext?: () => void;
  /** After a decision the queue moves on. */
  onDecided: () => void;
}> = ({ item, catalog, position, today, onPrev, onNext, onDecided }) => {
  const { t } = useLingui();
  const decide = useReviewTask();
  const photos = useStepPhotos(item.workTaskId);
  // Writing why: sending it back, or passing suspect work anyway.
  const [writing, setWriting] = useState<'RETURN' | 'ACCEPT_ANYWAY' | null>(null);
  const returning = writing === 'RETURN';
  const [note, setNote] = useState('');
  const [redoAt, setRedoAt] = useState('');
  const { spec } = item;
  const review = spec.review;
  const look = typeLook(catalog, spec.taskType);
  const Icon = TYPE_ICON[spec.taskType] ?? CircleCheck;
  const when = punctuality(item);
  const name = item.assigneeName ?? t`Nhân viên`;
  // Nhập bò is checked cow by cow; accepting it brings them into the herd, where they were put.
  const intake = spec.taskType === 'intake';
  const split = useIntakeSplit(intake ? item.workTaskId : '');
  const head = useIntakeHead(intake ? item.workTaskId : '');
  // A cow's Cập nhật thông số: the readings are the evidence, there is no list.
  const skin = spec.taskType === 'readings';
  // Kiểm tra đàn waits for the owner when a cow was not found: every cow and what became of it.
  const herd = spec.taskType === 'herdcheck';
  // Cân & giao bò: decided as the ticket's delivery (its own block and foot), never a plain Đạt.
  const sale = spec.taskType === 'sell';
  // What makes the cow look sick (server's SICK check): said on the status card, in red.
  const sick = item.checks.find((c) => c.key === 'SICK')?.detail ?? null;
  // Urgent readings carry the worker's choice: sent at once (Đạt / Bác) or held with a reason (Đồng ý / Không đồng ý).
  const choice = useTaskReadings(skin ? item.workTaskId : '').data?.choice ?? null;

  const send = (decision: 'ACCEPT' | 'ACCEPT_ANYWAY' | 'RETURN') =>
    decide.mutate(
      {
        taskId: item.workTaskId,
        body: {
          decision,
          note: decision === 'ACCEPT' ? null : note.trim(),
          redoDueAt: decision === 'RETURN' && redoAt ? `${today}T${redoAt}:00` : null,
        },
      },
      { onSuccess: onDecided },
    );

  return (
    <>
      <CarePanelHeader
        tile={<Icon className="h-[22px] w-[22px]" aria-hidden />}
        title={item.title ?? look.name}
        sub={`${look.group} · ${look.name}`}
        actions={
          <PanelPager
            position={position}
            prevLabel={t`Việc trước`}
            nextLabel={t`Việc sau`}
            onPrev={onPrev}
            onNext={onNext}
          />
        }
      />

      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto p-4 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
        <StatusCard
          icon={review.state === 'RETURNED' ? Undo2 : CircleCheck}
          color={review.state === 'RETURNED' ? 'var(--color-danger)' : 'var(--color-brand-ink)'}
          title={
            review.state === 'RETURNED'
              ? t`Đã trả lại · chờ ${name} làm lại`
              : review.state === 'ACCEPTED'
                ? review.decision === 'ACCEPT_ANYWAY'
                  ? t`Vẫn đạt`
                  : t`Đạt`
                : t`Nộp lúc ${whenOf(review.handedInAt, today)}`
          }
          sub={
            review.state === 'RETURNED' && review.redoDueAt
              ? t`Hạn làm lại ${whenOf(review.redoDueAt, today)}`
              : skin
                ? (sick ?? undefined)
                : when.text
          }
          subColor={
            skin
              ? 'var(--color-danger)'
              : when.late
                ? 'var(--color-warning)'
                : 'var(--color-brand-ink)'
          }
        />

        <IosSection title={t`Thông tin`}>
          <IosRow label={t`Người làm`}>
            <span className="inline-flex items-center gap-2">
              <Avatar name={name} size={26} />
              {name}
            </span>
          </IosRow>
          {!skin && (
            <>
              <IosRow label={t`Giờ giao`}>
                {whenOf(item.scheduledAt, today)}
                {item.dueAt ? ` – ${clockOf(item.dueAt)}` : ''}
              </IosRow>
              <IosRow label={t`Bắt đầu`}>{whenOf(item.startedAt, today)}</IosRow>
              <IosRow label={t`Mức duyệt`}>{REVIEW_LABEL[spec.reviewLevel]}</IosRow>
            </>
          )}
        </IosSection>

        {item.checks.length > 0 && !skin && (
          <IosSection
            title={t`Máy chủ kiểm tra`}
            aside={
              item.suspect ? (
                <span className="font-bold text-danger">
                  <Trans>Nghi vấn</Trans>
                </span>
              ) : undefined
            }
          >
            {item.checks.map((c) => {
              const tone =
                c.result === 'FAIL'
                  ? { icon: CircleX, cls: 'text-danger' }
                  : c.result === 'WARN'
                    ? { icon: CircleAlert, cls: 'text-warning' }
                    : { icon: CircleCheck, cls: 'text-brand' };
              const CIcon = tone.icon;
              return (
                <div key={c.key} className="flex min-h-12 items-center gap-3 px-4 py-2.5">
                  <CIcon className={`h-5 w-5 shrink-0 ${tone.cls}`} aria-hidden />
                  <span className="w-28 shrink-0 text-[14.5px] font-semibold text-ink">
                    {CHECK_LABEL[c.key] ?? c.key}
                  </span>
                  <span
                    className={`min-w-0 flex-1 text-right text-[14px] ${c.result === 'PASS' ? 'text-ink-muted' : `font-semibold ${tone.cls}`}`}
                  >
                    {c.detail}
                  </span>
                </div>
              );
            })}
          </IosSection>
        )}

        {intake && <IntakeReview taskId={item.workTaskId} />}
        {skin && <ReadingsReview taskId={item.workTaskId} />}
        {herd && <HerdCheckReview taskId={item.workTaskId} />}
        {sale && <SaleReview taskId={item.workTaskId} />}

        {/* Readings show every photo in their own pile above; other work lists its steps here. */}
        {!intake && !skin && !sale && spec.evidence.length > 0 && (
          <IosSection
            title={t`Đã nộp`}
            aside={
              <span className="tabular-nums">
                {spec.requiredDone}/{spec.requiredTotal} <Trans>bắt buộc</Trans>
              </span>
            }
          >
            {spec.evidence.map((e, i) => {
              const EIcon = EVIDENCE_ICON[e.kind];
              const sent = spec.submitted.find((s) => s.index === i);
              const file = e.kind === 'cam' || e.kind === 'vid';
              const step = photos.data?.find((p) => p.index === i);
              const shots = step?.files ?? [];
              return (
                <div key={i}>
                  <div className="flex min-h-14 items-center gap-3 px-4 py-2.5">
                    <span className="inline-flex h-8 w-8 shrink-0 items-center justify-center rounded-[9px] bg-surface-sunken text-ink-muted">
                      <EIcon className="h-4 w-4" aria-hidden />
                    </span>
                    <span className="flex min-w-0 flex-1 flex-col">
                      <span className="text-[14.5px] font-semibold text-ink">{e.label}</span>
                      <span className="text-[12.5px] text-ink-muted">
                        {EVIDENCE_LABEL[e.kind]}
                        {e.optional ? t` · tuỳ chọn` : ''}
                      </span>
                    </span>
                    <span
                      className={`max-w-[55%] text-right text-[14px] ${sent ? 'font-semibold text-ink' : 'text-ink-muted'}`}
                    >
                      {sent ? valueText(e, sent.value) : file ? t`Chưa có ảnh` : t`Chưa nộp`}
                    </span>
                  </div>
                  {e.kind === 'cam' && <StepPhotoStrip files={shots} cows={step?.cows} />}
                </div>
              );
            })}
          </IosSection>
        )}

        {item.events.length > 0 && (
          <IosSection title={t`Diễn biến`}>
            {item.events.map((ev, i) => {
              const look = EVENT[ev.event] ?? EVENT.HAND_IN;
              const EvIcon = look.icon;
              return (
                <div key={i} className="flex gap-3 px-4 py-2.5">
                  <span className="w-11 shrink-0 pt-0.5 text-[13px] font-semibold text-ink-muted tabular-nums">
                    {clockAt(ev.at)}
                  </span>
                  <EvIcon className={`mt-0.5 h-4 w-4 shrink-0 ${look.tone}`} aria-hidden />
                  <span className="flex min-w-0 flex-col">
                    <span className="text-[14px] font-semibold text-ink">
                      {ev.event === 'HAND_IN' &&
                      item.events.slice(0, i).some((e) => e.event === 'HAND_IN')
                        ? t`Nộp lại`
                        : look.label}
                    </span>
                    {ev.note && <span className="text-[13px] text-ink-muted">“{ev.note}”</span>}
                  </span>
                </div>
              );
            })}
          </IosSection>
        )}
      </div>

      {sale && <SaleReviewFooter taskId={item.workTaskId} name={name} onDecided={onDecided} />}
      {review.state === 'SUBMITTED' && !sale && (
        <footer className="flex shrink-0 flex-col gap-3 border-t border-line bg-surface p-4">
          {writing ? (
            <>
              <label className="flex flex-col gap-1.5">
                <span className="text-[13px] font-semibold text-ink-muted">
                  {!returning
                    ? t`Vì sao vẫn đạt?`
                    : choice === 'SEND'
                      ? t`Vì sao bác?`
                      : choice === 'HOLD'
                        ? t`Vì sao không đồng ý?`
                        : t`Cần làm lại gì?`}
                </span>
                <textarea
                  rows={2}
                  autoFocus
                  value={note}
                  maxLength={500}
                  onChange={(e) => setNote(e.target.value)}
                  placeholder={
                    !returning
                      ? t`Ví dụ: Đã ra chuồng xem, bò đã ăn đủ`
                      : choice === 'SEND'
                        ? t`Ví dụ: Nhiệt kế hỏng, bò vẫn ăn bình thường`
                        : choice === 'HOLD'
                          ? t`Ví dụ: Bò sốt thật, cần cách ly`
                          : t`Ví dụ: Chụp lại ảnh máng sau, ảnh đang mờ`
                  }
                  className="resize-none rounded-[10px] border-0 bg-surface-sunken px-3 py-2 text-[14.5px] text-ink outline-none focus:shadow-[0_0_0_1.5px_var(--color-brand)]"
                />
              </label>
              {returning && !choice && (
                <label className="flex items-center justify-between gap-3">
                  <span className="inline-flex items-center gap-1.5 text-[13px] font-semibold text-ink-muted">
                    <Clock className="h-4 w-4" aria-hidden />

                    <Trans>Hạn làm lại hôm nay (không bắt buộc)</Trans>
                  </span>
                  <input
                    type="time"
                    value={redoAt}
                    onChange={(e) => setRedoAt(e.target.value)}
                    className="h-9 rounded-[9px] border-0 bg-surface-sunken px-2 text-[14px] text-ink tabular-nums outline-none focus:shadow-[0_0_0_1.5px_var(--color-brand)]"
                  />
                </label>
              )}
              <span className="grid grid-cols-[auto_1fr] gap-2">
                <button
                  type="button"
                  onClick={() => setWriting(null)}
                  className="h-11 cursor-pointer rounded-[10px] border-0 bg-transparent px-4 text-[14.5px] font-semibold text-ink-muted hover:bg-surface-sunken"
                >
                  <Trans>Quay lại</Trans>
                </button>
                <button
                  type="button"
                  disabled={!note.trim() || decide.isPending}
                  onClick={() => send(writing)}
                  className={`inline-flex h-11 cursor-pointer items-center justify-center gap-2 rounded-[10px] border-0 px-4 text-[14.5px] font-bold text-white disabled:cursor-default disabled:opacity-50 ${returning ? 'bg-danger' : 'bg-brand hover:bg-brand-hover'}`}
                >
                  {decide.isPending && <Loader2 className="h-4 w-4 animate-spin" aria-hidden />}
                  {!returning
                    ? t`Vẫn đạt`
                    : choice === 'SEND'
                      ? t`Bác · đưa bò về chuồng`
                      : choice === 'HOLD'
                        ? t`Không đồng ý · −2 điểm`
                        : t`Gửi trả lại cho ${name}`}
                </button>
              </span>
            </>
          ) : (
            <span className="grid grid-cols-2 gap-2">
              <button
                type="button"
                onClick={() => setWriting('RETURN')}
                className="inline-flex h-11 cursor-pointer items-center justify-center gap-2 rounded-[10px] border-0 bg-surface-sunken text-[14.5px] font-bold text-ink hover:bg-[color-mix(in_srgb,var(--color-ink)_8%,var(--color-surface-sunken))]"
              >
                <RotateCcw className="h-4 w-4" aria-hidden />

                {choice === 'SEND' ? (
                  <Trans>Bác</Trans>
                ) : choice === 'HOLD' ? (
                  <Trans>Không đồng ý</Trans>
                ) : intake || skin ? (
                  <Trans>Không đạt</Trans>
                ) : (
                  <Trans>Cần làm lại</Trans>
                )}
              </button>
              <button
                title={intake && split ? split : undefined}
                type="button"
                disabled={decide.isPending}
                onClick={() => (item.suspect ? setWriting('ACCEPT_ANYWAY') : send('ACCEPT'))}
                className="inline-flex h-11 cursor-pointer items-center justify-center gap-2 rounded-[10px] border-0 bg-brand text-[14.5px] font-bold text-white hover:bg-brand-hover disabled:opacity-60"
              >
                {decide.isPending ? (
                  <Loader2 className="h-4 w-4 animate-spin" aria-hidden />
                ) : (
                  <CircleCheck className="h-4 w-4" aria-hidden />
                )}
                {item.suspect
                  ? t`Vẫn đạt…`
                  : choice === 'HOLD'
                    ? t`Đồng ý`
                    : intake && head
                      ? t`Đạt · nhập ${head} con`
                      : t`Đạt`}
              </button>
            </span>
          )}
          {decide.isError && (
            <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
              {failText(decide.error)}
            </p>
          )}
        </footer>
      )}
    </>
  );
};
