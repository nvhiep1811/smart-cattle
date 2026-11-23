import { useLingui, Trans } from '@lingui/react/macro';
import { t } from '@lingui/core/macro';
import React, { useState } from 'react';
import { Check, Loader2, Server } from 'lucide-react';
import { ApiError } from '@/api/http';
import { useAiSettings, useChangeAi } from '@/hooks/queries/tenant/useAgent';
import { MODE_LABEL } from '../agentLabels';

const failText = (e: unknown) => {
  if (e instanceof ApiError) {
    if (e.status === 403) return t`Chỉ chủ trại đổi được.`;
    if (e.status === 409) return t`Cài đặt vừa được đổi ở nơi khác. Xem lại rồi làm lại.`;
    if (e.status === 429) return t`Thao tác hơi nhanh, đợi một chút.`;
    if (e.status === 503) return t`Tính năng này đang tắt trên máy chủ.`;
  }
  return t`Chưa lưu được. Thử lại sau.`;
};

/**
 * "Mô hình AI" (Owner): one answer, AI SmartCattle. SmartCattle picks and updates the model on its server; the farm
 * sees no provider, model or key. A farm left on its own key from before is offered the way back.
 */
export const ModelSettings: React.FC = () => {
  const { t } = useLingui();
  const settings = useAiSettings(true);
  const change = useChangeAi();
  const [error, setError] = useState<string | null>(null);

  if (settings.isLoading)
    return (
      <p className="m-0 px-1 text-[13.5px] text-ink-muted">
        <Trans>Đang tải…</Trans>
      </p>
    );
  if (!settings.data)
    return (
      <p className="m-0 px-1 text-[13.5px] text-ink-muted">
        <Trans>Chưa đọc được cài đặt AI.</Trans>
      </p>
    );
  const s = settings.data;
  const ours = s.mode === 'PLATFORM';

  const backToOurs = async () => {
    setError(null);
    try {
      await change.mode.mutateAsync({ mode: 'PLATFORM', expectedRevision: s.revision });
    } catch (e) {
      setError(failText(e));
    }
  };

  return (
    <div className="flex flex-col gap-3">
      <div
        className={`flex items-center gap-3 rounded-xl p-2.5 ${
          ours
            ? 'bg-[color-mix(in_srgb,var(--color-brand)_11%,var(--color-surface))] shadow-[0_0_0_1.5px_var(--color-brand)]'
            : 'bg-surface-sunken'
        }`}
      >
        <span
          className={`inline-flex h-9 w-9 shrink-0 items-center justify-center rounded-[10px] ${ours ? 'bg-brand text-white' : 'bg-surface text-ink-muted'}`}
        >
          <Server className="h-4 w-4" aria-hidden />
        </span>
        <span className="flex min-w-0 flex-1 flex-col">
          <strong className="text-[14px] text-ink">{MODE_LABEL.PLATFORM}</strong>
          <span className="text-[12.5px] leading-4 text-ink-muted">
            <Trans>Tính vào lượt AI của gói</Trans>
          </span>
        </span>
        {ours ? (
          <Check className="h-4 w-4 shrink-0 text-brand-ink" aria-label={t`Đang dùng`} />
        ) : (
          <button
            type="button"
            disabled={change.mode.isPending}
            onClick={() => void backToOurs()}
            className="inline-flex h-9 cursor-pointer items-center gap-1.5 rounded-[10px] border-0 bg-brand px-3.5 text-[14px] font-bold text-white hover:bg-brand-hover disabled:cursor-default disabled:opacity-50"
          >
            {change.mode.isPending && <Loader2 className="h-4 w-4 animate-spin" aria-hidden />}
            <Trans>Dùng</Trans>
          </button>
        )}
      </div>
      {error && (
        <p
          role="alert"
          className="m-0 px-1 text-[13px] font-semibold text-[#d70015] dark:text-[#ff6961]"
        >
          {error}
        </p>
      )}
      <p className="m-0 px-1 text-[12.5px] leading-5 text-ink-muted">
        <Trans>SmartCattle chọn và cập nhật mô hình trên máy chủ.</Trans>
      </p>
    </div>
  );
};
