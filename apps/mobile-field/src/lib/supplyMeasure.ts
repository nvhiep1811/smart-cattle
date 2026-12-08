export interface SupplyMeasure {
  quantity: string;
  unit: string;
}

export function readSupplyMeasure(quantity: unknown, unit: unknown): SupplyMeasure | undefined {
  if (
    typeof quantity !== 'string' ||
    !/^\d{1,6}(?:[.,]\d{1,2})?$/.test(quantity) ||
    typeof unit !== 'string' ||
    !/^[\p{L}\p{M}]{1,20}$/u.test(unit)
  ) {
    return undefined;
  }
  // Match the field request API without changing the separator shown in the draft.
  const amount = Number(quantity.replace(',', '.'));
  return amount >= 0.01 && amount <= 100_000 ? { quantity, unit } : undefined;
}
