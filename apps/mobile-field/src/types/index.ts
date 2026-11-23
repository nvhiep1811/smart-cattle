/**
 * Application-wide shared TypeScript definitions.
 */

export type EntityId = string;

export interface PageMeta {
  page: number;
  size: number;
  totalElements: number;
  totalPages: number;
}

export interface PaginatedResult<T> {
  items: T[];
  page: PageMeta;
}

export type UserRole = 'FARM_OWNER' | 'FIELD_WORKER' | 'ADMIN' | 'SUPERADMIN';
