import React from 'react';
import { CreditCard, Crown, CheckCircle2 } from 'lucide-react';
import { useTenant } from '../../../../hooks/useTenant';

export const SubscriptionPage: React.FC = () => {
  const { subscription } = useTenant();

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 p-6 rounded-3xl bg-zinc-900/60 border border-zinc-800">
        <div>
          <div className="flex items-center gap-2 text-xs font-bold text-amber-400 mb-1">
            <Crown className="w-4 h-4" />
            <span>Gói Dịch Vụ SaaS</span>
          </div>
          <h1 className="text-xl sm:text-2xl font-black text-white">Gói Cước & Hạn Mức Sử Dụng</h1>
          <p className="text-xs text-zinc-400 mt-1">
            Gói hiện tại:{' '}
            <strong className="text-emerald-400">
              {subscription?.planName || 'Gói Chuyên Nghiệp (500k/tháng)'}
            </strong>
          </p>
        </div>
      </div>

      {/* Main Skeleton */}
      <div className="p-8 rounded-3xl bg-zinc-900/40 border border-dashed border-zinc-800 text-center py-16">
        <CreditCard className="w-10 h-10 text-zinc-600 mx-auto mb-3" />
        <h3 className="text-sm font-bold text-zinc-300">
          Bảng So Sánh Gói & Cổng Thanh Toán VietQR
        </h3>
        <p className="text-xs text-zinc-500 max-w-md mx-auto mt-1 mb-4">
          {/* TODO: Gắn bảng so sánh các gói 200k, 500k, 1M và modal tạo mã QR chuyển khoản tại đây */}
          Bạn có thể bắt đầu code các thẻ gói cước và luồng thanh toán gia hạn dịch vụ tại đây.
        </p>
        <div className="inline-flex items-center gap-2 text-xs font-semibold text-emerald-400 bg-emerald-500/10 px-3.5 py-1.5 rounded-full border border-emerald-500/20">
          <CheckCircle2 className="w-3.5 h-3.5" />
          <span>Đã kích hoạt hạn mức 10 tài khoản Mobile</span>
        </div>
      </div>
    </div>
  );
};
