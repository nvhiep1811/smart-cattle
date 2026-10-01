import React from 'react';
import { Warehouse } from 'lucide-react';
import { EmptyState } from '@/components/ui/EmptyState';
import { QueryState } from '@/components/ui/QueryState';
import { useBarnOverview } from '@/hooks/queries/tenant/useBarns';
import { useFarmSession } from '@/hooks/useFarmSession';
import { BarnCard } from '../components/BarnCard';
import { BarnKpis } from '../components/BarnKpis';

// Design: "SmartCattle Cổng trang trại" · Chuồng trại — https://claude.ai/artifact/JChZ4szwARiAswdmpKQmQN
// Farm numbers stay put; only the barn cards scroll. Cards in a row share their height and pin the numbers
// to the bottom, whatever the barn's size.

const BarnsPage: React.FC = () => {
  const { currentFarmId, isLoading: farmLoading } = useFarmSession();
  const overview = useBarnOverview();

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
      <h1 className="m-0 text-[22px] font-black leading-7 tracking-[-0.02em] text-ink">
        Chuồng trại
      </h1>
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
                  <BarnCard key={barn.id} barn={barn} />
                ))}
              </div>
            </div>
          </>
        )}
      </QueryState>
    </section>
  );
};

export default BarnsPage;
