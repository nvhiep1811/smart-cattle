import { useLingui } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo } from 'react';
import {
  Briefcase,
  CalendarClock,
  ChevronRight,
  CircleCheck,
  ClipboardList,
  ExternalLink,
  Hourglass,
  Leaf,
  Lock,
  LockOpen,
  LogOut,
  Mail,
  PenLine,
  Phone,
  QrCode,
  RefreshCw,
  RefreshCwOff,
  RotateCcw,
  KeyRound,
  Smartphone,
  Trophy,
  Warehouse,
} from 'lucide-react';
import { Link } from 'react-router-dom';
import type { Worker } from '@/api/tenant/workers';
import type { WorkTask } from '@/api/tenant/workTasks';
import { brandHeaderClass, glassIconButtonClass } from '@/components/ui/classes';
import { ActionFooter } from '@/components/ui/ActionFooter';
import { ActionIcon, IosSection, actionRowClass } from '@/components/ui/IosPanel';
import { useBarnHerd, useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useAssignedTasks, useWorkerSummary } from '@/hooks/queries/tenant/useWorkers';
import { formatInboxTime } from '@/utils/format';
import {
  EMPLOYMENT_META,
  LEAVE_META,
  STALE_SYNC_DAYS,
  STATE_META,
  daysSinceSync,
  daysUntil,
  formatPhone,
  fullDate,
  initials,
  nameOf,
  todayIso,
} from '../staffLabels';
import type { WorkerAction } from './useWorkerActions';
import { lotBarnIds } from '@/api/tenant/herd';

const hhmm = (at: string) => at.slice(11, 16);
const minutesOf = (t: WorkTask) => {
  const from = Date.parse(t.plannedStartsAt ?? t.scheduledAt);
  const to = Date.parse(t.plannedEndsAt ?? t.dueAt ?? t.scheduledAt);
  return Math.max(0, Math.round((to - from) / 60_000));
};
const duration = (m: number) => {
  const hours = Math.floor(m / 60);
  const mins = m % 60;
  return m < 60 ? t`${m} phút` : mins ? t`${hours} giờ ${mins}` : t`${hours} giờ`;
};

/** One fact of the panel: a coloured icon tile, a label, the value and an optional line under it. */
const Fact: React.FC<{
  icon: React.ElementType;
  color: string;
  label: string;
  value: React.ReactNode;
  sub?: React.ReactNode;
  tone?: string;
  href?: string;
  onClick?: () => void;
}> = ({ icon: Icon, color, label, value, sub, tone = 'text-ink', href, onClick }) => {
  const body = (
    <>
      <ActionIcon color={color}>
        <Icon className="h-4 w-4" />
      </ActionIcon>
      <span className="flex min-w-0 flex-1 flex-col text-left">
        <span className="text-[13px] text-ink-muted">{label}</span>
        <span className={`truncate text-[15px] font-semibold ${tone}`}>{value}</span>
        {sub && <span className="truncate text-[12.5px] text-ink-muted">{sub}</span>}
      </span>
    </>
  );
  if (href) {
    return (
      <a href={href} className={`${actionRowClass} justify-start! gap-3 py-2.5`}>
        {body}
        <ChevronRight className="h-4 w-4 shrink-0 text-ink-muted/70" aria-hidden />
      </a>
    );
  }
  if (onClick) {
    return (
      <button
        type="button"
        onClick={onClick}
        className={`${actionRowClass} w-full cursor-pointer justify-start! gap-3 py-2.5`}
      >
        {body}
        <ChevronRight className="h-4 w-4 shrink-0 text-ink-placeholder" aria-hidden />
      </button>
    );
  }
  return <div className="flex min-h-[50px] items-center gap-3 px-4 py-2.5">{body}</div>;
};

/**
 * The right panel of "Nhân viên": the person on the green head (avatar in the middle, name, code and state),
 * the facts that matter for their state, then the chain of what the owner can do next.
 */
export const WorkerPanel: React.FC<{
  worker: Worker;
  notice: string | null;
  onAction: (action: WorkerAction) => void;
}> = ({ worker: w, notice, onAction }) => {
  const { t } = useLingui();
  const summary = useWorkerSummary(w.id);
  const tasks = useAssignedTasks(w.state === 'ACTIVE' ? w.id : '');
  const overview = useBarnOverview();
  const herd = useBarnHerd();
  const meta = STATE_META[w.state];
  const name = nameOf(w);

  const today = useMemo(() => {
    const day = todayIso();
    const list = (tasks.data ?? [])
      .filter((t) => t.scheduledAt.startsWith(day) && t.status !== 'CANCELLED')
      .sort((a, b) => a.scheduledAt.localeCompare(b.scheduledAt));
    const now = new Date().toTimeString().slice(0, 5);
    return {
      list,
      done: list.filter((t) => t.status === 'COMPLETED').length,
      minutes: list.reduce((n, t) => n + minutesOf(t), 0),
      next: list.find((t) => t.status !== 'COMPLETED' && hhmm(t.scheduledAt) >= now),
    };
  }, [tasks.data]);

  const barns = w.barns.map((b) => {
    const info = overview.data?.barns.find((x) => x.id === b.id);
    const lot = herd.data?.lots.find((l) => l.status === 'ACTIVE' && lotBarnIds(l).includes(b.id));
    return {
      id: b.id,
      name: b.name,
      sub: [info ? t`${{ occupancy: info.occupancy }} con` : null, lot?.name]
        .filter(Boolean)
        .join(' · '),
    };
  });

  const employment = w.employmentType ? EMPLOYMENT_META[w.employmentType] : null;
  const left = w.endDate && w.employmentType !== 'PERMANENT' ? daysUntil(w.endDate) : null;
  const sync = daysSinceSync(w);
  const devices = (summary.data?.devices ?? []).filter((d) => d.status === 'ACTIVE').length;
  const pending = w.state === 'INVITED' || w.state === 'INVITE_EXPIRED';

  return (
    <>
      {/* Signature brand green head: the person in the middle, with the full profile one tap away. */}
      <header
        className={`relative flex shrink-0 flex-col items-center gap-2 px-5 pb-5 pt-6 text-center ${brandHeaderClass}`}
      >
        <Link
          to={`/app/staff/${w.id}`}
          aria-label={t`Hồ sơ đầy đủ của ${name}`}
          title={t`Hồ sơ đầy đủ`}
          className={`${glassIconButtonClass} absolute right-4 top-4`}
        >
          <ExternalLink className="h-4 w-4" aria-hidden />
        </Link>
        <span
          aria-hidden
          className={`flex h-[76px] w-[76px] items-center justify-center rounded-full text-[27px] font-black tracking-[-0.02em] ring-[3px] ring-white/35 ${
            w.state === 'LEFT' ? 'bg-white/12 text-white/70' : 'bg-white text-brand-ink'
          }`}
        >
          {initials(name)}
        </span>
        <strong className="max-w-full truncate text-xl font-extrabold leading-6">{name}</strong>
        <span className="flex items-center gap-2 text-[13px] text-white/80">
          <span className="font-mono font-semibold">{w.employeeCode ?? '—'}</span>
          <span
            className={`inline-flex h-6 items-center gap-1.5 rounded-full bg-white/16 px-2.5 text-xs font-bold text-white ring-1 ring-inset ring-white/25`}
          >
            <meta.icon className="h-3.5 w-3.5" strokeWidth={2.4} aria-hidden />
            {meta.label}
          </span>
        </span>
      </header>

      <div className="flex min-h-0 flex-1 flex-col gap-5 overflow-y-auto px-4 pb-5 pt-4">
        {notice && (
          <p
            role="status"
            className="m-0 flex items-center gap-2 rounded-xl bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))] px-4 py-3 text-sm font-semibold text-brand-ink"
          >
            <CircleCheck className="h-4 w-4 shrink-0" aria-hidden />
            {notice}
          </p>
        )}

        <IosSection title={t`Thông tin`}>
          {w.phone && w.state !== 'LEFT' ? (
            <Fact
              icon={Phone}
              color="#16a34a"
              label={t`Điện thoại`}
              value={formatPhone(w.phone)}
              sub={w.email ?? undefined}
              href={`tel:${w.phone}`}
            />
          ) : (
            <Fact
              icon={Phone}
              color="#94a3b8"
              label={t`Điện thoại`}
              value={w.phone ? formatPhone(w.phone) : t`Chưa có số`}
              sub={w.email ?? undefined}
              tone="text-ink-muted"
            />
          )}

          {w.state === 'ACTIVE' && (
            <Fact
              icon={ClipboardList}
              color="#2563eb"
              label={t`Hôm nay`}
              value={
                tasks.isLoading
                  ? '…'
                  : today.list.length
                    ? t`${{ done: today.done }}/${{ total: today.list.length }} việc xong · ${{ duration: duration(today.minutes) }}`
                    : t`Chưa có việc`
              }
              sub={
                today.next
                  ? t`Tiếp theo ${{ nextTime: hhmm(today.next.scheduledAt) }}` +
                    ` · ${today.next.title ?? t`Việc theo lịch`}`
                  : undefined
              }
            />
          )}

          {w.state !== 'LEFT' &&
            (barns.length ? (
              barns.map((b) => (
                <Fact
                  key={b.id}
                  icon={Warehouse}
                  color="#b45309"
                  label={t`Chuồng phụ trách`}
                  value={b.name}
                  sub={b.sub || undefined}
                />
              ))
            ) : (
              <Fact
                icon={Warehouse}
                color="#94a3b8"
                label={t`Chuồng phụ trách`}
                value={t`Chưa giao chuồng`}
                sub={t`Không được gợi ý việc theo lịch lô`}
                tone="text-[#c2410c] dark:text-[#fdba74]"
              />
            ))}

          {employment && w.state !== 'LEFT' && (
            <Fact
              icon={w.employmentType === 'SEASONAL' ? Leaf : Briefcase}
              color="#7c3aed"
              label={t`Hợp đồng`}
              value={`${employment.label}${w.startDate ? t` · từ ${{ startDate: fullDate(w.startDate) }}` : ''}`}
              sub={
                left != null
                  ? left < 0
                    ? t`Đã hết hạn ${{ endDate: fullDate(w.endDate) }}`
                    : t`Còn ${left} ngày · đến ${{ endDate: fullDate(w.endDate) }}`
                  : undefined
              }
              tone={left != null && left <= 30 ? 'text-[#c2410c] dark:text-[#fdba74]' : 'text-ink'}
            />
          )}

          {pending && (
            <Fact
              icon={w.state === 'INVITED' ? Mail : Hourglass}
              color={w.state === 'INVITED' ? '#b45309' : '#be123c'}
              label={t`Kích hoạt`}
              value={w.state === 'INVITED' ? t`Chờ nhân viên đặt mật khẩu` : t`Lời mời đã hết hạn`}
              sub={
                w.invitation?.expiresAt
                  ? w.state === 'INVITED'
                    ? t`Hết hạn ${{ expiresAt: formatInboxTime(w.invitation.expiresAt) }}`
                    : t`Hết hạn lúc ${{ expiresAt: formatInboxTime(w.invitation.expiresAt) }}`
                  : t`Tạo mã kích hoạt để nhân viên vào app`
              }
            />
          )}

          {(w.state === 'ACTIVE' || w.state === 'SUSPENDED') && (
            <Fact
              icon={sync != null && sync >= STALE_SYNC_DAYS ? RefreshCwOff : RefreshCw}
              color={sync != null && sync >= STALE_SYNC_DAYS ? '#c2410c' : '#0891b2'}
              label={t`Cập nhật máy`}
              value={
                w.lastSyncAt
                  ? sync != null && sync >= STALE_SYNC_DAYS
                    ? t`Chưa cập nhật ${sync} ngày`
                    : t`Cập nhật ${{ lastSync: formatInboxTime(w.lastSyncAt) }}`
                  : t`Chưa cập nhật lần nào`
              }
              sub={
                devices
                  ? t`${devices} điện thoại đang kết nối · Xem lịch sử`
                  : t`Bấm để xem lịch sử cập nhật`
              }
              onClick={() => onAction('syncHistory')}
            />
          )}

          {w.state === 'LEFT' && (
            <Fact
              icon={LogOut}
              color="#71717a"
              label={t`Đã nghỉ việc`}
              value={`${w.leaveReason ? LEAVE_META[w.leaveReason].label : t`Nghỉ việc`}${w.leftOn ? ` · ${fullDate(w.leftOn)}` : ''}`}
              sub={w.leaveNote ?? undefined}
            />
          )}

          {summary.data && summary.data.tasksAssigned > 0 && (
            <Fact
              icon={Trophy}
              color="#ca8a04"
              label={t`Đã làm`}
              value={t`${{ completed: summary.data.tasksCompleted }}/${{ assigned: summary.data.tasksAssigned }} việc hoàn thành`}
              sub={t`${{ healthRecords: summary.data.healthRecords }} lần ghi sức khoẻ · ${{ vaccinations: summary.data.vaccinations }} mũi tiêm`}
            />
          )}
        </IosSection>
      </div>

      {/* Thao tác: pinned under the body, opening upward. */}
      <ActionFooter
        actions={[
          ...(pending
            ? [
                {
                  key: 'activate',
                  icon: QrCode,
                  color: 'var(--color-brand)',
                  label: w.state === 'INVITED' ? t`Mã kích hoạt` : t`Tạo mã kích hoạt mới`,
                  onSelect: () => onAction('activate'),
                },
              ]
            : []),
          ...(w.state === 'ACTIVE'
            ? [
                {
                  key: 'tasks',
                  icon: CalendarClock,
                  color: 'var(--color-brand)',
                  label: t`Giao việc hôm nay`,
                  to: '/app/tasks',
                },
              ]
            : []),
          ...(w.state === 'SUSPENDED'
            ? [
                {
                  key: 'restore',
                  icon: LockOpen,
                  color: 'var(--color-brand)',
                  label: t`Mở khoá`,
                  onSelect: () => onAction('restore'),
                },
              ]
            : []),
          ...(w.state === 'LEFT'
            ? [
                {
                  key: 'rehire',
                  icon: RotateCcw,
                  color: 'var(--color-brand)',
                  label: t`Mời làm việc lại`,
                  onSelect: () => onAction('rehire'),
                },
              ]
            : []),
          ...(w.state !== 'LEFT'
            ? [
                {
                  key: 'edit',
                  icon: PenLine,
                  color: '#2563eb',
                  label: t`Sửa thông tin và chuồng`,
                  onSelect: () => onAction('edit'),
                },
              ]
            : []),
          ...(w.state === 'ACTIVE'
            ? [
                {
                  key: 'reset',
                  icon: KeyRound,
                  color: '#d97706',
                  label: t`Mã đặt lại mật khẩu`,
                  onSelect: () => onAction('resetPassword'),
                },
                ...(devices > 0
                  ? [
                      {
                        key: 'signout',
                        icon: Smartphone,
                        color: '#0891b2',
                        label: t`Đăng xuất điện thoại`,
                        onSelect: () => onAction('signout'),
                      },
                    ]
                  : []),
                {
                  key: 'suspend',
                  icon: Lock,
                  color: '#475569',
                  label: t`Tạm khoá`,
                  onSelect: () => onAction('suspend'),
                },
              ]
            : []),
          ...(w.state !== 'LEFT'
            ? [
                {
                  key: 'offboard',
                  icon: LogOut,
                  color: '#d70015',
                  label: t`Cho nghỉ việc`,
                  danger: true,
                  onSelect: () => onAction('offboard'),
                },
              ]
            : []),
        ]}
      />
    </>
  );
};
