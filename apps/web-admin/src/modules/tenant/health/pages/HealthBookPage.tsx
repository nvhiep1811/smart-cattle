import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useEffect, useMemo, useRef, useState } from 'react';
import { Stethoscope, Warehouse } from 'lucide-react';
import { useSearchParams } from 'react-router-dom';
import type { CaseSummary } from '@/api/tenant/healthCases';
import { BoardLayout } from '@/components/ui/BoardLayout';
import { EmptyState } from '@/components/ui/EmptyState';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { GlassToolbar } from '@/components/ui/GlassToolbar';
import { GroupedListbox, type ListGroup } from '@/components/ui/GroupedListbox';
import { SegmentedTabs } from '@/components/ui/SegmentedTabs';
import { useHealthCases } from '@/hooks/queries/tenant/useHealthCases';
import { useFarmSession } from '@/hooks/useFarmSession';
import { localNow, whenOf } from '@/modules/tenant/approvals/reviewLabels';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { CasePanel } from '../components/CasePanel';
import { LateReports } from '../components/LateReports';
import {
  CULLING,
  OUTCOME,
  STATUS,
  clockFor,
  cullInReview,
  dayMonth,
  isCulling,
  lookOf,
  temperatureText,
} from '../healthLabels';
import { glowRipple, glowValue } from '@/components/ui/waitingGlow';

// Design: "SmartCattle Cổng trang trại" · DiseaseLog (Sổ bệnh, simplified v190) rebuilt as a queue board like Duyệt
// kết quả: find and filter by barn in the glass toolbar, the cases grouped by where they stand on the left, the
// picked case with its log and the owner's decisions on the right.

type Tab = 'WAITING' | 'ACTIVE' | 'CLOSED';

const TABS: { key: Tab; label: string }[] = [
  {
    key: 'WAITING',
    get label() {
      return t`Chờ quyết`;
    },
  },
  {
    key: 'ACTIVE',
    get label() {
      return t`Đang xử lý`;
    },
  },
  {
    key: 'CLOSED',
    get label() {
      return t`Đã đóng`;
    },
  },
];
/** The groups of each tab, in order: open cases by status, closed ones by outcome (none: closed before the book). */
const groupsOf = (): Record<Tab, { key: string; name: string; color: string }[]> => ({
  WAITING: [
    { key: 'SUSPECTED', name: STATUS.SUSPECTED.label, color: STATUS.SUSPECTED.color },
    { key: 'REVIEW', name: STATUS.REVIEW.label, color: STATUS.REVIEW.color },
  ],
  ACTIVE: [
    { key: 'TREATING', name: STATUS.TREATING.label, color: STATUS.TREATING.color },
    { key: 'CULLING', name: CULLING.WAITING.label, color: CULLING.WAITING.color },
    { key: 'CULL_REVIEW', name: CULLING.REVIEW.label, color: CULLING.REVIEW.color },
  ],
  CLOSED: [
    ...Object.entries(OUTCOME).map(([key, o]) => ({ key, name: o.label, color: o.color })),
    {
      key: 'NONE',
      get name() {
        return t`Ghi trước khi có sổ bệnh`;
      },
      color: STATUS.CLOSED.color,
    },
  ],
});
/** The tab a case is listed in: a culling still under way is handled, not closed. */
const tabOf = (c: Pick<CaseSummary, 'status' | 'outcome'> & { exited?: boolean }): Tab =>
  isCulling(c)
    ? 'ACTIVE'
    : c.status === 'CLOSED'
      ? 'CLOSED'
      : c.status === 'SUSPECTED' || c.status === 'REVIEW'
        ? 'WAITING'
        : 'ACTIVE';
// Cases watched before the two steps merged list with the treated ones: both are "đang xử lý".
const groupOf = (c: CaseSummary) =>
  isCulling(c)
    ? cullInReview(c)
      ? 'CULL_REVIEW'
      : 'CULLING'
    : c.status === 'CLOSED'
      ? (c.outcome ?? 'NONE')
      : c.status === 'MONITORING'
        ? 'TREATING'
        : c.status;
const GRID = 'md:grid-cols-[minmax(0,1.1fr)_minmax(0,1.35fr)_64px_82px_90px]';
const ALL_BARNS = 'ALL';

export const HealthBookPage: React.FC = () => {
  const { t } = useLingui();
  const { role, currentFarmId } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const [params, setParams] = useSearchParams();
  const [tab, setTab] = useState<Tab>('WAITING');
  const [query, setQuery] = useState('');
  const [barn, setBarn] = useState(ALL_BARNS);
  const open = useHealthCases('OPEN', owner);
  // Closed cases are read on Đang xử lý too: a culling under way is listed there until the cow has left.
  const closed = useHealthCases('CLOSED', owner, tab === 'ACTIVE');
  const current = tab === 'CLOSED' ? closed : open;
  const cases = useMemo(
    () =>
      tab === 'WAITING'
        ? (open.data ?? [])
        : // Just after a decision the case may still sit in both lists; the closed list's copy wins.
          [
            ...new Map(
              [...(open.data ?? []), ...(closed.data ?? [])].map((c) => [c.id, c] as const),
            ).values(),
          ].filter((c) => tabOf(c) === tab),
    [tab, open.data, closed.data],
  );

  // A link to one case (from Việc hôm nay, the bell) opens the tab it is listed in, once per link.
  const wanted = params.get('id');
  const followed = useRef<string | null>(null);
  useEffect(() => {
    const c =
      wanted && followed.current !== wanted
        ? [...(open.data ?? []), ...(closed.data ?? [])].find((x) => x.id === wanted)
        : null;
    if (!c) return;
    followed.current = wanted;
    setTab(tabOf(c));
  }, [wanted, open.data, closed.data]);
  const { today, now } = localNow(current.dataUpdatedAt);

  const inTab = useMemo(() => {
    const keys = new Set(groupsOf()[tab].map((g) => g.key));
    return cases.filter((c) => keys.has(groupOf(c)));
  }, [cases, tab]);
  const barns = useMemo(
    () => [...new Set(inTab.map((c) => c.barnName ?? t`Chưa xếp chuồng`))].sort(),
    [inTab, t],
  );
  const shown = useMemo(() => {
    const q = query.trim().toLocaleLowerCase('vi');
    return inTab.filter(
      (c) =>
        (barn === ALL_BARNS || (c.barnName ?? t`Chưa xếp chuồng`) === barn) &&
        (!q ||
          `${c.cattleCode} ${c.lastSymptoms ?? ''} ${c.diagnosis ?? ''} ${c.barnName ?? ''}`
            .toLocaleLowerCase('vi')
            .includes(q)),
    );
  }, [inTab, query, barn, t]);
  const groups: ListGroup<CaseSummary>[] = groupsOf()[tab].map((g) => ({
    ...g,
    items: shown.filter((c) => groupOf(c) === g.key),
  }));
  const ordered = groups.flatMap((g) => g.items);
  const picked = ordered.find((c) => c.id === params.get('id')) ?? ordered[0];
  const at = picked ? ordered.indexOf(picked) : -1;
  const pick = (c: CaseSummary | undefined) => setParams(c ? { id: c.id } : {}, { replace: true });

  if (!owner) {
    return (
      <div className="flex h-full items-center justify-center bg-ground p-8">
        <EmptyState
          icon={<Stethoscope className="h-6 w-6" />}
          title={t`Sổ bệnh dành cho chủ trại`}
          description={t`Bạn báo bò bất thường trong app hiện trường; chủ trại theo dõi và quyết ở đây.`}
        />
      </div>
    );
  }

  const openCases = open.data ?? [];
  const waiting = openCases.filter((c) => c.status === 'SUSPECTED' || c.status === 'REVIEW');
  const overdue = waiting.filter((c) => c.decideBy && c.decideBy < now).length;
  const sub =
    tab === 'WAITING'
      ? waiting.length
        ? overdue
          ? t`${overdue} ca quá hạn quyết`
          : t`Quyết trước hạn của từng ca`
        : t`Không còn ca chờ bạn`
      : tab === 'ACTIVE'
        ? t`${{ caseCount: cases.length }} ca đang xử lý`
        : t`100 ca đóng gần nhất`;

  return (
    <BoardLayout
      title={t`Sổ bệnh`}
      toolbar={
        <GlassToolbar
          label={t`Công cụ sổ bệnh`}
          query={query}
          onQuery={setQuery}
          searchLabel={t`Tìm mã bò, triệu chứng, chẩn đoán`}
          hidden={false}
          stuck={false}
          onReveal={() => undefined}
          filter={
            <FilterMenu
              variant="glass"
              label={t`Lọc theo chuồng`}
              value={barn}
              allKey={ALL_BARNS}
              onChange={setBarn}
              options={[
                { key: ALL_BARNS, label: t`Mọi chuồng`, icon: Warehouse, count: inTab.length },
                ...barns.map((b) => ({
                  key: b,
                  label: b,
                  count: inTab.filter((c) => (c.barnName ?? t`Chưa xếp chuồng`) === b).length,
                })),
              ]}
            />
          }
          actions={
            <>
              {currentFarmId && <LateReports key={currentFarmId} farmId={currentFarmId} />}
              <SegmentedTabs
                label={t`Ca bệnh`}
                value={tab}
                onChange={(t) => {
                  setTab(t);
                  setBarn(ALL_BARNS);
                  setParams({}, { replace: true });
                }}
                tabs={TABS.map((t) => ({
                  key: t.key,
                  label: t.label,
                  count:
                    t.key === 'WAITING'
                      ? waiting.length
                      : t.key === 'ACTIVE'
                        ? openCases.length -
                          waiting.length +
                          (closed.data ?? []).filter(isCulling).length
                        : undefined,
                  alert: t.key === 'WAITING',
                }))}
              />
            </>
          }
        />
      }
      isLoading={current.isLoading}
      error={current.error}
      onRetry={() => void current.refetch()}
      isEmpty={!current.isLoading && shown.length === 0}
      empty={{
        icon: <Stethoscope />,
        title: tab === 'WAITING' ? t`Không có ca chờ quyết` : t`Không có ca nào`,
        description:
          tab === 'WAITING'
            ? t`Khi nhân viên báo bò bất thường, ca mới hiện ở đây và trên chuông.`
            : t`Danh sách trống với bộ lọc hiện tại.`,
      }}
      listLabel={t`Danh sách ca bệnh`}
      list={
        <>
          <CarePanelHeader
            tile={<span className="text-[17px] tabular-nums">{shown.length}</span>}
            title={TABS.find((t) => t.key === tab)?.label ?? ''}
            sub={sub}
          />
          <GroupedListbox
            groups={groups}
            columns={[
              t`Bò`,
              t`Triệu chứng gần nhất`,
              t`Nhiệt`,
              t`Mở lúc`,
              tab === 'WAITING' ? t`Hạn quyết` : tab === 'ACTIVE' ? t`Ngày` : t`Đóng lúc`,
            ]}
            grid={GRID}
            getKey={(c) => c.id}
            selectedKey={picked?.id}
            onPick={pick}
            empty={
              <EmptyState
                icon={<Stethoscope className="h-6 w-6" />}
                title={tab === 'WAITING' ? t`Không có ca chờ quyết` : t`Không có ca nào`}
                description={
                  tab === 'WAITING'
                    ? t`Khi nhân viên báo bò bất thường, ca mới hiện ở đây và trên chuông.`
                    : t`Danh sách trống với bộ lọc hiện tại.`
                }
              />
            }
            renderRow={(c) => <CaseRow c={c} now={now} today={today} />}
          />
        </>
      }
      asideLabel={t`Chi tiết ca bệnh`}
      aside={
        picked ? (
          <CasePanel
            key={picked.id}
            item={picked}
            position={`${at + 1}/${ordered.length}`}
            now={now}
            today={today}
            onPrev={at > 0 ? () => pick(ordered[at - 1]) : undefined}
            onNext={at < ordered.length - 1 ? () => pick(ordered[at + 1]) : undefined}
            // Stay on the case while it is still in this tab (watched → treated); move on once it left it. A cow
            // closed while in isolation is followed to Đã đóng, where it is walked back (Về chuồng); one decided as
            // culled is followed to Đang xử lý, where its culling is done and reviewed.
            onDecided={(now) => {
              if (isCulling(now)) {
                setTab('ACTIVE');
                setParams({ id: now.id }, { replace: true });
              } else if (
                now.status === 'CLOSED' &&
                now.isolated &&
                (now.outcome === 'RECOVERED' || now.outcome === 'NOT_SICK')
              ) {
                setTab('CLOSED');
                setParams({ id: now.id }, { replace: true });
              } else if (tabOf(now) !== tab) pick(ordered[at + 1] ?? ordered[at - 1]);
            }}
            onOpenCase={(c) => {
              setTab(tabOf(c));
              setBarn(ALL_BARNS);
              setQuery('');
              setParams({ id: c.id }, { replace: true });
            }}
          />
        ) : (
          <div className="flex flex-1 items-center justify-center p-8">
            <EmptyState
              icon={<Stethoscope className="h-6 w-6" />}
              title={t`Chọn một ca`}
              description={t`Diễn biến của con bò và các quyết định hiện ở đây.`}
            />
          </div>
        )
      }
    />
  );
};

const Tag: React.FC<{ tone: string; children: React.ReactNode }> = ({ tone, children }) => (
  <span className={`shrink-0 rounded-md px-1.5 py-0.5 text-[11.5px] font-bold ${tone}`}>
    {children}
  </span>
);

/** One case in the list: the cow, its latest report, temperature, when it opened and its clock. */
const CaseRow: React.FC<{ c: CaseSummary; now: string; today: string }> = ({ c, now, today }) => {
  const { t } = useLingui();
  const look = lookOf(c);
  const clock = clockFor(c, now, today);
  const temp = temperatureText(c.lastTemperature);
  const hold = c.withdrawalUntil && c.withdrawalUntil >= today ? dayMonth(c.withdrawalUntil) : null;
  return (
    <>
      <span className="flex min-w-0 items-center gap-3">
        {/* Opened by urgent readings the owner has not reviewed yet: the tile blinks until they are. */}
        <span
          className={`inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px] ${c.awaiting ? glowRipple : ''}`}
          style={{
            color: c.awaiting ? 'var(--color-danger)' : look.color,
            background: `color-mix(in srgb, ${c.awaiting ? 'var(--color-danger)' : look.color} 13%, var(--color-surface))`,
          }}
        >
          <look.icon className="h-[18px] w-[18px]" aria-hidden />
        </span>
        <span className="flex min-w-0 flex-col">
          {/* The ear tag always reads in full; tags that do not fit are cut at the edge instead. */}
          <span className="flex min-w-0 items-center gap-1.5 overflow-hidden">
            <span className="shrink-0 text-[15px] font-bold text-ink">{c.cattleCode}</span>
            {c.awaiting && (
              <Tag tone="bg-danger/10 text-danger">
                <Trans>Chờ duyệt phiếu</Trans>
              </Tag>
            )}
            {c.isolated && (
              <Tag tone="bg-[#0369a1]/10 text-[#0369a1] dark:text-[#7dd3fc]">
                <Trans>Cách ly</Trans>
              </Tag>
            )}
            {c.contagious && (
              <Tag tone="bg-danger/10 text-danger">
                <Trans>Lây</Trans>
              </Tag>
            )}
            {!c.isolated && c.separatedInPlace && (
              <Tag tone="bg-[#0369a1]/10 text-[#0369a1] dark:text-[#7dd3fc]">
                <Trans>Tách tại chỗ</Trans>
              </Tag>
            )}
            {c.relapseCount > 0 && (
              <Tag tone="bg-danger/10 text-danger">
                <Trans>Tái phát</Trans>
              </Tag>
            )}
            {hold && (
              <Tag tone="bg-[#b45309]/10 text-[#b45309] dark:text-[#fbbf24]">
                <Trans>Ngưng thuốc {hold}</Trans>
              </Tag>
            )}
          </span>
          <span className="truncate text-[12.5px] text-ink-muted">
            {[c.barnName, c.lotName].filter(Boolean).join(' · ') || t`Chưa xếp chuồng`}
          </span>
        </span>
      </span>
      <span className="hidden min-w-0 flex-col md:flex">
        <span className="truncate text-[14px] text-ink">{c.lastSymptoms ?? '—'}</span>
        {c.diagnosis && (
          <span className="truncate text-[12.5px] font-semibold text-ink-muted">{c.diagnosis}</span>
        )}
      </span>
      <span
        className={`hidden text-[14px] tabular-nums md:block ${c.awaiting ? glowValue : (c.lastTemperature ?? 0) >= 39.5 ? 'font-bold text-danger' : 'text-ink'}`}
      >
        {temp ?? '—'}
      </span>
      <span className="hidden text-[14px] tabular-nums text-ink md:block">
        {whenOf(c.openedAt, today)}
      </span>
      <span className={`text-[14px] tabular-nums ${clock.tone}`}>{clock.text}</span>
    </>
  );
};
