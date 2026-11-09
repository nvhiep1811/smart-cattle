import { errorMessage } from '@smartcattle/i18n';

/**
 * A failed call: HTTP status plus the server's machine-readable code from ApiResponse. `message` is the
 * person-facing text for that code in the current language; the server's English text is `serverMessage`.
 */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string | undefined;
  readonly serverMessage: string;

  constructor(status: number, code: string | undefined, serverMessage = '') {
    super(errorMessage(code, status));
    this.status = status;
    this.code = code;
    this.serverMessage = serverMessage;
  }
}

/** The refresh token was refused: the owner signed this phone out, or the account was closed. */
export class SessionEndedError extends Error {}
