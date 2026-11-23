import { useLingui } from '@lingui/react/macro';
import { FileSignature, FileText, Receipt, ShieldCheck } from 'lucide-react';
import type { LotDocument } from '@/api/tenant/taskAcceptance';

export type PaperKind = LotDocument['kind'];
export const PAPER_KINDS: PaperKind[] = ['INVOICE', 'CONTRACT', 'QUARANTINE', 'OTHER'];
export const PAPER_ICON = {
  INVOICE: Receipt,
  CONTRACT: FileSignature,
  QUARANTINE: ShieldCheck,
  OTHER: FileText,
};

/** A paper's kind, in words. */
export function usePaperKind() {
  const { t } = useLingui();
  return (k: PaperKind) =>
    k === 'INVOICE'
      ? t`Hoá đơn`
      : k === 'CONTRACT'
        ? t`Hợp đồng`
        : k === 'QUARANTINE'
          ? t`Kiểm dịch`
          : t`Khác`;
}

/** "2026-11-14T06:38:00Z" → "14/11/2026". */
export const paperDay = (iso: string) => {
  const d = new Date(iso);
  return `${String(d.getDate()).padStart(2, '0')}/${String(d.getMonth() + 1).padStart(2, '0')}/${d.getFullYear()}`;
};
