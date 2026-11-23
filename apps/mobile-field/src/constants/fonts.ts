import { Platform } from 'react-native';

/** The canvas sets display titles in a system serif ("New York" on iOS). */
export const serif = Platform.select({ ios: 'Georgia', android: 'serif', default: 'serif' });

export const mono = Platform.select({ ios: 'Menlo', android: 'monospace', default: 'monospace' });

