export type { Profile } from '../hooks/profile';
export { NoFarmError } from '../hooks/profile';

export interface BiometricState {
  label: string;
  enabled: boolean;
}

export interface ActivationFormState {
  code: string;
  busy: boolean;
  error: string | null;
}

