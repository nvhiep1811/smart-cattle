/** A failed call: HTTP status plus the server's machine-readable code from ApiResponse. */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string | undefined;

  constructor(status: number, code: string | undefined, message = '') {
    super(message);
    this.status = status;
    this.code = code;
  }
}

/** The refresh token was refused: the owner signed this phone out, or the account was closed. */
export class SessionEndedError extends Error {}
