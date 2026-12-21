import { useLingui, Trans } from '@lingui/react/macro';
import { Link } from 'react-router-dom';
import type { AvailableSlot } from '../assistantFeedback';
import { adviceUnavailable, scopedHerd } from '../agentResult';
import React, { useRef, useState } from 'react';
import {
  Ban,
  CalendarDays,
  CircleHelp,
  Eye,
  Lightbulb,
  SendHorizontal,
  ShieldCheck,
  TriangleAlert,
  WandSparkles,
  type LucideIcon,
} from 'lucide-react';
import type { AgentMessage, Proposal } from '@/api/tenant/agent';
import mascot from '@/assets/assistant-mascot.jpg';
import {
  adviceFacts,
  busyUntilAnswer,
  busyUntilOptions,
  dateAnswer,
  datetimeAnswer,
  datetimeOptions,
  missingOf,
  nextDays,
  readView,
  turnLabel,
  whenText,
  type Names,
} from '../agentLabels';
import { deadlineDifference, isCancelledDraft, isDraftClarification } from '../assistantFeedback';
import { FEED_ONCE, feedingDailyAnswer, shortAnswerFieldOf } from '../quickAnswers';
import { ProposalCard, type ProposalEditing } from './ProposalCard';

/** The cow mascot as the assistant's round avatar. */
export const Mascot: React.FC<{ size?: number; className?: string }> = ({
  size = 32,
  className = '',
}) => (
  <img
    src={mascot}
    alt=""
    width={size}
    height={size}
    style={{ width: size, height: size }}
    className={`shrink-0 self-start rounded-full object-cover shadow-[0_0_0_1px_var(--color-line)] ${className}`}
  />
);

const ICON: Record<string, LucideIcon> = {
  READ: Eye,
  ADVICE: Lightbulb,
  UNSUPPORTED: Ban,
  FAILURE: TriangleAlert,
  CLARIFICATION: CircleHelp,
};

/** The question, right-aligned on a soft green bubble. */
export const UserBubble: React.FC<{ text: string; faded?: boolean }> = ({ text, faded }) => (
  <div className={`flex justify-end pl-16 ${faded ? 'opacity-70' : ''}`}>
    <p className="m-0 max-w-[560px] whitespace-pre-wrap break-words rounded-[18px] rounded-br-[6px] bg-[color-mix(in_srgb,var(--color-brand)_14%,var(--color-surface))] px-4 py-2.5 text-[15px] leading-6 text-ink">
      {text}
    </p>
  </div>
);

/** An assistant turn: mascot, what it did, then the answer (records, a proposal, or a question back). */
export const AssistantTurn: React.FC<{
  label: string;
  icon: LucideIcon;
  children: React.ReactNode;
}> = ({ label, icon: Icon, children }) => (
  <div className="flex gap-2 sm:gap-3 sm:pr-10">
    <Mascot className="mt-0.5" />
    <div className="flex min-w-0 flex-1 flex-col gap-2">
      <span className="inline-flex items-center gap-1.5 text-[13px] font-semibold text-ink-muted">
        <Icon className="h-3.5 w-3.5" aria-hidden />
        {label}
      </span>
      {children}
    </div>
  </div>
);

const bubble =
  'm-0 max-w-[620px] whitespace-pre-wrap break-words rounded-[18px] rounded-tl-[6px] bg-surface px-4 py-3 text-[15px] leading-6 text-ink shadow-[0_0_0_1px_var(--color-line)]';

type ScheduleAction = (id: string, slot: AvailableSlot) => React.ReactNode;

export const AssistantMessage: React.FC<
  {
    message: AgentMessage;
    scheduleAction?: ScheduleAction;
    proposal: Proposal | null;
    previousProposal?: Proposal;
    names: Names;
    /** The last user prompt, used to anchor planned-finish quick answers. */
    lastUserText?: string;
    /** The last turn only: quick answers under a question back. */
    onAnswer?: (addition: string) => void;
    /** Opens "Làm được gì" in the side panel. */
    onAbilities?: () => void;
  } & ProposalEditing
> = ({
  message,
  proposal,
  previousProposal,
  names,
  lastUserText,
  onAnswer,
  onAbilities,
  scheduleAction,
  ...editing
}) => {
  const { t } = useLingui();
  if (isCancelledDraft(message))
    return (
      <AssistantTurn label={t`Bản nháp đã dừng`} icon={Ban}>
        <p className={bubble}>{message.content}</p>
      </AssistantTurn>
    );
  const label = turnLabel(message, proposal);
  if (proposal) {
    const diff =
      previousProposal?.superseded &&
      !proposal.superseded &&
      proposal.toolName === 'work_task.create' &&
      previousProposal.toolName === proposal.toolName &&
      previousProposal.conversationId === proposal.conversationId &&
      previousProposal.proposedChanges &&
      proposal.proposedChanges
        ? deadlineDifference(
            previousProposal.proposedChanges as Record<string, unknown>,
            proposal.proposedChanges as Record<string, unknown>,
          )
        : null;
    const sameDay = diff && diff[0].slice(0, 10) === diff[1].slice(0, 10);
    return (
      <AssistantTurn label={label} icon={WandSparkles}>
        <div className="max-w-[620px]">
          {diff && (
            <p className="mb-2 text-sm font-semibold text-ink">
              <Trans>Chỉ đổi hạn:</Trans> {sameDay ? diff[0].slice(11, 16) : whenText(diff[0])} →{' '}
              {sameDay ? diff[1].slice(11, 16) : whenText(diff[1])}
            </p>
          )}
          <ProposalCard proposal={proposal} names={names} {...editing} />
        </div>
      </AssistantTurn>
    );
  }
  if (message.kind === 'READ')
    return (
      <ReadAnswer message={message} names={names} label={label} scheduleAction={scheduleAction} />
    );
  // A fallback already includes its recorded facts in the server-owned text.
  const fallback = message.kind === 'ADVICE' && adviceUnavailable(message.data);
  const facts = message.kind === 'ADVICE' && !fallback ? adviceFacts(message) : [];
  const question =
    !message.kind || (message.kind === 'CLARIFICATION' && message.toolName !== 'assistant.help');
  return (
    <AssistantTurn label={label} icon={ICON[message.kind ?? 'CLARIFICATION'] ?? CircleHelp}>
      <p role={fallback ? 'status' : undefined} className={bubble}>
        {message.content}
      </p>
      {fallback && (
        <small className="text-ink-muted">
          <Trans>Mã tin nhắn</Trans>: {message.id}
        </small>
      )}
      {facts.length > 0 && (
        <dl className="m-0 grid max-w-[620px] grid-cols-[auto_1fr] gap-x-4 gap-y-1 px-1 text-[13.5px]">
          {facts.map((f, index) => (
            <React.Fragment key={f.label + index}>
              <dt className="text-ink-muted">{f.label}</dt>
              <dd className="m-0 font-semibold text-ink">{f.value}</dd>
            </React.Fragment>
          ))}
        </dl>
      )}
      {question &&
        onAnswer &&
        (isDraftClarification(message) &&
        shortAnswerFieldOf(message.content) === 'feedingFrequency' ? (
          <FeedingFrequencyAnswers onAnswer={onAnswer} />
        ) : (
          <QuickAnswers text={message.content} lastUserText={lastUserText} onAnswer={onAnswer} />
        ))}
      {message.kind === 'UNSUPPORTED' && onAbilities && (
        <button
          type="button"
          onClick={onAbilities}
          className="inline-flex h-9 w-fit cursor-pointer items-center gap-1.5 rounded-[10px] border-0 bg-surface px-3 text-[13.5px] font-semibold text-brand-ink shadow-[0_0_0_1px_var(--color-line)] hover:bg-[color-mix(in_srgb,var(--color-brand)_8%,var(--color-surface))]"
        >
          <ShieldCheck className="h-4 w-4" aria-hidden />

          <Trans>Xem trợ lý hỏi được gì</Trans>
        </button>
      )}
    </AssistantTurn>
  );
};

const ReadRows = ({ rows }: { rows: ReturnType<typeof readView>['rows'] }) => (
  <dl className="m-0">
    {rows.map((row, index) => (
      <div
        key={row.label + index}
        className="grid grid-cols-[minmax(110px,34%)_minmax(0,1fr)] gap-3 border-b border-line px-4 py-2.5 last:border-b-0"
      >
        <dt className="text-[13.5px] text-ink-muted">{row.label}</dt>
        <dd className="m-0 break-words text-[14px] font-semibold text-ink">{row.value}</dd>
      </div>
    ))}
  </dl>
);

const ReadNotes = ({ notes }: { notes?: string[] }) =>
  !!notes?.length && (
    <ul className="mt-2 list-disc space-y-1 ps-5 text-[13.5px] text-ink-muted">
      {notes.map((note) => (
        <li key={note}>{note}</li>
      ))}
    </ul>
  );

/** Records the assistant looked up: a short list, a record, or a grouped report. */
const ReadAnswer: React.FC<{
  message: AgentMessage;
  names: Names;
  label: string;
  scheduleAction?: ScheduleAction;
}> = ({ message, names, label, scheduleAction }) => {
  const view = readView(message, names);
  const group = message.toolName === 'herd.report' ? scopedHerd(message.data) : null;
  const data = message.data as Record<string, unknown> | null;
  const animal = message.toolName === 'cattle.get' && typeof data?.id === 'string' ? data.id : null;
  const linkStyle =
    'inline-flex min-h-11 items-center font-semibold text-brand-ink underline underline-offset-4 focus-visible:outline-2 focus-visible:outline-focus';
  if (group) {
    return (
      <AssistantTurn label={label} icon={Eye}>
        <p className={bubble}>{message.content}</p>
        <Link
          className={linkStyle}
          to={
            group.barn
              ? `/app/barns/${encodeURIComponent(group.id)}`
              : `/app/lots/plan/${encodeURIComponent(group.id)}`
          }
        >
          {group.barn ? <Trans>Mở chuồng</Trans> : <Trans>Mở kế hoạch lô</Trans>}
        </Link>
      </AssistantTurn>
    );
  }
  const empty = view.items.length === 0 && view.rows.length === 0 && !view.sections?.length;
  const answer = message.answered ? message.content.trim() : '';
  return (
    <AssistantTurn label={view.count ? `${label} · ${view.count}` : label} icon={Eye}>
      {/* The answer in the user's words, its values placed by the server from the data below. */}
      {answer && <p className={`${bubble} mb-2 whitespace-pre-line`}>{answer}</p>}
      {empty ? (
        !answer && (
          <p className={bubble}>
            <Trans>Không có dữ liệu nào khớp.</Trans>
          </p>
        )
      ) : (
        <div className="max-w-[620px] overflow-hidden rounded-2xl bg-surface shadow-[0_0_0_1px_var(--color-line)]">
          {view.items.length > 0 ? (
            <ul className="m-0 list-none p-0">
              {view.items.map((item) => (
                <li
                  key={item.key}
                  className="flex items-center gap-3 border-b border-line px-4 py-2.5 last:border-b-0"
                >
                  <div className="flex min-w-0 flex-1 flex-col">
                    <strong className="break-words text-[14.5px] text-ink">{item.title}</strong>
                    {item.sub && (
                      <span className="truncate text-[13px] text-ink-muted">{item.sub}</span>
                    )}
                    {item.slot && scheduleAction?.(item.key, item.slot)}
                    {!!item.details?.length && (
                      <dl className="m-0 mt-1 space-y-0.5 text-[13px]">
                        {item.details.map(({ label, value }) => (
                          <div key={label} className="flex flex-wrap gap-x-1.5">
                            <dt className="text-ink-muted">{label}:</dt>
                            <dd className="m-0 min-w-0 break-words text-ink">{value}</dd>
                          </div>
                        ))}
                      </dl>
                    )}
                  </div>
                  {item.extra && (
                    <strong className="shrink-0 text-[14px] text-ink tabular-nums">
                      {item.extra}
                    </strong>
                  )}
                </li>
              ))}
            </ul>
          ) : (
            view.rows.length > 0 && <ReadRows rows={view.rows} />
          )}
          {view.sections?.map(({ title, rows, notes }, index) => (
            <section
              key={title}
              className={index > 0 || view.rows.length > 0 ? 'border-t border-line' : undefined}
            >
              <h3 className="px-4 pt-3 text-[14px] font-semibold text-ink">{title}</h3>
              <ReadRows rows={rows} />
              {!!notes?.length && (
                <div className="px-4 pb-3">
                  <ReadNotes notes={notes} />
                </div>
              )}
            </section>
          ))}
        </div>
      )}
      {view.truncated && (
        <p className="mt-2 text-[13.5px] text-ink-muted">
          <Trans>Chi tiết theo chuồng hoặc lô chưa đầy đủ.</Trans>
        </p>
      )}
      <ReadNotes notes={view.notes} />
      {message.toolName === 'work.list' && (
        <Link to="/app/tasks" className={linkStyle}>
          <Trans>Mở Việc hôm nay</Trans>
        </Link>
      )}
      {animal && (
        <Link to={`/app/cattle/${encodeURIComponent(animal)}`} className={linkStyle}>
          <Trans>Mở hồ sơ bò</Trans>
        </Link>
      )}
    </AssistantTurn>
  );
};

const chip =
  'inline-flex h-14 min-w-[72px] cursor-pointer flex-col items-center justify-center rounded-xl border-0 bg-surface px-3 text-ink shadow-[0_0_0_1px_var(--color-line)] hover:bg-[color-mix(in_srgb,var(--color-brand)_8%,var(--color-surface))] hover:shadow-[0_0_0_1.5px_var(--color-brand)] focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus';

const FeedingFrequencyAnswers: React.FC<{ onAnswer: (addition: string) => void }> = ({
  onAnswer,
}) => {
  const { t } = useLingui();
  const [endDate, setEndDate] = useState('');
  const daily = feedingDailyAnswer(endDate);
  return (
    <div
      className="flex max-w-[620px] flex-col items-start gap-2"
      role="group"
      aria-label={t`Tần suất cho ăn`}
    >
      <button type="button" className={`${chip} h-11!`} onClick={() => onAnswer(FEED_ONCE)}>
        <Trans>Cho ăn một lần</Trans>
      </button>
      <div className="flex flex-wrap items-end gap-2">
        <label className="flex flex-col gap-1 text-xs font-semibold text-ink-muted">
          <Trans>Ngày kết thúc lịch hằng ngày</Trans>
          <input
            type="date"
            value={endDate}
            onChange={(e) => setEndDate(e.target.value)}
            className="h-11 rounded-xl border border-line bg-surface px-3 text-sm text-ink focus-visible:outline-2 focus-visible:outline-focus"
          />
        </label>
        <button
          type="button"
          disabled={!daily}
          className={`${chip} h-11! disabled:cursor-not-allowed disabled:opacity-50`}
          onClick={() => daily && onAnswer(daily)}
        >
          <Trans>Gửi lựa chọn hằng ngày</Trans>
        </button>
      </div>
    </div>
  );
};

/** Under a question back: date+time pickers, next days, common clock times or durations. */
const QuickAnswers: React.FC<{
  text: string;
  lastUserText?: string;
  onAnswer: (addition: string) => void;
}> = ({ text, lastUserText, onAnswer }) => {
  const { t } = useLingui();
  const picker = useRef<HTMLInputElement>(null);
  const missing = missingOf(text);
  const finishPresets = missing === 'busyUntil' ? busyUntilOptions(lastUserText) : [];
  const dtPresets = missing === 'datetime' ? datetimeOptions() : [];
  const defaultDateTime = finishPresets[0]?.isoLocal ?? dtPresets[0]?.isoLocal ?? '';
  const [customDateTime, setCustomDateTime] = useState(defaultDateTime);

  if (shortAnswerFieldOf(text) === 'deadline') {
    const times = [...new Set(text.match(/\b\d{2}:\d{2}\b/g))];
    return times.length ? (
      <div className="flex flex-wrap gap-2">
        {times.map((time) => (
          <button type="button" className={chip} key={time} onClick={() => onAnswer(time)}>
            <Trans>Hạn</Trans> {time}
          </button>
        ))}
      </div>
    ) : null;
  }

  if (!missing) return null;

  if (missing === 'busyUntil' || missing === 'datetime') {
    const presets = missing === 'busyUntil' ? finishPresets : dtPresets;
    const formatValue = missing === 'busyUntil' ? busyUntilAnswer : datetimeAnswer;
    const groupLabel =
      missing === 'busyUntil' ? t`Chọn nhanh ngày giờ kết thúc dự kiến` : t`Chọn nhanh ngày và giờ`;
    const inputLabel =
      missing === 'busyUntil' ? t`Ngày giờ kết thúc dự kiến` : t`Chọn ngày và giờ cụ thể`;
    return (
      <div className="flex max-w-[620px] flex-col gap-2" role="group" aria-label={groupLabel}>
        {presets.length > 0 && (
          <div className="flex flex-wrap gap-2">
            {presets.map((o) => (
              <button key={o.text} type="button" className={chip} onClick={() => onAnswer(o.text)}>
                <span className="text-[11.5px] font-bold text-ink-muted">{o.label}</span>
                <strong className="text-[15.5px] tabular-nums">{o.value}</strong>
              </button>
            ))}
          </div>
        )}
        <div className="flex flex-wrap items-center gap-2">
          <label className="inline-flex h-11 items-center gap-2 rounded-xl bg-surface px-3 text-[13.5px] text-ink shadow-[0_0_0_1px_var(--color-line)] focus-within:shadow-[0_0_0_1.5px_var(--color-brand)]">
            <CalendarDays className="h-4 w-4 shrink-0 text-ink-muted" aria-hidden />
            <span className="sr-only">{inputLabel}</span>
            <input
              type="datetime-local"
              aria-label={inputLabel}
              value={customDateTime}
              onChange={(e) => setCustomDateTime(e.target.value)}
              className="border-0 bg-transparent text-[14px] font-semibold text-ink tabular-nums outline-none"
            />
          </label>
          <button
            type="button"
            disabled={!customDateTime}
            onClick={() => {
              const formatted = formatValue(customDateTime);
              if (formatted) onAnswer(formatted);
            }}
            className="inline-flex h-11 cursor-pointer items-center gap-1.5 rounded-xl border-0 bg-brand px-3.5 text-[14px] font-bold text-white hover:bg-brand-hover focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus disabled:cursor-not-allowed disabled:opacity-50"
          >
            <SendHorizontal className="h-4 w-4" aria-hidden />
            <Trans>Gửi</Trans>
          </button>
        </div>
      </div>
    );
  }

  if (missing === 'date')
    return (
      <div className="flex flex-wrap gap-2" role="group" aria-label={t`Chọn nhanh ngày`}>
        {nextDays(3).map((d) => (
          <button key={d.day} type="button" className={chip} onClick={() => onAnswer(d.text)}>
            <span className="text-[11.5px] font-bold text-ink-muted">{d.label}</span>
            <strong className="text-[16px] tabular-nums">{d.day}</strong>
          </button>
        ))}
        <label className={`${chip} relative`} title={t`Chọn ngày khác`}>
          <CalendarDays className="h-5 w-5 text-ink-muted" aria-hidden />
          <span className="sr-only">
            <Trans>Chọn ngày khác</Trans>
          </span>
          <input
            ref={picker}
            type="date"
            className="absolute inset-0 cursor-pointer opacity-0"
            onClick={() => picker.current?.showPicker?.()}
            onChange={(e) => e.target.value && onAnswer(dateAnswer(e.target.value))}
          />
        </label>
      </div>
    );
  const options =
    missing === 'time'
      ? // The answer text joins the request the server reads, so it stays in the server's phrasing.
        // eslint-disable-next-line lingui/no-unlocalized-strings
        ['06:30', '08:30', '14:00', '16:30'].map((hm) => ({ label: hm, text: `lúc ${hm}` }))
      : // eslint-disable-next-line lingui/no-unlocalized-strings
        [15, 30, 45, 60].map((m) => ({ label: t`${m} phút`, text: `trong ${m} phút` }));
  return (
    <div className="flex flex-wrap gap-2" role="group" aria-label={t`Chọn nhanh`}>
      {options.map((o) => (
        <button
          key={o.label}
          type="button"
          className={`${chip} h-11!`}
          onClick={() => onAnswer(o.text)}
        >
          <strong className="text-[15px] tabular-nums">{o.label}</strong>
        </button>
      ))}
    </div>
  );
};
