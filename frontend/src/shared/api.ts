export async function checkGateway(signal: AbortSignal) {
  const response = await fetch("/api/foundation/ping", {
    signal,
    cache: "no-store",
  });
  if (!response.ok) throw Error("Gateway unavailable");
  const probe = await response.json();
  if (
    probe.service !== "identity-service" ||
    !probe.correlationId ||
    probe.correlationId !== response.headers.get("X-Correlation-ID")
  )
    throw Error("Invalid probe");
  return probe.correlationId as string;
}
