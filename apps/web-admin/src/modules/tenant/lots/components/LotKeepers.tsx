import { useLingui, Trans } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import { Check, UserRound } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { LotHandover, LotKeeper } from '@/api/tenant/taskAcceptance';
import { Dialog } from '@/components/ui/Dialog';
import {
  useKeepersPreview,
  useLotKeepers,
  useRunningLotKeepers,
  useSetLotKeepers,
} from '@/hooks/queries/tenant/useTaskPlan';
import { useWorkers } from '@/hooks/queries/tenant/useWorkers';
import { peopleOf, type Person } from '@/modules/tenant/tasks/dayModel';
import { PersonMark } from '@/modules/tenant/tasks/components/TeamFreePanel';

const pad = (n: number) => String(n).padStart(2, '0');
const todayKey = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
};
const dayMonth = (iso: string) => `${iso.slice(8, 10)}/${iso.slice(5, 7)}`;

/** Keepers on a day, the primary first. */
const onDay = (rows: LotKeeper[], day: string) =>
  rows
    .filter((k) => k.fromDate <= day && (k.toDate == null || k.toDate >= day))
    .sort((a, b) => (a.role === b.role ? 0 : a.role === 'PRIMARY' ? -1 : 1));

/**
 * Who looks after the lot (1 chuồng = 1 lô): one or two people, the lot's plan handed out to them a week ahead. On the
 * lot card, under its day of raising: the keepers now, a change ahead if there is one, and (owner) "Đổi".
 */
export const LotKeepers: React.FC<{ lotId: string; lotName: string; owner: boolean }> = ({
  lotId,
  lotName,
  owner,
}) => {
  const { t } = useLingui();
  const keepers = useLotKeepers(lotId);
  const workers = useWorkers();
  const people = useMemo(() => peopleOf(workers.data?.items ?? [], []), [workers.data]);
  const [editing, setEditing] = useState(false);
  const rows = keepers.data ?? [];
  const today = todayKey();
  const now = onDay(rows, today);
  const next = rows.filter((k) => k.fromDate > today);
  const nextFrom = next.length ? next.map((k) => k.fromDate).sort()[0] : null;
  const nameOf = (id: string) => people.find((p) => p.id === id);

  return (
    <div className="flex min-h-12 items-center gap-3 border-b border-line py-2 pl-6 pr-5">
      <span className="w-[72px] shrink-0 text-[13px] font-semibold text-ink-muted">
        <Trans>Phụ trách</Trans>
      </span>
      <span className="flex min-w-0 flex-1 items-center gap-3 overflow-hidden">
        {now.length === 0 ? (
          <span className="text-[13.5px] font-semibold text-[#b45309] dark:text-[#fbbf24]">
            {t`Chưa có người · việc theo quy trình chưa tự giao`}
          </span>
        ) : (
          now.map((k) => {
            const p = nameOf(k.membershipId);
            return (
              <span key={k.membershipId} className="flex min-w-0 items-center gap-1.5">
                {p && <PersonMark person={p} size={24} />}
                <span className="truncate text-[14px] font-semibold text-ink">
                  {p?.short ?? '—'}
                </span>
              </span>
            );
          })
        )}
        {nextFrom && (
          <span className="truncate text-[12.5px] text-ink-muted">
            {t`từ ${{ nextStart: dayMonth(nextFrom) }}:`}{' '}
            {onDay(rows, nextFrom)
              .map((k) => nameOf(k.membershipId)?.short ?? '—')
              .join(', ')}
          </span>
        )}
      </span>
      {owner && (
        <button
          type="button"
          onClick={() => setEditing(true)}
          className="shrink-0 cursor-pointer rounded-lg border-0 bg-surface-sunken px-3 py-1.5 text-[13px] font-bold text-brand-ink hover:bg-line"
        >
          {now.length ? t`Bàn giao` : t`Chọn người`}
        </button>
      )}
      {editing && (
        <KeepersDialog
          lotId={lotId}
          lotName={lotName}
          people={people}
          current={now.map((k) => k.membershipId)}
          onClose={() => setEditing(false)}
        />
      )}
    </div>
  );
};

/**
 * Bàn giao lô: pick one or two people (the first picked is the primary) and the day they take the lot from. People keeping
 * another lot are locked (one worker, one lot). Before saving, the server's preview says what becomes of the lot's work;
 * saving is one handover, and its real outcome is shown.
 */
const KeepersDialog: React.FC<{
  lotId: string;
  lotName: string;
  people: Person[];
  current: string[];
  onClose: () => void;
}> = ({ lotId, lotName, people, current, onClose }) => {
  const { t } = useLingui();
  const save = useSetLotKeepers(lotId);
  const running = useRunningLotKeepers();
  const today = todayKey();
  const [picked, setPicked] = useState<string[]>(current);
  const [from, setFrom] = useState(today);
  const [overdue, setOverdue] = useState<'KEEP' | 'MOVE'>('KEEP');
  // How much late work the KEEP preview showed: the choice stays (with its count) after switching to MOVE.
  const [lateSeen, setLateSeen] = useState(0);
  const [done, setDone] = useState<LotHandover | null>(null);
  // Another running lot each person keeps (this lot's own keepers are free to stay).
  const elsewhere = useMemo(() => {
    const map = new Map<string, string>();
    for (const k of running.data ?? [])
      if (k.productionBatchId !== lotId) map.set(k.membershipId, k.lotName);
    return map;
  }, [running.data, lotId]);
  const toggle = (id: string) =>
    setPicked((list) =>
      list.includes(id) ? list.filter((x) => x !== id) : list.length >= 2 ? list : [...list, id],
    );
  const same = picked.join() === current.join() && from === today;
  const body = useMemo(
    () =>
      picked.length && !same
        ? { membershipIds: picked, fromDate: from, overdue, basedOn: current }
        : null,
    [picked, from, overdue, current, same],
  );
  const preview = useKeepersPreview(lotId, done ? null : body);
  const count = (h: LotHandover | undefined, outcome: string) =>
    h?.items.filter((i) => i.outcome === outcome).length ?? 0;
  const late = count(preview.data, 'KEPT_OVERDUE');
  if (late > 0 && late !== lateSeen) setLateSeen(late);
  const nameOf = (id: string | null | undefined) => people.find((p) => p.id === id)?.short ?? '—';
  const lead = nameOf(picked[0]);
  const keeper = current.length ? nameOf(current[0]) : t`người cũ`;
  const problem = (e: unknown) =>
    e instanceof ApiError && e.status !== 500 ? e.message : e ? t`Chưa lưu được. Thử lại.` : null;
  const error = problem(save.error) ?? problem(preview.error);

  const rows = (h: LotHandover) =>
    [
      { key: 'MOVED', n: h.moved, text: t`Việc giao cho ${lead}`, tone: 'text-ink' },
      {
        key: 'KEPT_STARTED',
        n: count(h, 'KEPT_STARTED'),
        text: t`Đang thực hiện · ${keeper} tiếp tục`,
        tone: 'text-ink-muted',
      },
      // In the preview late work has its own row with the choice; after saving it is counted like the rest.
      ...(h.id
        ? [
            {
              key: 'KEPT_OVERDUE',
              n: count(h, 'KEPT_OVERDUE'),
              text: t`Quá giờ chưa làm · ${keeper} tiếp tục`,
              tone: 'text-ink-muted',
            },
          ]
        : []),
      {
        key: 'KEPT_ASSIGNED',
        n: count(h, 'KEPT_ASSIGNED'),
        text: t`Đã phân công riêng · giữ nguyên`,
        tone: 'text-ink-muted',
      },
      { key: 'LEFT_BUSY', n: h.left, text: t`Trùng lịch · cần phân công lại`, tone: 'text-danger' },
    ].filter((r) => r.n > 0);

  return (
    <Dialog
      title={t`Người phụ trách · ${lotName}`}
      onClose={onClose}
      width="480px"
      tone="plain"
      bodyFlush
      footer={
        <div className="flex w-full flex-col gap-2">
          {error && !done && (
            <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
              {error}
            </p>
          )}
          {done ? (
            <button
              type="button"
              onClick={() => document.querySelector<HTMLDialogElement>('dialog[open]')?.close()}
              className="inline-flex h-12 w-full cursor-pointer items-center justify-center rounded-xl border-0 bg-brand px-4 text-[15px] font-bold text-on-brand hover:bg-brand-hover"
            >
              {t`Xong`}
            </button>
          ) : (
            <button
              type="button"
              disabled={!body || save.isPending || preview.isError}
              onClick={() => body && save.mutate(body, { onSuccess: (h) => setDone(h) })}
              className="inline-flex h-12 w-full cursor-pointer items-center justify-center rounded-xl border-0 bg-brand px-4 text-[15px] font-bold text-on-brand hover:bg-brand-hover disabled:cursor-not-allowed disabled:opacity-50"
            >
              {save.isPending
                ? t`Đang lưu…`
                : from === today
                  ? t`Xác nhận bàn giao từ hôm nay`
                  : t`Xác nhận bàn giao từ ${{ start: dayMonth(from) }}`}
            </button>
          )}
        </div>
      }
    >
      <div className="flex flex-col gap-4 overflow-y-auto bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))] px-5 pb-5 pt-4">
        {done ? (
          <div className="flex flex-col divide-y divide-line rounded-xl bg-surface shadow-[0_0_0_1px_var(--color-line)]">
            <span className="flex items-center gap-2 px-4 py-3 text-[15px] font-semibold text-brand-ink">
              <Check className="h-4 w-4" aria-hidden />
              {t`Đã bàn giao cho ${{ keeper: nameOf(done.keepers.at(-1)?.membershipId ?? picked[0]) }}`}
            </span>
            {rows(done).map((r) => (
              <span key={r.key} className="flex items-center justify-between px-4 py-3 text-[14px]">
                <span className={r.tone}>{r.text}</span>
                <strong className="tabular-nums text-ink">{r.n}</strong>
              </span>
            ))}
          </div>
        ) : (
          <>
            <div className="flex flex-col divide-y divide-line rounded-xl bg-surface shadow-[0_0_0_1px_var(--color-line)]">
              {people.map((p) => {
                const at = picked.indexOf(p.id);
                const on = at >= 0;
                const other = elsewhere.get(p.id);
                const locked = !on && (picked.length >= 2 || !!other);
                return (
                  <button
                    key={p.id}
                    type="button"
                    role="checkbox"
                    aria-checked={on}
                    disabled={locked}
                    onClick={() => toggle(p.id)}
                    className="flex min-h-14 w-full cursor-pointer items-center gap-3 border-0 bg-transparent px-4 py-2 text-left hover:bg-surface-sunken disabled:cursor-not-allowed"
                  >
                    <span
                      className={`flex min-w-0 flex-1 items-center gap-3 ${locked ? 'opacity-45' : ''}`}
                    >
                      <PersonMark person={p} />
                      <span className="flex min-w-0 flex-1 flex-col">
                        <span className="truncate text-[15px] font-semibold text-ink">
                          {p.name}
                        </span>
                        {other && (
                          <span className="truncate text-[12.5px] text-ink-muted">{other}</span>
                        )}
                      </span>
                    </span>
                    {on && (
                      <span className="text-[13px] font-semibold text-ink-muted">
                        {at === 0 ? t`Chính` : t`Phụ`}
                      </span>
                    )}
                    <span
                      aria-hidden
                      className={`inline-flex h-6 w-6 shrink-0 items-center justify-center rounded-full ${on ? 'bg-brand text-on-brand' : 'shadow-[inset_0_0_0_1.5px_var(--color-line-strong)]'} ${locked ? 'opacity-45' : ''}`}
                    >
                      {on && <Check className="h-4 w-4" />}
                    </span>
                  </button>
                );
              })}
              {people.length === 0 && (
                <span className="flex items-center gap-2 px-4 py-4 text-[14px] text-ink-muted">
                  <UserRound className="h-4 w-4" aria-hidden />
                  {t`Trại chưa có nhân viên đang làm.`}
                </span>
              )}
            </div>
            <label className="flex items-center justify-between gap-3 rounded-xl bg-surface px-4 py-3 shadow-[0_0_0_1px_var(--color-line)]">
              <span className="text-[15px] text-ink">
                <Trans>Phụ trách từ ngày</Trans>
              </span>
              <input
                type="date"
                value={from}
                min={today}
                onChange={(e) => setFrom(e.target.value || today)}
                className="h-9 rounded-lg border-0 bg-surface-sunken px-2.5 text-[14px] text-ink outline-none focus-visible:outline-2 focus-visible:outline-focus"
              />
            </label>
            {body && preview.data && (
              <div className="flex flex-col divide-y divide-line rounded-xl bg-surface shadow-[0_0_0_1px_var(--color-line)]">
                {rows(preview.data).map((r) => (
                  <span
                    key={r.key}
                    className="flex items-center justify-between px-4 py-3 text-[14px]"
                  >
                    <span className={r.tone}>{r.text}</span>
                    <strong className="tabular-nums text-ink">{r.n}</strong>
                  </span>
                ))}
                {(late > 0 || lateSeen > 0) && (
                  <span className="flex items-center justify-between gap-3 px-4 py-2.5 text-[14px]">
                    <span className="text-ink">
                      {t`Quá giờ chưa làm`}{' '}
                      <strong className="tabular-nums">{Math.max(late, lateSeen)}</strong>
                    </span>
                    <span
                      role="radiogroup"
                      className="inline-flex rounded-lg bg-surface-sunken p-0.5"
                    >
                      {(['KEEP', 'MOVE'] as const).map((v) => (
                        <button
                          key={v}
                          type="button"
                          role="radio"
                          aria-checked={overdue === v}
                          onClick={() => setOverdue(v)}
                          className={`h-8 min-w-[104px] cursor-pointer rounded-md border-0 px-3 text-[13px] font-semibold transition-colors ${overdue === v ? 'bg-surface text-ink shadow-[0_1px_2px_rgba(0,0,0,.12)]' : 'bg-transparent text-ink-muted'}`}
                        >
                          {v === 'KEEP' ? t`${keeper} tiếp tục` : t`Giao cho ${lead}`}
                        </button>
                      ))}
                    </span>
                  </span>
                )}
                {rows(preview.data).length === 0 && late === 0 && (
                  <span className="px-4 py-3 text-[14px] text-ink-muted">{t`Không có việc cần bàn giao`}</span>
                )}
              </div>
            )}
          </>
        )}
      </div>
    </Dialog>
  );
};
