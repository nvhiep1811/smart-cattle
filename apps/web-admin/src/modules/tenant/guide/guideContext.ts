import { createContext, useContext } from 'react';

export interface GuideApi {
  /** Walks the whole portal. */
  startTour: () => void;
  /** Walks the page in front of the owner; does nothing when it has no guide. */
  startPage: () => void;
  /** The page in front of the owner has its own short guide. */
  hasPageGuide: boolean;
}

export const GuideContext = createContext<GuideApi | null>(null);

export const useGuide = (): GuideApi => {
  const api = useContext(GuideContext);
  if (!api) throw new Error('useGuide must be used inside GuideProvider');
  return api;
};
