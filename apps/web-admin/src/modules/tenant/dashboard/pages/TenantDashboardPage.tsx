import React from 'react';
import { LayoutDashboard, Layers, Smartphone, ClipboardCheck, BarChart3 } from 'lucide-react';
import { useTenant } from '../../../../hooks/useTenant';

export const TenantDashboardPage: React.FC = () => {
  const { currentFarm } = useTenant();

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 p-6 rounded-3xl bg-zinc-900/60 border border-zinc-800">
        <div>
          <h1 className="text-xl sm:text-2xl font-black text-white">Bảng Điều Khiển Trang Trại</h1>
          <p className="text-xs text-zinc-400 mt-1">
            Không gian quản lý tổng thể của{' '}
            <strong>{currentFarm?.name || 'Trang Trại Ba Vì'}</strong>
          </p>
        </div>
      </div>

      {/* KPI Cards Placeholder */}
      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
        <div className="p-5 rounded-2xl bg-zinc-900/40 border border-zinc-800 space-y-2">
          <div className="flex items-center gap-2 text-xs text-zinc-400">
            <Layers className="w-4 h-4 text-emerald-400" />
            <span>Tổng đàn bò</span>
          </div>
          <div className="text-2xl font-black text-white">142 con</div>
          <p className="text-[11px] text-zinc-500">Đang hoạt động tại 4 chuồng</p>
        </div>

        <div className="p-5 rounded-2xl bg-zinc-900/40 border border-zinc-800 space-y-2">
          <div className="flex items-center gap-2 text-xs text-zinc-400">
            <ClipboardCheck className="w-4 h-4 text-amber-400" />
            <span>Chờ duyệt thực địa</span>
          </div>
          <div className="text-2xl font-black text-amber-400">4 phiếu</div>
          <p className="text-[11px] text-zinc-500">Từ ứng dụng Mobile gửi lên</p>
        </div>

        <div className="p-5 rounded-2xl bg-zinc-900/40 border border-zinc-800 space-y-2">
          <div className="flex items-center gap-2 text-xs text-zinc-400">
            <BarChart3 className="w-4 h-4 text-teal-400" />
            <span>Tăng trọng ADG</span>
          </div>
          <div className="text-2xl font-black text-teal-400">+1.54 kg/d</div>
          <p className="text-[11px] text-zinc-500">Bình quân chu kỳ vỗ béo</p>
        </div>

        <div className="p-5 rounded-2xl bg-zinc-900/40 border border-zinc-800 space-y-2">
          <div className="flex items-center gap-2 text-xs text-zinc-400">
            <Smartphone className="w-4 h-4 text-blue-400" />
            <span>Tài khoản Mobile</span>
          </div>
          <div className="text-2xl font-black text-blue-400">8 / 10</div>
          <p className="text-[11px] text-zinc-500">Gói Pro 500k/tháng</p>
        </div>
      </div>

      {/* Main Content Area Skeleton */}
      <div className="p-8 rounded-3xl bg-zinc-900/40 border border-dashed border-zinc-800 text-center py-16">
        <LayoutDashboard className="w-10 h-10 text-zinc-600 mx-auto mb-3" />
        <h3 className="text-sm font-bold text-zinc-300">Khu vực Biểu Đồ & Thống Kê Tổng Quan</h3>
        <p className="text-xs text-zinc-500 max-w-md mx-auto mt-1">
          {/* TODO: Gắn biểu đồ tăng trọng, trạng thái chuồng và dữ liệu thật tại đây */}
          Bạn có thể bắt đầu code các component dashboard, danh sách cảnh báo hoặc biểu đồ phân tích
          tại đây.
        </p>
      </div>
    </div>
  );
};
