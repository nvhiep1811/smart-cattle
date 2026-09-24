import React from 'react';
import { Smartphone, Plus, UserCheck } from 'lucide-react';
import { useTenantQuota } from '../../../../hooks/useTenantQuota';

export const StaffManagementPage: React.FC = () => {
  const { usedUsers, maxUsers, userPercentage, canAddStaff } = useTenantQuota();

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 p-6 rounded-3xl bg-zinc-900/60 border border-zinc-800">
        <div>
          <div className="flex items-center gap-2 text-xs font-bold text-emerald-400 mb-1">
            <Smartphone className="w-4 h-4" />
            <span>Phân quyền thực địa</span>
          </div>
          <h1 className="text-xl sm:text-2xl font-black text-white">
            Cấp Tài Khoản Ứng Dụng Mobile
          </h1>
          <p className="text-xs text-zinc-400 mt-1">
            Quản lý tài khoản đăng nhập cho công nhân, kỹ thuật viên và bác sĩ thú y làm việc tại
            chuồng
          </p>
        </div>

        <button
          disabled={!canAddStaff}
          className={`px-4 py-2.5 rounded-xl text-xs font-bold flex items-center gap-1.5 self-start sm:self-auto transition-all ${
            canAddStaff
              ? 'bg-emerald-500 hover:bg-emerald-400 text-zinc-950 cursor-pointer shadow-lg shadow-emerald-500/20'
              : 'bg-zinc-800 text-zinc-500 cursor-not-allowed'
          }`}
        >
          <Plus className="w-4 h-4" />
          <span>{canAddStaff ? 'Cấp Tài Khoản Mới' : 'Đã Đạt Giới Hạn Quota'}</span>
        </button>
      </div>

      {/* Quota Progress Summary */}
      <div className="p-5 rounded-2xl bg-zinc-900/40 border border-zinc-800 space-y-2">
        <div className="flex items-center justify-between text-xs">
          <span className="font-semibold text-zinc-300">Hạn mức tài khoản di động theo gói:</span>
          <span className="font-mono font-bold text-emerald-400">
            {usedUsers} / {maxUsers} tài khoản ({userPercentage}%)
          </span>
        </div>
        <div className="w-full h-2 bg-zinc-800 rounded-full overflow-hidden">
          <div
            className="h-full bg-emerald-500 rounded-full"
            style={{ width: `${userPercentage}%` }}
          />
        </div>
      </div>

      {/* Main Skeleton */}
      <div className="p-8 rounded-3xl bg-zinc-900/40 border border-dashed border-zinc-800 text-center py-16">
        <UserCheck className="w-10 h-10 text-zinc-600 mx-auto mb-3" />
        <h3 className="text-sm font-bold text-zinc-300">Danh Sách Nhân Viên & Phân Chuồng</h3>
        <p className="text-xs text-zinc-500 max-w-md mx-auto mt-1">
          {/* TODO: Gắn bảng danh sách tài khoản nhân viên và gán quyền chuồng phụ trách tại đây */}
          Bạn có thể bắt đầu code bảng danh sách nhân viên, nút khóa/mở tài khoản và phân quyền thao
          tác tại đây.
        </p>
      </div>
    </div>
  );
};
