export type Profile = {
  accountId: string;
  email: string;
  displayName: string;
  roles: string[];
  activeRole: string;
  permissions: string[];
  addresses: string[];
};
export type Review = {
  applicationId: string;
  email: string;
  documentId: string;
};
export class ApiError extends Error {
  constructor(public status: number) {
    super(
      status === 401
        ? "Please sign in again."
        : status === 403
          ? "Access denied or session expired."
          : status === 409
            ? "That request has already been processed."
            : status === 413
              ? "The file is too large."
              : status >= 500
                ? "Service unavailable."
                : "Check the details and try again.",
    );
  }
}
export async function api<T = unknown>(
  path: string,
  method = "GET",
  body?: unknown,
  domain:
    | "identity"
    | "civic"
    | "commerce"
    | "ecomate"
    | "carbon"
    | "reward"
    | "community"
    | "notification"
    | "admin-analytics" = "identity",
  key = crypto.randomUUID(),
): Promise<T> {
  const headers = new Headers();
  if (method !== "GET") {
    const csrf = await fetch("/api/csrf", { cache: "no-store" });
    if (!csrf.ok) throw new ApiError(csrf.status);
    const data = await csrf.json();
    headers.set(data.header, data.token);
    headers.set("Idempotency-Key", key);
    if (body && !(body instanceof FormData))
      headers.set("Content-Type", "application/json");
  }
  const result = await fetch("/api/v1/" + domain + "/" + path, {
    method,
    headers,
    cache: "no-store",
    body: body instanceof FormData ? body : JSON.stringify(body),
  });
  if (!result.ok) throw new ApiError(result.status);
  return result.json();
}
