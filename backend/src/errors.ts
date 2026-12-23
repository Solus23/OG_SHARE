export type ErrorCode =
  | 'BAD_REQUEST'
  | 'UNAUTHENTICATED'
  | 'FORBIDDEN'
  | 'NOT_FOUND'
  | 'RATE_LIMITED'
  | 'INVITE_INVALID'
  | 'SESSION_NOT_FOUND'
  | 'SESSION_FULL'
  | 'PEER_OFFLINE'
  | 'NOT_A_CONTACT'
  | 'RELAY_DISABLED'
  | 'RELAY_NOT_ALLOWED'
  | 'RELAY_QUOTA_EXCEEDED'
  | 'RELAY_BUSY'
  | 'LIMIT_REACHED'
  | 'INTERNAL';

const STATUS: Partial<Record<ErrorCode, number>> = {
  UNAUTHENTICATED: 401,
  FORBIDDEN: 403,
  NOT_FOUND: 404,
  RATE_LIMITED: 429,
  INTERNAL: 500,
};

/** An error whose code and message are safe to show to the client. */
export class ApiError extends Error {
  readonly code: ErrorCode;

  constructor(code: ErrorCode, message: string) {
    super(message);
    this.code = code;
  }

  get status(): number {
    return STATUS[this.code] ?? 400;
  }
}
