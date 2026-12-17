import { useLingui, Trans } from '@lingui/react/macro';
import React, { useState } from 'react';
import { CheckCircle2, Trash2 } from 'lucide-react';
import { ApiError } from '@/api/http';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { closeDialog } from '@/components/ui/dialogActions';
import { useCompleteLot, useDeleteLot } from '@/hooks/queries/tenant/useLots';

/**
 * Confirmation dialog for removing an empty lot created by mistake.
 * If the server refuses deletion with 409 (the lot has cattle, feed, expense, sale, document or task history),
 * offers a one-click fallback to complete the lot instead so history is preserved and its barns are released.
 */
export const DeleteLotDialog: React.FC<{
  lotId: string;
  lotName: string;
  barnName?: string;
  onClose: () => void;
}> = ({ lotId, lotName, barnName, onClose }) => {
  const { t } = useLingui();
  const remove = useDeleteLot();
  const complete = useCompleteLot();
  const [hasHistory, setHasHistory] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const busy = remove.isPending || complete.isPending;

  const handleDelete = async () => {
    setError(null);
    try {
      await remove.mutateAsync(lotId);
      onClose();
    } catch (e) {
      if (e instanceof ApiError && e.status === 409) {
        setHasHistory(true);
        setError(
          t`Lô đã có lịch sử nên được giữ lại để bảo toàn sổ sách. Hãy chọn Kết thúc lô để nhả chuồng.`,
        );
      } else if (e instanceof ApiError && e.status === 403) {
        setError(t`Chỉ chủ trại được xoá lô.`);
      } else {
        setError(t`Chưa xoá được lô. Kiểm tra kết nối rồi thử lại.`);
      }
    }
  };

  const handleComplete = async () => {
    setError(null);
    try {
      await complete.mutateAsync(lotId);
      onClose();
    } catch (e) {
      if (e instanceof ApiError && e.status === 409) {
        setError(t`Chưa kết thúc được lô: kiểm tra còn bò đang nuôi hoặc phiếu bán chưa đóng.`);
      } else if (e instanceof ApiError && e.status === 403) {
        setError(t`Chỉ chủ trại được kết thúc lô.`);
      } else {
        setError(t`Chưa kết thúc được lô. Thử lại sau.`);
      }
    }
  };

  return (
    <Dialog
      title={hasHistory ? t`Kết thúc lô ${lotName}?` : t`Xoá lô ${lotName}?`}
      description={
        hasHistory
          ? t`Lô sẽ chuyển sang Đã xong, giữ nguyên toàn bộ lịch sử và nhả chuồng đang gắn.`
          : t`Chỉ xoá được lô chưa từng có bò hay lịch sử. Chuồng đang gắn sẽ trở lại trống để nhập lô mới.`
      }
      onClose={onClose}
      width="460px"
      footer={
        <div className="flex w-full items-center justify-end gap-2">
          <Button variant="secondary" size="compact" disabled={busy} onClick={closeDialog}>
            <Trans>Huỷ</Trans>
          </Button>
          {hasHistory ? (
            <Button
              variant="brand"
              size="compact"
              disabled={busy}
              icon={<CheckCircle2 className="h-4 w-4" aria-hidden />}
              onClick={() => void handleComplete()}
            >
              {complete.isPending ? t`Đang kết thúc…` : t`Kết thúc lô`}
            </Button>
          ) : (
            <Button
              variant="danger"
              size="compact"
              disabled={busy}
              icon={<Trash2 className="h-4 w-4" aria-hidden />}
              onClick={() => void handleDelete()}
            >
              {remove.isPending ? t`Đang xoá…` : t`Xoá lô`}
            </Button>
          )}
        </div>
      }
    >
      <div className="flex flex-col gap-3">
        {barnName && (
          <p className="m-0 text-sm text-ink-muted">
            {t`Chuồng sẽ được nhả về trống:`}{' '}
            <strong className="font-semibold text-ink">{barnName}</strong>
          </p>
        )}
        {error && (
          <p
            role="alert"
            className="m-0 rounded-xl bg-danger-soft px-3.5 py-2.5 text-xs font-semibold text-danger"
          >
            {error}
          </p>
        )}
      </div>
    </Dialog>
  );
};
