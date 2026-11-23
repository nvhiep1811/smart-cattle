import { useLingui } from '@lingui/react/macro';
import { useMutation, useQuery } from '@tanstack/react-query';
import React, { useEffect, useState } from 'react';
import { CircleCheck, ExternalLink, LoaderCircle, TriangleAlert } from 'lucide-react';
import { QRCodeSVG } from 'qrcode.react';
import { ApiError } from '@/api/http';
import {
  cancelOrder,
  reconcileOrder,
  startCheckout,
  type Checkout,
  type SubscriptionOrder,
} from '@/api/tenant/subscription';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { IosRow } from '@/components/ui/IosPanel';
import { groupedListClass } from '@/components/ui/classes';
import { QueryState } from '@/components/ui/QueryState';
import { useConfirm } from '@/components/ui/useConfirm';
import { formatDate, formatTime, formatVnd } from '@/utils/format';
import { isOpenOrder } from '../billingModel';

// Design: "SmartCattle Gói theo trại" · A3 — pay one farm's order by PayOS QR. The page never trusts a redirect: only
// the server's reconcile says PAID, and it allows one check per 30 s.

const COOLDOWN_S = 30;

export const CheckoutDialog: React.FC<{
  farmName: string;
  order: SubscriptionOrder;
  onClose: () => void;
  /** PayOS reported the order paid; billing should be re-read. */
  onPaid: () => void;
  /** The order ended unpaid at the owner's request; the farm may order again. */
  onCancelled: () => void;
}> = ({ farmName, order, onClose, onPaid, onCancelled }) => {
  const { t } = useLingui();
  // Starting checkout again returns the same link, so a reopened dialog shows the QR it showed before.
  const checkout = useQuery({
    queryKey: ['billing', 'checkout', order.id],
    queryFn: () => startCheckout(order.farmId, order.id),
    staleTime: Infinity,
    retry: 1,
  });
  const [latest, setLatest] = useState<Checkout | null>(null);
  const [waitUntil, setWaitUntil] = useState(0);
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const id = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(id);
  }, []);

  const reconcile = useMutation({
    mutationFn: () => reconcileOrder(order.farmId, order.id),
    onSuccess: (c) => {
      setLatest(c);
      setWaitUntil(Date.now() + COOLDOWN_S * 1000);
      if (c.providerStatus === 'PAID') onPaid();
    },
    onError: (e) => {
      if (e instanceof ApiError && e.status === 429) setWaitUntil(Date.now() + COOLDOWN_S * 1000);
    },
  });

  // The create response was lost: ask PayOS once for the link it holds instead of showing an empty QR.
  const lost = checkout.data?.status === 'RECONCILIATION_REQUIRED' && !checkout.data.checkoutUrl;
  const { mutate: check } = reconcile;
  useEffect(() => {
    if (lost) check();
  }, [lost, check]);

  const [confirmElement, ask] = useConfirm();
  // Ends only when PayOS confirms nothing was paid; otherwise the order stays and says why.
  const cancel = useMutation({
    mutationFn: () => cancelOrder(order.farmId, order.id),
    onSuccess: (o) => {
      if (!isOpenOrder(o)) onCancelled();
    },
  });
  const askCancel = async () => {
    const ok = await ask({
      title: t`Huỷ đơn thanh toán?`,
      body: t`Mã QR sẽ không dùng được nữa và trại có thể chọn gói khác. Nếu bạn đã chuyển khoản, hệ thống vẫn ghi nhận và không huỷ.`,
      confirm: t`Huỷ đơn`,
      cancel: t`Giữ đơn`,
      danger: true,
    });
    if (ok) cancel.mutate();
  };

  const info = latest ?? checkout.data;
  const paid = info?.providerStatus === 'PAID';
  const wait = Math.max(0, Math.ceil((waitUntil - now) / 1000));
  const expiresAt = info?.expiresAt ?? order.expiresAt;
  const left = Math.max(0, Math.floor((new Date(expiresAt).getTime() - now) / 1000));
  const leftText = `${Math.floor(left / 60)}:${String(left % 60).padStart(2, '0')}`;
  const plan = order.offer.name;

  if (paid) {
    const from = formatDate(new Date(now).toISOString());
    return (
      <Dialog
        title={t`Đã thanh toán`}
        onClose={onClose}
        size="sm"
        footer={
          <Button variant="brand" size="compact" onClick={onClose}>
            {t`Xong`}
          </Button>
        }
      >
        <div className="flex flex-col items-center gap-3 py-6 text-center">
          <CircleCheck className="h-14 w-14 text-brand" aria-hidden />
          <p className="m-0 text-lg font-extrabold text-ink">{t`${farmName} đã lên ${plan}`}</p>
          <p className="m-0 text-[13px] text-ink-muted">
            {t`Ghi nhận ngày ${from}. Hạn mức mới áp dụng ngay khi hệ thống đối soát xong.`}
          </p>
        </div>
      </Dialog>
    );
  }

  const status = info?.providerStatus;
  const failed = status === 'CANCELLED' || status === 'EXPIRED' || status === 'FAILED';

  return (
    <Dialog
      title={t`Thanh toán · ${farmName}`}
      onClose={onClose}
      width="760px"
      footer={
        <>
          <Button
            variant="secondary"
            size="compact"
            className="text-danger!"
            disabled={cancel.isPending}
            onClick={() => void askCancel()}
          >
            {cancel.isPending ? t`Đang huỷ…` : t`Huỷ đơn`}
          </Button>
          <span className="flex-1" />
          <Button variant="secondary" size="compact" onClick={onClose}>
            {t`Để sau`}
          </Button>
          <Button
            variant="brand"
            size="compact"
            disabled={!info || reconcile.isPending || wait > 0}
            onClick={() => reconcile.mutate()}
          >
            {reconcile.isPending
              ? t`Đang kiểm tra…`
              : wait > 0
                ? t`Kiểm tra lại sau ${wait} giây`
                : t`Kiểm tra thanh toán`}
          </Button>
        </>
      }
    >
      <QueryState
        isLoading={checkout.isLoading}
        error={checkout.error}
        onRetry={() => void checkout.refetch()}
      >
        <div className="grid gap-6 py-2 md:grid-cols-[260px_minmax(0,1fr)]">
          <div className="flex flex-col items-center gap-3">
            {/* White only behind a real QR: the glass sheet paints every word white, so a placeholder sits on glass. */}
            <div
              className={`rounded-2xl p-4 ${info?.qrCode ? 'bg-white shadow-[0_0_0_1px_rgba(0,0,0,.06)]' : 'ring-1 ring-inset ring-line dark:ring-white/25'}`}
            >
              {info?.qrCode ? (
                <QRCodeSVG value={info.qrCode} size={212} marginSize={0} />
              ) : (
                <div className="flex h-[212px] w-[212px] items-center justify-center px-3 text-center text-[13.5px] font-semibold">
                  {info?.checkoutUrl
                    ? t`Mở trang thanh toán để lấy mã`
                    : reconcile.isPending
                      ? t`Đang lấy mã từ PayOS…`
                      : t`PayOS chưa trả mã. Bấm Kiểm tra thanh toán sau ít phút.`}
                </div>
              )}
            </div>
            <span className="text-[13px] font-semibold text-ink-muted">{t`Quét mã QR`}</span>
            {info?.checkoutUrl && (
              <a
                href={info.checkoutUrl}
                target="_blank"
                rel="noopener noreferrer"
                className="inline-flex items-center gap-1.5 text-[13px] font-semibold text-brand no-underline hover:underline"
              >
                {t`Mở trang thanh toán`}
                <ExternalLink className="h-3.5 w-3.5" aria-hidden />
              </a>
            )}
          </div>
          <div className="flex flex-col gap-4">
            <div className={groupedListClass}>
              <IosRow label={t`Trang trại`}>{farmName}</IosRow>
              <IosRow label={t`Gói`}>{plan}</IosRow>
              <IosRow label={t`Số tiền`}>
                <span className="text-[17px] font-extrabold tabular-nums">
                  {formatVnd(info?.amount ?? order.offer.price)}
                </span>
              </IosRow>
              <IosRow label={t`Mã hết hạn`}>
                <span className="tabular-nums">
                  {formatTime(expiresAt)}
                  {left > 0 && (
                    <span className="font-normal text-ink-muted"> · {t`còn ${leftText}`}</span>
                  )}
                </span>
              </IosRow>
            </div>
            <p
              role="status"
              className={`m-0 flex items-center gap-2 rounded-xl px-3.5 py-3 text-[13.5px] font-semibold ${
                failed || status === 'UNDERPAID'
                  ? 'bg-danger/10 text-danger'
                  : 'bg-[#b45309]/10 text-[#b45309] dark:text-[#fbbf24]'
              }`}
            >
              {failed || status === 'UNDERPAID' ? (
                <TriangleAlert className="h-4 w-4 shrink-0" aria-hidden />
              ) : (
                <LoaderCircle className="h-4 w-4 shrink-0 animate-spin" aria-hidden />
              )}
              {status === 'UNDERPAID'
                ? t`Chuyển chưa đủ số tiền. Liên hệ Hỗ trợ để xử lý.`
                : failed
                  ? t`Mã đã huỷ hoặc hết hạn. Đóng lại và tạo đơn mới.`
                  : t`Đang chờ chuyển khoản`}
            </p>
            {reconcile.error &&
              !(reconcile.error instanceof ApiError && reconcile.error.status === 429) && (
                <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
                  {reconcile.error.message}
                </p>
              )}
            {(cancel.error || (cancel.data && isOpenOrder(cancel.data))) && (
              <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
                {cancel.error
                  ? cancel.error.message
                  : t`PayOS chưa xác nhận huỷ, có thể tiền đã chuyển. Bấm Kiểm tra thanh toán.`}
              </p>
            )}
          </div>
        </div>
      </QueryState>
      {confirmElement}
    </Dialog>
  );
};
