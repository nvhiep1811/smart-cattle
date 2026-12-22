import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useRef, useState } from 'react';
import { Check, CircleCheck, Loader2, Tag, Timer, WandSparkles, X } from 'lucide-react';
import { Link } from 'react-router-dom';
import type { Proposal } from '@/api/tenant/agent';
import { ApiError } from '@/api/http';
import { useDecideProposal } from '@/hooks/queries/tenant/useAgent';
import {
  countdown,
  proposalHeadline,
  proposalRows,
  proposalState,
  proposalVerb,
  type Names,
} from '../agentLabels';
import { useNow } from '../useNow';
import type { WorkEdit } from '../assistantFeedback';
import type { Person } from './Composer';
import { needsProposalCheck, proposalStatus } from '../proposalStatus';

/** Where the created record shows up in the portal. */
const OPEN: Partial<Record<Proposal['toolName'], { to: string; label: string }>> = {
  'care_schedule.create': {
    to: '/app/tasks',
    get label() {
      return t`Mở Việc hôm nay`;
    },
  },
  'work_task.create': {
    to: '/app/tasks',
    get label() {
      return t`Mở Việc hôm nay`;
    },
  },
  'feeding_schedule.create': {
    to: '/app/lots',
    get label() {
      return t`Mở Lô nuôi`;
    },
  },
  'cattle_movement.create': {
    to: '/app/barns',
    get label() {
      return t`Mở Chuồng trại`;
    },
  },
};

const failText = (e: unknown) => {
  if (e instanceof ApiError) {
    if (e.status === 409)
      return t`Đề xuất đã hết hạn hoặc dữ liệu vừa thay đổi. Nhờ trợ lý soạn lại.`;
    if (e.status === 503) return t`Chưa lấy được kết quả. Thử lại sau ít phút.`;
    if (e.status === 403) return t`Bạn không có quyền tạo việc này.`;
  }
  return t`Chưa tạo được. Thử lại sau ít phút.`;
};

export interface ProposalEditing {
  unverified: ReadonlySet<string>;
  onUnverified: (id: string) => void;
  onCheck: (id: string) => Promise<void>;
  checking: boolean;
  onEdit?: (field: WorkEdit, value: string, person?: Person) => void;
  editPeople?: Person[];
  busy?: boolean;
}

const editKeys = {
  start: 'scheduledAt',
  finish: 'busyUntil',
  deadline: 'dueAt',
  assignee: 'assignedMembershipId',
} as const;

export const ProposalCard: React.FC<
  {
    proposal: Proposal;
    names: Names;
  } & ProposalEditing
> = ({
  proposal,
  names,
  onEdit,
  editPeople = [],
  busy,
  unverified,
  onUnverified,
  onCheck,
  checking,
}) => {
  const { t } = useLingui();
  const [editing, setEditing] = useState<{
    field: WorkEdit;
    initial: string;
    value: string;
  } | null>(null);
  const trigger = useRef<HTMLButtonElement | null>(null);
  const cancelEdit = () => {
    setEditing(null);
    requestAnimationFrame(() => trigger.current?.focus());
  };
  const fields = new Map<string, WorkEdit>([
    [t`Việc`, 'task'],
    [t`Bắt đầu`, 'start'],
    [t`Ngày giờ kết thúc dự kiến`, 'finish'],
    [t`Hạn`, 'deadline'],
    [t`Người làm`, 'assignee'],
  ]);
  const decide = useDecideProposal(onUnverified);
  // Ticks while the server still waits for a decision; the clock then turns it expired on its own.
  const now = useNow(
    proposal.executionStatus === 'NOT_EXECUTED' &&
      (proposal.confirmationStatus === 'PENDING' ||
        proposal.confirmationStatus === 'CONFIRMED_PENDING_EXECUTION'),
  );
  const state = proposalState(proposal, now);
  const uncertain = needsProposalCheck(proposal, unverified);
  const open = !uncertain && (state === 'pending' || state === 'confirmed');
  const left = open ? countdown(proposal.expiresAt, now) : null;
  const verb = proposalVerb(proposal.toolName);
  const rows = proposalRows(proposal, names);
  const target = OPEN[proposal.toolName];
  const canEdit = open && state === 'pending' && onEdit && proposal.toolName === 'work_task.create';
  const locked = busy || decide.isPending || (canEdit && !!editing);
  const inputClass =
    'h-11 w-full min-w-0 rounded-xl border border-line bg-surface px-2 text-base text-ink focus-visible:outline-2 focus-visible:outline-focus';

  return (
    <article
      aria-label={proposalHeadline(proposal, names)}
      className="@container overflow-hidden rounded-2xl border border-line bg-surface shadow-[0_1px_2px_rgba(0,0,0,.04),0_8px_24px_-12px_rgba(0,0,0,.12)]"
    >
      <header
        className={`flex flex-wrap items-center gap-2 px-4 py-3.5 text-white @sm:gap-3 ${open || state === 'done' ? 'bg-brand dark:bg-[#00875a]' : 'bg-[#6b7280]'}`}
      >
        <span className="hidden h-10 w-10 shrink-0 items-center justify-center rounded-[11px] bg-white/18 shadow-[inset_0_1px_0_rgba(255,255,255,.25)] @sm:inline-flex">
          {state === 'done' ? (
            <CircleCheck className="h-5 w-5" aria-hidden />
          ) : (
            <WandSparkles className="h-5 w-5" aria-hidden />
          )}
        </span>
        <span className="flex min-w-0 grow basis-40 flex-col">
          <strong className="break-words text-[16px] font-bold leading-6">
            {proposalHeadline(proposal, names)}
          </strong>
          <span
            role={uncertain ? 'alert' : 'status'}
            className="break-words text-[13px] text-white"
          >
            {proposalStatus(proposal, state, uncertain)}
          </span>
        </span>
        {left && (
          <span
            title={t`Thời gian còn lại để quyết định`}
            className="inline-flex h-8 items-center gap-1.5 rounded-[9px] bg-white/18 px-2.5 text-[14px] font-bold tabular-nums"
          >
            <Timer className="h-4 w-4" aria-hidden />
            {left}
          </span>
        )}
      </header>

      <dl className="m-0">
        {rows.map((r) => (
          <div
            key={r.label}
            className="grid grid-cols-1 items-center gap-1 border-b border-line px-4 py-2 last:border-b-0 @xs:grid-cols-[minmax(96px,32%)_minmax(0,1fr)] @xs:gap-3 @xs:py-3"
          >
            <dt className="text-[13.5px] text-ink-muted">
              {r.label}
              {canEdit && fields.has(r.label) && (
                <button
                  type="button"
                  disabled={!!locked}
                  aria-label={`${t`Sửa`}: ${r.label}`}
                  className="ms-1 min-h-9 cursor-pointer rounded-md px-2 font-semibold text-brand-ink hover:bg-surface-sunken focus-visible:outline-2"
                  onClick={(event) => {
                    const field = fields.get(r.label)!;
                    const changes = proposal.proposedChanges as Record<string, unknown>;
                    const current = field === 'task' ? r.value : changes[editKeys[field]];
                    const initial =
                      typeof current === 'string'
                        ? field === 'task' || field === 'assignee'
                          ? current
                          : current.slice(0, 16)
                        : '';
                    trigger.current = event.currentTarget;
                    setEditing({ field, initial, value: initial });
                  }}
                >
                  <Trans>Sửa</Trans>
                </button>
              )}
            </dt>
            <dd className="m-0 min-w-0 text-[14px] font-semibold text-ink">
              {r.tags ? (
                <span className="flex flex-wrap gap-1.5">
                  {r.tags.map((t) => (
                    <span
                      key={t}
                      className="inline-flex h-7 items-center gap-1 rounded-[8px] bg-[color-mix(in_srgb,var(--color-brand)_10%,var(--color-surface))] px-2 text-[13px] font-bold text-brand-ink"
                    >
                      <Tag className="h-3.5 w-3.5" aria-hidden />
                      {t}
                    </span>
                  ))}
                </span>
              ) : (
                <span className="break-words">{r.value}</span>
              )}
            </dd>
            {canEdit && editing && fields.get(r.label) === editing.field && (
              <dd className="col-span-full m-0 min-w-0">
                <form
                  className="flex min-w-0 flex-wrap items-center gap-2"
                  onKeyDown={(e) => {
                    if (e.key === 'Escape') {
                      e.preventDefault();
                      cancelEdit();
                    }
                  }}
                  onSubmit={(e) => {
                    e.preventDefault();
                    const { field, value, initial } = editing;
                    if (busy || value.trim() === initial || !value.trim()) return;
                    const person =
                      field === 'assignee' ? editPeople.find((p) => p.id === value) : undefined;
                    if (field === 'assignee' && !person) return;
                    onEdit(field, person?.name ?? value.trim(), person);
                    setEditing(null);
                  }}
                >
                  {editing.field === 'assignee' ? (
                    <select
                      autoFocus
                      required
                      aria-label={r.label}
                      className={inputClass}
                      value={editing.value}
                      onChange={(e) => setEditing({ ...editing, value: e.target.value })}
                    >
                      <option value="" disabled>{t`Chọn người`}</option>
                      {editPeople.map((p) => (
                        <option key={p.id} value={p.id}>
                          {p.name}
                          {p.code ? ' · ' + p.code : ''}
                        </option>
                      ))}
                    </select>
                  ) : (
                    <input
                      autoFocus
                      required
                      aria-label={r.label}
                      className={inputClass}
                      type={editing.field === 'task' ? 'text' : 'datetime-local'}
                      value={editing.value}
                      onChange={(e) => setEditing({ ...editing, value: e.target.value })}
                    />
                  )}
                  <button
                    type="submit"
                    disabled={
                      busy || !editing.value.trim() || editing.value.trim() === editing.initial
                    }
                    className="min-h-10 cursor-pointer rounded-xl bg-brand px-3 text-sm font-bold text-white hover:bg-brand-hover focus-visible:outline-2 disabled:cursor-default disabled:opacity-60"
                  >
                    <Trans>Cập nhật đề xuất</Trans>
                  </button>
                  <button
                    type="button"
                    onClick={cancelEdit}
                    className="min-h-10 cursor-pointer rounded-xl px-3 text-sm font-semibold text-ink hover:bg-surface-sunken focus-visible:outline-2"
                  >
                    <Trans>Hủy</Trans>
                  </button>
                </form>
              </dd>
            )}
          </div>
        ))}
      </dl>

      <footer className="flex flex-wrap items-center gap-3 border-t border-line bg-[color-mix(in_srgb,var(--color-surface-sunken)_50%,var(--color-surface))] px-4 py-3">
        {(open || state === 'done') && (
          <ol
            aria-label={t`Các bước`}
            className="m-0 flex min-w-0 grow basis-52 flex-wrap items-center gap-2 list-none p-0"
          >
            <Step
              n={1}
              label={t`Xác nhận`}
              done={state === 'confirmed' || state === 'done'}
              active={state === 'pending'}
            />
            <span aria-hidden className="hidden h-px flex-1 bg-line-strong @xs:inline" />
            <Step n={2} label={verb} done={state === 'done'} active={state === 'confirmed'} />
          </ol>
        )}
        {uncertain ? (
          <button
            type="button"
            disabled={checking}
            onClick={() => {
              decide.reset();
              void onCheck(proposal.proposalId);
            }}
            className="min-h-10 cursor-pointer rounded-xl border border-line bg-surface px-3 text-sm font-semibold text-brand-ink disabled:opacity-60"
          >
            <Trans>Kiểm tra trạng thái</Trans>
          </button>
        ) : open ? (
          <span className="flex flex-wrap items-center gap-2">
            {state === 'pending' && (
              <button
                type="button"
                disabled={!!locked}
                onClick={() => decide.mutate({ id: proposal.proposalId, accept: false })}
                className="h-9 cursor-pointer rounded-[10px] border-0 bg-transparent px-3 text-[14px] font-semibold text-ink-muted hover:bg-surface-sunken hover:text-ink disabled:cursor-default disabled:opacity-50"
              >
                <Trans>Từ chối</Trans>
              </button>
            )}
            <button
              type="button"
              disabled={!!locked}
              onClick={() =>
                decide.mutate({
                  id: proposal.proposalId,
                  accept: true,
                  confirmed: state === 'confirmed',
                })
              }
              className="inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-[10px] border-0 bg-brand px-4 text-[14px] font-bold text-white hover:bg-brand-hover disabled:cursor-default disabled:opacity-60"
            >
              {decide.isPending ? (
                <Loader2 className="h-4 w-4 animate-spin" aria-hidden />
              ) : (
                <Check className="h-4 w-4" strokeWidth={2.6} aria-hidden />
              )}
              {state === 'confirmed' ? verb : t`Xác nhận`}
            </button>
          </span>
        ) : state === 'done' && target ? (
          <Link
            to={target.to}
            className="text-[14px] font-bold text-brand-ink no-underline hover:underline"
          >
            {target.label}
          </Link>
        ) : state === 'rejected' || state === 'expired' ? (
          <span className="inline-flex items-center gap-1.5 text-[13.5px] text-ink-muted">
            <X className="h-4 w-4" aria-hidden />

            <Trans>Không tạo gì</Trans>
          </span>
        ) : null}
        {decide.isError && open && !!decide.variables.confirmed === (state === 'confirmed') && (
          <p
            role="alert"
            className="m-0 basis-full text-[13px] font-semibold text-[#d70015] dark:text-[#ff6961]"
          >
            {failText(decide.error)}
          </p>
        )}
      </footer>
    </article>
  );
};

const Step: React.FC<{ n: number; label: string; done: boolean; active: boolean }> = ({
  n,
  label,
  done,
  active,
}) => (
  <li className="flex shrink-0 items-center gap-1.5" aria-current={active ? 'step' : undefined}>
    <span
      className={`inline-flex h-[22px] w-[22px] items-center justify-center rounded-full text-[12px] font-bold ${
        done
          ? 'bg-brand text-white'
          : active
            ? 'text-brand-ink shadow-[inset_0_0_0_1.5px_var(--color-brand)]'
            : 'bg-surface-sunken text-ink-muted'
      }`}
    >
      {done ? <Check className="h-3 w-3" strokeWidth={3} aria-hidden /> : n}
    </span>
    <span className={`text-[13.5px] ${active || done ? 'font-bold text-ink' : 'text-ink-muted'}`}>
      {label}
    </span>
  </li>
);
