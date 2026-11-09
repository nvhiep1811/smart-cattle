import { Trans } from '@lingui/react/macro';
import React from 'react';
import { Camera, Sparkles, Upload } from 'lucide-react';

export const HealthAiScanPage: React.FC = () => {
  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 p-6 rounded-3xl bg-zinc-900/60 border border-zinc-800">
        <div>
          <div className="flex items-center gap-2 text-xs font-bold text-emerald-400 mb-1">
            <Sparkles className="w-4 h-4" />
            <span>
              <Trans>Thị giác máy tính AI</Trans>
            </span>
          </div>
          <h1 className="text-xl sm:text-2xl font-black text-white">
            <Trans>Chẩn Đoán Bệnh Ngoài Da Đàn Bò</Trans>
          </h1>
          <p className="text-xs text-zinc-400 mt-1">
            <Trans>
              Giám sát các ca phát hiện viêm da nổi cục, lở mồm long móng từ hình ảnh thực địa
            </Trans>
          </p>
        </div>
      </div>

      {/* Main Skeleton */}
      <div className="p-8 rounded-3xl bg-zinc-900/40 border border-dashed border-zinc-800 text-center py-16">
        <Camera className="w-10 h-10 text-zinc-600 mx-auto mb-3" />
        <h3 className="text-sm font-bold text-zinc-300">
          <Trans>Khu vực Giám Sát & Chẩn Đoán Ảnh AI</Trans>
        </h3>
        <p className="text-xs text-zinc-500 max-w-md mx-auto mt-1 mb-4">
          <Trans>
            {/* TODO: Gắn kết nối tới FastAPI AI Service để tải ảnh lên và nhận diện bệnh ngoài da */}
            Bạn có thể bắt đầu code luồng tải ảnh, gọi API AI nhận diện và hiển thị hộp phân tích
            tại đây.
          </Trans>
        </p>
        <button className="px-4 py-2 rounded-xl bg-zinc-800 hover:bg-zinc-700 text-zinc-300 text-xs font-semibold inline-flex items-center gap-1.5 border border-zinc-700">
          <Upload className="w-3.5 h-3.5" />
          <span>
            <Trans>Tải Ảnh Thử Nghiệm</Trans>
          </span>
        </button>
      </div>
    </div>
  );
};
