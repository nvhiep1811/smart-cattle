import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useMemo, useState } from 'react';
import { ClipboardCheck, Layers } from 'lucide-react';
import { useSearchParams } from 'react-router-dom';
import type { ReviewItem, ReviewState } from '@/api/tenant/taskAcceptance';
import { BoardLayout } from '@/components/ui/BoardLayout';
import { EmptyState } from '@/components/ui/EmptyState';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { GlassToolbar } from '@/components/ui/GlassToolbar';
import { GroupedListbox } from '@/components/ui/GroupedListbox';
import { SegmentedTabs } from '@/components/ui/SegmentedTabs';
import { useReviews } from '@/hooks/queries/tenant/useTaskReviews';
import { useTaskTypes } from '@/hooks/queries/tenant/useTaskPlan';
import { useFarmSession } from '@/hooks/useFarmSession';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { Avatar } from '@/modules/tenant/staff/components/StaffBits';
import { REVIEW_LABEL, TYPE_ICON, typeLook } from '@/modules/tenant/tasks/taskLabels';
import { ReviewPanel } from '../components/ReviewPanel';
import { localNow, waited, whenOf } from '../reviewLabels';

// Design: "SmartCattle Cổng trang trại" · Duyệt kết quả (FieldReview + TaskReview), built like the other boards: a glass
// toolbar (find, group, which queue), the queue grouped by task group on the left, the picked task on the right with
// what was handed in and Đạt / Cần làm lại.

const TABS: { state: ReviewState; label: string; title: string }[] = [
  {
    state: 'SUBMITTED',
    get label() {
      return t`Chờ duyệt`;
    },
    get title() {
      return t`Chờ duyệt`;
    },
  },
  {
    state: 'RETURNED',
    get label() {
      return t`Đã trả lại`;
    },
    get title() {
      return t`Đã trả lại`;
    },
  },
  {
    state: 'ACCEPTED',
    get label() {
      return t`Đã duyệt`;
    },
    get title() {
      return t`Đã duyệt`;
    },
  },
];
const GRID = 'md:grid-cols-[minmax(220px,1.6fr)_minmax(150px,1fr)_96px_88px_118px]';
const LEVEL_TONE: Record<string, string> = {
  auto: 'text-ink-muted',
  light: 'text-ink-muted',
  verify: 'text-[#1d4ed8] dark:text-[#93c5fd]',
  strict: 'text-danger',
};

export const ApprovalCenterPage: React.FC = () => {
  const { t } = useLingui();
  const { role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const [params, setParams] = useSearchParams();
  const [tab, setTab] = useState<ReviewState>('SUBMITTED');
  const [query, setQuery] = useState('');
  const [group, setGroup] = useState('ALL');
  const catalog = useTaskTypes();
  const submitted = useReviews('SUBMITTED', owner);
  const returned = useReviews('RETURNED', owner);
  const accepted = useReviews('ACCEPTED', owner && tab === 'ACCEPTED');
  const current = tab === 'SUBMITTED' ? submitted : tab === 'RETURNED' ? returned : accepted;
  const { today, now } = localNow(current.dataUpdatedAt);

  const groupByType = useMemo(
    () => new Map((catalog.data?.types ?? []).map((t) => [t.key, t.group] as const)),
    [catalog.data],
  );
  const groupOf = (i: ReviewItem) => groupByType.get(i.spec.taskType) ?? 'other';
  const all = useMemo(() => current.data ?? [], [current.data]);
  const shown = useMemo(() => {
    const q = query.trim().toLocaleLowerCase('vi');
    return all.filter(
      (i) =>
        (group === 'ALL' || (groupByType.get(i.spec.taskType) ?? 'other') === group) &&
        (!q || `${i.title ?? ''} ${i.assigneeName ?? ''}`.toLocaleLowerCase('vi').includes(q)),
    );
  }, [all, query, group, groupByType]);
  const groups = (catalog.data?.groups ?? []).map((g) => ({
    ...g,
    rows: shown.filter((i) => groupOf(i) === g.key),
  }));
  const ordered = groups.flatMap((g) => g.rows);

  const picked = ordered.find((i) => i.workTaskId === params.get('id')) ?? ordered[0];
  const at = picked ? ordered.indexOf(picked) : -1;
  const pick = (i: ReviewItem | undefined) =>
    setParams(i ? { id: i.workTaskId } : {}, { replace: true });

  if (!owner) {
    return (
      <div className="flex h-full items-center justify-center bg-ground p-8">
        <EmptyState
          icon={<ClipboardCheck className="h-6 w-6" />}
          title={t`Chỉ chủ trại duyệt kết quả`}
          description={t`Kết quả bạn nộp hiện trong app hiện trường.`}
        />
      </div>
    );
  }

  const oldest = tab === 'SUBMITTED' && all[0] ? waited(all[0], now).text : null;
  const sub =
    tab === 'SUBMITTED'
      ? all.length
        ? t`Cũ nhất chờ ${oldest}`
        : t`Không còn việc chờ bạn`
      : tab === 'RETURNED'
        ? t`Chờ nhân viên làm lại`
        : t`50 việc gần nhất`;

  return (
    <BoardLayout
      title={t`Duyệt kết quả`}
      toolbar={
        <GlassToolbar
          label={t`Công cụ duyệt`}
          query={query}
          onQuery={setQuery}
          searchLabel={t`Tìm việc, người làm`}
          hidden={false}
          stuck={false}
          onReveal={() => undefined}
          filter={
            <FilterMenu
              variant="glass"
              label={t`Lọc nhóm việc`}
              value={group}
              allKey="ALL"
              onChange={setGroup}
              options={[
                { key: 'ALL', label: t`Mọi nhóm`, icon: Layers, count: all.length },
                ...(catalog.data?.groups ?? []).map((g) => ({
                  key: g.key,
                  label: g.name,
                  swatch: g.color,
                  count: all.filter((i) => groupOf(i) === g.key).length,
                })),
              ]}
            />
          }
          actions={
            <SegmentedTabs
              label={t`Hàng chờ`}
              value={tab}
              onChange={(t) => {
                setTab(t);
                setParams({}, { replace: true });
              }}
              tabs={TABS.map((t) => ({
                key: t.state,
                label: t.label,
                count:
                  t.state === 'SUBMITTED'
                    ? submitted.data?.length
                    : t.state === 'RETURNED'
                      ? returned.data?.length
                      : undefined,
                alert: t.state === 'SUBMITTED',
              }))}
            />
          }
        />
      }
      isLoading={current.isLoading}
      error={current.error}
      onRetry={() => void current.refetch()}
      listLabel={t`Hàng chờ duyệt`}
      list={
        <>
          <CarePanelHeader
            tile={<span className="text-[17px] tabular-nums">{shown.length}</span>}
            title={TABS.find((t) => t.state === tab)?.title ?? ''}
            sub={sub}
          />
          <GroupedListbox
            groups={groups.map((g) => ({
              key: g.key,
              name: g.name,
              color: g.color,
              items: g.rows,
            }))}
            columns={[
              t`Việc`,
              t`Người làm`,
              tab === 'RETURNED' ? t`Trả lúc` : t`Nộp lúc`,
              tab === 'SUBMITTED' ? t`Chờ` : tab === 'RETURNED' ? t`Hạn` : t`Kết quả`,
              t`Mức duyệt`,
            ]}
            grid={GRID}
            getKey={(i) => i.workTaskId}
            selectedKey={picked?.workTaskId}
            onPick={pick}
            empty={
              <EmptyState
                icon={<ClipboardCheck className="h-6 w-6" />}
                title={tab === 'SUBMITTED' ? t`Đã duyệt hết` : t`Không có việc nào`}
                description={
                  tab === 'SUBMITTED'
                    ? t`Khi nhân viên nộp kết quả, việc hiện ở đây và trên chuông.`
                    : t`Danh sách trống với bộ lọc hiện tại.`
                }
              />
            }
            renderRow={(i) => {
              const look = typeLook(catalog.data, i.spec.taskType);
              const Icon = TYPE_ICON[i.spec.taskType] ?? ClipboardCheck;
              const wait = waited(i, now);
              const r = i.spec.review;
              return (
                <>
                  <span className="flex min-w-0 items-center gap-3">
                    <span
                      className="inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px]"
                      style={{
                        color: look.color,
                        background: `color-mix(in srgb, ${look.color} 13%, var(--color-surface))`,
                      }}
                    >
                      <Icon className="h-[18px] w-[18px]" aria-hidden />
                    </span>
                    <span className="flex min-w-0 flex-col">
                      <span className="flex min-w-0 items-center gap-2">
                        <span className="truncate text-[15px] font-bold text-ink">
                          {i.title ?? look.name}
                        </span>
                        {i.suspect && (
                          <span className="shrink-0 rounded-md bg-danger/10 px-1.5 py-0.5 text-[11.5px] font-bold text-danger">
                            <Trans>Nghi vấn</Trans>
                          </span>
                        )}
                      </span>
                      <span className="truncate text-[12.5px] text-ink-muted">
                        {look.name} · {i.spec.requiredDone}/{i.spec.requiredTotal}{' '}
                        <Trans>bằng chứng</Trans>
                      </span>
                    </span>
                  </span>
                  <span className="hidden min-w-0 items-center gap-2 md:flex">
                    <Avatar name={i.assigneeName ?? '?'} size={28} />
                    <span className="truncate text-[14px] text-ink">{i.assigneeName ?? '—'}</span>
                  </span>
                  <span className="hidden text-[14px] text-ink tabular-nums md:block">
                    {tab === 'RETURNED' && r.decidedAt
                      ? new Date(r.decidedAt).toTimeString().slice(0, 5)
                      : whenOf(r.handedInAt, today)}
                  </span>
                  <span
                    className={`text-[14px] tabular-nums ${tab === 'SUBMITTED' ? wait.tone : 'text-ink'}`}
                  >
                    {tab === 'SUBMITTED'
                      ? wait.text
                      : tab === 'RETURNED'
                        ? whenOf(r.redoDueAt, today)
                        : r.decision === 'ACCEPT_ANYWAY'
                          ? t`Vẫn đạt`
                          : r.decision === 'ACCEPT'
                            ? t`Đạt`
                            : t`Tự qua`}
                  </span>
                  <span
                    className={`hidden text-[13px] font-semibold md:block ${LEVEL_TONE[i.spec.reviewLevel]}`}
                  >
                    {REVIEW_LABEL[i.spec.reviewLevel]}
                  </span>
                </>
              );
            }}
          />
        </>
      }
      asideLabel={t`Chi tiết kết quả`}
      aside={
        picked ? (
          <ReviewPanel
            key={picked.workTaskId}
            item={picked}
            catalog={catalog.data}
            position={`${at + 1}/${ordered.length}`}
            today={today}
            onPrev={at > 0 ? () => pick(ordered[at - 1]) : undefined}
            onNext={at < ordered.length - 1 ? () => pick(ordered[at + 1]) : undefined}
            onDecided={() => pick(ordered[at + 1] ?? ordered[at - 1])}
          />
        ) : (
          <div className="flex flex-1 items-center justify-center p-8">
            <EmptyState
              icon={<ClipboardCheck className="h-6 w-6" />}
              title={t`Chọn một việc`}
              description={t`Kết quả nhân viên nộp và nút duyệt hiện ở đây.`}
            />
          </div>
        )
      }
    />
  );
};
