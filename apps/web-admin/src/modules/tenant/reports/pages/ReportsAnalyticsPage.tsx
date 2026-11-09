import { Trans } from '@lingui/react/macro';
import React from 'react';
import { BarChart3, Download } from 'lucide-react';
import { useTenant } from '../../../../hooks/useTenant';

export const ReportsAnalyticsPage: React.FC = () => {
  const { currentFarm } = useTenant();

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 p-6 rounded-3xl bg-zinc-900/60 border border-zinc-800">
        <div>
          <h1 className="text-xl sm:text-2xl font-black text-white">
            <Trans>Báo Cáo Tăng Trọng (ADG) & Kinh Tế</Trans>
          </h1>
          <p className="text-xs text-zinc-400 mt-1">
            <Trans>Tổng hợp dữ liệu tăng trưởng và hiệu quả chuyển đổi thức ăn của</Trans>{' '}
            <strong>{currentFarm?.name}</strong>
          </p>
        </div>
        <button className="px-4 py-2.5 rounded-xl bg-zinc-800 hover:bg-zinc-700 text-zinc-200 font-semibold text-xs flex items-center gap-1.5 self-start sm:self-auto border border-zinc-700">
          <Download className="w-3.5 h-3.5" />
          <span>
            <Trans>Xuất Báo Cáo</Trans>
          </span>
        </button>
      </div>

      {/* Main Skeleton */}
      <div className="p-8 rounded-3xl bg-zinc-900/40 border border-dashed border-zinc-800 text-center py-16">
        <BarChart3 className="w-10 h-10 text-zinc-600 mx-auto mb-3" />
        <h3 className="text-sm font-bold text-zinc-300">
          <Trans>Khu vực Biểu Đồ ADG & Bảng Tính FCR</Trans>
        </h3>
        <p className="text-xs text-zinc-500 max-w-md mx-auto mt-1">
          <Trans>
            {/* TODO: Gắn biểu đồ đường ADG theo giống bò và bảng chi phí thức ăn TMR tại đây */}
            Bạn có thể bắt đầu code biểu đồ phân tích tăng trọng theo từng giống bò và bảng tính
            toán lợi nhuận tại đây.
          </Trans>
        </p>
      </div>
    </div>
  );
};
