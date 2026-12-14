import { useLingui } from '@lingui/react/macro';
import { useMutation } from '@tanstack/react-query';
import React, { useState } from 'react';
import { ApiError } from '@/api/http';
import { updateSharedCaps, type SharedCaps } from '@/api/admin/servicePlans';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { closeDialog } from '@/components/ui/dialogActions';
import { useRefreshSharedCaps, useSharedCaps } from '@/hooks/queries/admin/useAdminPlans';

interface Draft {
  activeCattleCap: string;
  farmsCap: string;
  workerSeatsCap: string;
  aiWindowHours: string;
}

const draftFrom = (caps: SharedCaps): Draft => ({
  activeCattleCap: String(caps.activeCattleCap),
  farmsCap: String(caps.farmsCap),
  workerSeatsCap: String(caps.workerSeatsCap),
  aiWindowHours: String(caps.aiWindowHours),
});

const parsePositive = (raw: string, min: number, max: number): number | null => {
  const clean = raw.trim().replace(/[.,_\s]/g, '');
  if (!/^\d+$/.test(clean)) return null;
  const n = Number(clean);
  return Number.isSafeInteger(n) && n >= min && n <= max ? n : null;
};

export const SharedCapsDialog: React.FC<{ onClose: () => void }> = ({ onClose }) => {
  const { t } = useLingui();
  const query = useSharedCaps();
  const refresh = useRefreshSharedCaps();
  const [draft, setDraft] = useState<Draft | null>(null);

  const current = query.data;
  const form = draft ?? (current ? draftFrom(current) : null);

  const cattle = form ? parsePositive(form.activeCattleCap, 1, 1_000_000) : null;
  const farms = form ? parsePositive(form.farmsCap, 1, 10_000) : null;
  const workers = form ? parsePositive(form.workerSeatsCap, 1, 100_000) : null;
  const windowHours = form ? parsePositive(form.aiWindowHours, 1, 168) : null;
  const valid = cattle !== null && farms !== null && workers !== null && windowHours !== null;
  const dirty =
    !!current &&
    !!form &&
    (cattle !== current.activeCattleCap ||
      farms !== current.farmsCap ||
      workers !== current.workerSeatsCap ||
      windowHours !== current.aiWindowHours);

  const save = useMutation({
    mutationFn: () =>
      updateSharedCaps({
        expectedRevision: current!.revision,
        activeCattleCap: cattle!,
        farmsCap: farms!,
        workerSeatsCap: workers!,
        aiWindowHours: windowHours!,
      }),
    onSuccess: async () => {
      setDraft(null);
      await refresh();
      onClose();
    },
    onError: () => {
      void refresh();
    },
  });

  const errorMessage =
    save.error instanceof ApiError && save.error.status === 409
      ? t`Giới hạn chung vừa đổi ở nơi khác. Đã tải lại, kiểm tra rồi thử lại.`
      : save.error
        ? t`Không lưu được giới hạn chung, thử lại.`
        : '';

  const revisionText = current ? String(current.revision) : '';

  const inputClass =
    'w-28 rounded-lg border border-border-subtle bg-surface-subtle px-2.5 py-1.5 text-right text-[14px] font-semibold tabular-nums text-ink outline-none focus:border-brand';

  return (
    <Dialog
      title={t`Giới hạn chung hệ thống`}
      size="md"
      onClose={onClose}
      footer={
        <>
          <span className="flex-1 text-[12.5px] text-ink-muted">
            {current ? t`Bản ${revisionText}` : ''}
          </span>
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            {t`Đóng`}
          </Button>
          <Button
            variant="brand"
            size="compact"
            disabled={!dirty || !valid || save.isPending}
            onClick={() => save.mutate()}
          >
            {save.isPending ? t`Đang lưu…` : t`Lưu giới hạn`}
          </Button>
        </>
      }
    >
      {query.isLoading || !form ? (
        <p className="m-0 py-6 text-center text-[14px] text-ink-muted">{t`Đang tải…`}</p>
      ) : (
        <div className="flex flex-col gap-5">
          <IosSection title={t`Giới hạn vận hành áp dụng cho mọi gói`}>
            <IosRow label={t`Bò đang nuôi tối đa / chủ trại`}>
              <input
                type="text"
                inputMode="numeric"
                aria-label={t`Bò đang nuôi tối đa`}
                aria-invalid={cattle === null}
                value={form.activeCattleCap}
                onChange={(e) => setDraft({ ...form, activeCattleCap: e.target.value })}
                className={inputClass}
              />
            </IosRow>
            <IosRow label={t`Trang trại hoạt động tối đa / chủ trại`}>
              <input
                type="text"
                inputMode="numeric"
                aria-label={t`Trang trại hoạt động tối đa`}
                aria-invalid={farms === null}
                value={form.farmsCap}
                onChange={(e) => setDraft({ ...form, farmsCap: e.target.value })}
                className={inputClass}
              />
            </IosRow>
            <IosRow label={t`Nhân viên duy nhất tối đa / chủ trại`}>
              <input
                type="text"
                inputMode="numeric"
                aria-label={t`Nhân viên duy nhất tối đa`}
                aria-invalid={workers === null}
                value={form.workerSeatsCap}
                onChange={(e) => setDraft({ ...form, workerSeatsCap: e.target.value })}
                className={inputClass}
              />
            </IosRow>
          </IosSection>

          <IosSection title={t`Khung lượt AI dùng chung`}>
            <IosRow label={t`Độ dài khung AI (giờ)`}>
              <input
                type="text"
                inputMode="numeric"
                aria-label={t`Độ dài khung AI`}
                aria-invalid={windowHours === null}
                value={form.aiWindowHours}
                onChange={(e) => setDraft({ ...form, aiWindowHours: e.target.value })}
                className={inputClass}
              />
            </IosRow>
          </IosSection>

          {errorMessage && (
            <p role="alert" className="m-0 text-[13px] font-semibold text-danger">
              {errorMessage}
            </p>
          )}
        </div>
      )}
    </Dialog>
  );
};
