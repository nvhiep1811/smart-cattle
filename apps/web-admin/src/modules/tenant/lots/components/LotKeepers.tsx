import { useLingui, Trans } from '@lingui/react/macro';
import React, { useMemo, useState } from 'react';
import { Check, UserRound } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { LotKeeper } from '@/api/tenant/taskAcceptance';
import { Dialog } from '@/components/ui/Dialog';
import { useLotKeepers, useSetLotKeepers } from '@/hooks/queries/tenant/useTaskPlan';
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
      <span className="text-[13px] font-semibold text-ink-muted">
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
            {t`từ ${dayMonth(nextFrom)}:`}{' '}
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
          {now.length ? t`Đổi` : t`Chọn người`}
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

/** Pick one or two people (the first picked is the primary) and the day they take the lot from. */
const KeepersDialog: React.FC<{
  lotId: string;
  lotName: string;
  people: Person[];
  current: string[];
  onClose: () => void;
}> = ({ lotId, lotName, people, current, onClose }) => {
  const { t } = useLingui();
  const save = useSetLotKeepers(lotId);
  const today = todayKey();
  const [picked, setPicked] = useState<string[]>(current);
  const [from, setFrom] = useState(today);
  const toggle = (id: string) =>
    setPicked((list) =>
      list.includes(id) ? list.filter((x) => x !== id) : list.length >= 2 ? list : [...list, id],
    );
  const same = picked.join() === current.join() && from === today;
  const error =
    save.error instanceof ApiError && save.error.status === 400
      ? t`Chọn 1–2 nhân viên đang làm, từ hôm nay trở đi.`
      : save.error
        ? t`Chưa lưu được. Thử lại.`
        : null;

  return (
    <Dialog
      title={t`Người phụ trách · ${lotName}`}
      onClose={onClose}
      width="480px"
      tone="plain"
      bodyFlush
      footer={
        <div className="flex w-full flex-col gap-2">
          {error && (
            <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
              {error}
            </p>
          )}
          <button
            type="button"
            disabled={picked.length === 0 || same || save.isPending}
            onClick={() =>
              save.mutate(
                { membershipIds: picked, fromDate: from },
                {
                  onSuccess: () =>
                    document.querySelector<HTMLDialogElement>('dialog[open]')?.close(),
                },
              )
            }
            className="inline-flex h-12 w-full cursor-pointer items-center justify-center rounded-xl border-0 bg-brand px-4 text-[15px] font-bold text-on-brand hover:bg-brand-hover disabled:cursor-not-allowed disabled:opacity-50"
          >
            {save.isPending
              ? t`Đang lưu…`
              : from === today
                ? t`Lưu · giao việc từ hôm nay`
                : t`Lưu · giao việc từ ${dayMonth(from)}`}
          </button>
        </div>
      }
    >
      <div className="flex flex-col gap-4 overflow-y-auto bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))] px-5 pb-5 pt-4">
        <div className="flex flex-col divide-y divide-line rounded-xl bg-surface shadow-[0_0_0_1px_var(--color-line)]">
          {people.map((p) => {
            const at = picked.indexOf(p.id);
            const on = at >= 0;
            const full = !on && picked.length >= 2;
            return (
              <button
                key={p.id}
                type="button"
                role="checkbox"
                aria-checked={on}
                disabled={full}
                onClick={() => toggle(p.id)}
                className="flex min-h-14 w-full cursor-pointer items-center gap-3 border-0 bg-transparent px-4 py-2 text-left hover:bg-surface-sunken disabled:cursor-not-allowed disabled:opacity-45"
              >
                <PersonMark person={p} />
                <span className="min-w-0 flex-1 truncate text-[15px] font-semibold text-ink">
                  {p.name}
                </span>
                {on && (
                  <span className="text-[13px] font-semibold text-ink-muted">
                    {at === 0 ? t`Chính` : t`Phụ`}
                  </span>
                )}
                <span
                  aria-hidden
                  className={`inline-flex h-6 w-6 items-center justify-center rounded-full ${on ? 'bg-brand text-on-brand' : 'shadow-[inset_0_0_0_1.5px_var(--color-line-strong)]'}`}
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
      </div>
    </Dialog>
  );
};
