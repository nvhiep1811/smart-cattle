/** A code handed to an existing worker, not the activation token for a new account. */
export function invitationCode(value: string): string | null {
  const code = value.replace(/[\s-]/g, '').toUpperCase();
  return /^[A-HJ-NP-Z2-9]{8}$/.test(code) ? code : null;
}

export class InvitationError extends Error {
  readonly accepted: boolean;
  constructor(accepted: boolean, cause: unknown) {
    super('Worker invitation failed', { cause });
    this.accepted = accepted;
  }
}
