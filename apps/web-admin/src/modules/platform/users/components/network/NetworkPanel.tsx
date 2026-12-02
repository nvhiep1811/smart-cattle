import { useLingui } from '@lingui/react/macro';
import { ChevronRight, PauseCircle, PlayCircle, X } from 'lucide-react';
import React, { useState } from 'react';
import { Link } from 'react-router-dom';
import type { FarmLine, NetworkFarm, NetworkPerson, NetworkSummary } from '@/api/admin/activity';
import { Avatar } from '@/components/ui/Avatar';
import { Button } from '@/components/ui/Button';
import { QueryState } from '@/components/ui/QueryState';
import { brandHeaderClass, glassIconButtonClass, groupedListClass } from '@/components/ui/classes';
import { useDirectoryEvents, useFarmUsage } from '@/hooks/queries/admin/useActivity';
import { useChangeFarmStatus } from '@/hooks/queries/admin/useAccounts';
import { useFarm } from '@/hooks/queries/admin/useFarms';
import { formatDate, formatNumber } from '@/utils/format';
import { farmStatusLook, planText, roleLabel, seenAgo, seenThisWeek } from '../../labels';
import { EventRows } from '../EventRows';
import { ReasonDialog } from '../ReasonDialog';

const scroll =
  'min-h-0 flex-1 overflow-y-auto [scrollbar-width:none] [&::-webkit-scrollbar]:hidden';

const bytes = (n: number) =>
  n < 1024 * 1024
    ? `${formatNumber(Math.round(n / 1024))} KB`
    : n < 1024 ** 3
      ? `${new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 1 }).format(n / 1024 ** 2)} MB`
      : `${new Intl.NumberFormat('vi-VN', { maximumFractionDigits: 2 }).format(n / 1024 ** 3)} GB`;

/** The panel's green head: a title, a line under it, and a close button when something is chosen. */
const Band: React.FC<{
  title: string;
  sub?: React.ReactNode;
  onClose?: () => void;
  children?: React.ReactNode;
}> = ({ title, sub, onClose, children }) => {
  const { t } = useLingui();
  return (
    <header className={`${brandHeaderClass} flex h-20 shrink-0 items-center gap-3 px-5`}>
      <span className="flex min-w-0 flex-1 flex-col gap-0.5">
        <span className="truncate text-[18px] font-bold leading-6">{title}</span>
        {sub && <span className="truncate text-[13px] text-white/90">{sub}</span>}
      </span>
      {children}
      {onClose && (
        <button
          type="button"
          aria-label={t`Đóng`}
          onClick={onClose}
          className={glassIconButtonClass}
        >
          <X className="h-4 w-4" aria-hidden />
        </button>
      )}
    </header>
  );
};

const Title: React.FC<{ children: React.ReactNode; aside?: React.ReactNode }> = ({
  children,
  aside,
}) => (
  <h3 className="m-0 flex items-baseline justify-between px-1 pb-1.5 pt-4 text-[12px] font-bold uppercase tracking-[.08em] text-ink-muted">
    {children}
    {aside}
  </h3>
);

const Row: React.FC<{ label: string; children: React.ReactNode }> = ({ label, children }) => (
  <div className="flex min-h-11 items-center justify-between gap-4 px-4 py-2">
    <span className="shrink-0 text-[13px] text-ink-muted">{label}</span>
    <span className="min-w-0 truncate text-right text-[13.5px] font-semibold text-ink">
      {children}
    </span>
  </div>
);

/** A person on one 52px row: avatar, name, a second line, and a dot for active this week (green) or locked (red). */
const PersonRow: React.FC<{
  name: string;
  sub: string;
  enabled: boolean;
  lastSeenAt?: string | null;
  trailing?: React.ReactNode;
  /** False where the activity is unknown (the summary's lists). */
  dot?: boolean;
  onClick: () => void;
}> = ({ name, sub, enabled, lastSeenAt, trailing, dot = true, onClick }) => {
  const { t } = useLingui();
  const state = !enabled
    ? t`Đã khoá`
    : seenThisWeek(lastSeenAt)
      ? t`Có hoạt động trong 7 ngày`
      : t`Hơn 7 ngày chưa vào`;
  return (
    <button
      type="button"
      onClick={onClick}
      className="flex h-[52px] w-full cursor-pointer items-center gap-3 border-0 bg-transparent px-4 text-left hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus"
    >
      <Avatar name={name} size={32} />
      <span className="flex min-w-0 flex-1 flex-col">
        <span className="truncate text-[13.5px] font-semibold text-ink">{name}</span>
        <span className="truncate text-[12px] text-ink-muted">{sub}</span>
      </span>
      {trailing}
      {dot && (
        <span
          role="img"
          aria-label={state}
          className={`h-2 w-2 shrink-0 rounded-full ${!enabled ? 'bg-danger' : seenThisWeek(lastSeenAt) ? 'bg-success' : 'bg-line-strong'}`}
        />
      )}
    </button>
  );
};

/** A list of farms: name, owner and head count, status. */
const FarmLines: React.FC<{ farms: FarmLine[]; onFarm: (id: string) => void }> = ({
  farms,
  onFarm,
}) => {
  const { t } = useLingui();
  return (
    <div className={groupedListClass}>
      {farms.map((farm) => {
        const state = farmStatusLook(farm.status);
        const headcount = farm.members;
        return (
          <button
            key={farm.id}
            type="button"
            onClick={() => onFarm(farm.id)}
            className="flex h-[56px] w-full cursor-pointer items-center gap-3 border-0 bg-transparent px-4 text-left hover:bg-surface-sunken focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-focus"
          >
            <span className="flex min-w-0 flex-1 flex-col">
              <span className="truncate text-[13.5px] font-bold text-ink">{farm.name}</span>
              <span className="truncate text-[12px] text-ink-muted">
                {[farm.ownerName ?? t`Chưa có chủ`, t`${headcount} người`].join(' · ')}
              </span>
            </span>
            <span
              className={`inline-flex shrink-0 items-center gap-1.5 text-[12px] font-semibold ${state.text}`}
            >
              <span aria-hidden className={`h-1.5 w-1.5 rounded-full ${state.dot}`} />
              {state.label()}
            </span>
          </button>
        );
      })}
    </div>
  );
};

/** A loaded farm as a line of the lists. */
const lineOf = (farm: NetworkFarm): FarmLine => ({
  id: farm.id,
  name: farm.name,
  status: farm.status,
  countryCode: farm.countryCode,
  ownerName: farm.members.find((m) => m.role === 'FARM_OWNER')?.name ?? null,
  members: farm.members.length,
});

/** "12 · đang hiện 50" when a list is cut. */
const Count: React.FC<{ shown: number; total: number }> = ({ shown, total }) => {
  const { t } = useLingui();
  const all = formatNumber(total);
  return <span className="tabular-nums">{shown < total ? t`${shown}/${all}` : all}</span>;
};

/**
 * Nothing chosen: totals, people on several farms, farms without a province, farms abroad and accounts in no farm,
 * all at the time the replay shows.
 */
export const OverviewPanel: React.FC<{
  summary: NetworkSummary;
  onPerson: (id: string) => void;
  onFarm: (id: string) => void;
}> = ({ summary: s, onPerson, onFarm }) => {
  const { t } = useLingui();
  return (
    <>
      <header className={`${brandHeaderClass} grid h-20 shrink-0 grid-cols-3 items-center`}>
        {[
          [s.farms, t`Trại`],
          [s.people, t`Người`],
          [s.sharedCount, t`Làm nhiều trại`],
        ].map(([n, label], i) => (
          <span
            key={String(label)}
            className={`flex flex-col px-5 ${i ? 'border-l border-white/20' : ''}`}
          >
            <span className="text-[26px] font-bold leading-8 tabular-nums">
              {formatNumber(n as number)}
            </span>
            <span className="text-[12.5px] text-white/90">{label}</span>
          </span>
        ))}
      </header>
      <div className={`${scroll} px-3 pb-4`}>
        <Title aside={<Count shown={s.shared.length} total={s.sharedCount} />}>
          {t`Làm nhiều trại`}
        </Title>
        <div className={groupedListClass}>
          {s.shared.length ? (
            s.shared.map((p) => {
              const farmsCount = p.farms;
              return (
                <PersonRow
                  key={p.userId}
                  name={p.name}
                  sub={t`${farmsCount} trại cùng lúc`}
                  enabled
                  trailing={
                    <span className="shrink-0 text-[12.5px] font-bold tabular-nums text-[#c2410c] dark:text-[#fb923c]">
                      {t`${farmsCount} trại`}
                    </span>
                  }
                  dot={false}
                  onClick={() => onPerson(p.userId)}
                />
              );
            })
          ) : (
            <p className="m-0 px-4 py-3 text-[13px] text-ink-muted">{t`Chưa ai làm ở hai trại trở lên`}</p>
          )}
        </div>
        {s.noProvinceCount > 0 && (
          <>
            <Title aside={<Count shown={s.noProvince.length} total={s.noProvinceCount} />}>
              {t`Trại chưa có tỉnh`}
            </Title>
            <FarmLines farms={s.noProvince} onFarm={onFarm} />
          </>
        )}
        {s.abroadCount > 0 && (
          <>
            <Title aside={<Count shown={s.abroad.length} total={s.abroadCount} />}>
              {t`Ngoài Việt Nam`}
            </Title>
            <FarmLines farms={s.abroad} onFarm={onFarm} />
          </>
        )}
        <Title aside={<Count shown={s.unattached.length} total={s.unattachedCount} />}>
          {t`Chưa thuộc trại nào`}
        </Title>
        <div className={groupedListClass}>
          {s.unattached.length ? (
            s.unattached.map((u) => {
              const signedUp = formatDate(u.createdAt);
              return (
                <Link
                  key={u.userId}
                  to={`/users/${u.userId}`}
                  className="flex h-[52px] items-center gap-3 px-4 no-underline hover:bg-surface-sunken"
                >
                  <Avatar name={u.name} size={32} />
                  <span className="flex min-w-0 flex-1 flex-col">
                    <span className="truncate text-[13.5px] font-semibold text-ink">{u.name}</span>
                    <span className="truncate text-[12px] text-ink-muted">{t`Đăng ký ${signedUp}`}</span>
                  </span>
                  <ChevronRight className="h-4 w-4 shrink-0 text-ink-placeholder" aria-hidden />
                </Link>
              );
            })
          ) : (
            <p className="m-0 px-4 py-3 text-[13px] text-ink-muted">{t`Ai cũng đã thuộc một trại`}</p>
          )}
        </div>
      </div>
    </>
  );
};

/** One province: its farms, for when there are too many to spread on the map. */
export const ProvincePanel: React.FC<{
  name: string;
  total: number;
  farms: NetworkFarm[];
  truncated: boolean;
  loading: boolean;
  onFarm: (id: string) => void;
  onClose: () => void;
}> = ({ name, total, farms, truncated, loading, onFarm, onClose }) => {
  const { t } = useLingui();
  const people = farms.reduce((n, f) => n + f.members.length, 0);
  const farmsCount = formatNumber(total);
  return (
    <>
      <Band title={name} sub={t`${farmsCount} trại · ${people} người`} onClose={onClose} />
      <div className={`${scroll} px-3 pb-4 pt-3`}>
        {loading && !farms.length ? (
          <p className="m-0 px-1 text-[13px] text-ink-muted">{t`Đang tải`}</p>
        ) : (
          <FarmLines farms={farms.map(lineOf)} onFarm={onFarm} />
        )}
        {truncated && (
          <p className="m-0 mt-3 px-1 text-[12.5px] text-warning">{t`Đang hiện 300 trại đầu; dùng dạng thẻ để tìm.`}</p>
        )}
      </div>
    </>
  );
};

/** One person: where they work and in what role, with a link to their account. */
export const PersonPanel: React.FC<{
  person: NetworkPerson;
  onFarm: (id: string) => void;
  onClose: () => void;
}> = ({ person, onFarm, onClose }) => {
  const { t } = useLingui();
  const owns = person.places.some((p) => p.role === 'FARM_OWNER');
  const farmsCount = person.places.length;
  return (
    <>
      <Band
        title={person.name}
        sub={`${owns ? t`Chủ trại` : t`Nhân viên`} · ${t`${farmsCount} trại`} · ${seenAgo(person.lastSeenAt)}`}
        onClose={onClose}
      />
      <div className={`${scroll} px-3 pb-4`}>
        <Title>{t`Làm ở`}</Title>
        <div className={groupedListClass}>
          {person.places.map((p) => {
            const since = formatDate(p.joinedAt);
            return (
              <button
                key={p.farmId}
                type="button"
                onClick={() => onFarm(p.farmId)}
                className="flex h-[56px] w-full cursor-pointer items-center gap-3 border-0 bg-transparent px-4 text-left hover:bg-surface-sunken"
              >
                <span className="flex min-w-0 flex-1 flex-col">
                  <span className="truncate text-[13.5px] font-bold text-ink">{p.farmName}</span>
                  <span className="truncate text-[12px] text-ink-muted">
                    {[p.provinceName, t`từ ${since}`].filter(Boolean).join(' · ')}
                  </span>
                </span>
                <span className="shrink-0 text-[12.5px] font-semibold text-brand-ink">
                  {roleLabel(p.role)}
                </span>
              </button>
            );
          })}
          {!person.places.length && (
            <p className="m-0 px-4 py-3 text-[13px] text-ink-muted">{t`Không làm ở trại nào vào lúc này`}</p>
          )}
        </div>
        <Link
          to={`/users/${person.userId}`}
          className="mt-4 flex h-11 items-center justify-center rounded-[10px] bg-brand text-[14px] font-bold text-on-brand no-underline hover:bg-brand-hover"
        >
          {t`Mở hồ sơ`}
        </Link>
      </div>
    </>
  );
};

/** One farm: place, plan, people, this month's use, its log, and suspend or reopen with a reason. */
export const FarmPanel: React.FC<{
  farm: NetworkFarm;
  person?: string;
  onPerson: (id: string) => void;
  onClose: () => void;
}> = ({ farm, person, onPerson, onClose }) => {
  const { t } = useLingui();
  const usage = useFarmUsage(farm.id);
  const live = useFarm(farm.id);
  const events = useDirectoryEvents({ farmId: farm.id, size: 5 });
  const change = useChangeFarmStatus(farm.id);
  const [asking, setAsking] = useState(false);
  const state = farmStatusLook(live.data?.status ?? farm.status);
  const status = live.data?.status ?? farm.status;
  const u = usage.data;
  const active = u?.activeMembers7d ?? 0;
  const members = u?.members ?? 0;
  const name = farm.name;
  const canToggle = !!live.data && (status === 'ACTIVE' || status === 'SUSPENDED');

  return (
    <>
      <Band
        title={farm.name}
        sub={
          <span className="inline-flex items-center gap-1.5">
            <span aria-hidden className={`h-2 w-2 rounded-full ${state.dot}`} />
            {state.label()}
            {farm.provinceName ? ` · ${farm.provinceName}` : ''}
          </span>
        }
        onClose={onClose}
      />
      <div className={`${scroll} px-3 pb-4`}>
        <Title>{t`Trại`}</Title>
        <div className={groupedListClass}>
          <Row label={t`Gói`}>{planText(farm.planName, farm.planPaid)}</Row>
          <Row label={t`Lập ngày`}>{formatDate(farm.createdAt)}</Row>
          <Row label={t`Hoạt động 7 ngày`}>{u ? t`${active}/${members} người` : '—'}</Row>
        </div>

        <Title
          aside={<span className="tabular-nums">{farm.members.length}</span>}
        >{t`Người trong trại`}</Title>
        <div className={groupedListClass}>
          {farm.members.map((m) => (
            <PersonRow
              key={m.userId}
              name={m.name}
              sub={`${roleLabel(m.role)} · ${seenAgo(m.lastSeenAt)}`}
              enabled={m.enabled}
              lastSeenAt={m.lastSeenAt}
              trailing={
                m.userId === person ? (
                  <span className="shrink-0 text-[12px] font-bold text-[#c2410c] dark:text-[#fb923c]">{t`Đang chọn`}</span>
                ) : undefined
              }
              onClick={() => onPerson(m.userId)}
            />
          ))}
          {!farm.members.length && (
            <p className="m-0 px-4 py-3 text-[13px] text-ink-muted">{t`Chưa có ai`}</p>
          )}
        </div>

        <Title>{t`Sử dụng tháng này`}</Title>
        <div className={groupedListClass}>
          <QueryState
            isLoading={usage.isLoading}
            error={usage.error}
            onRetry={() => void usage.refetch()}
          >
            {u && (
              <>
                <Row label={t`Hỏi trợ lý`}>{formatNumber(u.agentUsed)}</Row>
                <Row label={t`Quét da`}>{formatNumber(u.visionUsed)}</Row>
                <Row label={t`Tệp đã lưu`}>
                  {formatNumber(u.storedFiles)} · {bytes(u.storedBytes)}
                </Row>
              </>
            )}
          </QueryState>
        </div>

        <Title
          aside={
            <Link
              to={`/users/log?f=${farm.id}`}
              className="text-[12px] font-bold normal-case tracking-normal text-brand-ink no-underline hover:underline"
            >
              {t`Xem nhật ký`}
            </Link>
          }
        >
          {t`Gần đây`}
        </Title>
        <div className={groupedListClass}>
          <QueryState
            isLoading={events.isLoading}
            error={events.error}
            onRetry={() => void events.refetch()}
          >
            {events.data && !events.data.items.length && (
              <p className="m-0 px-4 py-3 text-[13px] text-ink-muted">{t`Chưa có sự kiện`}</p>
            )}
            <EventRows events={events.data?.items ?? []} compact />
          </QueryState>
        </div>

        {canToggle && (
          <Button
            variant={status === 'ACTIVE' ? 'danger' : 'brand'}
            size="compact"
            block
            className="mt-4"
            onClick={() => setAsking(true)}
          >
            {status === 'ACTIVE' ? (
              <PauseCircle className="h-4 w-4" aria-hidden />
            ) : (
              <PlayCircle className="h-4 w-4" aria-hidden />
            )}
            {status === 'ACTIVE' ? t`Tạm ngưng trại` : t`Mở lại trại`}
          </Button>
        )}
      </div>
      {asking && live.data && (
        <ReasonDialog
          title={status === 'ACTIVE' ? t`Tạm ngưng trại` : t`Mở lại trại`}
          consequence={
            status === 'ACTIVE'
              ? t`Mọi người của ${name} bị đăng xuất khỏi trại này và không vào được cho tới khi mở lại. Dữ liệu trại giữ nguyên.`
              : t`Chủ trại và nhân viên của ${name} vào lại được trại.`
          }
          confirmLabel={status === 'ACTIVE' ? t`Tạm ngưng` : t`Mở lại`}
          danger={status === 'ACTIVE'}
          pending={change.isPending}
          error={change.error}
          onClose={() => {
            setAsking(false);
            change.reset();
          }}
          onConfirm={(reason) =>
            change.mutate(
              {
                status: status === 'ACTIVE' ? 'SUSPENDED' : 'ACTIVE',
                expectedVersion: live.data!.version,
                reason,
              },
              { onSuccess: () => setAsking(false) },
            )
          }
        />
      )}
    </>
  );
};
