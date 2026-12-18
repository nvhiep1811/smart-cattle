import { useLocalSearchParams } from 'expo-router';
import type { RequestType } from '@/api/requests.api';
import { AskScreen } from '@/features/requests';
import { readSupplyMeasure } from '@/lib/supplyMeasure';

const TYPES: RequestType[] = ['CATTLE_MOVE', 'ISOLATION', 'SUPPLY'];

export default function AskRoute() {
  const p = useLocalSearchParams<{
    type: string;
    cattleId?: string;
    code?: string;
    fromBarnId?: string;
    fromBarnName?: string;
    supplyName?: string | string[];
    supplyQuantity?: string | string[];
    supplyUnit?: string | string[];
  }>();
  const type = TYPES.find((t) => t === p.type) ?? 'SUPPLY';
  const suppliedName = typeof p.supplyName === 'string' ? p.supplyName.trim() : '';
  const initialSupplyName =
    p.type === 'SUPPLY' && suppliedName.length <= 120 && !/[\p{Cc}\p{Zl}\p{Zp}]/u.test(suppliedName)
      ? suppliedName || undefined
      : undefined;
  const initialSupplyMeasure = initialSupplyName
    ? readSupplyMeasure(p.supplyQuantity, p.supplyUnit)
    : undefined;
  return (
    <AskScreen
      key={JSON.stringify([
        type,
        p.cattleId,
        p.fromBarnId,
        initialSupplyName,
        initialSupplyMeasure,
      ])}
      type={type}
      cattleId={p.cattleId || undefined}
      code={p.code}
      fromBarnId={p.fromBarnId || undefined}
      fromBarnName={p.fromBarnName}
      initialSupplyName={initialSupplyName}
      initialSupplyMeasure={initialSupplyMeasure}
    />
  );
}
