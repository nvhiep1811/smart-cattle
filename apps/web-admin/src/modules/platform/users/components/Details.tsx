import { useLingui } from '@lingui/react/macro';
import { ChevronLeft, ChevronRight, Lock, LockOpen, ShieldCheck } from 'lucide-react';
import React, { useState } from 'react';
import { Link } from 'react-router-dom';
import type { PlatformAccount } from '@/api/admin/users';
import { Avatar } from '@/components/ui/Avatar';
import { Button } from '@/components/ui/Button';
import { QueryState } from '@/components/ui/QueryState';
import {
  useAccount,
  useAccountFarms,
  useChangeAccountStatus,
} from '@/hooks/queries/admin/useAccounts';
import { useAccountActivity, useDirectoryEvents } from '@/hooks/queries/admin/useActivity';
import { usePlatformSession } from '@/hooks/usePlatformSession';
import { formatDate } from '@/utils/format';
import {
  accountState,
  farmStatusLook,
  farmsSummary,
  membershipNote,
  planText,
  roleLabel,
  seenAgo,
} from '../labels';
import { ActivityHeatmap } from './ActivityHeatmap';
import { EventRows } from './EventRows';
import { ReasonDialog } from './ReasonDialog';

/** A label and its value on one row of a grouped panel. */
const Field: React.FC<{ label: string; children: React.ReactNode }> = ({ label, children }) => (
  <div className="flex min-h-11 items-center justify-between gap-4 border-b border-line px-4 py-2.5 last:border-b-0">
    <span className="shrink-0 text-[13px] text-ink-muted">{label}</span>
    <span className="min-w-0 text-right text-[13.5px] font-semibold text-ink">{children}</span>
  </div>
);

const Group: React.FC<{ title: string; children: React.ReactNode; aside?: React.ReactNode }> = ({
  title,
  children,
  aside,
}) => (
  <section className="flex flex-col gap-2">
    <h2 className="m-0 flex items-baseline justify-between px-1 text-[12px] font-bold uppercase tracking-[.08em] text-ink-muted">
      {title}
      {aside}
    </h2>
    <div className="overflow-hidden rounded-xl border border-line bg-surface">{children}</div>
  </section>
);

/** A one-line note inside a group when it has nothing to list. */
const Quiet: React.FC<{ children: React.ReactNode }> = ({ children }) => (
  <p className="m-0 px-4 py-3 text-[13px] text-ink-muted">{children}</p>
);

/** The pane frame: a back link on narrow screens, then the scrolling content. */
const Pane: React.FC<{ back: string; children: React.ReactNode }> = ({ back, children }) => {
  const { t } = useLingui();
  return (
    <div className="flex min-w-0 flex-1 flex-col bg-ground">
      <Link
        to={back}
        className="flex h-11 shrink-0 items-center gap-1 border-b border-line px-3 text-[13px] font-semibold text-ink-muted no-underline lg:hidden"
      >
        <ChevronLeft className="h-4 w-4" aria-hidden />
        {t`Danh sách`}
      </Link>
      <div className="min-h-0 flex-1 overflow-y-auto [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
        <div className="mx-auto flex max-w-[760px] flex-col gap-6 px-6 py-6">{children}</div>
      </div>
    </div>
  );
};

/** One account: who it is, whether it can sign in (lock / unlock with a reason) and every farm it belongs to. */
export const AccountDetail: React.FC<{ id: string; search: string }> = ({ id, search }) => {
  const { t } = useLingui();
  // The signed-in Super Admin cannot lock themself (the server refuses it too).
  const me = usePlatformSession().user?.id;
  const account = useAccount(id);
  const farms = useAccountFarms(id);
  const [asking, setAsking] = useState(false);
  const change = useChangeAccountStatus(id);
  const activity = useAccountActivity(id);
  const events = useDirectoryEvents({ userId: id, size: 6 });
  const a = account.data;

  return (
    <Pane back={`/users${search}`}>
      <QueryState
        isLoading={account.isLoading}
        error={account.error}
        onRetry={() => void account.refetch()}
      >
        {a && (
          <>
            <AccountHead account={a} self={a.id === me} onAsk={() => setAsking(true)} />
            <Group title={t`Tài khoản`}>
              <Field label={t`Tên đăng nhập`}>{a.username}</Field>
              <Field label={t`Email`}>{a.email || '—'}</Field>
              <Field label={t`Tạo ngày`}>{formatDate(a.createdAt)}</Field>
              <Field label={t`Trang trại`}>{farmsSummary(a.ownedFarms, a.workerFarms)}</Field>
              <Field label={t`Hoạt động gần nhất`}>{seenAgo(a.lastSeenAt)}</Field>
            </Group>
            <Group
              title={t`Trang trại của người này`}
              aside={farms.data ? <span className="tabular-nums">{farms.data.length}</span> : null}
            >
              <QueryState
                isLoading={farms.isLoading}
                error={farms.error}
                onRetry={() => void farms.refetch()}
              >
                {farms.data && !farms.data.length && <Quiet>{t`Chưa thuộc trại nào`}</Quiet>}
                <ul className="m-0 list-none p-0">
                  {(farms.data ?? []).map((f) => {
                    const state = farmStatusLook(f.farmStatus);
                    const note = membershipNote(f.membershipStatus);
                    return (
                      <li key={f.farmId} className="border-b border-line last:border-b-0">
                        <Link
                          to={`/users/farms/${f.farmId}${search}`}
                          className="flex items-center gap-3 px-4 py-3 no-underline hover:bg-surface-sunken"
                        >
                          <span className="flex min-w-0 flex-1 flex-col gap-0.5">
                            <span className="truncate text-[14px] font-bold text-ink">
                              {f.farmName}
                            </span>
                            <span className="truncate text-[12px] text-ink-muted">
                              {[
                                note ? `${roleLabel(f.role)} (${note})` : roleLabel(f.role),
                                f.provinceName,
                                planText(f.planName, f.planPaid),
                              ]
                                .filter(Boolean)
                                .join(' · ')}
                            </span>
                          </span>
                          <span
                            className={`inline-flex shrink-0 items-center gap-1.5 text-[12px] font-semibold ${state.text}`}
                          >
                            <span aria-hidden className={`h-1.5 w-1.5 rounded-full ${state.dot}`} />
                            {state.label()}
                          </span>
                          <ChevronRight
                            className="h-4 w-4 shrink-0 text-ink-placeholder"
                            aria-hidden
                          />
                        </Link>
                      </li>
                    );
                  })}
                </ul>
              </QueryState>
            </Group>
            <Group title={t`Hoạt động 20 tuần`}>
              <QueryState
                isLoading={activity.isLoading}
                error={activity.error}
                onRetry={() => void activity.refetch()}
              >
                <ActivityHeatmap days={activity.data ?? []} />
              </QueryState>
            </Group>
            <Group
              title={t`Gần đây`}
              aside={
                <Link
                  to={`/users/log?u=${a.id}`}
                  className="text-[12px] font-bold normal-case tracking-normal text-brand-ink no-underline hover:underline"
                >
                  {t`Xem nhật ký`}
                </Link>
              }
            >
              <QueryState
                isLoading={events.isLoading}
                error={events.error}
                onRetry={() => void events.refetch()}
              >
                {events.data && !events.data.items.length && <Quiet>{t`Chưa có sự kiện`}</Quiet>}
                <EventRows events={events.data?.items ?? []} compact />
              </QueryState>
            </Group>
            {asking && (
              <ReasonDialog
                title={a.enabled ? t`Khoá tài khoản` : t`Mở khoá tài khoản`}
                consequence={
                  a.enabled
                    ? t`${{ account: a.displayName || a.username }} bị đăng xuất khỏi mọi thiết bị và không đăng nhập được nữa. Trại và dữ liệu của họ giữ nguyên.`
                    : t`${{ account: a.displayName || a.username }} đăng nhập lại được; phiên cũ vẫn bị huỷ.`
                }
                confirmLabel={a.enabled ? t`Khoá` : t`Mở khoá`}
                danger={a.enabled}
                pending={change.isPending}
                error={change.error}
                onClose={() => {
                  setAsking(false);
                  change.reset();
                }}
                onConfirm={(reason) =>
                  change.mutate(
                    { enabled: !a.enabled, expectedVersion: a.version, reason },
                    { onSuccess: () => setAsking(false) },
                  )
                }
              />
            )}
          </>
        )}
      </QueryState>
    </Pane>
  );
};

const AccountHead: React.FC<{ account: PlatformAccount; self: boolean; onAsk: () => void }> = ({
  account: a,
  self,
  onAsk,
}) => {
  const { t } = useLingui();
  const name = a.displayName || a.username;
  const state = accountState(a.enabled);
  return (
    <header className="flex items-center gap-4">
      <Avatar name={name} size={56} />
      <span className="flex min-w-0 flex-1 flex-col gap-1">
        <span className="flex min-w-0 items-center gap-2">
          <h1 className="m-0 truncate text-[22px] font-bold leading-7 text-ink">{name}</h1>
          {a.platformRole === 'SUPER_ADMIN' && (
            <span className="inline-flex items-center gap-1 text-[12px] font-bold text-brand-ink">
              <ShieldCheck className="h-4 w-4" aria-hidden />
              {t`Super Admin`}
            </span>
          )}
        </span>
        <span
          className={`inline-flex items-center gap-1.5 text-[13px] font-semibold ${state.text}`}
        >
          <span aria-hidden className={`h-2 w-2 rounded-full ${state.dot}`} />
          {state.label}
        </span>
      </span>
      {!self && (
        <Button variant={a.enabled ? 'danger' : 'brand'} size="compact" onClick={onAsk}>
          {a.enabled ? (
            <Lock className="h-4 w-4" aria-hidden />
          ) : (
            <LockOpen className="h-4 w-4" aria-hidden />
          )}
          {a.enabled ? t`Khoá tài khoản` : t`Mở khoá`}
        </Button>
      )}
    </header>
  );
};
