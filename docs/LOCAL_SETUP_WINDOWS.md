# EcoTrack 2.0 on Windows

Run this stack for synthetic development only. Use a normal Windows user, local NTFS storage and PowerShell 5.1 or newer. Java and Vite run on Windows. Docker Desktop runs the three infrastructure containers. Use one checkout at a time per machine.

## Get the setup files

Extract the source archive to a short path outside OneDrive and open PowerShell in the extracted folder. Verify the published checksum before running scripts. Use a clean Windows profile and Docker environment. If an existing EcoTrack state directory or volumes are present, stop and use a separate disposable machine. The preview includes its own seed migrations and is incompatible with databases from other builds.

Run the remaining commands from the repository root. Use a short path outside OneDrive. Keep the local changes when switching branches. No Python, separate Maven installation or external API keys are required.

## First run

Start Docker Desktop with Linux containers and the local desktop-linux or default named-pipe context. Ensure the Docker disk has space for MySQL 8.4, Redis 7.4 and RabbitMQ 4 plus their data. Use a recent Node 24 patch release. Confirm a full JDK 21 including javac is installed.

~~~powershell
git --version
java -version
javac -version
node --version
npm.cmd --version
docker compose version
docker info --format '{{.OSType}}'
docker context inspect --format '{{.Endpoints.docker.Host}}'
~~~

Expect Git 2.56.1 or compatible, Java and javac 21, Node 24, npm 11, Compose v2 with up --wait support, linux and a local npipe endpoint. If JAVA_HOME is unset the launcher infers it from javac.exe. If that command points to a shim, set the actual JDK directory for this window.

~~~powershell
$env:JAVA_HOME = Read-Host 'Full path to JDK 21, without quotes or bin'
& "$env:JAVA_HOME\bin\javac.exe" -version
~~~

Skip those two lines if JAVA_HOME is already correct. If script execution is disabled and local policy permits, use Set-ExecutionPolicy -Scope Process RemoteSigned after reviewing the scripts. Do not change machine policy.

~~~powershell
.\scripts\local.ps1 setup
.\scripts\local.ps1 start
.\scripts\local.ps1 status
Start-Process 'http://localhost:5173'
~~~

Setup validates Compose and generates private local settings once. It runs the Maven 3.9.11 wrapper with tests skipped and npm ci --prefer-offline in frontend. npm ci replaces this project's node_modules. Maven, npm and Docker reuse local caches. A clean machine needs internet access for missing dependencies and pinned images. Startup can take several minutes. Wait until the script prints Ready. The applications keep running in the background.

## Daily operation

~~~powershell
.\scripts\local.ps1 start
.\scripts\local.ps1 status
~~~

Finish any in-flight work before stopping. Stop terminates the recorded Java and Vite processes after checking PID and command-line tag. It stops only the ecotrackwin Compose services and preserves data, logs, dependencies and secrets.

~~~powershell
.\scripts\local.ps1 stop
~~~

After Java or dependency changes run stop, setup and start again. Vite reloads frontend source edits during development. Identity uses JDBC grants. Protect the issuer-private directory under %LOCALAPPDATA%\EcoTrack2-Dev. See [security hardening](SECURITY_HARDENING.md).

## Test accounts

Use Edge or Chrome and **localhost** throughout the browser flow. Do not mix localhost and 127.0.0.1 for authentication. Open separate browser profiles for simultaneous users. There are no seeded passwords. Use a different strong passphrase of at least 15 characters for each account. Common or repetitive passphrases are rejected.

1. **Citizen** — Visit http://localhost:5173/register and register citizen@example.test. Open the mailbox folder using the command below. Inspect the newest matching text file privately in Notepad. Its three lines contain recipient, purpose and code. Enter the VERIFY code at http://localhost:5173/verify and sign in from the home page. Select CITIZEN at http://localhost:5173/profile to open http://localhost:5173/citizen.
2. **First administrator** — Repeat registration and verification for operator@example.test. Sign in as that account. Copy the Account ID from My profile. Run the bootstrap commands below with that verified UUID. Sign in again, select ADMIN in My profile and choose Set up authenticator. Confirm your password, enter the displayed Base32 key in a private authenticator (TOTP, SHA1, six digits, 30 seconds) and verify the code. Save the eight recovery codes offline within two minutes and choose Continue to administration at http://localhost:5173/admin. Later use a fresh code. Recover access requires your password and a recovery code, revokes sessions and requires fresh sign-in and enrollment. Only the first verified operator receives the complete development grants. Additional administrators require authorized grants and separate permission delegation. Omit AdminId on every subsequent start.
3. **Worker** — As ADMIN use Invite a worker with worker@example.test and a synthetic reason. Open the matching WORKER mailbox file. In a separate browser profile visit http://localhost:5173/invite, enter the code and set a passphrase for the new account. Sign in and select WORKER for http://localhost:5173/worker. For assignments, copy the Worker ID. In the administrator Civic panel open Worker profiles & SLA, enter that UUID, area 18,73, revision 1, skills and a reason. Save and set the worker available using a simulated location in that area. See [Civic](CIVIC.md).
4. **Seller** — Register and verify seller@example.test as a citizen. Under Apply to sell submit a synthetic PDF, PNG or JPEG under 10 MiB. As ADMIN refresh the seller review list, select APPROVE, enter a reason and save. Sign in again as the applicant and select SELLER for http://localhost:5173/seller.

Open the private mailbox without printing codes in PowerShell.

~~~powershell
explorer.exe "$env:LOCALAPPDATA\EcoTrack2-Dev\mail"
~~~

Bootstrap the first administrator once after verifying the operator account.

~~~powershell
.\scripts\local.ps1 stop
$operator = Read-Host 'Verified operator Account ID'
.\scripts\local.ps1 start -AdminId $operator
.\scripts\local.ps1 status
~~~

## Local service map

The React UI at http://localhost:5173 proxies API and sign-in requests through the Gateway. Use the management ports for diagnosis only. For example, open http://127.0.0.1:9080/actuator/health/readiness and expect UP.

| Process | HTTP | Management | MySQL database |
|---|---:|---:|---|
| Gateway | 8080 | 9080 | Redis sessions |
| Identity | 8081 | 9081 | ecotrack_identity |
| Civic | 8082 | 9082 | ecotrack_civic |
| Commerce | 8083 | 9083 | ecotrack_commerce |
| EcoMate | 8084 | 9084 | ecotrack_ecomate |
| Carbon | 8085 | 9085 | ecotrack_carbon |
| Rewards | 8086 | 9086 | ecotrack_rewards |
| Community | 8087 | 9087 | ecotrack_community |
| Notifications | 8088 | 9088 | ecotrack_notifications |
| Administration and Analytics | 8089 | 9089 | ecotrack_analytics |

The launcher combines compose.yaml, compose.identity.yaml and compose.windows.yaml with the infra profile. MySQL at 127.0.0.1:13306 initializes Identity. The launcher creates eight further databases with separate schema-scoped users. Each application runs its own Flyway migrations. Redis at 127.0.0.1:16379 requires a password. RabbitMQ at 127.0.0.1:15673 uses AMQP and vhost foundation. No broker dashboard is exposed.

The launcher provisions service users, six durable topic exchanges and the reward.verified, analytics.inbound and notification.inbound queues before publishers start. It checks all 17 business bindings and rejects unexpected routes to those queues. Publisher probe queues are created by their relays as needed. The status command checks ten readiness URLs, the frontend, broker topology and each database's Flyway history for applied records and failures. Readiness alone does not certify business event delivery.

## Secrets and mock integrations

The launcher provisions a user-only directory at %LOCALAPPDATA%\EcoTrack2-Dev. Protect secrets.json and back it up together with the Docker volumes and private files. Never share its contents, local mail, raw logs or expanded Compose configuration. No repository .env is needed. Keep Docker Desktop on the local named-pipe context without DOCKER_HOST or DOCKER_CONTEXT overrides.

- The launcher injects MYSQL_ROOT_PASSWORD, MYSQL_PASSWORD, REDIS_PASSWORD and RABBIT_PASSWORD into infrastructure as needed. The services receive only their own database and broker credentials, relay flags and required client secrets. Identity shares BFF_SECRET with Gateway, CIVIC_SECRET with Civic and REWARD_SECRET with Rewards. BOOTSTRAP_ACCOUNT_ID is passed only to the requested Identity start.
- MAIL_DIR, CIVIC_QUARANTINE and MARKET_IMAGES use the mail, quarantine and images subfolders. IDENTITY_MEDIA and COMMUNITY_MEDIA use identity-media and community-media. The launcher uses local storage and development validation with linked upload expiry disabled. [Private media](MEDIA.md) previews for seller documents and Civic evidence remain blocked without a clean scan. Run setup again on an older workspace to provision the additional private folders. NTFS files inherit the private directory permissions. Logs are in logs. Local files may contain sensitive development data.
- Commerce uses ORDERS_MODE=mock and two generated mock keys. EcoMate uses ECOMATE_PROVIDERS=mock and ECOMATE_VECTOR=false. Carbon uses the existing synthetic development factors. The launcher forces NOTIFICATION_SMTP_ENABLED and NOTIFICATION_WEB_PUSH to false. [Notifications](NOTIFICATIONS.md) use the local mailbox and simulated push with a locally generated P-256 key pair. No paid keys, real emails, payouts or model downloads are needed.

## Troubleshooting

~~~powershell
.\scripts\local.ps1 doctor
docker compose ls
docker ps --filter label=com.docker.compose.project=ecotrackwin
Get-Content "$env:LOCALAPPDATA\EcoTrack2-Dev\logs\identity.log" -Tail 40
Get-Content "$env:LOCALAPPDATA\EcoTrack2-Dev\logs\gateway.log" -Tail 40
Get-PSDrive -PSProvider FileSystem
docker system df
~~~

- **Port conflict or stale PID records** — Run stop first. Doctor lists listening ports and owning PIDs. Identify unrelated processes and resolve collisions before starting. If interrupted, run stop again. Never kill all Java or Node processes.
- **Container startup or binding failure** — Check Docker Desktop, free disk, Linux container mode and Docker Compose version. Allow RabbitMQ to finish booting. Stop and start to reapply definitions. Do not prune volumes.
- **Migration or access denied** — Check the affected service log and restore the original secrets if lost. Existing MySQL users keep their original passwords. Do not reset schema history or regenerate secrets against existing data.
- **Sign-in loop or expired codes** — Use localhost, clear stale localhost cookies and sign in again. Check the matching recipient and purpose. Check the issuer key directory and system clock. The administrator role appears only after bootstrap with a verified UUID.
- **Dependency or ACL error** — Use JDK 21, recent Node 24 and npm.cmd. Check access to the Maven and npm registries. Use local NTFS folders under your own Windows account. Resolve unexpected directory links or broad permissions before proceeding.

## Verification boundary

Linux verification included offline packaging of all ten jars, ten focused Identity, Civic and Commerce application tests, three Node configuration checks and a Vite HTTP 200 smoke test. RabbitMQ 4.4.2 in an isolated cached Linux container accepted the definitions twice. Each pass verified six exchanges, three queues and all 17 bindings. A first attempt during broker boot failed, so Compose now checks the running Rabbit application.

PowerShell, NTFS inheritance, Docker Desktop on Windows, fresh MySQL and Redis startup, all-service readiness and the complete browser account walkthrough still require a Windows run. The local Linux environment had limited storage and no PowerShell executable. Existing project volumes were left untouched.
