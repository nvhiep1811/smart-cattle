import { useContext } from 'react';
import { PlatformSessionContext } from '../contexts/platform-session-context';

export const usePlatformSession = () => {
  const context = useContext(PlatformSessionContext);
  if (context === undefined) {
    throw new Error('usePlatformSession must be used within a PlatformSessionProvider');
  }
  return context;
};
