export interface DevUser {
  id: string;
  username: string;
  email: string;
  displayName: string;
  hasPasskey: boolean;
}

export interface SavedBiometricAccount {
  token: string;
  user: DevUser;
}
