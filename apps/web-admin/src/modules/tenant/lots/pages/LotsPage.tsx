import { useLingui, Trans } from '@lingui/react/macro';
import React, { useCallback, useMemo, useRef, useState } from 'react';
import { CalendarCheck, CalendarClock, CalendarRange, Layers, Plus, Settings } from 'lucide-react';
import { ActionMenu } from '@/components/ui/ActionMenu';
import { Button } from '@/components/ui/Button';
import { glassBackdropClass } from '@/components/ui/classes';
import { EmptyState } from '@/components/ui/EmptyState';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { GlassToolbar, glassRoundClass } from '@/components/ui/GlassToolbar';
import { QueryState } from '@/components/ui/QueryState';
import { useLotBoard, useLotMoney } from '@/hooks/queries/tenant/useLots';
import { useFarmSession } from '@/hooks/useFarmSession';
import { useHideOnScroll } from '@/hooks/useHideOnScroll';
import { lotPalette } from '@/modules/tenant/barns/barnLabels';
import { CreateLotDialog } from '../components/CreateLotDialog';
import { LotCard } from '../components/LotCard';
import { LotKpis } from '../components/LotKpis';
import { LotTabs } from '../components/LotTabs';
import { lotRows, lotTotals, reportWindow } from '../lotLabels';
import { lotBarnIds } from '@/api/tenant/herd';

// Design: "SmartCattle Cổng trang trại" · Lô nuôi / Danh sách lô — https://claude.ai/artifact/JChZ4szwARiAswdmpKQmQN
// Same build as the barns overview: the tab bar, then one scroller with the glass numbers on a colour field, the
// sticky glass toolbar (search, filter, tools) that slides away while scrolling down, and the lots two by two.

type LotFilterValue = 'all' | 'active' | 'done';

const pad = (n: number) => String(n).padStart(2, '0');
const localToday = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
};

const LotsPage: React.FC = () => {
  const { t } = useLingui();
  const { currentFarmId, isLoading: farmLoading, role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const board = useLotBoard();
  const [tab, setTab] = useState<LotFilterValue>('all');
  const [query, setQuery] = useState('');
  const [creating, setCreating] = useState(false);
  const today = localToday();
  const kpis = useRef<HTMLDivElement>(null);
  const stuckAt = useCallback(() => kpis.current?.offsetHeight ?? 0, []);
  const bar = useHideOnScroll(stuckAt);

  const rows = useMemo(() => (board.data ? lotRows(board.data, today) : []), [board.data, today]);
  const palette = useMemo(() => lotPalette(board.data?.lots ?? []), [board.data]);
  const windows = useMemo(
    () =>
      (board.data?.lots ?? []).flatMap((lot) =>
        lot.id ? [{ id: lot.id, ...reportWindow(lot, today) }] : [],
      ),
    [board.data, today],
  );
  const money = useLotMoney(windows, owner);
  const totals = lotTotals(rows, money);

  const counts = {
    all: rows.length,
    active: rows.filter((r) => !r.done).length,
    done: rows.filter((r) => r.done).length,
  };
  const needle = query.trim().toLocaleLowerCase('vi');
  // Active lots first, each group newest start first.
  const shown = [...rows.filter((r) => !r.done), ...rows.filter((r) => r.done)].filter(
    (r) =>
      (tab === 'all' || (tab === 'done') === r.done) &&
      (needle === '' ||
        `${r.lot.name ?? ''} ${r.code} ${r.lot.note ?? ''}`
          .toLocaleLowerCase('vi')
          .includes(needle)),
  );

  if (!farmLoading && !currentFarmId) {
    return (
      <div className="flex h-full items-center justify-center bg-ground p-8">
        <EmptyState
          icon={<CalendarRange className="h-6 w-6" />}
          title={t`Tài khoản chưa thuộc trang trại nào`}
          description={t`Lô nuôi theo từng trang trại. Nhờ chủ trại mời bạn vào trang trại, hoặc đăng ký trang trại mới.`}
        />
      </div>
    );
  }

  return (
    <section aria-label={t`Lô nuôi`} className="flex h-full min-h-0 flex-col bg-ground">
      <h1 className="sr-only">
        <Trans>Lô nuôi</Trans>
      </h1>
      <LotTabs />
      <QueryState
        isLoading={board.isLoading}
        error={board.error}
        onRetry={() => void board.refetch()}
        isEmpty={!!board.data && rows.length === 0}
        empty={{
          icon: <CalendarRange />,
          title: t`Chưa có lô nuôi nào`,
          description: t`Tạo lô đầu tiên để theo dõi ngày nuôi, tăng trọng và chi phí.`,
          action: owner ? (
            <Button
              variant="brand"
              size="compact"
              onClick={() => setCreating(true)}
              icon={<Plus className="h-4 w-4" aria-hidden />}
            >
              {t`Nhập lô mới`}
            </Button>
          ) : undefined,
        }}
      >
        {/* One scroller: the numbers scroll away, the toolbar sticks above the lots. */}
        <div
          aria-label={t`Danh sách lô`}
          onScroll={bar.onScroll}
          className="relative isolate min-h-0 flex-1 overflow-y-auto"
        >
          {/* The colour field behind the glass numbers is content too, so it scrolls on the GPU with them. */}
          <div
            aria-hidden
            className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 -z-10 h-[460px]`}
          />
          <div ref={kpis}>
            <LotKpis totals={totals} owner={owner} />
          </div>
          <GlassToolbar
            label={t`Công cụ lô`}
            query={query}
            onQuery={setQuery}
            searchLabel={t`Tìm lô hoặc ghi chú`}
            hidden={bar.hidden}
            stuck={bar.stuck}
            onReveal={bar.show}
            filter={
              <FilterMenu
                variant="glass"
                label={t`Lọc lô`}
                align="left"
                value={tab}
                allKey="all"
                onChange={setTab}
                options={[
                  { key: 'all', label: t`Tất cả lô`, icon: Layers, count: counts.all },
                  { key: 'active', label: t`Đang nuôi`, icon: CalendarClock, count: counts.active },
                  { key: 'done', label: t`Đã bán`, icon: CalendarCheck, count: counts.done },
                ]}
              />
            }
            actions={
              owner && (
                <ActionMenu
                  label={t`Thiết lập lô`}
                  icon={Settings}
                  triggerClassName={glassRoundClass}
                  items={[
                    {
                      key: 'add',
                      label: t`Nhập lô mới`,
                      icon: Plus,
                      onSelect: () => setCreating(true),
                      primary: true,
                    },
                  ]}
                />
              )
            }
          />
          {/* iOS-rounded lot cards two by two, the same gutter as the barns. */}
          <div className="grid content-start gap-4 px-4 pb-4 pt-1 lg:grid-cols-2">
            {shown.map((row) => (
              <LotCard
                key={row.lot.id}
                row={row}
                info={palette.get(row.lot.id)}
                barnName={
                  lotBarnIds(row.lot)
                    .map((id) => board.data?.barnNames.get(id))
                    .filter(Boolean)
                    .join(', ') || undefined
                }
                report={row.lot.id ? money.get(row.lot.id) : undefined}
                owner={owner}
              />
            ))}
          </div>
          {shown.length === 0 && (
            <div className="px-4 pb-8">
              <EmptyState
                icon={<CalendarRange className="h-6 w-6" />}
                title={
                  needle
                    ? t`Không có lô nào khớp`
                    : tab === 'done'
                      ? t`Chưa có lô nào bán xong`
                      : tab === 'active'
                        ? t`Chưa có lô nào đang nuôi`
                        : t`Chưa có lô nào`
                }
                description={
                  needle
                    ? t`Thử tên khác, hoặc bỏ bộ lọc.`
                    : tab !== 'done' && owner
                      ? t`Mở một lô để theo dõi ngày nuôi, tăng trọng và chi phí theo từng lô.`
                      : undefined
                }
              />
            </div>
          )}
        </div>
      </QueryState>

      {creating && <CreateLotDialog onClose={() => setCreating(false)} />}
    </section>
  );
};

export default LotsPage;
