import { createContext } from 'react';
import type { Farm } from '../api/tenant/farms';
import type { FarmRole } from '../types/api';

export interface FarmSessionContextType {
  /** Farms the member belongs to (active memberships only). */
  farms: Farm[];
  currentFarm: Farm | null;
  /** Selected farm id; sent as X-Farm-Id. Null when the account has no active farm. */
  currentFarmId: string | null;
  role: FarmRole | null;
  isLoading: boolean;
  selectFarm: (farmId: string) => void;
}

export const FarmSessionContext = createContext<FarmSessionContextType | undefined>(undefined);
