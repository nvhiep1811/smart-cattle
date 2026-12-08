import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { Button } from '@/components/ui/Button';
import { Dialog } from '@/components/ui/Dialog';
import { IosRow, IosSection } from '@/components/ui/IosPanel';
import { closeDialog } from '@/components/ui/dialogActions';

// The rules every plan shares. They are fixed by the system (not stored per plan), so this dialog only reads them out;
// the buying step is the one exception and is set on each plan's formula.

export const PlanRulesDialog: React.FC<{
  onClose: () => void;
  /** The plan every new account starts on (the default plan), read from the catalogue. */
  freePlan?: { name: string; freeCows: number } | null;
}> = ({ onClose, freePlan }) => {
  const { t } = useLingui();
  const freeName = freePlan?.name ?? '';
  const freeCows = freePlan?.freeCows ?? 0;
  const freeText = freePlan ? t`${freeName} · ${freeCows} con` : t`Chưa đặt`;
  return (
    <Dialog
      title={t`Luật chung của gói`}
      size="md"
      onClose={onClose}
      footer={
        <>
          <span className="flex-1" />
          <Button variant="secondary" size="compact" onClick={closeDialog}>
            {t`Đóng`}
          </Button>
        </>
      }
    >
      <div className="flex flex-col gap-5">
        <IosSection title={t`Kỳ và số bò`}>
          <IosRow label={t`Kỳ mua`}>{t`12 tháng, trả 1 lần`}</IosRow>
          <IosRow label={t`Mua thêm theo bước`}>{t`Đặt trên từng gói`}</IosRow>
          <IosRow label={t`Tự mua tối đa`}>{t`1.000 con`}</IosRow>
        </IosSection>
        <IosSection title={t`Gói miễn phí`}>
          <IosRow label={t`Mỗi tài khoản được`}>{t`1 gói`}</IosRow>
          <IosRow label={t`Dùng gói`}>{freeText}</IosRow>
        </IosSection>
        <IosSection title={t`Hết hạn`}>
          <IosRow label={t`Nhắc trước`}>{t`30 · 7 · 1 ngày`}</IosRow>
          <IosRow label={t`Ân hạn`}>{t`7 ngày`}</IosRow>
          <IosRow label={t`Sau ân hạn`}>{t`Chỉ chăm sóc, khoá thêm mới`}</IosRow>
        </IosSection>
        <IosSection title={t`Đổi gói giữa kỳ`}>
          <IosRow label={t`Lên gói`}>{t`Trả chênh theo ngày còn lại`}</IosRow>
          <IosRow label={t`Xuống gói`}>{t`Khi gia hạn`}</IosRow>
          <IosRow label={t`Hoàn tiền giữa kỳ`}>{t`Không`}</IosRow>
        </IosSection>
      </div>
    </Dialog>
  );
};
