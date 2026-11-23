import type { components } from '@/api/generated/inventory';
import { apiRequest, type PageResponse } from '@/api/http';

// Contract: docs/api/openapi-inventory-v1.yaml (owner only). Stock on hand is derived by the server: the book
// (receipts − issues − losses) less feed logged since the item's first movement.
export type StockItem = components['schemas']['StockItem'];
export type ItemKind = components['schemas']['ItemKind'];
export type MovementRecord = components['schemas']['MovementRecord'];
export type MovementRequest = components['schemas']['MovementRequest'];

export const getInventory = (farmId: string) => apiRequest<StockItem[]>('/inventory', { farmId });

export const listMovements = (farmId: string, kind: ItemKind, itemId: string) =>
  apiRequest<PageResponse<MovementRecord>>('/inventory/movements', {
    farmId,
    query: { kind, itemId, page: 0, size: 20 },
  });

export const bookMovement = (farmId: string, body: MovementRequest, idempotencyKey: string) =>
  apiRequest<MovementRecord>('/inventory/movements', {
    method: 'POST',
    farmId,
    body,
    idempotencyKey,
  });
