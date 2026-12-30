import assert from "node:assert/strict";
const base = process.env.PREVIEW_URL || "http://127.0.0.1:5173";
const url = base + "/api/foundation/ping";
const seen = new Set();
for (let i = 0; i < 2; i++) {
  const r = await fetch(url, { headers: { "X-Correlation-ID": "untrusted" } });
  assert.equal(r.status, 200);
  const probe = await r.json();
  assert.equal(probe.service, "identity-service");
  assert.match(probe.correlationId, /^[0-9a-f-]{36}$/);
  assert.equal(r.headers.get("X-Correlation-ID"), probe.correlationId);
  seen.add(probe.correlationId);
}
assert.equal(seen.size, 2);
for (const path of [
  "/actuator/env",
  "/actuator/health",
  "/api/v1/identity/accounts",
]) {
  assert.equal((await fetch(base + path)).status, 404);
}
assert.equal((await fetch(url, { method: "POST" })).status, 405);
console.log("Probe routing, fresh IDs and restricted paths passed");
