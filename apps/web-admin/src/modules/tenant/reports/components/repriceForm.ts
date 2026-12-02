import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { ApiError } from '@/api/http';
import { useRepriceFeedLogs } from '@/hooks/queries/tenant/useFeedTypes';

/** The day after an ISO date (yyyy-MM-dd): an exclusive end. */
export const nextDay = (isoDate: string): string => {
  const [y, m, d] = isoDate.split('-').map(Number);
  return new Date(Date.UTC(y, m - 1, d + 1)).toISOString().slice(0, 10);
};

export const repriceErrorText = (error: unknown) => {
  if (!(error instanceof ApiError)) return t`Không sửa được giá. Kiểm tra kết nối rồi thử lại.`;
  if (error.status === 403) return t`Chỉ chủ trại được sửa giá bản ghi cho ăn.`;
  if (error.status === 400) return t`Kiểm tra lại khoảng ngày, đơn giá và lý do.`;
  return t`Không sửa được giá. Thử lại sau.`;
};

export interface RepriceTarget {
  feedTypeId: string;
  feedTypeName: string;
  unit: string;
  batchId?: string;
  fromDay: string;
  toDayExclusive: string;
  suggestedPrice?: number | null;
  affectedCount?: number;
}

/**
 * State of one reprice form (POST /feed-types/{id}/reprice-logs): the range, the new price and the reason. The
 * same form is shown in the history modal's side pane and, from the FCR panel, in its own dialog.
 */
export const useRepriceForm = (target: RepriceTarget, onDone: () => void) => {
  const reprice = useRepriceFeedLogs();
  const [fromDay, setFromDay] = useState(target.fromDay);
  const [toDay, setToDay] = useState(target.toDayExclusive);
  const [unitPrice, setUnitPrice] = useState(
    target.suggestedPrice != null && target.suggestedPrice > 0
      ? String(Math.round(target.suggestedPrice))
      : '',
  );
  const [reason, setReason] = useState('');

  const parsedPrice = unitPrice !== '' ? Number(unitPrice) : NaN;
  const canSave =
    fromDay !== '' &&
    toDay !== '' &&
    fromDay < toDay &&
    Number.isFinite(parsedPrice) &&
    parsedPrice >= 0 &&
    reason.trim().length >= 5 &&
    !reprice.isPending;

  const submit = async (e?: React.FormEvent) => {
    e?.preventDefault();
    if (!canSave) return;
    try {
      await reprice.mutateAsync({
        feedTypeId: target.feedTypeId,
        body: {
          from: `${fromDay}T00:00:00`,
          to: `${toDay}T00:00:00`,
          unitPrice: parsedPrice,
          reason: reason.trim(),
          ...(target.batchId ? { productionBatchId: target.batchId } : {}),
        },
      });
      onDone();
    } catch {
      // Shown next to the actions.
    }
  };

  return {
    target,
    fromDay,
    setFromDay,
    toDay,
    setToDay,
    unitPrice,
    setUnitPrice,
    reason,
    setReason,
    canSave,
    submit,
    pending: reprice.isPending,
    error: reprice.error,
  };
};

export type RepriceForm = ReturnType<typeof useRepriceForm>;
