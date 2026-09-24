import React from 'react';
import { Crown, Building2, Plus } from 'lucide-react';

export const PlatformTenantsPage: React.FC = () => {
  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 p-6 rounded-3xl bg-zinc-900/60 border border-zinc-800">
        <div>
          <div className="flex items-center gap-2 text-xs font-bold text-amber-400 mb-1">
            <Crown className="w-4 h-4" />
            <span>Cổng Quản Trị Hệ Thống (SaaS Owner)</span>
          </div>
          <h1 className="text-xl sm:text-2xl font-black text-white">
            Quản Lý Trang Trại Khách Hàng (Tenants)
          </h1>
          <p className="text-xs text-zinc-400 mt-1">
            Danh sách tất cả các trang trại đang thuê sử dụng hệ thống SmartCattle
          </p>
        </div>
        <button className="px-4 py-2.5 rounded-xl bg-purple-600 hover:bg-purple-500 text-white font-bold text-xs flex items-center gap-1.5 self-start sm:self-auto cursor-pointer transition-all">
          <Plus className="w-4 h-4" />
          <span>Tạo Trang Trại Mới</span>
        </button>
      </div>

      {/* Main Skeleton */}
      <div className="p-8 rounded-3xl bg-zinc-900/40 border border-dashed border-zinc-800 text-center py-16">
        <Building2 className="w-10 h-10 text-zinc-600 mx-auto mb-3" />
        <h3 className="text-sm font-bold text-zinc-300">Danh Sách Khách Hàng & Doanh Thu MRR</h3>
        <p className="text-xs text-zinc-500 max-w-md mx-auto mt-1">
          {/* TODO: Gắn bảng quản trị các Tenant, trạng thái kích hoạt và gói cước tại đây */}
          Bạn có thể bắt đầu code bảng quản lý khách hàng thuê phần mềm và thống kê doanh thu toàn
          sàn tại đây.
        </p>
      </div>
    </div>
  );
};
