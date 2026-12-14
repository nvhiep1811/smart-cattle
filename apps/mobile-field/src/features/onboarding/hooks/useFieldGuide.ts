import { createContext, useContext } from 'react';

export interface FieldGuideApi {
  /** Opens the help sheet: walk the app again, or the guide of the screen in front. */
  openHelp: () => void;
}

export const FieldGuideContext = createContext<FieldGuideApi>({ openHelp: () => undefined });

/** The app bar's "?" button; outside FieldGuideProvider it does nothing. */
export const useFieldGuide = (): FieldGuideApi => useContext(FieldGuideContext);
