import React, { useState } from 'react';
import { Plus, Warehouse } from 'lucide-react';
import type { BarnSummary } from '@/api/tenant/barns';
import { EmptyState } from '@/components/ui/EmptyState';
import { QueryState } from '@/components/ui/QueryState';
import { useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useFarmSession } from '@/hooks/useFarmSession';
import { BarnCard } from '../components/BarnCard';
import { BarnKpis } from '../components/BarnKpis';
import { BarnSetupDialog } from '../components/BarnSetupDialog';

// Design: "SmartCattle Cổng trang trại" · Chuồng trại — https://claude.ai/artifact/JChZ4szwARiAswdmpKQmQN
// Farm numbers stay put; only the barn cards scroll. Cards in a row share their height and pin the numbers
// to the bottom, whatever the barn's size.

const BarnsPage: React.FC = () => {
  const { currentFarmId, isLoading: farmLoading, role } = useFarmSession();
  const overview = useBarnOverview();
  const owner = role === 'FARM_OWNER';
  // null: closed; 'new': adding a barn; otherwise the barn being set up.
  const [setup, setSetup] = useState<BarnSummary | 'new' | null>(null);

  if (!farmLoading && !currentFarmId) {
    return (
      <div className="flex h-full items-center justify-center bg-ground p-8">
        <EmptyState
          icon={<Warehouse className="h-6 w-6" />}
          title="Tài khoản chưa thuộc trang trại nào"
          description="Chuồng trại theo từng trang trại. Nhờ chủ trại mời bạn vào trang trại, hoặc đăng ký trang trại mới."
        />
      </div>
    );
  }

  return (
    <section
      aria-label="Chuồng trại"
      className="flex h-full min-h-0 flex-col gap-3.5 bg-ground px-4 pb-0 pt-5 sm:px-7"
    >
      <div className="flex items-center justify-between gap-4">
        <h1 className="m-0 text-[22px] font-black leading-7 tracking-[-0.02em] text-ink">
          Chuồng trại
        </h1>
        {owner && (
          <button
            type="button"
            onClick={() => setSetup('new')}
            className="inline-flex h-8 items-center gap-1.5 rounded-[10px] bg-brand px-3 text-[13px] font-bold text-on-brand cursor-pointer hover:bg-brand-hover focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-focus"
          >
            <Plus className="h-4 w-4" aria-hidden />
            Thêm chuồng
          </button>
        )}
      </div>
      <QueryState
        isLoading={overview.isLoading}
        error={overview.error}
        onRetry={() => void overview.refetch()}
        isEmpty={!!overview.data && overview.data.barns.length === 0}
        empty={{
          title: 'Chưa có chuồng nào',
          description: 'Chủ trại thêm chuồng để bắt đầu xếp bò.',
        }}
      >
        {overview.data && (
          <>
            <BarnKpis farm={overview.data.farm} />
            <div
              tabIndex={0}
              aria-label="Danh sách chuồng"
              className="-mr-2.5 min-h-0 flex-1 overflow-y-auto pb-6 pr-2.5 focus-visible:outline-2 focus-visible:outline-focus"
            >
              <div className="grid content-start gap-3.5 lg:grid-cols-2">
                {overview.data.barns.map((barn) => (
                  <BarnCard
                    key={barn.id}
                    barn={barn}
                    onSetup={owner ? () => setSetup(barn) : undefined}
                  />
                ))}
              </div>
            </div>
          </>
        )}
      </QueryState>
      {setup && (
        <BarnSetupDialog
          barn={setup === 'new' ? undefined : setup}
          onClose={() => setSetup(null)}
        />
      )}
    </section>
  );
};

export default BarnsPage;
