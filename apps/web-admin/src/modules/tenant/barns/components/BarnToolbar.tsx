import { useLingui, Trans } from '@lingui/react/macro';
import React from 'react';
import { Layers, PauseCircle, Plus, Settings, Trash2 } from 'lucide-react';
import { ActionMenu } from '@/components/ui/ActionMenu';
import { glassControlClass } from '@/components/ui/classes';
import { FilterMenu, type FilterOption } from '@/components/ui/FilterMenu';
import { GlassToolbar, glassRoundClass } from '@/components/ui/GlassToolbar';
import type { BarnBulkAction } from '@/hooks/queries/tenant/useBarns';

interface BarnToolbarProps {
  query: string;
  onQuery: (query: string) => void;
  /** 'all', 'none' (cattle outside any lot) or a lot id. */
  lot: string;
  onLot: (lot: string) => void;
  lots: FilterOption<string>[];
  barnCount: number;
  /** Owners get the tools menu: add a barn, or pick barns to pause or delete. */
  tools?: { onAdd: () => void; onPick: (action: BarnBulkAction) => void };
  /** Slid away while the barns scroll down (useHideOnScroll); ⌘F / Ctrl+F or "/" brings it back. */
  hidden: boolean;
  /** Sticking at the top of the scroller: the bar then gets the plain ground the barns slip under. */
  stuck: boolean;
  /** Shown under the bar and sliding with it, e.g. the outcome of a bulk command. */
  children?: React.ReactNode;
  onReveal: () => void;
  /** While picking: the action, how many are picked, and the two ways out. */
  picking?: {
    action: BarnBulkAction;
    count: number;
    busy: boolean;
    onCancel: () => void;
    onConfirm: () => void;
  };
}

// iOS system red and orange for the two bulk commands.
const CONFIRM: Record<BarnBulkAction, string> = {
  delete: 'bg-[#ff3b30]! hover:bg-[#e0352b]!',
  pause: 'bg-[#ff9500]! hover:bg-[#e68600]!',
};

/**
 * iOS 26 floating glass toolbar over the barn grid: search, the round lot filter and the round tools menu.
 * While barns are being picked, the right side turns into the picking bar (hint or count, Huỷ, confirm). It
 * slides away while the barns scroll down and comes back on a slight scroll up or ⌘F / Ctrl+F / "/".
 */
export const BarnToolbar: React.FC<BarnToolbarProps> = ({
  query,
  onQuery,
  lot,
  onLot,
  lots,
  barnCount,
  hidden,
  stuck,
  onReveal,
  tools,
  picking,
  children,
}) => {
  const { t } = useLingui();
  return (
    <GlassToolbar
      label={t`Công cụ chuồng`}
      query={query}
      onQuery={onQuery}
      searchLabel={t`Tìm chuồng hoặc mã bò`}
      hidden={hidden}
      stuck={stuck}
      onReveal={onReveal}
      filter={
        <FilterMenu
          variant="glass"
          label={t`Lọc theo lô`}
          align="left"
          value={lot}
          allKey="all"
          onChange={onLot}
          options={[{ key: 'all', label: t`Mọi chuồng`, icon: Layers, count: barnCount }, ...lots]}
        />
      }
      actions={
        picking ? (
          <>
            <span
              role="status"
              className="hidden px-1 text-[13px] font-semibold text-ink-muted sm:inline"
            >
              {picking.count === 0
                ? picking.action === 'delete'
                  ? t`Bấm vào chuồng để chọn xoá`
                  : t`Bấm vào chuồng để chọn tạm ngưng`
                : t`Đã chọn ${{ selectedCount: picking.count }} chuồng`}
            </span>
            <button
              type="button"
              onClick={picking.onCancel}
              className={`${glassControlClass} cursor-pointer font-semibold text-ink hover:bg-white/80 dark:hover:bg-white/10`}
            >
              <Trans>Huỷ</Trans>
            </button>
            <button
              type="button"
              onClick={picking.onConfirm}
              disabled={picking.count === 0 || picking.busy}
              className={`${glassControlClass} cursor-pointer font-bold text-white ring-white/25! disabled:cursor-not-allowed disabled:opacity-45 ${CONFIRM[picking.action]}`}
            >
              {picking.action === 'delete' ? (
                <Trash2 className="h-4 w-4" aria-hidden />
              ) : (
                <PauseCircle className="h-4 w-4" aria-hidden />
              )}
              {picking.busy
                ? t`Đang xử lý…`
                : `${picking.action === 'delete' ? t`Xoá` : t`Tạm ngưng`}${picking.count > 0 ? t` ${{ selectedCount: picking.count }} chuồng` : ''}`}
            </button>
          </>
        ) : (
          tools && (
            <ActionMenu
              label={t`Thiết lập chuồng`}
              icon={Settings}
              triggerClassName={glassRoundClass}
              items={[
                {
                  key: 'add',
                  label: t`Thêm chuồng`,
                  icon: Plus,
                  onSelect: tools.onAdd,
                  primary: true,
                },
                {
                  key: 'pause',
                  label: t`Tạm ngưng chuồng…`,
                  icon: PauseCircle,
                  onSelect: () => tools.onPick('pause'),
                },
                {
                  key: 'delete',
                  label: t`Xoá chuồng…`,
                  icon: Trash2,
                  onSelect: () => tools.onPick('delete'),
                  destructive: true,
                },
              ]}
            />
          )
        )
      }
    >
      {children}
    </GlassToolbar>
  );
};
