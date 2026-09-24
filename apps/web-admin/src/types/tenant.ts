import type { TenantSubscription } from './subscription';

export interface Farm {
  id: string;
  name: string;
  code: string;           // Mã trang trại, ví dụ: 'BAVI-FARM-01'
  slug: string;           // 'trang-trai-ba-vi'
  address: string;
  province: string;
  ownerName: string;
  ownerPhone: string;
  ownerEmail: string;
  createdAt: string;
  status: 'ACTIVE' | 'SUSPENDED' | 'PENDING_PAYMENT';
  subscription: TenantSubscription;
}

export interface TenantContextType {
  currentFarm: Farm | null;
  subscription: TenantSubscription | null;
  isLoading: boolean;
  canAddStaff: boolean;
  canAddCattle: boolean;
  refreshTenantInfo: () => Promise<void>;
  updateUsage: (type: 'user' | 'cattle' | 'scan', delta: number) => void;
}
