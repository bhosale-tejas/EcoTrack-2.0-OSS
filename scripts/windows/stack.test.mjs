import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { execFileSync } from "node:child_process";
import { createPrivateKey, createPublicKey } from "node:crypto";
import {
  compose,
  generate,
  environment,
  sql,
  services,
  moduleName,
} from "./stack.mjs";
import { definitions, verify } from "./broker.mjs";

test("local settings match ten modules, isolated schemas, Flyway and service ports", () => {
  const values = generate(),
    script = sql(values);
  assert.equal(new Set(Object.values(values)).size, Object.keys(values).length);
  assert.equal(script.match(/CREATE DATABASE/g).length, 8);
  const pom = readFileSync("pom.xml", "utf8");
  assert.equal(services.length, 10);
  for (const [i, name] of services.entries()) {
    const module = moduleName(name);
    assert.ok(pom.includes("<module>services/" + module + "</module>"));
    const path = "services/" + module + "/src/main/resources/";
    const config = readFileSync(path + "application.properties", "utf8");
    assert.ok(config.includes("server.port=" + (8080 + i) + "\n"));
    assert.ok(config.includes("management.server.port=" + (9080 + i)));
    const env = environment(name, values, "state", "user");
    assert.equal(Boolean(env.BOOTSTRAP_ACCOUNT_ID), name === "identity");
    for (const [_, key] of config.matchAll(/\$\{([A-Z_]+)\}/g))
      assert.ok(env[key], key);
    if (i) {
      assert.ok(
        readdirSync(path + "db/migration").some((f) => f.startsWith("V1__")),
      );
      if (i > 1) {
        const [, schema] = config.match(/13306\/(ecotrack_\w+)/);
        assert.ok(script.includes(schema));
        assert.ok(script.includes(name + "_dev"));
      }
    }
    assert.ok(!env.MYSQL_ROOT_PASSWORD && !env.RAZORPAY_TEST_KEY_ID);
  }
  assert.equal(environment("commerce", values, "state").ORDERS_MODE, "mock");
  assert.equal(
    environment("ecomate", values, "state").ECOMATE_PROVIDERS,
    "mock",
  );
  const key = createPrivateKey({
    key: Buffer.from(values.NOTIFICATION_VAPID_PRIVATE, "base64url"),
    type: "pkcs8",
    format: "der",
  });
  assert.equal(
    createPublicKey(key)
      .export({ type: "spki", format: "der" })
      .subarray(-65)
      .toString("base64url"),
    values.NOTIFICATION_VAPID_PUBLIC,
  );
});

test("publisher ACLs and binding drift", () => {
  const defs = definitions(generate());
  assert.equal(defs.bindings.length, 17);
  for (const binding of defs.bindings) {
    const user = binding.destination.split(".")[0] + "_dev";
    const acl = defs.permissions.find((p) => p.user === user);
    assert.match(binding.source, new RegExp(acl.read));
    assert.doesNotMatch(binding.source, new RegExp(acl.write));
    assert.match(binding.destination, new RegExp(acl.write));
  }
  const rows = {
    list_exchanges: defs.exchanges.map((e) => [e.name, "topic", true]),
    list_queues: defs.queues.map((q) => [q.name, true]),
    list_bindings: defs.bindings.map((b) => [
      b.source,
      b.destination,
      b.routing_key,
    ]),
  };
  const exec = (args) => rows[args[2]].map((row) => row.join("\t")).join("\n");
  verify(exec, defs);
  rows.list_bindings.pop();
  assert.throws(() => verify(exec, defs), /binding/);
});

test("Compose selects only persistent loopback infrastructure", () => {
  const result = JSON.parse(
    execFileSync("docker", [...compose, "config", "--format", "json"], {
      env: { ...process.env, ...generate() },
      encoding: "utf8",
    }),
  );
  assert.deepEqual(Object.keys(result.services).sort(), [
    "mysql",
    "rabbitmq",
    "redis",
  ]);
  for (const [service, port] of Object.entries({
    mysql: 13306,
    redis: 16379,
    rabbitmq: 15673,
  })) {
    const s = result.services[service];
    assert.equal(s.volumes[0].type, "volume");
    assert.equal(s.ports.length, 1);
    assert.equal(s.ports[0].host_ip, "127.0.0.1");
    assert.equal(+s.ports[0].published, port);
  }
  assert.equal(
    result.services.rabbitmq.environment.RABBITMQ_DEFAULT_USER,
    "stack_init",
  );
  assert.equal(result.services.mysql.environment.MYSQL_USER, "identity_dev");
});

test("notification launch keeps external providers disabled", () => {
  const env = environment("notification", generate(), "state");
  assert.equal(env.NOTIFICATION_WEB_PUSH, "false");
  assert.equal(env.NOTIFICATION_SMTP_ENABLED, "false");
  assert.ok(!env.NOTIFICATION_SMTP_PASSWORD);
});

test("local media uses isolated roots and never selects external storage", () => {
  const values = generate();
  const roots = [];
  for (const name of ["identity", "community", "civic", "commerce", "ecomate"]) {
    const env = environment(name, values, "state");
    assert.equal(env.MEDIA_STORE, "local");
    assert.equal(env.MEDIA_SCAN, "local");
    assert.equal(env.MEDIA_UNATTACHED_DAYS, "0");
    roots.push(env.IDENTITY_MEDIA || env.COMMUNITY_MEDIA || env.CIVIC_QUARANTINE || env.MARKET_IMAGES);
  }
  assert.equal(roots.pop(), undefined);
  assert.equal(new Set(roots).size, 4);
});

test("signing and factor keys are scoped to Identity", () => {
  const values = generate();
  assert.doesNotMatch(sql(values), /ALL PRIVILEGES|GRANT OPTION/);
  for (const name of services) {
    const env = environment(name, values, "private");
    assert.equal(Boolean(env.IAM_KEY_DIR), name === "identity");
  }
});
