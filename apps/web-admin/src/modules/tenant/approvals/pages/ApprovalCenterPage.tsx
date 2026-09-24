import React, { useState } from 'react';
import { ClipboardCheck, Check, X, Smartphone } from 'lucide-react';

interface MockApprovalItem {
  id: string;
  type: string;
  title: string;
  submitter: string;
  time: string;
  status: 'PENDING' | 'APPROVED' | 'REJECTED';
}

export const ApprovalCenterPage: React.FC = () => {
  const [items, setItems] = useState<MockApprovalItem[]>([
    {
      id: '1',
      type: 'BỆNH DA AI',
      title: 'Ca bệnh da do AI phát hiện tại chuồng 02 (Bò VN-BV-1004)',
      submitter: 'Lê Hoàng Long (Thú y)',
      time: '10 phút trước',
      status: 'PENDING',
    },
    {
      id: '2',
      type: 'NHẬP ĐÀN',
      title: 'Phiếu quét thẻ tai RFID nhập đàn mới (15 cá thể)',
      submitter: 'Trần Văn Nam (Kỹ thuật)',
      time: '45 phút trước',
      status: 'PENDING',
    },
  ]);

  const handleAction = (id: string, newStatus: 'APPROVED' | 'REJECTED') => {
    setItems((prev) =>
      prev.map((item) => (item.id === id ? { ...item, status: newStatus } : item)),
    );
  };

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="p-6 rounded-3xl bg-zinc-900/60 border border-zinc-800 flex flex-col sm:flex-row sm:items-center justify-between gap-4">
        <div>
          <div className="flex items-center gap-2 text-xs font-bold text-amber-400 mb-1">
            <ClipboardCheck className="w-4 h-4" />
            <span>Phê duyệt thực địa</span>
          </div>
          <h1 className="text-xl sm:text-2xl font-black text-white">
            Trung Tâm Duyệt Dữ Liệu Từ Mobile
          </h1>
          <p className="text-xs text-zinc-400 mt-1">
            Duyệt các đề xuất tiêm thuốc, phát hiện bệnh AI và nhập/xuất bò do nhân viên đẩy lên từ
            app di động.
          </p>
        </div>
      </div>

      {/* List */}
      <div className="space-y-3">
        {items.map((item) => (
          <div
            key={item.id}
            className="p-5 rounded-2xl bg-zinc-900/40 border border-zinc-800 flex flex-col sm:flex-row sm:items-center justify-between gap-4"
          >
            <div className="space-y-1">
              <div className="flex items-center gap-2">
                <span className="text-[10px] font-bold px-2 py-0.5 rounded bg-emerald-500/10 text-emerald-400 border border-emerald-500/20">
                  {item.type}
                </span>
                <span className="text-xs text-zinc-500 flex items-center gap-1">
                  <Smartphone className="w-3 h-3" /> {item.time}
                </span>
              </div>
              <h3 className="text-sm font-bold text-white">{item.title}</h3>
              <p className="text-xs text-zinc-400">Người gửi: {item.submitter}</p>
            </div>

            <div className="flex items-center gap-2 shrink-0">
              {item.status === 'PENDING' ? (
                <>
                  <button
                    onClick={() => handleAction(item.id, 'APPROVED')}
                    className="px-4 py-2 rounded-xl bg-emerald-500 hover:bg-emerald-400 text-zinc-950 text-xs font-bold flex items-center gap-1 cursor-pointer transition-all"
                  >
                    <Check className="w-3.5 h-3.5" /> Duyệt
                  </button>
                  <button
                    onClick={() => handleAction(item.id, 'REJECTED')}
                    className="px-4 py-2 rounded-xl bg-zinc-800 hover:bg-zinc-700 text-zinc-300 text-xs font-semibold flex items-center gap-1 cursor-pointer transition-all"
                  >
                    <X className="w-3.5 h-3.5" /> Từ chối
                  </button>
                </>
              ) : (
                <span
                  className={`text-xs font-bold px-3 py-1.5 rounded-xl ${
                    item.status === 'APPROVED'
                      ? 'bg-emerald-500/20 text-emerald-400'
                      : 'bg-rose-500/20 text-rose-400'
                  }`}
                >
                  {item.status === 'APPROVED' ? 'Đã duyệt' : 'Đã từ chối'}
                </span>
              )}
            </div>
          </div>
        ))}
      </div>
    </div>
  );
};
