# Standalone Identity development

For Civic, follow the [additional setup](CIVIC.md) before launching Identity. Set its dedicated Civic client secret in both services. Open the role dashboard after login.

Use JDK 21, Node 24, npm and Docker Compose v2. Use a new Compose project and an unused database volume. The Identity override binds MySQL, Redis and RabbitMQ only to loopback. Start the application processes on the host. Use the [Windows launcher](LOCAL_SETUP_WINDOWS.md) for the complete stack. The older foundation-only containers are unsuitable for login.

```sh
umask 077
# Run only when .env does not already exist.
if [ ! -e .env ]; then
  for key in MYSQL_ROOT_PASSWORD MYSQL_PASSWORD REDIS_PASSWORD RABBIT_PASSWORD BFF_SECRET SERVICE_SECRET
  do
    printf '%s=%s\n' "$key" "$(openssl rand -hex 32)"
  done > .env
fi
docker compose -p ecotrackidentitydev -f compose.yaml -f compose.identity.yaml --profile infra up -d --wait
./mvnw -pl services/identity-service,services/api-gateway -am verify
(cd frontend && npm ci && npm run build && npm test)
node scripts/check-design.mjs
```

On Linux amd64 with Docker vfs and limited disk, optionally run `python3 scripts/compact-broker.py` with crane 0.20.6 on PATH before Compose. Add `-f compose.compact.yaml` after the Identity override. This imports a local single-layer image from the same pinned RabbitMQ filesystem. It preserves runtime environment, entrypoint, command and volume and does not publish anything. Do not use this local workaround for production.

In separate terminals at the repository root, load only the indicated secrets from your own generated .env. Never source an untrusted file.

```sh
# Identity
set -a
. ./.env
set +a
unset MYSQL_ROOT_PASSWORD REDIS_PASSWORD
export IAM_KEY_DIR="$HOME/.ecotrack-identity-dev"
mkdir -p -m 700 "$IAM_KEY_DIR"
export IAM_RELAY_ENABLED=true MAIL_DIR="$PWD/services/identity-service/target/dev-mail"
java -jar services/identity-service/target/identity-service-0.1.0-SNAPSHOT.jar
```

```sh
# Gateway
set -a
. ./.env
set +a
unset MYSQL_ROOT_PASSWORD MYSQL_PASSWORD RABBIT_PASSWORD SERVICE_SECRET
java -jar services/api-gateway/target/api-gateway-0.1.0-SNAPSHOT.jar
```

```sh
# React
cd frontend
npm run dev -- --host localhost --strictPort
```

Open http://localhost:5173 in Chromium. Use localhost consistently for secure local cookies and registered redirects. Create a synthetic citizen and use the code in the private MAIL_DIR text file to verify. Messages contain the recipient, purpose and one-time code on separate lines. Never commit messages or print codes to logs. No email leaves the machine. Use the same workflow for resets and invitations.

For the first local administrator only, verify a synthetic account, copy its ID from the profile, stop Identity and restart it once with BOOTSTRAP_ACCOUNT_ID set to that ID. Remove the variable and sign in again. The bootstrap runs only if no admin exists. Complete authenticator enrollment and store recovery codes offline before delegating permissions. See [Identity](IDENTITY.md). Additional administrators start without operation grants. An operator with permission.write must assign them. No live or production provisioning is supported.


## Stop the stack

Stop each host process with Ctrl+C. From the root, stop the same Compose project without removing volumes.

~~~sh
docker compose -p ecotrackidentitydev -f compose.yaml -f compose.identity.yaml --profile infra stop
~~~

Protect the matching .env, issuer directory and database together. Never share these files. Do not reuse this setup for live accounts.
