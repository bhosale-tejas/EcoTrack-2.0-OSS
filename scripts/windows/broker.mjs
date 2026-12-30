import { createHash, randomBytes } from "node:crypto";

const sources = {
  identity: ["Identity.RoleGranted", "Identity.Restricted"],
  civic: [
    "Complaint.Submitted",
    "Complaint.Assigned",
    "Complaint.Escalated",
    "Complaint.VerifiedClosed",
  ],
  community: ["Campaign.ParticipationVerified"],
  commerce: ["Order.Confirmed", "Payment.Verified"],
  carbon: ["Carbon.AssessmentEligible"],
  reward: ["Reward.Redeemed"],
};
const consumers = {
  "reward.verified": [
    "Campaign.ParticipationVerified",
    "Carbon.AssessmentEligible",
    "Complaint.VerifiedClosed",
  ],
  "notification.inbound": [
    "Identity.RoleGranted",
    "Identity.Restricted",
    "Complaint.Submitted",
    "Complaint.Assigned",
    "Order.Confirmed",
    "Campaign.ParticipationVerified",
    "Reward.Redeemed",
  ],
  "analytics.inbound": [
    "Identity.RoleGranted",
    "Complaint.Submitted",
    "Complaint.Assigned",
    "Complaint.Escalated",
    "Complaint.VerifiedClosed",
    "Payment.Verified",
    "Reward.Redeemed",
  ],
};
const vhost = "foundation";
export const brokerOwners = [
  ...Object.keys(sources),
  "analytics",
  "notification",
];
export const brokerKey = (name) => name.toUpperCase() + "_BROKER_PASSWORD";

function resource(names) {
  return (
    "^(" +
    [...new Set(names)].map((s) => s.replaceAll(".", "[.]")).join("|") +
    ")$"
  );
}
export function definitions(secrets) {
  const users = [],
    permissions = [],
    bindings = [];
  const exchanges = Object.keys(sources).map((s) => ({
    name: s + ".events",
    type: "topic",
    vhost,
    durable: true,
    auto_delete: false,
    internal: false,
    arguments: {},
  }));
  const queues = Object.keys(consumers).map((name) => ({
    name,
    vhost,
    durable: true,
    auto_delete: false,
    arguments: {},
  }));
  for (const [destination, events] of Object.entries(consumers)) {
    for (const event of events) {
      const owner = Object.keys(sources).find((s) =>
        sources[s].includes(event),
      );
      if (!owner) throw Error("Missing event publisher");
      bindings.push({
        vhost,
        source: owner + ".events",
        destination,
        destination_type: "queue",
        routing_key: event + ".v1",
        arguments: {},
      });
    }
  }
  for (const owner of brokerOwners) {
    const name = owner === "identity" ? "localbroker" : owner + "_dev";
    const salt = randomBytes(4);
    const hash = createHash("sha256")
      .update(salt)
      .update(secrets[brokerKey(owner)])
      .digest();
    users.push({
      name,
      tags: [],
      password_hash: Buffer.concat([salt, hash]).toString("base64"),
      hashing_algorithm: "rabbit_password_hashing_sha256",
    });
    const local = sources[owner] ? [owner + ".events"] : [];
    if (sources[owner] && owner !== "community")
      local.push(owner + ".local-probe");
    const inbound = bindings.filter((b) =>
      b.destination.startsWith(owner + "."),
    );
    local.push(...inbound.map((b) => b.destination));
    permissions.push({
      user: name,
      vhost,
      configure: resource(local),
      write: resource(local),
      read: resource([...local, ...inbound.map((b) => b.source)]),
    });
  }
  return { users, permissions, exchanges, queues, bindings };
}

export function provision(exec, secrets) {
  const defs = definitions(secrets);
  exec(
    [
      "sh",
      "-ec",
      `umask 077
file=$(mktemp)
trap 'rm -f "$file"' EXIT
cat > "$file"
rabbitmqctl -q import_definitions "$file"`,
    ],
    JSON.stringify(defs),
  );
  verify(exec, defs);
}

export function verify(exec, defs) {
  function list(kind, ...fields) {
    return exec(["rabbitmqctl", "-q", "list_" + kind, "-p", vhost, ...fields])
      .trim()
      .split(/\r?\n/)
      .map((s) => s.split("\t"));
  }
  const exchanges = list("exchanges", "name", "type", "durable");
  const queues = list("queues", "name", "durable");
  const bindings = list(
    "bindings",
    "source_name",
    "destination_name",
    "routing_key",
  ).filter(([s, d]) => s && Object.hasOwn(consumers, d));
  for (const { name } of defs.exchanges)
    if (
      !exchanges.some(
        ([s, t, d]) => s === name && t === "topic" && d === "true",
      )
    )
      throw Error("Missing topic " + name);
  for (const { name } of defs.queues)
    if (!queues.some(([q, d]) => q === name && d === "true"))
      throw Error("Missing durable queue " + name);
  if (
    bindings.length !== defs.bindings.length ||
    defs.bindings.some(
      (b) =>
        !bindings.some(
          ([s, d, k]) =>
            s === b.source && d === b.destination && k === b.routing_key,
        ),
    )
  )
    throw Error("Unexpected or missing RabbitMQ bindings");
  console.log(
    "RabbitMQ ready: six topic exchanges, three durable queues, 17 bindings",
  );
}
