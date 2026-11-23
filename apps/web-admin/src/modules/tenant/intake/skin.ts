import { useLingui } from '@lingui/react/macro';
import type { IntakeScan } from '@/api/tenant/intake';

// What the AI said of a cow's skin photo, in the owner's words: built from the scan's label and reasons (the contract's
// fixed codes), never free text, and never a diagnosis — HEALTHY rules out no other disease.

export type Verdict = 'lsd' | 'retake' | 'unsure' | 'clear';

const RETAKE = [
  'LOW_RESOLUTION',
  'BLUR_SUSPECTED',
  'UNDEREXPOSURE_SUSPECTED',
  'OVEREXPOSURE_SUSPECTED',
];
const RANK: Record<Verdict, number> = { lsd: 3, retake: 2, unsure: 1, clear: 0 };

export const scanVerdict = (scan: Pick<IntakeScan, 'label' | 'reasons'>): Verdict =>
  scan.label === 'LSD'
    ? 'lsd'
    : scan.reasons.some((r) => RETAKE.includes(r))
      ? 'retake'
      : scan.reasons.includes('LOW_CONFIDENCE') || scan.reasons.includes('RESULT_REQUIRES_REVIEW')
        ? 'unsure'
        : 'clear';

/** The scan a cow is judged by: its worst AI scan (one photo of a lump is enough); plain photos say nothing. */
export const worstScan = <S extends Pick<IntakeScan, 'label' | 'reasons'>>(scans: S[]): S | null =>
  scans
    .filter((s) => s.label != null)
    .reduce<S | null>((a, s) => (!a || RANK[scanVerdict(s)] > RANK[scanVerdict(a)] ? s : a), null);

/** Colour of a verdict: the brand for a clear skin, amber to look again, red for a suspected LSD. */
export const VERDICT_TONE: Record<Verdict, { text: string; bg: string; border: string }> = {
  lsd: { text: 'text-danger', bg: 'bg-danger', border: 'border-danger' },
  retake: {
    text: 'text-[#b45309] dark:text-[#fbbf24]',
    bg: 'bg-[#d97706]',
    border: 'border-[#d97706]',
  },
  unsure: {
    text: 'text-[#b45309] dark:text-[#fbbf24]',
    bg: 'bg-[#d97706]',
    border: 'border-[#d97706]',
  },
  clear: { text: 'text-brand-ink', bg: 'bg-brand', border: 'border-brand' },
};

export function useSkinWords() {
  const { t } = useLingui();
  return (scan: Pick<IntakeScan, 'label' | 'reasons'>) => {
    const v = scanVerdict(scan);
    if (v === 'lsd')
      return {
        v,
        short: t`Nghi LSD`,
        title: t`Nghi viêm da nổi cục`,
        body: t`Thấy nốt sần nổi trên da. Nên gọi thú y xem trực tiếp.`,
      };
    if (v === 'retake') {
      const r = scan.reasons;
      return {
        v,
        short: t`Ảnh mờ`,
        title: t`Ảnh chưa rõ`,
        body: r.includes('BLUR_SUSPECTED')
          ? t`Ảnh bị mờ, chưa đủ chắc. Nên chụp lại gần hơn.`
          : r.includes('UNDEREXPOSURE_SUSPECTED')
            ? t`Ảnh tối, chưa đủ chắc. Nên chụp lại chỗ đủ sáng.`
            : r.includes('OVEREXPOSURE_SUSPECTED')
              ? t`Ảnh bị chói, chưa đủ chắc. Nên chụp lại tránh nắng gắt.`
              : t`Ảnh quá xa, chưa đủ chắc. Nên chụp gần vùng da hơn.`,
      };
    }
    if (v === 'unsure')
      return {
        v,
        short: t`Chưa chắc`,
        title: t`AI chưa chắc`,
        body: t`Nên chụp thêm một ảnh khác góc.`,
      };
    return {
      v,
      short: t`Không nốt`,
      title: t`Không thấy nốt`,
      body: t`Không thấy nốt sần kiểu viêm da nổi cục. Ảnh rõ, đủ sáng.`,
    };
  };
}
