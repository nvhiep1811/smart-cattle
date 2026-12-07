import { useLingui } from '@lingui/react/macro';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ArrowLeft,
  CircleCheck,
  CreditCard,
  LoaderCircle,
  QrCode,
  RefreshCw,
  TriangleAlert,
} from 'lucide-react';
import { useLocation, useNavigate } from 'react-router-dom';
import { ApiError } from '@/api/http';
import {
  cancelOrder,
  getSubscriptionOrder,
  reconcileOrder,
  type Checkout,
} from '@/api/tenant/subscription';
import { Button } from '@/components/ui/Button';
import { IosRow } from '@/components/ui/IosPanel';
import { groupedListClass } from '@/components/ui/classes';
import { useConfirm } from '@/components/ui/useConfirm';
import {
  billingKeys,
  useFarmsBilling,
  useRefreshBilling,
} from '@/hooks/queries/tenant/useFarmsBilling';
import { useAuth } from '@/hooks/useAuth';
import { useFarmSession } from '@/hooks/useFarmSession';
import { formatDate, formatVnd } from '@/utils/format';
import { isOpenOrder, isOrderSettled } from '../billingModel';
import {
  clearPendingCheckout,
  parseSafePayOsLinkId,
  readPendingCheckout,
} from '../pendingCheckout';

const COOLDOWN_S = 30;
const ORDER_POLL_MS = 3500;
const AUTO_RECONCILE_MS = 35_000;

interface ResolvedTarget {
  farmId: string;
  orderId: string;
  farmName: string;
  planName: string;
}

export const PayOsCallbackPage: React.FC<{ mode: 'return' | 'cancel' }> = ({ mode }) => {
  const { t } = useLingui();
  const { apiUser } = useAuth();
  const { farms } = useFarmSession();
  const location = useLocation();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const refresh = useRefreshBilling();
  const [confirmElement, ask] = useConfirm();

  // Read only the optional PayOS paymentLinkId hint once, then strip query params from the address bar.
  // Never trust status/code/cancel query parameters as proof of payment or cancellation.
  const [urlLinkId] = useState<string | null>(() => parseSafePayOsLinkId(location.search));
  useEffect(() => {
    if (location.search) {
      navigate(location.pathname, { replace: true });
    }
  }, [location.pathname, location.search, navigate]);

  const ownedIds = useMemo(
    () =>
      (apiUser?.memberships ?? [])
        .filter((m) => m.status === 'ACTIVE' && m.role === 'FARM_OWNER')
        .map((m) => m.farmId),
    [apiUser],
  );
  const billing = useFarmsBilling(ownedIds);

  // Lock the matched target once found so clearing localStorage after settlement keeps the receipt on screen.
  const [lockedTarget, setLockedTarget] = useState<ResolvedTarget | null>(null);
  const fallbackRefreshedRef = useRef(false);

  const candidateTarget = useMemo<ResolvedTarget | null>(() => {
    if (ownedIds.length === 0) return null;
    const farmNameOf = (farmId: string, fallback = '') =>
      farms.find((f) => f.id === farmId)?.name ?? fallback;

    const hint = readPendingCheckout(ownedIds, urlLinkId);
    if (hint) {
      return {
        farmId: hint.farmId,
        orderId: hint.orderId,
        farmName: farmNameOf(hint.farmId, hint.farmName),
        planName: hint.planName,
      };
    }

    if (billing.isLoading) return null;

    const openEntries: ResolvedTarget[] = [];
    for (const farmId of ownedIds) {
      const fb = billing.byFarm.get(farmId);
      for (const order of fb?.openOrders ?? []) {
        openEntries.push({
          farmId,
          orderId: order.id,
          farmName: farmNameOf(farmId),
          planName: order.offer.name,
        });
      }
    }
    return openEntries.length === 1 ? openEntries[0] : null;
  }, [billing.byFarm, billing.isLoading, farms, ownedIds, urlLinkId]);

  const target = lockedTarget ?? candidateTarget;
  if (!lockedTarget && candidateTarget) {
    setLockedTarget(candidateTarget);
  }

  const resolvingTarget = !target && (!apiUser || billing.isLoading);

  useEffect(() => {
    if (!resolvingTarget && !target && !fallbackRefreshedRef.current) {
      fallbackRefreshedRef.current = true;
      void refresh();
    }
  }, [refresh, resolvingTarget, target]);

  const [latestCheckout, setLatestCheckout] = useState<Checkout | null>(null);
  const [waitUntil, setWaitUntil] = useState(0);
  const [rateLimitedNotice, setRateLimitedNotice] = useState(false);
  const [manualError, setManualError] = useState<string | null>(null);
  const [now, setNow] = useState(() => Date.now());

  const cooldownUntilRef = useRef(0);
  const lastAutoCheckRef = useRef<number | null>(null);
  const initialReconciledRef = useRef(false);
  const settledHandledRef = useRef(false);
  const endedHandledRef = useRef(false);

  useEffect(() => {
    const id = window.setInterval(() => setNow(Date.now()), 1000);
    return () => window.clearInterval(id);
  }, []);

  const orderQuery = useQuery({
    queryKey: target
      ? billingKeys.order(target.farmId, target.orderId)
      : (['billing', 'order', 'none'] as const),
    queryFn: () => getSubscriptionOrder(target!.farmId, target!.orderId),
    enabled: Boolean(target),
    staleTime: 0,
    refetchOnWindowFocus: true,
    refetchInterval: (query) => {
      const o = query.state.data;
      if (!o) return ORDER_POLL_MS;
      if (
        isOrderSettled(o) ||
        o.settlementStatus === 'REQUIRES_RECONCILIATION' ||
        Boolean(o.checkoutResolvedAt) ||
        o.status === 'EXPIRED'
      ) {
        return false;
      }
      return ORDER_POLL_MS;
    },
  });

  const order = orderQuery.data;
  const settlementStatus =
    latestCheckout?.settlementStatus ?? order?.settlementStatus ?? null;
  const settlementAppliedAt =
    latestCheckout?.settlementAppliedAt ?? order?.settlementAppliedAt ?? null;
  const providerStatus = latestCheckout?.providerStatus ?? null;

  const applied = Boolean(settlementAppliedAt || settlementStatus === 'APPLIED');
  const needsSupport = settlementStatus === 'REQUIRES_RECONCILIATION';
  const activating =
    !applied &&
    !needsSupport &&
    (settlementStatus === 'VERIFIED_PENDING_APPLY' ||
      settlementStatus === 'RETRYABLE' ||
      providerStatus === 'PAID');
  const resolvedUnpaid =
    Boolean(order?.checkoutResolvedAt) ||
    order?.status === 'EXPIRED' ||
    providerStatus === 'CANCELLED' ||
    providerStatus === 'EXPIRED' ||
    providerStatus === 'FAILED';
  const endedUnpaid = !applied && !activating && !needsSupport && resolvedUnpaid;
  const underpaid = !applied && !activating && !needsSupport && providerStatus === 'UNDERPAID';
  const terminal = applied || endedUnpaid || needsSupport;

  const reconcile = useMutation<Checkout, Error, { silent: boolean }>({
    mutationFn: () => reconcileOrder(target!.farmId, target!.orderId),
    onSuccess: (c) => {
      setLatestCheckout(c);
      setManualError(null);
      setRateLimitedNotice(false);
      const ts = Date.now();
      const next = ts + COOLDOWN_S * 1000;
      cooldownUntilRef.current = next;
      setWaitUntil(next);
      lastAutoCheckRef.current = ts;
      if (target) {
        void queryClient.invalidateQueries({
          queryKey: billingKeys.order(target.farmId, target.orderId),
        });
      }
    },
    onError: (err, vars) => {
      const ts = Date.now();
      lastAutoCheckRef.current = ts;
      if (err instanceof ApiError && err.status === 429) {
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
        setManualError(err instanceof Error ? err.message : t`Không thể kiểm tra thanh toán lúc này.`);
      }
    },
  });

  const { mutate: runReconcile, isPending: isReconciling } = reconcile;

  const triggerAutoReconcile = useCallback(() => {
    if (!target) return;
    const ts = Date.now();
    if (ts < cooldownUntilRef.current) return;
    cooldownUntilRef.current = ts + COOLDOWN_S * 1000;
    lastAutoCheckRef.current = ts;
    runReconcile({ silent: true });
  }, [runReconcile, target]);

  // Run one initial backend reconciliation as soon as the local order snapshot loads (if still open).
  // On cancelUrl this captures PayOS's CANCELLED state immediately (PayOS sends no cancel webhook)
  // while still crediting any payment that arrived right before cancel.
  useEffect(() => {
    if (!target || !order || initialReconciledRef.current) return;
    if (terminal || activating || !isOpenOrder(order)) return;
    if (order.status === 'PREPARED') return;
    initialReconciledRef.current = true;
    triggerAutoReconcile();
  }, [activating, order, target, terminal, triggerAutoReconcile]);

  // Periodic fallback reconcile while waiting on the return route.
  useEffect(() => {
    if (mode !== 'return' || !target || !order || terminal || activating || isReconciling) return;
    if (order.status === 'PREPARED') return;
    if (lastAutoCheckRef.current === null) {
      lastAutoCheckRef.current = Date.now();
      return;
    }
    if (now - lastAutoCheckRef.current >= AUTO_RECONCILE_MS && now >= cooldownUntilRef.current) {
      triggerAutoReconcile();
    }
  }, [activating, isReconciling, mode, now, order, target, terminal, triggerAutoReconcile]);

  // Clean localStorage hint and refresh billing board when settlement or unpaid closure is confirmed.
  useEffect(() => {
    if (applied && target && !settledHandledRef.current) {
      settledHandledRef.current = true;
      clearPendingCheckout(target.orderId);
      void refresh(target.farmId);
    }
  }, [applied, refresh, target]);

  useEffect(() => {
    if (endedUnpaid && target && !endedHandledRef.current) {
      endedHandledRef.current = true;
      clearPendingCheckout(target.orderId);
      void refresh(target.farmId);
    }
  }, [endedUnpaid, refresh, target]);

  const cancel = useMutation({
    mutationFn: () => cancelOrder(target!.farmId, target!.orderId),
    onSuccess: (updated) => {
      if (!target) return;
      void queryClient.invalidateQueries({
        queryKey: billingKeys.order(target.farmId, target.orderId),
      });
      if (!isOpenOrder(updated)) {
        clearPendingCheckout(target.orderId);
        void refresh(target.farmId);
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

  const wait = Math.max(0, Math.ceil((waitUntil - now) / 1000));
  const farmName = target?.farmName || t`Trang trại của bạn`;
  const planName = order?.offer.name || target?.planName || '—';
  const amount = latestCheckout?.amount ?? order?.payableVnd ?? order?.offer.price ?? null;
  const billingHref = target ? `/app/billing?farm=${target.farmId}` : '/app/billing';
  const resumeHref = target
    ? `/app/billing?farm=${target.farmId}&resume=${target.orderId}`
    : '/app/billing';

  return (
    <div className="flex min-h-full items-center justify-center bg-ground p-6 md:p-10">
      <div className="w-full max-w-[540px] rounded-2xl border border-line bg-surface p-6 shadow-sm md:p-8">
        {resolvingTarget || (target && orderQuery.isLoading) ? (
          <div className="flex flex-col items-center gap-3 py-8 text-center">
            <LoaderCircle className="h-10 w-10 animate-spin text-brand" aria-hidden />
            <h1 className="m-0 text-lg font-extrabold text-ink">
              {mode === 'cancel'
                ? t`Đang kiểm tra trạng thái đơn hàng…`
                : t`Đang xác nhận thanh toán với hệ thống…`}
            </h1>
            <p className="m-0 text-[13.5px] text-ink-muted">
              {t`Hệ thống đang đọc dữ liệu xác thực từ máy chủ, không dựa vào đường dẫn chuyển hướng.`}
            </p>
          </div>
        ) : !target || orderQuery.isError ? (
          <div className="flex flex-col items-center gap-4 py-4 text-center">
            <div className="flex h-12 w-12 items-center justify-center rounded-2xl bg-brand-soft text-brand">
              <CreditCard className="h-6 w-6" aria-hidden />
            </div>
            <div className="space-y-1.5">
              <h1 className="m-0 text-lg font-extrabold text-ink">
                {mode === 'cancel'
                  ? t`Đã quay lại từ trang PayOS`
                  : t`Trạng thái thanh toán được cập nhật từ hệ thống`}
              </h1>
              <p className="m-0 text-[13.5px] leading-relaxed text-ink-muted">
                {t`Mở trang Gói dịch vụ để xem trạng thái gói mới nhất hoặc tiếp tục đơn đang chờ của trang trại.`}
              </p>
            </div>
            <div className="mt-2 flex flex-wrap items-center justify-center gap-2.5">
              <Button variant="brand" size="compact" onClick={() => navigate('/app/billing', { replace: true })}>
                <ArrowLeft className="h-4 w-4" aria-hidden />
                {t`Xem gói các trang trại`}
              </Button>
            </div>
          </div>
        ) : applied ? (
          <div className="flex flex-col items-center gap-4 py-2 text-center">
            <CircleCheck className="h-14 w-14 text-brand" aria-hidden />
            <div className="space-y-1.5">
              <h1 className="m-0 text-xl font-extrabold text-ink">
                {t`Đã thanh toán thành công`}
              </h1>
              <p className="m-0 text-[14px] text-ink-muted">
                {t`${farmName} đã lên gói ${planName}. Ghi nhận ngày ${formatDate(settlementAppliedAt ?? new Date(now).toISOString())}.`}
              </p>
            </div>
            <div className={`${groupedListClass} w-full text-left`}>
              <IosRow label={t`Trang trại`}>{farmName}</IosRow>
              <IosRow label={t`Gói`}>{planName}</IosRow>
              {amount !== null && (
                <IosRow label={t`Số tiền`}>
                  <span className="font-extrabold tabular-nums">{formatVnd(amount)}</span>
                </IosRow>
              )}
            </div>
            <Button
              variant="brand"
              size="compact"
              onClick={() => navigate(billingHref, { replace: true })}
            >
              {t`Về trang Gói dịch vụ`}
            </Button>
          </div>
        ) : activating ? (
          <div className="flex flex-col items-center gap-4 py-2 text-center">
            <LoaderCircle className="h-12 w-12 animate-spin text-brand" aria-hidden />
            <div className="space-y-1.5">
              <h1 className="m-0 text-lg font-extrabold text-ink">
                {t`Đã nhận thanh toán · Đang kích hoạt gói…`}
              </h1>
              <p className="m-0 text-[13.5px] text-ink-muted">
                {t`Tiền đã được hệ thống ghi nhận cho ${farmName}. Trang này sẽ tự động cập nhật trong vài giây.`}
              </p>
            </div>
            <div className={`${groupedListClass} w-full text-left`}>
              <IosRow label={t`Trang trại`}>{farmName}</IosRow>
              <IosRow label={t`Gói`}>{planName}</IosRow>
              {amount !== null && (
                <IosRow label={t`Số tiền`}>
                  <span className="font-extrabold tabular-nums">{formatVnd(amount)}</span>
                </IosRow>
              )}
            </div>
            <Button
              variant="secondary"
              size="compact"
              onClick={() => navigate(billingHref, { replace: true })}
            >
              {t`Về trang Gói dịch vụ`}
            </Button>
          </div>
        ) : needsSupport || underpaid ? (
          <div className="flex flex-col items-center gap-4 py-2 text-center">
            <TriangleAlert className="h-12 w-12 text-danger" aria-hidden />
            <div className="space-y-1.5">
              <h1 className="m-0 text-lg font-extrabold text-ink">
                {underpaid
                  ? t`Chuyển chưa đủ số tiền`
                  : t`Cần bộ phận Hỗ trợ đối soát`}
              </h1>
              <p className="m-0 text-[13.5px] text-ink-muted">
                {underpaid
                  ? t`Hệ thống ghi nhận giao dịch cho ${farmName} nhưng số tiền chưa khớp đơn hàng. Vui lòng liên hệ Hỗ trợ để xử lý.`
                  : t`Đã ghi nhận chuyển khoản cho ${farmName} nhưng cần bộ phận Hỗ trợ đối soát để kích hoạt gói.`}
              </p>
            </div>
            <div className="flex flex-wrap items-center justify-center gap-2.5">
              <Button
                variant="brand"
                size="compact"
                onClick={() => navigate('/app/support/new')}
              >
                {t`Liên hệ Hỗ trợ`}
              </Button>
              <Button
                variant="secondary"
                size="compact"
                onClick={() => navigate(billingHref, { replace: true })}
              >
                {t`Về trang Gói dịch vụ`}
              </Button>
            </div>
          </div>
        ) : endedUnpaid ? (
          <div className="flex flex-col items-center gap-4 py-2 text-center">
            <TriangleAlert className="h-12 w-12 text-[#b45309] dark:text-[#fbbf24]" aria-hidden />
            <div className="space-y-1.5">
              <h1 className="m-0 text-lg font-extrabold text-ink">
                {mode === 'cancel'
                  ? t`Đã huỷ thanh toán trên PayOS`
                  : t`Giao dịch chưa hoàn tất hoặc đã hết hạn`}
              </h1>
              <p className="m-0 text-[13.5px] text-ink-muted">
                {mode === 'cancel'
                  ? t`Đơn hàng của ${farmName} đã được đóng. Bạn có thể chọn gói mới bất cứ lúc nào.`
                  : t`Chưa ghi nhận chuyển khoản cho đơn này của ${farmName}. Bạn có thể quay lại tạo đơn mới.`}
              </p>
            </div>
            <div className={`${groupedListClass} w-full text-left`}>
              <IosRow label={t`Trang trại`}>{farmName}</IosRow>
              <IosRow label={t`Gói`}>{planName}</IosRow>
              {amount !== null && (
                <IosRow label={t`Số tiền`}>
                  <span className="font-extrabold tabular-nums">{formatVnd(amount)}</span>
                </IosRow>
              )}
            </div>
            <Button
              variant="brand"
              size="compact"
              onClick={() => navigate(billingHref, { replace: true })}
            >
              {t`Chọn gói lại`}
            </Button>
          </div>
        ) : (
          <div className="flex flex-col gap-4">
            <div className="flex flex-col items-center gap-3 text-center">
              {mode === 'cancel' && !isReconciling ? (
                <TriangleAlert className="h-11 w-11 text-[#b45309] dark:text-[#fbbf24]" aria-hidden />
              ) : (
                <LoaderCircle className="h-11 w-11 animate-spin text-[#b45309] dark:text-[#fbbf24]" aria-hidden />
              )}
              <div className="space-y-1.5">
                <h1 className="m-0 text-lg font-extrabold text-ink">
                  {mode === 'cancel'
                    ? t`Đơn thanh toán vẫn đang mở`
                    : t`Đang xác nhận giao dịch từ PayOS…`}
                </h1>
                <p className="m-0 text-[13.5px] text-ink-muted">
                  {mode === 'cancel'
                    ? t`PayOS chưa ghi nhận huỷ hoặc chuyển khoản cho ${farmName}. Bạn có thể tiếp tục quét mã QR hoặc huỷ đơn để chọn gói khác.`
                    : t`Nếu bạn vừa chuyển khoản cho ${farmName}, hệ thống sẽ tự động cập nhật ngay khi ngân hàng và PayOS đối soát xong.`}
                </p>
              </div>
            </div>

            <div className={groupedListClass}>
              <IosRow label={t`Trang trại`}>{farmName}</IosRow>
              <IosRow label={t`Gói`}>{planName}</IosRow>
              {amount !== null && (
                <IosRow label={t`Số tiền`}>
                  <span className="font-extrabold tabular-nums">{formatVnd(amount)}</span>
                </IosRow>
              )}
            </div>

            {rateLimitedNotice && wait > 0 && (
              <p role="status" className="m-0 text-center text-[12.5px] text-ink-muted">
                {t`Hệ thống vừa kiểm tra trạng thái. Bạn có thể bấm kiểm tra lại sau ${wait} giây.`}
              </p>
            )}
            {manualError && (
              <p role="alert" className="m-0 text-center text-[13px] font-semibold text-danger">
                {manualError}
              </p>
            )}
            {cancel.error && (
              <p role="alert" className="m-0 text-center text-[13px] font-semibold text-danger">
                {cancel.error.message}
              </p>
            )}

            <div className="flex flex-wrap items-center justify-center gap-2.5 pt-1">
              {mode === 'cancel' ? (
                <>
                  <Button
                    variant="secondary"
                    size="compact"
                    className="text-danger!"
                    disabled={cancel.isPending}
                    onClick={() => void askCancel()}
                  >
                    {cancel.isPending ? t`Đang huỷ…` : t`Huỷ đơn này`}
                  </Button>
                  <Button
                    variant="brand"
                    size="compact"
                    onClick={() => navigate(resumeHref, { replace: true })}
                  >
                    <QrCode className="h-4 w-4" aria-hidden />
                    {t`Tiếp tục thanh toán`}
                  </Button>
                </>
              ) : (
                <>
                  <Button
                    variant="secondary"
                    size="compact"
                    onClick={() => navigate(resumeHref, { replace: true })}
                  >
                    <QrCode className="h-4 w-4" aria-hidden />
                    {t`Mở lại mã QR`}
                  </Button>
                  <Button
                    variant="brand"
                    size="compact"
                    disabled={isReconciling || wait > 0}
                    onClick={() => {
                      setRateLimitedNotice(false);
                      setManualError(null);
                      runReconcile({ silent: false });
                    }}
                  >
                    <RefreshCw className={`h-4 w-4 ${isReconciling ? 'animate-spin' : ''}`} aria-hidden />
                    {isReconciling
                      ? t`Đang kiểm tra…`
                      : wait > 0
                        ? t`Kiểm tra lại sau ${wait} giây`
                        : t`Kiểm tra lại`}
                  </Button>
                </>
              )}
              <Button
                variant="secondary"
                size="compact"
                onClick={() => navigate(billingHref, { replace: true })}
              >
                {t`Về trang Gói dịch vụ`}
              </Button>
            </div>
          </div>
        )}
      </div>
      {confirmElement}
    </div>
  );
};
