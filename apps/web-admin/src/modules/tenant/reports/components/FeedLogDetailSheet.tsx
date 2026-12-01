import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { Link } from 'react-router-dom';
import { Camera, ExternalLink } from 'lucide-react';
import { ApiError } from '@/api/http';
import type { LotFeedLogItem } from '@/api/tenant/reports';
import { Button } from '@/components/ui/Button';
import { FieldLabel, Textarea } from '@/components/ui/Input';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { useVoidFeedLog } from '@/hooks/queries/tenant/useFeedTypes';
import { mealOffsetText, receivedLaterText } from './feedTimes';

const dmy = (iso: string) =>
  `${iso.slice(8, 10)}/${iso.slice(5, 7)}/${iso.slice(0, 4)} · ${iso.slice(11, 16)}`;

const vnd = (v: number | null) => {
  if (v == null) return '—';
  const n = Math.round(v).toLocaleString('vi-VN');
  return t`${n} đ`;
};

/**
 * One feed log in the history modal's side pane: provenance (feeder, approver, trough, photos, task), the price
 * it was booked at and its cost. "Huỷ bản ghi" asks for the reason in place; "Sửa giá" hands over to the pane's
 * reprice form — no dialog on top of the history.
 */
export const FeedLogDetailPane: React.FC<{
  item: LotFeedLogItem;
  outlier: boolean;
  onReprice: () => void;
  onVoided: () => void;
  onOpenTask: () => void;
  /** Outside the FCR period: when it gets counted ("tính vào FCR từ 02/12"). */
  countsFrom?: string | null;
}> = ({ item, outlier, onReprice, onVoided, onOpenTask, countsFrom }) => {
  const { t } = useLingui();
  const voidMut = useVoidFeedLog();
  const [voiding, setVoiding] = useState(false);
  const [voidReason, setVoidReason] = useState('');

  const mealLabel =
    item.meal === 'MORNING' ? t`Sáng` : item.meal === 'AFTERNOON' ? t`Chiều` : t`Khác`;
  const troughLabel =
    item.trough === 'EMPTY' ? t`Máng hết` : item.trough === 'LEFT' ? t`Máng còn` : '—';
  const approverLabel =
    item.source === 'MANUAL'
      ? t`Ghi trực tiếp`
      : item.autoApproved
        ? t`Tự động duyệt`
        : (item.approvedByName ?? '—');
  const unit = item.unit;
  const qtyText = `${item.quantity.toLocaleString('vi-VN', { maximumFractionDigits: 2 })} ${unit}`;
  const kgText =
    item.quantityKg != null
      ? `${item.quantityKg.toLocaleString('vi-VN', { maximumFractionDigits: 1 })} kg`
      : '—';
  const photoCount = item.photoCount;
  const offset = mealOffsetText(item.lateMinutes);
  const receivedLater = receivedLaterText(item.fedAt, item.receivedAt);
  const active = item.status === 'ACTIVE';

  const submitVoid = async () => {
    if (!voidReason.trim() || voidMut.isPending) return;
    try {
      await voidMut.mutateAsync({ logId: item.id, reason: voidReason.trim() });
      onVoided();
    } catch {
      // Shown next to the actions.
    }
  };

  return (
    <>
      <div className="flex min-h-0 flex-1 flex-col gap-4 overflow-y-auto px-4 py-4 [scrollbar-width:none] [&::-webkit-scrollbar]:hidden">
        <IosSection title={t`Thông tin lần cho ăn`}>
          <IosRow label={t`Thời điểm cho ăn`}>{dmy(item.fedAt)}</IosRow>
          <IosRow label={t`Bữa`}>
            {item.mealAt ? `${mealLabel} · ${dmy(item.mealAt)}` : mealLabel}
          </IosRow>
          {offset && (
            <IosRow label={t`So với bữa`}>
              <span className="inline-flex items-center gap-1.5 text-warning">
                <span aria-hidden className="h-2 w-2 rounded-full bg-warning" />
                {offset}
              </span>
            </IosRow>
          )}
          {receivedLater && item.receivedAt && (
            <IosRow label={t`Gửi lên`}>
              {dmy(item.receivedAt)}
              <span className="ml-1.5 font-normal text-ink-muted">{t`· mất sóng ${receivedLater}`}</span>
            </IosRow>
          )}
          <IosRow label={t`Số lượng`}>
            {qtyText} · {kgText}
          </IosRow>
          <IosRow label={t`Đơn giá lúc ghi`}>
            <span className={outlier ? 'font-bold text-warning' : ''}>
              {vnd(item.unitPrice)}/{unit}
              {outlier ? ` · ${t`giá lạ`}` : ''}
            </span>
          </IosRow>
          <IosRow label={t`Thành tiền`}>{vnd(item.costAmount)}</IosRow>
          <IosRow label={t`Trạng thái`}>
            {active ? (
              <span
                className={`inline-flex items-center gap-1.5 ${item.inFcrWindow ? 'text-brand' : 'text-warning'}`}
              >
                <span
                  aria-hidden
                  className={`h-2 w-2 rounded-full ${item.inFcrWindow ? 'bg-brand' : 'bg-warning'}`}
                />
                {item.inFcrWindow
                  ? t`Đã tính vào FCR`
                  : countsFrom
                    ? countsFrom.charAt(0).toUpperCase() + countsFrom.slice(1)
                    : t`Chưa tính vào FCR`}
              </span>
            ) : (
              <span className="inline-flex items-center gap-1.5 text-danger">
                <span aria-hidden className="h-2 w-2 rounded-full bg-danger" />
                <Trans>Đã huỷ</Trans>
              </span>
            )}
          </IosRow>
          {item.voidReason && <IosRow label={t`Lý do huỷ`}>{item.voidReason}</IosRow>}
          {item.replacementReason && (
            <IosRow label={t`Điều chỉnh từ bản ghi cũ`}>{item.replacementReason}</IosRow>
          )}
        </IosSection>

        <IosSection title={t`Người thực hiện & chứng từ`}>
          <IosRow label={t`Người cho ăn`}>{item.fedByName ?? '—'}</IosRow>
          <IosRow label={t`Duyệt`}>{approverLabel}</IosRow>
          <IosRow label={t`Tình trạng máng`}>{troughLabel}</IosRow>
          {item.workTaskId && (
            <IosRow label={t`Ảnh & việc gốc`}>
              <Link
                to={`/app/approvals?tab=accepted&id=${item.workTaskId}`}
                onClick={onOpenTask}
                className="inline-flex items-center gap-1.5 font-semibold text-brand-ink no-underline hover:underline"
              >
                <Camera className="h-3.5 w-3.5" aria-hidden />
                {photoCount > 0 ? t`Xem ${photoCount} ảnh & việc` : t`Mở việc cho ăn`}
                <ExternalLink className="h-3.5 w-3.5" aria-hidden />
              </Link>
            </IosRow>
          )}
        </IosSection>

        {voiding && (
          <div className="flex flex-col gap-1.5 rounded-xl border border-danger/30 bg-danger/5 p-3.5">
            <FieldLabel htmlFor="void-feed-reason" className="text-xs text-danger">
              <Trans>Lý do huỷ bản ghi cho ăn</Trans>
            </FieldLabel>
            <Textarea
              id="void-feed-reason"
              rows={2}
              required
              autoFocus
              maxLength={1000}
              value={voidReason}
              onChange={(e) => setVoidReason(e.target.value)}
              placeholder={t`Nhập lý do huỷ`}
            />
          </div>
        )}
      </div>

      {active && (
        <div className="flex shrink-0 flex-wrap items-center justify-end gap-2 border-t border-line px-4 py-3">
          {voidMut.error != null && (
            <p role="alert" className="m-0 mr-auto text-xs font-semibold text-danger">
              {voidMut.error instanceof ApiError
                ? voidMut.error.message
                : t`Không huỷ được bản ghi.`}
            </p>
          )}
          {voiding ? (
            <>
              <Button
                type="button"
                variant="secondary"
                size="compact"
                onClick={() => setVoiding(false)}
              >
                <Trans>Quay lại</Trans>
              </Button>
              <Button
                type="button"
                variant="danger"
                size="compact"
                disabled={!voidReason.trim() || voidMut.isPending}
                onClick={() => void submitVoid()}
              >
                {voidMut.isPending ? t`Đang huỷ…` : t`Xác nhận huỷ`}
              </Button>
            </>
          ) : (
            <>
              <Button
                type="button"
                variant="secondary"
                size="compact"
                onClick={() => setVoiding(true)}
              >
                <Trans>Huỷ bản ghi</Trans>
              </Button>
              <Button type="button" variant="brand" size="compact" onClick={onReprice}>
                <Trans>Sửa giá</Trans>
              </Button>
            </>
          )}
        </div>
      )}
    </>
  );
};
