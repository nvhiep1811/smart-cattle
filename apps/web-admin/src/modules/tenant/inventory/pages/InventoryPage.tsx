import { useLingui, Trans } from '@lingui/react/macro';
import { InventoryTabs } from '../components/InventoryTabs';
import React, { useEffect, useState } from 'react';
import { useSearchParams } from 'react-router-dom';
import { Layers, Minus, Package, Plus, Syringe } from 'lucide-react';
import { Button } from '@/components/ui/Button';
import { glassBackdropClass, panelClass } from '@/components/ui/classes';
import { EmptyState } from '@/components/ui/EmptyState';
import { FilterMenu } from '@/components/ui/FilterMenu';
import { GlassToolbar } from '@/components/ui/GlassToolbar';
import { QueryState } from '@/components/ui/QueryState';
import type { StockItem } from '@/api/tenant/inventory';
import { useInventory } from '@/hooks/queries/tenant/useInventory';
import { useMedicationDays, useMedications } from '@/hooks/queries/tenant/useMedications';
import type { Medication } from '@/api/tenant/medications';
import { useFarmSession } from '@/hooks/useFarmSession';
import { CarePanelHeader } from '@/modules/tenant/lots/components/CareDayPanel';
import { FeedTypeDialog } from '../components/FeedTypeDialog';
import { InventoryDetail } from '../components/InventoryDetail';
import { InventoryTable } from '../components/InventoryTable';
import { MedicationDialog } from '../components/MedicationDialog';
import { MovementDialog } from '../components/MovementDialog';
import { StockInbox } from '../components/StockInbox';
import { suggestion } from '../inventoryLabels';

// Kho, built like the other boards: a glass toolbar (search, kind, the two book commands), the stock on a green band
// whose inbox drops down what to buy, and the selected item on the right. "?item=…&receive=…" (from a lot's plan)
// opens that item with its receipt filled in.

type Filter = 'all' | 'FEED' | 'MEDICATION';

const pad = (n: number) => String(n).padStart(2, '0');
const localToday = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
};

const InventoryPage: React.FC = () => {
  const { t } = useLingui();
  const { currentFarmId, isLoading: farmLoading, role } = useFarmSession();
  const owner = role === 'FARM_OWNER';
  const stock = useInventory(owner);
  const [params, setParams] = useSearchParams();
  const [filter, setFilter] = useState<Filter>('all');
  const [query, setQuery] = useState('');
  // A link from a lot's plan ("?item=…&receive=…") opens that item with its receipt filled in.
  const [selected, setSelected] = useState<string | null>(() => params.get('item'));
  const [dialog, setDialog] = useState<{
    mode: 'in' | 'out';
    itemId?: string;
    quantity?: number;
  } | null>(() => {
    const item = params.get('item');
    const receive = Number(params.get('receive'));
    return item && receive > 0 ? { mode: 'in', itemId: item, quantity: receive } : null;
  });
  // Thêm / sửa thuốc: the drug being edited, or {} for a new one.
  const [drug, setDrug] = useState<{ medication?: Medication } | null>(null);
  // Thêm / sửa thức ăn: the feed being edited, or {} for a new one.
  const [feed, setFeed] = useState<{ item?: StockItem } | null>(null);
  const drugs = useMedications(owner);
  const withdrawal = useMedicationDays(owner);
  const today = localToday();

  const items = stock.data ?? [];

  // …once: the address is left clean, so a reload does not open the receipt again.
  useEffect(() => {
    if (params.has('item')) setParams({}, { replace: true });
  }, [params, setParams]);

  const needle = query.trim().toLocaleLowerCase('vi');
  const shown = items.filter(
    (i) =>
      (filter === 'all' || i.kind === filter) &&
      (needle === '' || i.name.toLocaleLowerCase('vi').includes(needle)),
  );
  const current = items.find((i) => i.itemId === selected) ?? shown[0];
  const short = items.filter((i) => suggestion(i, today) != null);
  const planned = items.filter((i) => i.planNeed != null).length;

  if (!farmLoading && (!currentFarmId || !owner)) {
    return (
      <div className="flex h-full items-center justify-center bg-ground p-8">
        <EmptyState
          icon={<Package className="h-6 w-6" />}
          title={
            currentFarmId ? t`Chỉ chủ trại xem được kho` : t`Tài khoản chưa thuộc trang trại nào`
          }
          description={t`Kho ghi số thức ăn, thuốc và vắc-xin đang có, đang dùng và khi nào cần nhập thêm.`}
        />
      </div>
    );
  }

  return (
    <section aria-label="Kho" className="relative isolate flex h-full min-h-0 flex-col bg-ground">
      <h1 className="sr-only">Kho</h1>
      <InventoryTabs />
      <div
        aria-hidden
        className={`${glassBackdropClass} pointer-events-none absolute inset-x-0 top-0 -z-10 h-[420px]`}
      />
      <GlassToolbar
        label={t`Công cụ kho`}
        query={query}
        onQuery={setQuery}
        searchLabel={t`Tìm mặt hàng`}
        hidden={false}
        stuck={false}
        onReveal={() => undefined}
        filter={
          <FilterMenu
            variant="glass"
            label={t`Lọc mặt hàng`}
            value={filter}
            allKey="all"
            onChange={setFilter}
            options={[
              { key: 'all', label: t`Tất cả`, icon: Layers, count: items.length },
              {
                key: 'FEED',
                label: t`Thức ăn`,
                icon: Package,
                count: items.filter((i) => i.kind === 'FEED').length,
              },
              {
                key: 'MEDICATION',
                label: t`Thuốc, vắc-xin`,
                icon: Syringe,
                count: items.filter((i) => i.kind === 'MEDICATION').length,
              },
            ]}
          />
        }
        actions={
          <>
            <Button
              type="button"
              variant="secondary"
              size="compact"
              onClick={() => setFeed({})}
              icon={<Package className="h-4 w-4" strokeWidth={2.2} aria-hidden />}
            >
              <Trans>Thêm thức ăn</Trans>
            </Button>
            <Button
              type="button"
              variant="secondary"
              size="compact"
              onClick={() => setDrug({})}
              icon={<Syringe className="h-4 w-4" strokeWidth={2.2} aria-hidden />}
            >
              <Trans>Thêm thuốc</Trans>
            </Button>
            <Button
              type="button"
              variant="secondary"
              size="compact"
              disabled={items.length === 0}
              onClick={() => setDialog({ mode: 'out', itemId: current?.itemId })}
              icon={<Minus className="h-4 w-4" strokeWidth={2.4} aria-hidden />}
            >
              <Trans>Ghi xuất, hao hụt</Trans>
            </Button>
            <Button
              type="button"
              variant="brand"
              size="compact"
              disabled={items.length === 0}
              onClick={() => setDialog({ mode: 'in', itemId: current?.itemId })}
              icon={<Plus className="h-4 w-4" strokeWidth={2.4} aria-hidden />}
            >
              <Trans>Nhập kho</Trans>
            </Button>
          </>
        }
      />

      <QueryState
        isLoading={stock.isLoading}
        error={stock.error}
        onRetry={() => void stock.refetch()}
        isEmpty={!!stock.data && items.length === 0}
        empty={{
          icon: <Package />,
          title: t`Chưa có mặt hàng nào`,
          description: t`Thêm loại thức ăn hoặc thuốc, vắc-xin vào danh mục trước, rồi nhập số tồn.`,
        }}
      >
        <div className="grid min-h-0 flex-1 gap-4 px-4 pb-4 max-lg:auto-rows-max max-lg:overflow-y-auto lg:grid-cols-[minmax(0,1fr)_clamp(300px,29vw,380px)]">
          <section
            aria-label={t`Tồn kho`}
            className={`${panelClass} flex min-h-0 min-w-0 flex-col bg-surface max-lg:min-h-[360px]`}
          >
            <CarePanelHeader
              tile={<span className="text-[17px] tabular-nums">{shown.length}</span>}
              title={t`Tồn kho`}
              sub={[
                short.length ? t`${short.length} cần nhập` : t`Đủ dùng`,
                planned ? t`${planned} theo lịch lô` : null,
              ]
                .filter(Boolean)
                .join(' · ')}
              actions={
                <StockInbox
                  items={items}
                  today={today}
                  onOpen={(i) => setSelected(i.itemId)}
                  onReceive={(i, quantity) => {
                    setSelected(i.itemId);
                    setDialog({ mode: 'in', itemId: i.itemId, quantity });
                  }}
                />
              }
            />
            <div className="min-h-0 flex-1 overflow-y-auto">
              {shown.length > 0 ? (
                <div>
                  <InventoryTable
                    items={shown}
                    withdrawal={withdrawal}
                    today={today}
                    selectedId={current?.itemId ?? null}
                    onSelect={setSelected}
                  />
                </div>
              ) : (
                <div className="p-8">
                  <EmptyState
                    icon={<Package className="h-6 w-6" />}
                    title={t`Không có mặt hàng nào khớp`}
                    description={t`Thử tên khác, hoặc bỏ bộ lọc.`}
                  />
                </div>
              )}
            </div>
          </section>

          {current && (
            <aside
              aria-label={current.name}
              className={`${panelClass} flex min-h-0 min-w-0 flex-col bg-[color-mix(in_srgb,var(--color-surface-sunken)_55%,var(--color-surface))]`}
            >
              <InventoryDetail
                key={current.itemId}
                item={current}
                today={today}
                owner={owner}
                withdrawalDays={withdrawal.get(current.itemId)}
                onEditMedication={
                  current.kind === 'MEDICATION'
                    ? () => {
                        const medication = drugs.data?.find((m) => m.id === current.itemId);
                        if (medication) setDrug({ medication });
                      }
                    : undefined
                }
                onEditPrice={() => {
                  if (current.kind === 'FEED') {
                    setFeed({ item: current });
                    return;
                  }
                  const medication = drugs.data?.find((m) => m.id === current.itemId);
                  if (medication) setDrug({ medication });
                }}
                onReceive={(quantity) =>
                  setDialog({ mode: 'in', itemId: current.itemId, quantity })
                }
              />
            </aside>
          )}
        </div>
      </QueryState>

      {drug && (
        <MedicationDialog
          key={drug.medication?.id ?? 'new'}
          medication={drug.medication}
          onClose={() => setDrug(null)}
        />
      )}

      {feed && (
        <FeedTypeDialog
          key={feed.item?.itemId ?? 'new'}
          item={feed.item}
          onClose={() => setFeed(null)}
        />
      )}

      {dialog && items.length > 0 && (
        <MovementDialog
          mode={dialog.mode}
          items={items}
          itemId={dialog.itemId}
          quantity={dialog.quantity}
          onClose={() => setDialog(null)}
        />
      )}
    </section>
  );
};

export default InventoryPage;
