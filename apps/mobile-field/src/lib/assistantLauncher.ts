import { createContext } from 'react';

/** Lets a detail screen open the same assistant sheet as the tab overview. */
export const AssistantLauncher = createContext<(() => void) | undefined>(undefined);
