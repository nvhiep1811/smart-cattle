import { Trans } from '@lingui/react/macro';
import React from 'react';
import { Camera, Sparkles } from 'lucide-react';

/**
 * AI chẩn đoán bệnh (web): not built yet. Skin scans are taken by workers in the field app; this page says so instead
 * of offering a test upload that does nothing.
 */
export const HealthAiScanPage: React.FC = () => {
  return (
    <div className="space-y-6">
      <div className="p-6 rounded-3xl bg-zinc-900/60 border border-zinc-800">
        <div className="flex items-center gap-2 text-xs font-bold text-emerald-400 mb-1">
          <Sparkles className="w-4 h-4" aria-hidden />
          <span>
            <Trans>Thị giác máy tính AI</Trans>
          </span>
        </div>
        <h1 className="text-xl sm:text-2xl font-black text-white">
          <Trans>Chẩn Đoán Bệnh Ngoài Da Đàn Bò</Trans>
        </h1>
      </div>

      <div className="p-8 rounded-3xl bg-zinc-900/40 border border-dashed border-zinc-800 text-center py-16">
        <Camera className="w-10 h-10 text-zinc-600 mx-auto mb-3" aria-hidden />
        <h2 className="text-sm font-bold text-zinc-300">
          <Trans>Màn xem kết quả quét trên web đang được xây dựng</Trans>
        </h2>
        <p className="text-xs text-zinc-500 max-w-md mx-auto mt-1">
          <Trans>
            Nhân viên quét da bò bằng app hiện trường. AI chỉ phân loại viêm da nổi cục (LSD) hoặc
            khoẻ, để hỗ trợ sàng lọc, không thay thế chẩn đoán thú y.
          </Trans>
        </p>
      </div>
    </div>
  );
};
