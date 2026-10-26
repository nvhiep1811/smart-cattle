import { useContext } from 'react';
import { FarmSessionContext, type FarmSessionContextType } from '../contexts/farm-session-context';

export const useFarmSession = (): FarmSessionContextType => {
  const context = useContext(FarmSessionContext);
  if (!context) throw new Error('useFarmSession must be used within a FarmSessionProvider');
  return context;
};
