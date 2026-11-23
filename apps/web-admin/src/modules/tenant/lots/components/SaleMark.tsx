import { useLingui } from '@lingui/react/macro';
import React from 'react';
import { Truck } from 'lucide-react';
import { Link } from 'react-router-dom';
import { useSalePlans } from '@/hooks/queries/tenant/useSales';

const OPEN = ['PLANNED', 'PARTIALLY_SOLD'];
const pad = (n: number) => String(n).padStart(2, '0');
const today = () => {
  const d = new Date();
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}`;
};

/**
 * A lot with an open sale ticket: a truck and the buyer's day, amber once the day is past with nothing delivered
 * (Khách chưa tới). It opens the ticket in Lô nuôi › Xuất bán. Nothing while the lot has no open ticket. Owner only.
 */
export const SaleMark: React.FC<{ lotId: string; tone?: 'glass' | 'plain' }> = ({
  lotId,
  tone = 'glass',
}) => {
  const { t } = useLingui();
  const plan = useSalePlans(true).data?.items.find(
    (p) => p.productionBatchId === lotId && OPEN.includes(p.status),
  );
  if (!plan) return null;
  const on = plan.pickupAt ?? plan.expectedSaleDate;
  const day = `${on.slice(8, 10)}/${on.slice(5, 7)}`;
  const late = on.slice(0, 10) < today() && plan.status === 'PLANNED';
  const name = plan.name;
  return (
    <Link
      to={`/app/lots/sale?plan=${plan.id}`}
      title={late ? t`Khách chưa tới · ${name}` : t`Xuất bán · ${name}`}
      aria-label={t`Phiếu xuất bán ${day}`}
      className={`inline-flex h-8 shrink-0 items-center gap-1.5 rounded-[9px] px-2.5 text-[13px] font-bold no-underline tabular-nums focus-visible:outline-2 focus-visible:outline-focus ${
        tone === 'glass'
          ? late
            ? 'bg-[#fde68a] text-[#92400e]'
            : 'bg-white/15 text-white shadow-[inset_0_0_0_1px_rgba(255,255,255,.22)] hover:bg-white/25'
          : late
            ? 'bg-[color-mix(in_srgb,var(--color-warning)_14%,transparent)] text-warning'
            : 'bg-[color-mix(in_srgb,var(--color-brand)_10%,transparent)] text-brand-ink'
      }`}
    >
      <Truck className="h-4 w-4" aria-hidden />
      {day}
    </Link>
  );
};
