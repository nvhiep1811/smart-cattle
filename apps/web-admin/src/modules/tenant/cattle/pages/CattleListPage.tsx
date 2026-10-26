import React from 'react';
import { Layers, Plus, Search, Filter } from 'lucide-react';

export const CattleListPage: React.FC = () => {
  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 p-6 rounded-3xl bg-zinc-900/60 border border-zinc-800">
        <div>
          <h1 className="text-xl sm:text-2xl font-black text-white">Hồ Sơ Quản Lý Đàn Bò</h1>
          <p className="text-xs text-zinc-400 mt-1">
            Danh sách cá thể bò, thẻ tai RFID và phân bổ chuồng nuôi
          </p>
        </div>
        <button className="px-4 py-2.5 rounded-xl bg-emerald-500 hover:bg-emerald-400 text-zinc-950 font-bold text-xs flex items-center gap-1.5 self-start sm:self-auto cursor-pointer transition-all">
          <Plus className="w-4 h-4" />
          <span>Thêm Bò Mới</span>
        </button>
      </div>

      {/* Filter / Search Bar Skeleton */}
      <div className="flex flex-col sm:flex-row items-center gap-3">
        <div className="relative flex-1 w-full">
          <Search className="w-4 h-4 text-zinc-500 absolute left-3.5 top-1/2 -translate-y-1/2" />
          <input
            type="text"
            placeholder="Tìm theo mã thẻ tai RFID, giống bò, mã chuồng..."
            className="w-full pl-10 pr-4 py-2 rounded-xl bg-zinc-900 border border-zinc-800 text-xs text-white focus:outline-none focus:border-emerald-500"
          />
        </div>
        <button className="px-4 py-2 rounded-xl bg-zinc-900 border border-zinc-800 text-zinc-300 text-xs font-medium flex items-center gap-1.5">
          <Filter className="w-3.5 h-3.5" />
          <span>Lọc Chuồng</span>
        </button>
      </div>

      {/* Table Container Skeleton */}
      <div className="p-8 rounded-3xl bg-zinc-900/40 border border-dashed border-zinc-800 text-center py-16">
        <Layers className="w-10 h-10 text-zinc-600 mx-auto mb-3" />
        <h3 className="text-sm font-bold text-zinc-300">Danh Sách Cá Thể Bò (Cattle Grid)</h3>
        <p className="text-xs text-zinc-500 max-w-md mx-auto mt-1">
          {/* TODO: Gắn bảng dữ liệu cá thể bò, RFID và phân trang API tại đây */}
          Bạn có thể bắt đầu code bảng hiển thị danh sách bò, popup xem chi tiết cá thể hoặc lịch sử
          tiêm phòng tại đây.
        </p>
      </div>
    </div>
  );
};
