import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo, useState } from 'react';
import { buttonClasses } from '@/components/ui/classes';
import { Button } from '@/components/ui/Button';
import { Link, useParams } from 'react-router-dom';
import {
  Activity,
  Cake,
  CalendarDays,
  ChevronLeft,
  ClipboardCheck,
  Clock,
  HeartHandshake,
  IdCard,
  Lock,
  LockOpen,
  LogOut,
  Mail,
  PenLine,
  Phone,
  QrCode,
  RefreshCw,
  RotateCcw,
  Smartphone,
  Syringe,
  User,
  Warehouse,
  Trophy,
} from 'lucide-react';
import type { Worker, WorkerSummary } from '@/api/tenant/workers';
import type { WorkTask } from '@/api/tenant/workTasks';
import { QueryState } from '@/components/ui/QueryState';
import { useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useAssignedTasks, useWorker, useWorkerSummary } from '@/hooks/queries/tenant/useWorkers';
import { useWorkerPoints } from '@/hooks/queries/tenant/useTaskReviews';
import { formatInboxTime } from '@/utils/format';
import { purposeLabel } from '../../barns/barnLabels';
import { PerformanceTab } from '../components/PerformanceTab';
import { Avatar, StatePill, card } from '../components/StaffBits';
import { WorkerRowMenu } from '../components/WorkerRowMenu';
import { useWorkerActions } from '../components/useWorkerActions';
import {
  EMPLOYMENT_META,
  LEAVE_META,
  barnMark,
  barnTitle,
  daysUntil,
  formatPhone,
  fullDate,
  nameOf,
  todayIso,
} from '../staffLabels';

const GENDER = {
  MALE: 'Nam',
  get FEMALE() {
    return t`Nữ`;
  },
  get OTHER() {
    return t`Khác`;
  },
} as const;

const months = (from: string) => {
  const days = -daysUntil(from);
  if (days < 0) return { value: t`Sắp vào`, unit: '' };
  if (days < 31) return { value: String(days), unit: t`ngày` };
  return { value: String(Math.floor(days / 30.4)), unit: t`tháng` };
};

const Kpi: React.FC<{ icon: React.ElementType; value: string; label: string }> = ({
  icon: Icon,
  value,
  label,
}) => (
  <div className={`${card} flex items-center gap-4 px-5 py-4`}>
    <span className="flex h-11 w-11 shrink-0 items-center justify-center rounded-xl bg-[color-mix(in_srgb,var(--color-brand)_12%,var(--color-surface))] text-brand-ink">
      <Icon className="h-5 w-5" aria-hidden />
    </span>
    <span className="flex min-w-0 flex-col">
      <span className="text-[28px] font-extrabold leading-8 tracking-[-0.02em] text-ink tabular-nums">
        {value}
      </span>
      <span className="truncate text-[13px] text-ink-muted">{label}</span>
    </span>
  </div>
);

const Panel: React.FC<{
  icon: React.ElementType;
  title: string;
  aside?: React.ReactNode;
  children: React.ReactNode;
}> = ({ icon: Icon, title, aside, children }) => (
  <section className={`${card} flex flex-col gap-3 p-5`} aria-label={title}>
    <div className="flex items-center gap-2.5">
      <Icon className="h-[18px] w-[18px] text-ink-muted" aria-hidden />
      <h2 className="m-0 flex-1 text-base font-bold tracking-[-0.01em] text-ink">{title}</h2>
      {aside}
    </div>
    {children}
  </section>
);

const InfoRow: React.FC<{
  icon: React.ElementType;
  label: string;
  value: React.ReactNode;
  mono?: boolean;
}> = ({ icon: Icon, label, value, mono }) => (
  <div className="grid grid-cols-[22px_150px_minmax(0,1fr)] items-center gap-3 border-t border-line py-3.5">
    <Icon className="h-[18px] w-[18px] text-ink-muted" aria-hidden />
    <span className="text-sm text-ink-muted">{label}</span>
    <span className={`truncate text-[15px] font-semibold text-ink ${mono ? 'font-mono' : ''}`}>
      {value}
    </span>
  </div>
);

/** Days left of a seasonal / probation contract as a small ring. */
const DaysRing: React.FC<{ start: string | null | undefined; end: string }> = ({ start, end }) => {
  const left = Math.max(0, daysUntil(end));
  const total = start ? Math.max(1, daysUntil(end) - daysUntil(start)) : left || 1;
  const ratio = Math.min(1, left / total);
  const r = 26;
  const c = 2 * Math.PI * r;
  return (
    <span className="relative flex h-16 w-16 shrink-0 items-center justify-center">
      <svg viewBox="0 0 64 64" className="absolute inset-0 -rotate-90" aria-hidden>
        <circle cx="32" cy="32" r={r} fill="none" stroke="var(--color-line)" strokeWidth="6" />
        <circle
          cx="32"
          cy="32"
          r={r}
          fill="none"
          stroke={left <= 30 ? '#c2410c' : 'var(--color-brand)'}
          strokeWidth="6"
          strokeLinecap="round"
          strokeDasharray={`${c * ratio} ${c}`}
        />
      </svg>
      <span className="flex flex-col items-center leading-none">
        <span className="text-lg font-extrabold text-ink tabular-nums">{left}</span>
        <span className="text-[10px] font-semibold text-ink-muted">
          <Trans>ngày</Trans>
        </span>
      </span>
    </span>
  );
};

const TASK_STATUS: Record<WorkTask['status'], { label: string; className: string }> = {
  PLANNED: {
    get label() {
      return t`Chưa làm`;
    },
    className: 'text-ink-muted',
  },
  IN_PROGRESS: {
    get label() {
      return t`Đang làm`;
    },
    className: 'text-[#b45309] dark:text-[#fbbf24]',
  },
  COMPLETED: { label: 'Xong', className: 'text-brand-ink' },
  CANCELLED: {
    get label() {
      return t`Đã huỷ`;
    },
    className: 'text-ink-muted line-through',
  },
};

const SOURCE_LABEL: Record<WorkTask['sourceType'], string> = {
  get STANDALONE() {
    return t`Việc giao`;
  },
  get FEEDING() {
    return t`Cho ăn`;
  },
  get CARE() {
    return t`Chăm sóc`;
  },
  get VACCINATION() {
    return t`Tiêm phòng`;
  },
};

const TasksTab: React.FC<{ worker: Worker }> = ({ worker }) => {
  const { t } = useLingui();
  const tasks = useAssignedTasks(worker.id);
  return (
    <QueryState
      isLoading={tasks.isLoading}
      error={tasks.error}
      onRetry={() => void tasks.refetch()}
      isEmpty={!!tasks.data && tasks.data.length === 0}
      empty={{ title: t`Chưa có việc`, description: t`Không có việc nào trong 14 ngày gần đây.` }}
    >
      <ul className={`${card} m-0 list-none p-0`}>
        {(tasks.data ?? []).map((t) => (
          <li
            key={t.id}
            className="grid grid-cols-[110px_minmax(0,1fr)_110px] items-center gap-4 border-b border-line px-5 py-3.5 last:border-b-0"
          >
            <span className="text-sm font-semibold text-ink tabular-nums">
              {fullDate(t.scheduledAt.slice(0, 10)).slice(0, 5)} · {t.scheduledAt.slice(11, 16)}
            </span>
            <span className="flex min-w-0 flex-col">
              <span className="truncate text-[15px] font-bold text-ink">
                {t.title ?? SOURCE_LABEL[t.sourceType]}
              </span>
              <span className="text-xs text-ink-muted">{SOURCE_LABEL[t.sourceType]}</span>
            </span>
            <span className={`text-right text-sm font-bold ${TASK_STATUS[t.status].className}`}>
              {TASK_STATUS[t.status].label}
            </span>
          </li>
        ))}
      </ul>
    </QueryState>
  );
};

/**
 * The worker's points this month (design: khẩn cấp và điểm nhân viên): one number, then every line with its day,
 * why and the work, newest first. Plus green, minus red; nothing else is coloured.
 */
const PointsPanel: React.FC<{ membershipId: string }> = ({ membershipId }) => {
  const { t } = useLingui();
  const now = new Date();
  const month = `${now.getFullYear()}-${String(now.getMonth() + 1).padStart(2, '0')}`;
  const book = useWorkerPoints(month);
  const mine = book.data?.find((m) => m.membershipId === membershipId);
  const monthNo = now.getMonth() + 1;
  const label = t`Điểm tháng ${monthNo}`;
  return (
    <Panel
      icon={Trophy}
      title={label}
      aside={
        mine && (
          <span
            className={`text-2xl font-extrabold tabular-nums ${mine.total < 0 ? 'text-danger' : 'text-ink'}`}
          >
            {mine.total > 0 ? `+${mine.total}` : mine.total}
          </span>
        )
      }
    >
      {!mine || mine.lines.length === 0 ? (
        <span className="text-sm text-ink-muted">
          <Trans>Chưa có điểm tháng này</Trans>
        </span>
      ) : (
        <ul className="m-0 flex list-none flex-col p-0">
          {mine.lines.map((l) => (
            <li
              key={l.id}
              className="grid grid-cols-[44px_minmax(0,1fr)_36px] items-center gap-3 border-t border-line py-2.5"
            >
              <span className="text-[13px] font-semibold text-ink-muted tabular-nums">
                {l.day.slice(8, 10)}/{l.day.slice(5, 7)}
              </span>
              <span className="flex min-w-0 flex-col">
                <span className="truncate text-sm font-semibold text-ink">{l.reason}</span>
                <span className="truncate text-xs text-ink-muted">
                  {l.cattleCode && !l.taskTitle.includes(l.cattleCode)
                    ? `${l.taskTitle} · ${l.cattleCode}`
                    : l.taskTitle}
                </span>
              </span>
              <span
                className={`text-right text-[15px] font-extrabold tabular-nums ${l.points < 0 ? 'text-danger' : 'text-brand-ink'}`}
              >
                {l.points > 0 ? `+${l.points}` : l.points}
              </span>
            </li>
          ))}
        </ul>
      )}
    </Panel>
  );
};

const OverviewTab: React.FC<{
  worker: Worker;
  summary: WorkerSummary | undefined;
  onEdit: () => void;
  onOffboard: () => void;
  onSignOut: () => void;
  onSyncHistory: () => void;
}> = ({ worker: w, summary, onEdit, onOffboard, onSignOut, onSyncHistory }) => {
  const { t } = useLingui();
  const overview = useBarnOverview();
  const barnInfo = useMemo(
    () => new Map((overview.data?.barns ?? []).map((b) => [b.id, b])),
    [overview.data],
  );
  const cattle = w.barns.reduce((sum, b) => sum + (barnInfo.get(b.id)?.occupancy ?? 0), 0);
  const devices = (summary?.devices ?? []).filter((d) => d.status === 'ACTIVE');
  const employment = w.employmentType ? EMPLOYMENT_META[w.employmentType] : null;
  const EmploymentIcon = employment?.icon ?? IdCard;
  const left = w.state === 'LEFT';

  return (
    <div className="grid gap-5 xl:grid-cols-[minmax(0,1fr)_380px]">
      <div className="flex min-w-0 flex-col gap-5">
        <Panel icon={User} title={t`Thông tin`}>
          <div>
            <InfoRow icon={Phone} label={t`Điện thoại`} value={formatPhone(w.phone)} />
            <InfoRow
              icon={Mail}
              label="Email"
              value={
                w.email ?? (
                  <span className="font-medium text-ink-muted">
                    <Trans>Chưa có</Trans>
                  </span>
                )
              }
            />
            <InfoRow icon={IdCard} label={t`Đăng nhập`} value={w.username} mono />
            <InfoRow
              icon={Cake}
              label={t`Ngày sinh`}
              value={
                w.birthDate || w.gender
                  ? [w.birthDate && fullDate(w.birthDate), w.gender && GENDER[w.gender]]
                      .filter(Boolean)
                      .join(' · ')
                  : '—'
              }
            />
            <InfoRow icon={CalendarDays} label={t`Vào làm`} value={fullDate(w.startDate)} />
          </div>
        </Panel>
        {!left && (
          <Panel
            icon={Warehouse}
            title={t`Chuồng phụ trách`}
            aside={
              w.barns.length > 0 && (
                <span className="text-sm font-semibold text-ink-muted tabular-nums">
                  {w.barns.length} <Trans>chuồng ·</Trans> {cattle} {t`con`}
                </span>
              )
            }
          >
            {w.barns.length === 0 ? (
              <Button
                type="button"
                onClick={onEdit}
                variant="secondary"
                size="compact"
                className="w-fit"
              >
                <PenLine className="h-4 w-4" aria-hidden />

                <Trans>Giao chuồng</Trans>
              </Button>
            ) : (
              <div className="flex flex-wrap gap-2.5">
                {w.barns.map((b) => {
                  const info = barnInfo.get(b.id);
                  return (
                    <Link
                      key={b.id}
                      to={`/app/barns/${b.id}`}
                      className="flex min-w-[160px] items-center gap-3 rounded-xl bg-surface-sunken px-3 py-2.5 no-underline hover:brightness-[0.98] focus-visible:outline-2 focus-visible:outline-focus"
                    >
                      <span className="flex h-9 min-w-9 items-center justify-center rounded-lg bg-surface px-1.5 text-sm font-extrabold text-ink">
                        {barnMark(b.name)}
                      </span>
                      <span className="flex min-w-0 flex-col">
                        <span className="truncate text-sm font-bold text-ink">
                          {purposeLabel(info?.layout.purpose) ?? barnTitle(b.name)}
                        </span>
                        <span className="text-xs text-ink-muted tabular-nums">
                          {info ? t`${{ occupancy: info.occupancy }} con` : b.name}
                        </span>
                      </span>
                    </Link>
                  );
                })}
              </div>
            )}
          </Panel>
        )}
      </div>

      <div className="flex min-w-0 flex-col gap-5">
        <PointsPanel membershipId={w.id} />
        {left ? (
          <Panel icon={LogOut} title={t`Đã nghỉ việc`}>
            <div className="flex flex-col gap-1">
              <span className="text-lg font-bold text-ink">{fullDate(w.leftOn)}</span>
              <span className="text-sm text-ink-muted">
                {w.leaveReason ? LEAVE_META[w.leaveReason].label : ''}
                {w.leaveNote ? ` · ${w.leaveNote}` : ''}
              </span>
            </div>
          </Panel>
        ) : (
          <Panel icon={EmploymentIcon} title={employment?.label ?? t`Hình thức`}>
            {w.employmentType !== 'PERMANENT' && w.endDate ? (
              <div className="flex items-center gap-4">
                <DaysRing start={w.startDate} end={w.endDate} />
                <span className="flex flex-col">
                  <span className="text-base font-bold text-ink">
                    <Trans>Đến</Trans> {fullDate(w.endDate)}
                  </span>
                  <span className="text-[13px] text-ink-muted">
                    <Trans>Từ</Trans> {fullDate(w.startDate)}
                  </span>
                </span>
              </div>
            ) : (
              <span className="text-sm text-ink-muted">
                <Trans>Từ</Trans> {fullDate(w.startDate)}
              </span>
            )}
            <div className="grid grid-cols-2 gap-2.5">
              <Button
                type="button"
                onClick={onEdit}
                variant="secondary"
                size="compact"
                className="h-10"
              >
                <CalendarDays className="h-4 w-4" aria-hidden />
                {w.employmentType !== 'PERMANENT' ? t`Gia hạn` : t`Sửa`}
              </Button>
              <Button
                type="button"
                onClick={onOffboard}
                variant="secondary"
                size="compact"
                className="h-10"
              >
                <LogOut className="h-4 w-4" aria-hidden />

                <Trans>Cho nghỉ</Trans>
              </Button>
            </div>
          </Panel>
        )}

        <Panel icon={HeartHandshake} title={t`Người thân`}>
          {w.emergency?.name || w.emergency?.phone ? (
            <div className="flex items-center gap-3">
              <span className="flex h-10 w-10 shrink-0 items-center justify-center rounded-full bg-surface-sunken text-ink-muted">
                <User className="h-5 w-5" aria-hidden />
              </span>
              <span className="flex min-w-0 flex-1 flex-col">
                <span className="truncate text-[15px] font-bold text-ink">
                  {[w.emergency.name, w.emergency.relation].filter(Boolean).join(' · ') || '—'}
                </span>
                <span className="text-sm text-ink-muted tabular-nums">
                  {formatPhone(w.emergency.phone)}
                </span>
              </span>
              {w.emergency.phone && (
                <a
                  href={`tel:${w.emergency.phone}`}
                  className={`${buttonClasses({ variant: 'secondary', size: 'compact' })} h-9 px-3 text-[13px]`}
                >
                  <Phone className="h-4 w-4" aria-hidden />

                  <Trans>Gọi</Trans>
                </a>
              )}
            </div>
          ) : (
            <span className="text-sm text-ink-muted">
              <Trans>Chưa có</Trans>
            </span>
          )}
        </Panel>

        {!left && (
          <Panel icon={Smartphone} title={t`Điện thoại đang dùng`}>
            {devices.length === 0 ? (
              <span className="text-sm text-ink-muted">
                <Trans>Chưa đăng nhập app</Trans>
              </span>
            ) : (
              <>
                {devices.map((d) => (
                  <div key={d.id} className="flex items-center gap-3">
                    <span className="relative flex h-10 w-10 shrink-0 items-center justify-center rounded-xl bg-surface-sunken text-ink">
                      <Smartphone className="h-5 w-5" aria-hidden />
                      <span className="absolute -right-0.5 -top-0.5 h-2.5 w-2.5 rounded-full border-2 border-surface bg-brand" />
                    </span>
                    <span className="flex min-w-0 flex-col">
                      <span className="text-[15px] font-bold text-ink">
                        {d.platform === 'IOS' ? 'iPhone' : 'Android'} ·{' '}
                        {t`Phiên bản ${{ appVersion: d.appVersion }}`}
                      </span>
                      <span className="inline-flex items-center gap-1.5 text-[13px] text-ink-muted">
                        <RefreshCw className="h-3.5 w-3.5" aria-hidden />
                        {d.lastSyncAt
                          ? t`Cập nhật ${{ lastSync: formatInboxTime(d.lastSyncAt) }}`
                          : t`Chưa cập nhật`}
                      </span>
                    </span>
                  </div>
                ))}
              </>
            )}
            <div className="flex flex-col gap-2">
              <Button
                type="button"
                onClick={onSyncHistory}
                variant="secondary"
                size="compact"
                className="w-full"
              >
                <Clock className="h-4 w-4" aria-hidden />
                <Trans>Xem lịch sử cập nhật</Trans>
              </Button>
              {devices.length > 0 && (
                <Button
                  type="button"
                  onClick={onSignOut}
                  variant="secondary"
                  size="compact"
                  className="w-full"
                >
                  <LogOut className="h-4 w-4" aria-hidden />
                  <Trans>Đăng xuất khỏi điện thoại</Trans>
                </Button>
              )}
            </div>
          </Panel>
        )}
      </div>
    </div>
  );
};

/** One worker: who they are, what they did this week, their barns, contract, family contact and phone. */
export const StaffProfilePage: React.FC = () => {
  const { t } = useLingui();
  const { workerId = '' } = useParams();
  const worker = useWorker(workerId);
  const summary = useWorkerSummary(workerId);
  const actions = useWorkerActions();
  const [tab, setTab] = useState<'overview' | 'tasks' | 'performance'>('overview');
  const w = worker.data;

  return (
    <section
      aria-label={t`Hồ sơ nhân viên`}
      className="flex h-full min-h-0 flex-col gap-5 overflow-y-auto bg-ground px-4 pb-8 pt-5 sm:px-8"
    >
      <Link
        to="/app/staff"
        className="inline-flex w-fit items-center gap-1 text-sm font-bold text-ink-muted no-underline hover:text-ink focus-visible:outline-2 focus-visible:outline-focus"
      >
        <ChevronLeft className="h-4 w-4" aria-hidden />

        <Trans>Nhân viên</Trans>
      </Link>
      <QueryState
        isLoading={worker.isLoading}
        error={worker.error}
        onRetry={() => void worker.refetch()}
      >
        {w && (
          <>
            <div className={`${card} flex flex-wrap items-center gap-5 px-6 py-5`}>
              <Avatar name={nameOf(w)} size={76} muted={w.state === 'LEFT'} />
              <div className="flex min-w-0 flex-1 flex-col gap-2.5">
                <h1 className="m-0 truncate text-[28px] font-extrabold leading-[34px] tracking-[-0.025em] text-ink">
                  {nameOf(w)}
                </h1>
                <div className="flex flex-wrap items-center gap-2">
                  <StatePill state={w.state} big />
                  {w.employmentType && (
                    <span className="inline-flex h-[30px] items-center gap-1.5 rounded-lg bg-surface-sunken px-2.5 text-[13px] font-bold text-ink">
                      {React.createElement(EMPLOYMENT_META[w.employmentType].icon, {
                        className: 'h-4 w-4',
                        'aria-hidden': true,
                      })}
                      {EMPLOYMENT_META[w.employmentType].label}
                    </span>
                  )}
                  {w.employeeCode && (
                    <span className="inline-flex h-[30px] items-center rounded-lg bg-surface-sunken px-2.5 font-mono text-[13px] font-bold text-ink-muted">
                      {w.employeeCode}
                    </span>
                  )}
                </div>
              </div>
              <div className="flex flex-wrap items-center gap-2.5">
                {w.state === 'LEFT' ? (
                  <Button
                    type="button"
                    onClick={() => actions.open('rehire', w)}
                    variant="brand"
                    size="compact"
                  >
                    <RotateCcw className="h-[18px] w-[18px]" aria-hidden />

                    <Trans>Mời làm việc lại</Trans>
                  </Button>
                ) : w.state === 'INVITED' || w.state === 'INVITE_EXPIRED' ? (
                  <Button
                    type="button"
                    onClick={() => actions.open('activate', w)}
                    variant="brand"
                    size="compact"
                  >
                    <QrCode className="h-[18px] w-[18px]" aria-hidden />

                    <Trans>Mã kích hoạt</Trans>
                  </Button>
                ) : (
                  w.phone && (
                    <a
                      href={`tel:${w.phone}`}
                      className={buttonClasses({ variant: 'brand', size: 'compact' })}
                    >
                      <Phone className="h-[18px] w-[18px]" aria-hidden />

                      <Trans>Gọi</Trans>
                    </a>
                  )
                )}
                <Button
                  type="button"
                  onClick={() => actions.open('edit', w)}
                  variant="secondary"
                  size="compact"
                >
                  <PenLine className="h-[18px] w-[18px]" aria-hidden />

                  <Trans>Sửa</Trans>
                </Button>
                {w.state === 'ACTIVE' && (
                  <Button
                    type="button"
                    onClick={() => actions.open('suspend', w)}
                    variant="secondary"
                    size="compact"
                  >
                    <Lock className="h-[18px] w-[18px]" aria-hidden />

                    <Trans>Tạm khoá</Trans>
                  </Button>
                )}
                {w.state === 'SUSPENDED' && (
                  <Button
                    type="button"
                    onClick={() => actions.open('restore', w)}
                    variant="secondary"
                    size="compact"
                  >
                    <LockOpen className="h-[18px] w-[18px]" aria-hidden />

                    <Trans>Mở khoá</Trans>
                  </Button>
                )}
                <WorkerRowMenu label={t`Thao tác khác`} items={actions.menu(w)} />
              </div>
            </div>

            <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-4">
              <Kpi
                icon={ClipboardCheck}
                value={
                  summary.data
                    ? `${summary.data.tasksCompleted}/${summary.data.tasksAssigned}`
                    : '—'
                }
                label={t`Việc xong · 7 ngày`}
              />
              <Kpi
                icon={Activity}
                value={summary.data ? String(summary.data.healthRecords) : '—'}
                label={t`Ca bệnh đã ghi · 7 ngày`}
              />
              <Kpi
                icon={Syringe}
                value={summary.data ? String(summary.data.vaccinations) : '—'}
                label={t`Bò đã tiêm · 7 ngày`}
              />
              {(() => {
                const since = w.startDate ?? todayIso();
                const m = months(since);
                return (
                  <Kpi
                    icon={CalendarDays}
                    value={`${m.value}${m.unit ? ` ${m.unit}` : ''}`}
                    label={t`Làm việc từ ${{ since: fullDate(since) }}`}
                  />
                );
              })()}
            </div>

            <div role="tablist" aria-label={t`Hồ sơ`} className="flex gap-7 border-b border-line">
              {(
                [
                  ['overview', t`Tổng quan`],
                  ['tasks', t`Việc được giao`],
                  ['performance', t`Hiệu suất`],
                ] as const
              ).map(([key, label]) => (
                <button
                  key={key}
                  type="button"
                  role="tab"
                  aria-selected={tab === key}
                  onClick={() => setTab(key)}
                  className={`-mb-px cursor-pointer border-b-2 pb-3 text-[15px] font-bold transition-colors focus-visible:outline-2 focus-visible:outline-focus ${
                    tab === key
                      ? 'border-brand text-ink'
                      : 'border-transparent text-ink-muted hover:text-ink'
                  }`}
                >
                  {label}
                </button>
              ))}
            </div>

            {tab === 'overview' ? (
              <OverviewTab
                worker={w}
                summary={summary.data}
                onEdit={() => actions.open('edit', w)}
                onOffboard={() => actions.open('offboard', w)}
                onSignOut={() => actions.open('signout', w)}
                onSyncHistory={() => actions.open('syncHistory', w)}
              />
            ) : tab === 'tasks' ? (
              <TasksTab worker={w} />
            ) : (
              <PerformanceTab membershipId={w.id} />
            )}
          </>
        )}
      </QueryState>
      {actions.node}
    </section>
  );
};
