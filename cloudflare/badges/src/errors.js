export class HttpError extends Error {
  constructor(status, code, message, headers = {}) {
    super(message);
    this.status = status;
    this.code = code;
    this.headers = headers;
  }
}

export function unavailable() {
  return new HttpError(503, "service_unavailable", "The badge service is not configured.");
}
