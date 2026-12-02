import { useLingui } from '@lingui/react/macro';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import React, { useCallback, useEffect, useRef, useState } from 'react';
import { CircleCheck, ExternalLink, LoaderCircle, TriangleAlert } from 'lucide-react';
import { QRCodeSVG } from 'qrcode.react';
import { ApiError } from '@/api/http';
import {
  cancelOrder,
  getSubscriptionOrder,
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
import { billingKeys } from '@/hooks/queries/tenant/useFarmsBilling';
import { formatDate, formatTime, formatVnd } from '@/utils/format';
import { isOpenOrder, isOrderSettled } from '../billingModel';
import {
  clearPendingCheckout,
  extractPaymentLinkId,
  savePendingCheckout,
} from '../pendingCheckout';

// Design: "SmartCattle Gói theo trại" · A3 — pay one farm's order by PayOS QR. The dialog polls the cheap local order
// route every 3.5 s (reflecting PayOS webhooks immediately without touching PayOS rate limits) and falls back to the
// server's 30 s-rate-limited reconcile on tab return, every 35 s, and at expiry.

const COOLDOWN_S = 30;
const ORDER_POLL_MS = 3500;
const AUTO_RECONCILE_MS = 35_000;
const TAB_AWAY_RECONCILE_MS = 5000;

export const CheckoutDialog: React.FC<{
  farmName: string;
  order: SubscriptionOrder;
  onClose: () => void;
  /** Verified payment settlement was applied; billing should be re-read. */
  onPaid: () => void;
  /** The order ended unpaid at the owner's request; the farm may order again. */
  onCancelled: () => void;
}> = ({ farmName, order, onClose, onPaid, onCancelled }) => {
  const { t } = useLingui();
  const queryClient = useQueryClient();
  // Starting checkout again returns the same link; always fetch fresh state on open so reopened dialogs never show stale data.
  const checkout = useQuery({
    queryKey: billingKeys.checkout(order.id),
    queryFn: () => startCheckout(order.farmId, order.id),
    staleTime: 0,
    refetchOnMount: 'always',
    retry: 1,
  });
  const [latest, setLatest] = useState<Checkout | null>(null);
  const [waitUntil, setWaitUntil] = useState(0);
  const [rateLimitedNotice, setRateLimitedNotice] = useState(false);
  const [manualError, setManualError] = useState<string | null>(null);
  const [now, setNow] = useState(() => Date.now());
  useEffect(() => {
    const id = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(id);
  }, []);

  const cooldownUntilRef = useRef(0);
  const lastAutoCheckRef = useRef<number | null>(null);
  const lostCheckedRef = useRef(false);
  const openedHostedCheckoutRef = useRef(false);
  const hiddenAtRef = useRef<number | null>(null);
  const expiredCheckedRef = useRef(false);
  const paidNotifiedRef = useRef(false);

  const info = latest ?? checkout.data;
  const preliminaryStatus =
    latest?.settlementStatus ?? checkout.data?.settlementStatus ?? order.settlementStatus ?? null;
  const preliminaryApplied = Boolean(
    latest?.settlementAppliedAt ??
      checkout.data?.settlementAppliedAt ??
      order.settlementAppliedAt ??
      preliminaryStatus === 'APPLIED',
  );
  const preliminaryProvider = info?.providerStatus;
  const preliminaryEnded =
    preliminaryApplied ||
    preliminaryStatus === 'REQUIRES_RECONCILIATION' ||
    Boolean(order.checkoutResolvedAt) ||
    order.status === 'EXPIRED' ||
    preliminaryProvider === 'CANCELLED' ||
    preliminaryProvider === 'EXPIRED' ||
    preliminaryProvider === 'FAILED';

  // Tier 1: Lightweight DB-only order poll so webhook settlements (and background reconciliation) update UI within ~3.5 s.
  const orderPoll = useQuery({
    queryKey: billingKeys.order(order.farmId, order.id),
    queryFn: () => getSubscriptionOrder(order.farmId, order.id),
    enabled: !preliminaryEnded,
    staleTime: 0,
    refetchOnWindowFocus: true,
    refetchInterval: (query) => {
      const o = query.state.data;
      if (o) {
        if (
          isOrderSettled(o) ||
          o.settlementStatus === 'REQUIRES_RECONCILIATION' ||
          Boolean(o.checkoutResolvedAt) ||
          o.status === 'EXPIRED'
        ) {
          return false;
        }
      }
      return ORDER_POLL_MS;
    },
  });

  const liveOrder = orderPoll.data ?? order;
  const settlementStatus =
    latest?.settlementStatus ??
    orderPoll.data?.settlementStatus ??
    checkout.data?.settlementStatus ??
    order.settlementStatus ??
    null;
  const settlementAppliedAt =
    latest?.settlementAppliedAt ??
    orderPoll.data?.settlementAppliedAt ??
    checkout.data?.settlementAppliedAt ??
    order.settlementAppliedAt ??
    null;
  const applied = Boolean(settlementAppliedAt || settlementStatus === 'APPLIED');
  const needsSupport = settlementStatus === 'REQUIRES_RECONCILIATION';
  const providerStatus = info?.providerStatus;
  const activating =
    !applied &&
    !needsSupport &&
    (settlementStatus === 'VERIFIED_PENDING_APPLY' ||
      settlementStatus === 'RETRYABLE' ||
      providerStatus === 'PAID');
  const resolvedUnpaid = Boolean(liveOrder.checkoutResolvedAt) || liveOrder.status === 'EXPIRED';
  const failed =
    !applied &&
    !activating &&
    !needsSupport &&
    (resolvedUnpaid ||
      providerStatus === 'CANCELLED' ||
      providerStatus === 'EXPIRED' ||
      providerStatus === 'FAILED');
  const underpaid = !applied && !activating && !needsSupport && providerStatus === 'UNDERPAID';
  const terminal = applied || failed || needsSupport;

  const wait = Math.max(0, Math.ceil((waitUntil - now) / 1000));
  const expiresAt = info?.expiresAt ?? order.expiresAt;
  const left = Math.max(0, Math.floor((new Date(expiresAt).getTime() - now) / 1000));
  const leftText = `${Math.floor(left / 60)}:${String(left % 60).padStart(2, '0')}`;
  const locallyExpired = !terminal && !activating && left === 0;
  const plan = order.offer.name;

  useEffect(() => {
    if (applied && !paidNotifiedRef.current) {
      paidNotifiedRef.current = true;
      clearPendingCheckout(order.id);
      onPaid();
    }
  }, [applied, onPaid, order.id]);

  // Remember the active order pointer so PayOS returnUrl/cancelUrl in another tab can verify it with the backend.
  useEffect(() => {
    if (terminal || !info?.checkoutUrl) return;
    savePendingCheckout({
      farmId: order.farmId,
      orderId: order.id,
      paymentLinkId: extractPaymentLinkId(info.checkoutUrl),
      farmName,
      planName: plan,
    });
  }, [farmName, info?.checkoutUrl, order.farmId, order.id, plan, terminal]);

  const reconcile = useMutation<Checkout, Error, { silent: boolean }>({
    mutationFn: () => reconcileOrder(order.farmId, order.id),
    onSuccess: (c) => {
      setLatest(c);
      setManualError(null);
      setRateLimitedNotice(false);
      const ts = Date.now();
      const next = ts + COOLDOWN_S * 1000;
      cooldownUntilRef.current = next;
      setWaitUntil(next);
      lastAutoCheckRef.current = ts;
      void queryClient.invalidateQueries({ queryKey: billingKeys.order(order.farmId, order.id) });
    },
    onError: (e, vars) => {
      const ts = Date.now();
      lastAutoCheckRef.current = ts;
      if (e instanceof ApiError && e.status === 429) {
        const next = ts + COOLDOWN_S * 1000;
        cooldownUntilRef.current = next;
        setWaitUntil(next);
        if (!vars.silent) {
          setRateLimitedNotice(true);
          setManualError(null);
        }
        return;
      }
      if (!vars.silent) {
        setRateLimitedNotice(false);
        setManualError(e instanceof Error ? e.message : t`Không thể kiểm tra thanh toán lúc này.`);
      }
    },
  });

  const { mutate: runReconcile, isPending: isReconciling } = reconcile;
  const canAutoReconcile = Boolean(info) && !terminal && !activating && !isReconciling;

  const triggerAutoReconcile = useCallback(() => {
    const ts = Date.now();
    if (ts < cooldownUntilRef.current) return;
    cooldownUntilRef.current = ts + COOLDOWN_S * 1000;
    lastAutoCheckRef.current = ts;
    runReconcile({ silent: true });
  }, [runReconcile]);

  // The create response was lost: ask PayOS once for the link it holds instead of showing an empty QR.
  const lost = checkout.data?.status === 'RECONCILIATION_REQUIRED' && !checkout.data.checkoutUrl;
  useEffect(() => {
    if (lost && !lostCheckedRef.current) {
      lostCheckedRef.current = true;
      triggerAutoReconcile();
    }
  }, [lost, triggerAutoReconcile]);

  // Tier 2a: Periodic fallback reconcile every 35 s (covers local dev without webhooks or delayed webhooks).
  useEffect(() => {
    if (!canAutoReconcile || left === 0) return;
    if (lastAutoCheckRef.current === null) {
      lastAutoCheckRef.current = Date.now();
      return;
    }
    if (now - lastAutoCheckRef.current >= AUTO_RECONCILE_MS && now >= cooldownUntilRef.current) {
      triggerAutoReconcile();
    }
  }, [canAutoReconcile, left, now, triggerAutoReconcile]);

  // Tier 2b: Re-check when the user returns to this tab after paying on pay.payos.vn or their banking app.
  useEffect(() => {
    if (terminal) return;
    const onVisibility = () => {
      if (document.hidden) {
        hiddenAtRef.current = Date.now();
        return;
      }
      void queryClient.invalidateQueries({ queryKey: billingKeys.order(order.farmId, order.id) });
      const awayMs = hiddenAtRef.current ? Date.now() - hiddenAtRef.current : 0;
      hiddenAtRef.current = null;
      if (canAutoReconcile && (openedHostedCheckoutRef.current || awayMs >= TAB_AWAY_RECONCILE_MS)) {
        openedHostedCheckoutRef.current = false;
        triggerAutoReconcile();
      }
    };
    document.addEventListener('visibilitychange', onVisibility);
    return () => document.removeEventListener('visibilitychange', onVisibility);
  }, [canAutoReconcile, order.farmId, order.id, queryClient, terminal, triggerAutoReconcile]);

  // Tier 2c: One final reconcile when local countdown reaches 0:00 so expired links unlock a new order.
  useEffect(() => {
    if (!locallyExpired || expiredCheckedRef.current || !canAutoReconcile) return;
    if (now >= cooldownUntilRef.current) {
      expiredCheckedRef.current = true;
      triggerAutoReconcile();
    }
  }, [canAutoReconcile, locallyExpired, now, triggerAutoReconcile]);

  const [confirmElement, ask] = useConfirm();
  // Ends only when PayOS confirms nothing was paid; otherwise the order stays and says why.
  const cancel = useMutation({
    mutationFn: () => cancelOrder(order.farmId, order.id),
    onSuccess: (o) => {
      void queryClient.invalidateQueries({ queryKey: billingKeys.order(order.farmId, order.id) });
      if (isOrderSettled(o)) return;
      if (!isOpenOrder(o)) {
        clearPendingCheckout(order.id);
        onCancelled();
      }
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

  if (applied) {
    const from = formatDate(settlementAppliedAt ?? new Date(now).toISOString());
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
            {t`Ghi nhận ngày ${from}. Gói và hạn mức mới đã được áp dụng.`}
          </p>
        </div>
      </Dialog>
    );
  }

  const qrLocked = failed || locallyExpired || activating || needsSupport;
  const statusTone =
    activating
      ? 'bg-brand-soft text-brand'
      : failed || underpaid || needsSupport
        ? 'bg-danger/10 text-danger'
        : 'bg-[#b45309]/10 text-[#b45309] dark:text-[#fbbf24]';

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
            disabled={cancel.isPending || activating || needsSupport || failed}
            onClick={() => void askCancel()}
          >
            {cancel.isPending ? t`Đang huỷ…` : t`Huỷ đơn`}
          </Button>
          <span className="flex-1" />
          <Button variant="secondary" size="compact" onClick={onClose}>
            {failed ? t`Đóng` : t`Để sau`}
          </Button>
          {!failed && !needsSupport && (
            <Button
              variant="brand"
              size="compact"
              disabled={!info || isReconciling || wait > 0 || activating}
              onClick={() => {
                setRateLimitedNotice(false);
                setManualError(null);
                runReconcile({ silent: false });
              }}
            >
              {activating
                ? t`Đang kích hoạt…`
                : isReconciling
                  ? t`Đang kiểm tra…`
                  : wait > 0
                    ? t`Kiểm tra lại sau ${wait} giây`
                    : t`Kiểm tra thanh toán`}
            </Button>
          )}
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
              className={`relative rounded-2xl p-4 ${info?.qrCode ? 'bg-white shadow-[0_0_0_1px_rgba(0,0,0,.06)]' : 'ring-1 ring-inset ring-line dark:ring-white/25'}`}
            >
              {info?.qrCode ? (
                <>
                  <div className={qrLocked ? 'pointer-events-none select-none opacity-20 blur-[1px]' : undefined}>
                    <QRCodeSVG value={info.qrCode} size={212} marginSize={0} />
                  </div>
                  {qrLocked && (
                    <div className="absolute inset-0 flex flex-col items-center justify-center gap-2 rounded-2xl px-4 text-center">
                      {activating ? (
                        <CircleCheck className="h-9 w-9 text-brand" aria-hidden />
                      ) : (
                        <TriangleAlert className="h-8 w-8 text-danger" aria-hidden />
                      )}
                      <span className="text-[13px] font-bold text-ink">
                        {activating
                          ? t`Đã nhận chuyển khoản`
                          : needsSupport
                            ? t`Đang chờ Hỗ trợ đối soát`
                            : t`Mã QR đã hết hạn`}
                      </span>
                    </div>
                  )}
                </>
              ) : (
                <div className="flex h-[212px] w-[212px] items-center justify-center px-3 text-center text-[13.5px] font-semibold">
                  {info?.checkoutUrl
                    ? t`Mở trang thanh toán để lấy mã`
                    : isReconciling
                      ? t`Đang lấy mã từ PayOS…`
                      : t`PayOS chưa trả mã. Bấm Kiểm tra thanh toán sau ít phút.`}
                </div>
              )}
            </div>
            <span className="text-[13px] font-semibold text-ink-muted">
              {qrLocked ? (activating ? t`Không cần chuyển khoản lại` : t`Không dùng mã này nữa`) : t`Quét mã QR`}
            </span>
            {info?.checkoutUrl && !qrLocked && (
              <a
                href={info.checkoutUrl}
                target="_blank"
                rel="noopener noreferrer"
                onClick={() => {
                  openedHostedCheckoutRef.current = true;
                  savePendingCheckout({
                    farmId: order.farmId,
                    orderId: order.id,
                    paymentLinkId: extractPaymentLinkId(info.checkoutUrl),
                    farmName,
                    planName: plan,
                  });
                }}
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
                  {left > 0 && !failed && !activating && (
                    <span className="font-normal text-ink-muted"> · {t`còn ${leftText}`}</span>
                  )}
                  {locallyExpired && (
                    <span className="font-semibold text-danger"> · {t`đã hết hạn`}</span>
                  )}
                </span>
              </IosRow>
            </div>
            <p
              role="status"
              className={`m-0 flex items-center gap-2 rounded-xl px-3.5 py-3 text-[13.5px] font-semibold ${statusTone}`}
            >
              {failed || underpaid || needsSupport || (locallyExpired && !isReconciling) ? (
                <TriangleAlert className="h-4 w-4 shrink-0" aria-hidden />
              ) : (
                <LoaderCircle className="h-4 w-4 shrink-0 animate-spin" aria-hidden />
              )}
              {activating
                ? t`Đã nhận thanh toán · Đang kích hoạt gói…`
                : needsSupport
                  ? t`Đã ghi nhận chuyển khoản nhưng cần bộ phận Hỗ trợ đối soát để kích hoạt gói.`
                  : underpaid
                    ? t`Chuyển chưa đủ số tiền. Liên hệ Hỗ trợ để xử lý.`
                    : failed
                      ? t`Mã đã huỷ hoặc hết hạn. Đóng lại và tạo đơn mới.`
                      : locallyExpired
                        ? isReconciling
                          ? t`Mã QR đã hết hạn · Đang kiểm tra lần cuối…`
                          : t`Mã QR đã hết hạn. Đóng lại và tạo đơn mới.`
                        : t`Đang chờ chuyển khoản · Tự động cập nhật`}
            </p>
            {rateLimitedNotice && wait > 0 && !terminal && (
              <p role="status" className="m-0 text-[12.5px] text-ink-muted">
                {t`Hệ thống vừa tự kiểm tra trạng thái. Bạn có thể bấm kiểm tra thủ công sau ${wait} giây.`}
              </p>
            )}
            {manualError && (
              <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
                {manualError}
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
