import { spawn, spawnSync } from "node:child_process";
import { randomBytes, generateKeyPairSync, randomUUID } from "node:crypto";
import { join, resolve } from "node:path";
import { createServer } from "node:net";
import {
  readFileSync,
  writeFileSync,
  existsSync,
  openSync,
  closeSync,
} from "node:fs";
import { setTimeout as sleep } from "node:timers/promises";
import {
  brokerOwners,
  brokerKey,
  definitions,
  provision,
  verify,
} from "./broker.mjs";

const root = resolve(import.meta.dirname, "../..");
export const services = [
  "gateway",
  "identity",
  "civic",
  "commerce",
  "ecomate",
  "carbon",
  "reward",
  "community",
  "notification",
  "analytics",
];
export const moduleName = (n) =>
  n === "gateway"
    ? "api-gateway"
    : n === "analytics"
      ? "admin-analytics-service"
      : n + "-service";
const jar = (n) =>
  join(
    root,
    "services",
    moduleName(n),
    "target",
    moduleName(n) + "-0.1.0-SNAPSHOT.jar",
  );
const dbKey = (n) =>
  n === "identity" ? "MYSQL_PASSWORD" : n.toUpperCase() + "_DB_PASSWORD";
const schema = (n) =>
  "ecotrack_" + (n === "reward" || n === "notification" ? n + "s" : n);
const secrets = [
  "MYSQL_ROOT_PASSWORD",
  "RABBIT_PASSWORD",
  "REDIS_PASSWORD",
  "BFF_SECRET",
  "SERVICE_SECRET",
  "CIVIC_SECRET",
  "REWARD_SECRET",
  "MOCK_PAYMENT_KEY",
  "MOCK_WEBHOOK_KEY",
  "NOTIFICATION_KEY",
  ...services.slice(1).map(dbKey),
  ...brokerOwners.map(brokerKey),
];
export function generate() {
  const values = Object.fromEntries(
    secrets.map((k) => [k, randomBytes(32).toString("hex")]),
  );
  const pair = generateKeyPairSync("ec", { namedCurve: "prime256v1" });
  values.NOTIFICATION_VAPID_PRIVATE = pair.privateKey
    .export({ format: "der", type: "pkcs8" })
    .toString("base64url");
  values.NOTIFICATION_VAPID_PUBLIC = pair.publicKey
    .export({ format: "der", type: "spki" })
    .subarray(-65)
    .toString("base64url");
  return values;
}
export function sql(values) {
  return services
    .slice(2)
    .map((n) => {
      const db = schema(n),
        password = values[dbKey(n)];
      if (!/^[0-9a-f]{64}$/.test(password))
        throw Error("Invalid database credential format");
      return (
        "CREATE DATABASE IF NOT EXISTS `" +
        db +
        "` CHARACTER SET utf8mb4;\n" +
        "CREATE USER IF NOT EXISTS '" +
        n +
        "_dev'@'%' IDENTIFIED BY '" +
        password +
        "';\n" +
        "GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, REFERENCES ON `" +
        db.replaceAll("_", "\\_") +
        "`.* TO '" +
        n +
        "_dev'@'%';"
      );
    })
    .join("\n");
}
export function environment(name, values, dir, admin) {
  const env = { SPRING_PROFILES_ACTIVE: "local" };
  if (["identity", "community", "civic", "commerce", "ecomate"].includes(name)) {
    env.MEDIA_STORE = "local";
    env.MEDIA_SCAN = "local";
    env.MEDIA_UNATTACHED_DAYS = "0";
  }
  if (name === "identity") env.IDENTITY_MEDIA = join(dir, "identity-media");
  if (name === "community") env.COMMUNITY_MEDIA = join(dir, "community-media");
  function use(...keys) {
    for (const key of keys) env[key] = values[key];
  }
  if (name === "gateway") use("BFF_SECRET", "REDIS_PASSWORD");
  else use(dbKey(name));
  if (brokerOwners.includes(name)) {
    const prefix = name === "identity" ? "IAM" : name.toUpperCase();
    env[prefix + "_RELAY_ENABLED"] = "true";
    env[name === "identity" ? "RABBIT_PASSWORD" : brokerKey(name)] =
      values[brokerKey(name)];
  }
  switch (name) {
    case "identity":
      env.IAM_KEY_DIR = join(dir, "issuer-private");
      use("SERVICE_SECRET", "CIVIC_SECRET", "REWARD_SECRET", "BFF_SECRET");
      env.MAIL_DIR = join(dir, "mail");
      if (admin) env.BOOTSTRAP_ACCOUNT_ID = admin;
      break;
    case "reward":
      use("REWARD_SECRET");
      break;
    case "civic":
      use("CIVIC_SECRET");
      env.CIVIC_QUARANTINE = join(dir, "quarantine");
      break;
    case "commerce":
      use("MOCK_PAYMENT_KEY", "MOCK_WEBHOOK_KEY");
      env.ORDERS_MODE = "mock";
      env.MARKET_IMAGES = join(dir, "images");
      break;
    case "ecomate":
      env.ECOMATE_PROVIDERS = "mock";
      env.ECOMATE_VECTOR = "false";
      break;
    case "notification":
      env.NOTIFICATION_SMTP_ENABLED = "false";
      env.NOTIFICATION_WEB_PUSH = "false";
      use(
        "NOTIFICATION_KEY",
        "NOTIFICATION_VAPID_PRIVATE",
        "NOTIFICATION_VAPID_PUBLIC",
      );
      break;
  }
  return env;
}
export const compose = [
  "compose",
  "--project-name",
  "ecotrackwin",
  "-f",
  "compose.yaml",
  "-f",
  "compose.identity.yaml",
  "-f",
  "compose.windows.yaml",
  "--profile",
  "infra",
];
const host = Object.fromEntries(
  Object.entries(process.env).filter(([name]) =>
    /^(path|systemroot|windir|temp|tmp|userprofile|localappdata|appdata|comspec|pathext|java_home|home|programfiles|programdata)$/i.test(
      name,
    ),
  ),
);

async function main() {
  const [action, dir, admin] = process.argv.slice(2);
  if (!dir || process.platform !== "win32")
    throw Error("Use the Windows PowerShell entry point");
  process.chdir(root);
  const file = join(dir, "secrets.json");
  if (action === "init" && !existsSync(file))
    writeFileSync(file, JSON.stringify(generate()), { flag: "wx" });
  if (!existsSync(file))
    throw Error(
      "Run setup first. Restore existing secrets if data already exists.",
    );
  const values = JSON.parse(readFileSync(file, "utf8"));
  if (
    !secrets.every((k) => /^[a-f0-9]{64}$/.test(values[k])) ||
    !values.NOTIFICATION_VAPID_PRIVATE ||
    !values.NOTIFICATION_VAPID_PUBLIC
  )
    throw Error("Incomplete local credentials");
  function docker(args, input) {
    const env = { ...host, COMPOSE_DISABLE_ENV_FILE: "1" };
    for (const k of [
      "MYSQL_ROOT_PASSWORD",
      "MYSQL_PASSWORD",
      "RABBIT_PASSWORD",
      "REDIS_PASSWORD",
    ])
      env[k] = values[k];
    const result = spawnSync("docker.exe", [...compose, ...args], {
      env,
      input,
      cwd: root,
      encoding: "utf8",
      windowsHide: true,
      timeout: args[0] === "up" ? 900000 : 120000,
      stdio: input ? "pipe" : ["ignore", "pipe", "inherit"],
    });
    if (result.status !== 0)
      throw Error(
        "Compose " +
          args.slice(0, 3).join(" ") +
          " failed. Check Docker Desktop and local logs.",
      );
    return result.stdout;
  }
  const rabbit = (args, input) =>
    docker(["exec", "-T", "rabbitmq", ...args], input);
  const mysql = (input) =>
    docker(
      [
        "exec",
        "-T",
        "mysql",
        "sh",
        "-ec",
        "MYSQL_PWD=$MYSQL_ROOT_PASSWORD mysql -N -uroot",
      ],
      input,
    );
  if (action === "init") {
    docker(["config", "--quiet"]);
    console.log("Compose configuration valid. Credentials retained in " + dir);
    return;
  }
  if (action === "stop") {
    docker(["stop", "mysql", "redis", "rabbitmq"]);
    return;
  }
  if (action === "status") {
    console.log(docker(["ps"]));
    let healthy = true;
    for (const name of [...services, "frontend"]) {
      const up = await ready(name);
      console.log(name, up ? "UP" : "DOWN");
      healthy &&= up;
    }
    verify(rabbit, definitions(values));
    for (const n of services.slice(1)) {
      const version = mysql(
        "SELECT COUNT(*), SUM(success=0) FROM " +
          schema(n) +
          ".flyway_schema_history;",
      );
      const [count, failed] = version.trim().split("\t");
      if (!Number(count) || failed !== "0")
        throw Error("Check migrations in " + schema(n));
      console.log(schema(n), count, "Flyway records");
    }
    if (!healthy)
      throw Error("One or more endpoints down. Check " + join(dir, "logs"));
    return;
  }
  if (action !== "start") throw Error("Unknown action");
  if (admin && !/^[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}$/i.test(admin))
    throw Error("Supply a verified account UUID");
  const vite = join(root, "frontend/node_modules/vite/bin/vite.js");
  if (!existsSync(vite) || services.some((n) => !existsSync(jar(n))))
    throw Error("Missing application files. Run setup.");
  for (const port of [
    5173,
    ...services.flatMap((_, i) => [8080 + i, 9080 + i]),
  ]) {
    await new Promise((ok, fail) => {
      const server = createServer();
      server.once("error", () =>
        fail(
          Error(
            "Port " +
              port +
              " unavailable. Stop the previous stack or conflicting process.",
          ),
        ),
      );
      server.listen(port, "127.0.0.1", () => server.close(ok));
    });
  }
  console.log(
    "Starting local infrastructure. Initial image downloads can take several minutes.",
  );
  docker([
    "up",
    "-d",
    "--wait",
    "--wait-timeout",
    "300",
    "mysql",
    "redis",
    "rabbitmq",
  ]);
  mysql(sql(values));
  provision(rabbit, values);
  const children = [];
  const run = randomUUID();
  function launch(name) {
    const ui = name === "frontend";
    const log = openSync(join(dir, "logs", name + ".log"), "a");
    const child = spawn(
      ui ? process.execPath : join(process.env.JAVA_HOME, "bin", "java.exe"),
      ui
        ? [
            "--title=ecotrack-" + run,
            vite,
            "--host",
            "127.0.0.1",
            "--port",
            "5173",
            "--strictPort",
          ]
        : [
            "-Decotrack.run=" + run,
            "-Djava.net.preferIPv4Stack=true",
            "-Duser.timezone=UTC",
            "-XX:ActiveProcessorCount=2",
            "-Xmx256m",
            "-jar",
            jar(name),
          ],
      {
        cwd: ui ? join(root, "frontend") : dir,
        env: {
          ...host,
          ...(ui
            ? { GATEWAY_URL: "http://127.0.0.1:8080" }
            : environment(name, values, dir, admin)),
        },
        detached: true,
        windowsHide: true,
        stdio: ["ignore", log, log],
      },
    );
    closeSync(log);
    if (!child.pid) throw Error("Failed to launch " + name);
    child.unref();
    children.push(child);
    writeFileSync(join(dir, name + ".pid"), child.pid + " " + run);
    console.log("Starting", name);
  }
  try {
    for (const group of [
      ["identity", "ecomate"],
      ["civic", "carbon", "community", "commerce"],
      ["reward", "analytics", "notification", "gateway"],
      ["frontend"],
    ]) {
      group.forEach(launch);
      await Promise.all(
        group.map(async (name) => {
          for (let i = 0; i < 90; i++) {
            if (children.some((c) => c.exitCode !== null))
              throw Error("Process exited during startup");
            if (await ready(name)) return;
            await sleep(2000);
          }
          throw Error("Readiness timed out for " + name);
        }),
      );
    }
    for (const n of [...services, "frontend"])
      if (!(await ready(n))) throw Error(n + " lost readiness");
    console.log("Ready. Open http://localhost:5173");
  } catch (error) {
    for (const c of children) if (c.exitCode === null) c.kill();
    throw error;
  }
}
async function ready(name) {
  const ui = name === "frontend";
  try {
    const r = await fetch(
      ui
        ? "http://127.0.0.1:5173/"
        : "http://127.0.0.1:" +
            (9080 + services.indexOf(name)) +
            "/actuator/health/readiness",
      { signal: AbortSignal.timeout(3000), redirect: "error" },
    );
    return r.ok && (ui || (await r.json()).status === "UP");
  } catch {
    return false;
  }
}
if (process.argv[1] && resolve(process.argv[1]) === import.meta.filename)
  main().catch((error) => {
    console.error(error.message);
    process.exitCode = 1;
  });
