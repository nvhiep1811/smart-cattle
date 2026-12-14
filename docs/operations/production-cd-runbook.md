# Production CD & VPS Onboarding Runbook

This guide documents the one-time setup for SmartCattle production CD (`.github/workflows/cd.yml`) deploying immutable GHCR release images to a self-hosted Ubuntu 24.04 VPS (AWS Lightsail or EC2) over SSH.

---

### One-time release gate: Core V264 (application sessions)

- Before staging or promotion, provision a private random `JWT_SECRET` per environment (at least 32 bytes). The production profile refuses blank, short and sample keys. Never print keys in CI or paste them into logs. If a sample key was ever used, replace it and review the affected environment's access logs.
- Rehearse with an isolated restore first. Drain **all** old Core instances before migration. Do not mix old and new writers. V264 retires existing application refresh tokens and the new Core rejects pre-cutover access tokens. Plan for web and mobile users to sign in again. Owners must issue fresh worker reset codes. Email reset and OAuth/MCP credentials are separate.
- Verify new login, refresh, per-device logout and rejection of old sessions. Public passkey login uses discoverable credentials only. Users with older non-discoverable credentials should sign in with their password and enroll a discoverable passkey.
- After V264, use only a digest-compatible binary for recovery. Keep `x-smartcattle-session-format: digest-v1` in the production Compose manifest. The deployment script blocks downgrades and deliberately leaves `.release-pending` on a failed first switch to this format. Check the migration state and follow incident recovery with a compatible release. Never restore usable refresh tokens from an old backup.

## 1. Branch & GitHub Rules (`main`)

1. Enable **`Backend required gate`** in **GitHub → Settings → Rules → Rulesets → `main-rules` → Require status checks to pass before merging**.
   - `backend-ci.yml` coordinates both CI suites. On PRs, inspect **Determine checks and validate documents** for the selection. Only allowlisted documents get the lightweight path; API contracts, infrastructure, lockfiles, workflow edits and unknown paths run all suites. A move counts as both a deletion and an addition.
   - Web and mobile checks run through `frontend-ci.yml`. Changes to shared client sources run both. A failed, cancelled or unexpectedly skipped selected job blocks the required gate.
   - Every push to `main` and manual **Backend gates** run selects all suites. Manual **Frontend gates** runs both clients only. Neither manual run replaces the exact-SHA push required by CD.
2. Keep `Require a pull request before merging` and `Block force pushes` enabled so `main` only advances through CI-verified PRs.
3. A merge to `main` runs CI, not CD. In **Actions → Backend & Gateway CD → Run workflow**, select `main` and `operation=stage`, with `staging_run_id` and `release_tag` blank. Leave both `mcp_staging` and `mcp_production` unchecked for a normal release; enable `mcp_staging` only when following the [staging-only MCP checklist](mcp-staging-acceptance.md). Production MCP is a separate promote/rollback opt-in. The exact SHA needs a successful **push** run of `backend-ci.yml`, including `Backend required gate`. A green PR or a result for a different SHA is not enough.
4. The staging run builds and smoke-tests three application images, pushes those exact local images to the canonical packages and deploys the resulting release bundle to the staging VPS. The registry tag uses `<sha>-<run-id>-<attempt>` so a retry does not overwrite another attempt's tag. Both environments use the same three digest references:
   - `ghcr.io/<owner>/smartcattle-core@sha256:<digest>`
   - `ghcr.io/<owner>/smartcattle-vision@sha256:<digest>`
   - `ghcr.io/<owner>/smartcattle-gateway@sha256:<digest>` (bundles `apps/web-admin/dist` with `VITE_API_URL=/api/v1` + `nginx.prod.conf`)
   - A candidate tag `<sha>-<run-id>-<attempt>` can exist in these packages **before staging passes**. A visible tag is not release approval; never deploy it directly. Use the verified staging artifact and the promotion workflow.
5. After the staging workflow passes, test the integrated FE/BE workflows and record the SHA, staging run ID and operator's acceptance. The workflow verifies all three running digest references against the staged bundle and retains an unchanged copy for **30 days**. This technical evidence does not replace human acceptance.
6. Run **Backend & Gateway CD** again on `main`, set `operation=promote`, enter `staging_run_id`, and leave `release_tag` blank. Check `mcp_production` only after completing the production-specific preparation below and accepting the MCP configuration change. Unchecked is the safe default and deploys the base stack with MCP off. This dispatch is the manual release decision. The workflow rechecks the main SHA and CI, resolves the exact unexpired artifact from the successful staging attempt in this repository, and deploys it unchanged. It never rebuilds or accepts free-form digests. If `main` advanced or evidence expired, do not substitute another run; stage and accept a fresh candidate on `main`. If Azure already saved a different immutable bundle under that SHA, use a fresh follow-up commit instead of overwriting it.

---

### Web assets across releases

CD stages only fingerprinted public files from the incoming and currently verified Gateway image digests under `<deploy-dir>/.web-release-assets`. It publishes the pair atomically before replacing Gateway, and mounts it read-only. The running image still supplies HTML, runtime configuration and its own assets first; the adjacent assets cover tabs left open across a deploy or rollback. A missing asset still returns a non-cacheable 404, never the SPA shell. No manual environment variable or Cloudflare purge is required for the normal switch.

On staging, leave a tab on the current release without opening a lazy route. After staging the next release, navigate to that route from the old tab, then open it in a fresh tab. Verify both render, the old hashed asset returns JavaScript without reloading the old tab, and HTML revalidates. Repeat in reverse for a rollback between retention-aware releases. Very old tabs, and rollback to a legacy gateway that predates retention, may still need a reload. Keep APIs compatible with the adjacent client release; retaining assets does not make breaking API changes safe.

## 2. GitHub Environment (`production`) Setup

In **Settings → Environments → `production`**, restrict deploys to `main`. Limit who can dispatch and record the release operator and staging acceptance. When **Required reviewers** is available, select a teammate other than the dispatcher and enable **Prevent self-review**. If approval must be enforced even for administrators, disable administrator bypass after confirming an alternate reviewer is available. The protection also applies to manual production rollback; plan reviewer coverage before the release.

For a private repository on a plan without **Required reviewers**, have a teammate review the staging evidence and record their approval on the release checklist or PR before the operator dispatches `promote`. This is a team procedure, not a GitHub-enforced deployment approval. Keep the repository private; production still never deploys automatically from staging.

Configure these **Environment Secrets** and **Environment Variables**:

| Kind | Name | Example / Notes |
| :--- | :--- | :--- |
| Secret | `VPS_HOST` | Production VPS Tailscale IPv4 in `100.64.0.0/10` (not its public IP) |
| Secret | `VPS_USER` | `deploy` (non-root user in `docker` group) |
| Secret | `SSH_PRIVATE_KEY` | Dedicated Ed25519 private key for CI deploys |
| Secret | `GHCR_READ_TOKEN` | Fine-grained/classic PAT with `read:packages` (required if GHCR packages are private) |
| Variable | `VPS_SSH_KNOWN_HOSTS` | Pin the SSH host key after checking the fingerprint through the VPS console or a separate trusted channel. Do not trust unverified `ssh-keyscan` output. |
| Variable | `VPS_PORT` | `22` |
| Variable | `TS_OAUTH_CLIENT_ID`, `TS_AUDIENCE` | Production-only Tailscale OIDC credential; do not copy staging values. |
| Variable | `VPS_DEPLOY_DIR` | `/opt/smartcattle` |
| Variable | `GHCR_READ_USER` | GitHub username owning `GHCR_READ_TOKEN` |
| Variable | `PRODUCTION_URL` | `https://smartcattle.id.vn` (landing page; customer workspace runs on `app.<domain>`, Super Admin on `admin.<domain>`) |
| Variable | `PRODUCTION_API_URL` | `https://api.smartcattle.id.vn`; CD requires a public HTTPS 200 on this origin's `/health`. Both public origin variables omit trailing slashes and paths. |

### Optional production MCP: explicit activation and rollback

The base production stack remains MCP-off. Production MCP uses a separate HTTPS hostname and native verified TLS from Gateway to Core. It enables read tools, proposal creation, human approval endpoints, and OAuth refresh; it does **not** automatically execute a proposal. Every proposal still needs a separate authenticated human decision. `offline_access` refreshes connector credentials while the connector can reach the server; it is not offline access to farm data or an offline-first mobile feature.

Prepare these operator-owned inputs before dispatching `promote` with `mcp_production=true`:

1. In proxied Cloudflare DNS, add `mcp.smartcattle.id.vn` pointing to the production Static IP. Confirm the existing production Origin CA certificate mounted at `GATEWAY_TLS_CERT_DIR` covers this hostname; otherwise issue and install a matching cert/key through the existing protected certificate path. Keep the origin firewall limited to Cloudflare on 443.
2. On the VPS, create `/opt/smartcattle/mcp-production` owned by `deploy:deploy`, mode `700`. Keep credentials out of the release bundle, repo, `.env.prod.example`, shell arguments, and logs.
3. Put these files in that directory: `hostname` containing exactly `mcp.smartcattle.id.vn`; `operator.yaml`; RSA `signing.pem` dedicated to MCP; `upstream.p12` holding Core's TLS cert with DNS SAN `smartcattle-core`; and the issuing `upstream-ca.pem`. Generate separate production material, not staging copies. Core-readable files must be mode `600` or `640` and readable by the actual Core container UID/GID; private signing/keystore material must not be world-readable. Gateway mounts the existing public gateway certificate read-only.
4. In the VPS-only `/opt/smartcattle/.env.prod`, set `MCP_TLS_KEY_STORE_PASSWORD` and `APP_MCP_ACCESS_ALLOWED_FARMS` to **exactly two distinct lowercase farm UUIDs**. The deployment preflight rejects a missing/invalid allowlist, duplicate IDs, extra farms, unsafe file modes, or a hostname colliding with the web/API origins. The farm allowlist is an outer bound: each human still needs an active account, current membership, and consent. An Owner and Worker can both connect only if their own account has the required membership/permissions; the allowlist does not elevate a Worker.
5. In `operator.yaml`, register only the intended production public clients with exact redirect URIs and reviewed scopes. Grant `mcp.propose` only to clients approved to create proposals. Since the production profile advertises `offline_access` globally, **every registered client must set `refresh-enabled: true`** and the app must request fresh offline consent. Set `app.mcp.proposals.approval-base-url` to `https://mcp.smartcattle.id.vn/api/v1/approvals/mcp`. Do not add wildcard redirects or client secrets for public MCP clients.
6. Check Compose safely before activation (`docker compose --env-file /opt/smartcattle/.env.prod --env-file <verified-release>/release.env -f .../docker-compose.prod.yml -f .../docker-compose.prod.images.yml -f .../docker-compose.prod.mcp-production.yml config --quiet`). Do not paste rendered Compose config into tickets; it can contain environment secrets.
7. After the matching release is accepted on staging and `main` is unchanged, dispatch `operation=promote`, enter the successful `staging_run_id`, and check `mcp_production`. The VPS gate validates the private material and exactly two farm UUIDs before pulling/activating. The deployment then requires public HTTPS OAuth discovery to match the dedicated hostname, advertise exactly `mcp.read`, `mcp.propose`, and `offline_access`, and return the expected anonymous 401 resource challenge. Failure rolls back the candidate to the verified base release with MCP off and leaves release state unverified.
8. After deploy, follow [Production MCP canary](#production-mcp-canary). A green ingress probe does not authenticate any connector or prove that a user can reach a farm.
9. To disable MCP, dispatch a reviewed `promote` or `rollback` with `mcp_production` unchecked. To retain MCP during a later deployment, explicitly check it again and keep the protected files/allowlist valid. A production rollback to an older bundle lacking the MCP overlay must be performed with the checkbox off.

For the production pilot, after the release supports the option and renewal
has passed in the [isolated refresh pilot](mcp-local-pilot.md#verify-r09-renewal-with-chatgpt),
set `app.mcp.oauth.refresh-idle-timeout: P1D` and
`app.mcp.access.grant-ttl: P7D` under the corresponding existing sections of the
protected `operator.yaml`. Apply via the reviewed release process so Core reloads
the file; do not put the setting in the Compose overlay. Without an override,
the defaults remain one hour idle and one day absolute. The new absolute limit
applies only to new grants; neither setting extends a deadline already saved.

#### Production MCP canary

1. **Routine release:** Confirm web/API health and make a fresh `barn_list` call using a known-good connector on an allowed farm. Verify a new tool call was processed; a conversational answer can be cached. Keep existing connections intact.
2. **First activation or a change to OAuth/client settings:** Use a dedicated test connection for each affected connector. Check sign-in and consent, return to the connector, then make a fresh read. On first activation verify both allowed farms with accounts that have the respective memberships. Check cleanup by revoking only the test grant in **AI Connections** and verifying the next read is denied.
3. **Changes to renewal:** Before revoking the test grant, make another fresh read without signing in once the original access token would have expired (allow six minutes from issuance). Verify renewal occurred on Core using approved diagnostics; the connector can renew before expiry. A fresh read with no observed server-side renewal is not proof of refresh. The [read-only staging profile](mcp-staging-acceptance.md) does not test refresh or writes.
4. **First write enablement or changes to proposal/approval:** Use approved test data only. Verify an unapproved proposal has not written data. With separate approval to perform the test write, approve a harmless proposal in the browser and verify the resulting record. If no approved production test data or write permission is available, do not mutate farm data; report that production write acceptance was not run.

Record SHA/run ID, connector, non-sensitive test labels and pass/fail/not-run only. Never attach consent URLs, credentials, raw payloads or tool results. If a production canary fails after a successful deploy, stop acceptance and follow the [operator incident and rollback guidance](ai-gateway-mcp-runbook.md#oauthmcp-incidents); automatic rollback is part of deploy validation, not the manual canary.

### Production SSH preflight

- Tag the production server `tag:smartcattle-prod`. Bind a separate GitHub OIDC credential to the repository's `production` environment subject and only `tag:smartcattle-prod-ci` with Auth Keys Write. Allow that runner tag to reach the production server tag on TCP 22 only. No staging runner access to production and no broad grant covering those devices.
- Pin the OpenSSH host key against the production Tailscale IP using the VPS console. Keep administrator access from a trusted IP or provider console until the private SSH route has passed. When replacing a VPS or restoring a snapshot, verify the actual SSH fingerprint, Tailscale node identity and tag instead of assuming they changed or were safely cloned.
- After the workflow is on `main`, dispatch **Production SSH smoke (no deploy)** with no input to verify the SSH identity, Docker daemon, Compose and GHCR login. After staging acceptance, repeat with the accepted `staging_run_id` to pull the three exact digests. The smoke does not start containers, run migrations, or change release state. Only then complete public DNS/TLS and dispatch `promote`.

### Staging VPS settings

- Allow `main` to deploy to GitHub Environment `staging` before running `operation=stage`. Keep `ci/production-cd-pipeline` allowed only if retaining the standalone rehearsal, which is manual and uses the separate `*-staging` packages. The workflow definitions must be present on the default branch for manual dispatch.
- The [reusable staging workflow](../../.github/workflows/deploy-staging-vps.yml) is provider-neutral. When replacing the VPS, update `STAGING_TAILSCALE_IP`, `STAGING_SSH_KNOWN_HOSTS`, and `STAGING_SSH_PRIVATE_KEY` (if rotating the deploy key). Set `STAGING_VPS_HOSTNAME` if the short hostname differs from `vm-smartcattle-staging`. Do not reuse production credentials.
- On the staging host, retain the staging-only `https://staging.smartcattle.test` loopback name and its trusted certificate at `/etc/smartcattle/staging-tls/fullchain.pem`. Keep the separate database, volumes and operator configuration in `/opt/smartcattle`. The GitHub runner must be able to reach the new host via the existing Tailscale policy and pinned SSH identity.

---

## 3. VPS Sizing & One-Time Bootstrap (AWS Lightsail / EC2 Ubuntu 24.04)

### Recommended Instance Size
- **Default stack** (`postgres` + `redis` + `core-service` + `vision-service` + `gateway`): **4 GB RAM / 2 vCPU** minimum (e.g. Lightsail 4 GB or EC2 `t3.medium`, x86_64) plus **2 GB swap** as an OOM safety cushion.
- **With ClamAV attachments profile** (`clamav` has `mem_limit: 4g`): **8 GB RAM** minimum.

### Initial Server Setup
1. **Firewall:**
   - GitHub runner SSH goes through Tailscale. If needed, temporarily allow public TCP `22` only from the administrator IP; close it once private SSH and a recovery route work.
   - Allow TCP `443` **only from Cloudflare IPv4/IPv6 ranges** (`https://www.cloudflare.com/ips-v4` and `/ips-v6`) so direct IP traffic cannot bypass Cloudflare WAF/DDoS or forge `CF-Connecting-IP`. (Port `80` may remain closed or Cloudflare-only with Always Use HTTPS enabled.)
   - Never expose `5432`, `6379`, `8000`, or `8080`.
2. **Enable 2 GB swap on 4 GB VPS** (`fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile` and persist in `/etc/fstab`).
3. **Install Docker Engine & Compose plugin**, Python 3, Bash, curl, coreutils and util-linux (`flock`). Use a Compose release that passes the checked-in production Compose contract, including `!reset` and `up --wait`. *(No Certbot needed when using Cloudflare Origin CA.)*
4. **Create deploy user & directories:**
   ```bash
   sudo adduser --disabled-password --gecos "" deploy
   sudo usermod -aG docker deploy
   sudo mkdir -p /opt/smartcattle /etc/smartcattle/certs
   sudo chown -R deploy:deploy /opt/smartcattle
   # Install CI public key into /home/deploy/.ssh/authorized_keys (chmod 700 ~/.ssh, 600 authorized_keys)
   ```
5. **Provision Cloudflare DNS, Proxy, & Origin CA TLS Certificate (Option A):**
   - Point proxied (`Proxied / Orange Cloud`) `A` records for `@` (`smartcattle.id.vn`), `app`, `admin`, and `api` to your VPS Static IP.
   - In **Cloudflare → SSL/TLS → Overview**, set encryption mode to **Full (strict)** and enable **Always Use HTTPS** (optionally enable **Authenticated Origin Pulls**).
   - In **Cloudflare → SSL/TLS → Origin Server → Create Certificate**, generate an Origin CA certificate covering `smartcattle.id.vn` and `*.smartcattle.id.vn` (15-year validity, RSA 2048 or ECDSA), and save it on the VPS:
     ```bash
     # After verifying the exclusive gateway IDs; see the migration note below.
     sudo install -d -o root -g 10081 -m 710 /etc/smartcattle/certs
     # Paste Cloudflare Origin Certificate PEM into fullchain.pem and Private Key PEM into privkey.pem:
     sudo chmod 644 /etc/smartcattle/certs/fullchain.pem
     sudo chmod 600 /etc/smartcattle/certs/privkey.pem
     sudo chown 10081:10081 /etc/smartcattle/certs/privkey.pem
     ```
   - Before first deployment, migration or renewal, follow [non-root TLS access](production-transport-readiness.md#operator-setup--not-executed-automatically). These IDs assume no user namespace remapping. For production MCP, keep `upstream-ca.pem` deploy-owned and readable by the dedicated gateway group (`0640`), and ensure its mounted public NGINX configuration is readable by the gateway. Do not grant the gateway access to Core's operator files or signing keys.
   - Keep `GATEWAY_TRUST_CLOUDFLARE_REALIP=true` in `/opt/smartcattle/.env.prod` so NGINX restores real client IPs from `CF-Connecting-IP` (only from trusted Cloudflare edge CIDRs) before applying `limit_req` and forwarding `X-Real-IP` to Core.
   > *(Note: If you later disable Cloudflare Proxy and expose the VPS directly, switch `GATEWAY_TRUST_CLOUDFLARE_REALIP=false` and provision Let's Encrypt certs with Certbot using `--pre-hook "docker stop smartcattle-gateway || true"` / `--post-hook "docker start smartcattle-gateway || true"`.)*
6. **Create `/opt/smartcattle/.env.prod`** from `infrastructure/docker/.env.prod.example` (`chmod 600`), filling in all `:?`-required passwords, `JWT_SECRET`, `AI_SERVICE_TOKEN`, `EMAIL_OUTBOX_ENCRYPTION_KEY`, `R2_*`, `MAIL_*`, and domain values.
   > **First-time Postgres note:** `postgres` executes `init.sql` and `02-roles.sh` **only once** when `postgres_data` volume is empty. On your very first deploy, check `docker logs smartcattle-db` to verify `runtime`, `migrator`, and `backup` roles initialized cleanly.

---

## 3b. Host roles

The gateway renders a host-to-role map at start (`14-render-gateway-roles.sh`): `GATEWAY_API_DOMAIN` is `api` (only `/api/v1/*` and `/health`; every other path, including `/`, is 404), `GATEWAY_WEB_DOMAIN`, `GATEWAY_APP_DOMAIN` and `GATEWAY_ADMIN_DOMAIN` are `web` (static apps; `/api` is 404), and `GATEWAY_EXTRA_DOMAINS` are `combined` (both, used for single-host staging). Any other `Host` answers only `/health` and `/ready`. The web apps call the API at `GATEWAY_PUBLIC_API_URL` (rendered into `runtime-config.js`, never cached); leave it empty for single-host setups. Core's `CORS_ALLOWED_ORIGINS` must list the web origins; the apps send a bearer token, not cookies.

## 3c. First Super Admin (one time, per database)

Flyway never creates a platform administrator and the application has no public way to become one, so a new production database has nobody who can sign in to `admin.<domain>`. Never run local demo seeds in production. The development seed now keeps `demo.admin` disabled for historical references only. For older installations, disable any public demo logins and revoke their sessions before enabling network access. Use the bootstrap procedure below for a separate administrator.

The release bundle does not ship `tools/`, so first copy the script from your checkout to the VPS (`scp tools/operations/bootstrap-super-admin.sh deploy@<vps>:/opt/smartcattle/`).
Run it on the VPS by someone who already has shell access (the script reads the password without echo, hashes it in a throwaway `httpd:2.4-alpine` container and sends only the bcrypt hash to PostgreSQL; nothing secret is stored in Git, logs or shell history):

```bash
sudo -u deploy bash /opt/smartcattle/bootstrap-super-admin.sh          # dry run, writes nothing
sudo -u deploy bash /opt/smartcattle/bootstrap-super-admin.sh --apply  # creates the first Super Admin
```

It refuses to run when a Super Admin already exists, never adds a second one, rejects placeholder emails and `demo.*`/`admin`/`root` usernames, and appends a line (time, operator, username, id) to `/opt/smartcattle/bootstrap-admin.log`.
After creating it: sign in at the admin site, register a Passkey, and keep the credentials in a password manager.

**Recovery** (lost password, locked-out admin; requires VPS shell access, which is the trust boundary): run the same script with `--apply --reset-password`. Use the existing Super Admin's exact username; the reserved-name restriction only applies to creation. Recovery replaces the password and increments `token_version` and `authentication_generation`. Passkeys stay valid; remove them from the admin console if they are compromised.

## 4. Changing Domains Later Without Rebuilding Images

Because `apps/web-admin/Dockerfile` defaults `VITE_API_URL=/api/v1` and `/docker-entrypoint.d/15-render-gateway-domains.sh` dynamically injects `server_name` on startup:
1. Point proxied Cloudflare `A` records for `<new-domain>`, `app.<new-domain>`, `admin.<new-domain>`, and `api.<new-domain>` to your VPS Static IP.
2. Generate a Cloudflare Origin CA certificate for `<new-domain>` and `*.<new-domain>` into `/etc/smartcattle/certs/{fullchain,privkey}.pem`.
3. Update these variables in `/opt/smartcattle/.env.prod`:
   - `GATEWAY_WEB_DOMAIN`, `GATEWAY_APP_DOMAIN`, `GATEWAY_ADMIN_DOMAIN`, `GATEWAY_API_DOMAIN`
   - `APP_PUBLIC_WEB_ORIGIN`, `CORS_ALLOWED_ORIGINS`, `PASSWORD_RESET_URL`, `ADMIN_PASSWORD_RESET_URL` (Super Admin reset links, e.g. `https://admin.<domain>/reset-password`; HTTPS when set, blank keeps them on `PASSWORD_RESET_URL`)
   - `WEBAUTHN_RP_ID`, `WEBAUTHN_RP_ORIGIN` — list both portals comma-separated, e.g. `https://app.<domain>,https://admin.<domain>`, with `WEBAUTHN_RP_ID=<domain>` so Passkeys work on the owner portal and the Super Admin console *(Note: changing `WEBAUTHN_RP_ID` invalidates existing Passkeys on the old domain; users register new Passkeys on the new domain.)*
4. Update both production origin variables, then redeploy the active verified SHA via `operation=rollback` and `release_tag=<active SHA>` to apply the new operator settings without a rebuild. The persisted release bundle owns the manifests; `.env.prod` and certificates are protected operator-owned inputs. Treat their changes as a separate change with a known rollback.

---

## 5. Rollback Procedure

- **Release state:** `releases/<sha>/` contains the saved infrastructure and app digests; `verified-releases/<sha>` is written only after container readiness and public HTTPS checks pass. `.release-state` points to the active verified SHA; `.release-identity` records the Compose project and PostgreSQL volume. CD does not overwrite an existing bundle with different contents. A local `flock` serializes deployments.
- **Backup gate:** an existing DB must be running and healthy. An error, stopped container, or known volume without a container blocks deploy. Only a confirmed fresh installation skips backup. Existing deployments without a verified baseline are intentionally blocked; inventory the live Compose project, volume, image digests and backup first, then rehearse a separate adoption before enabling this script on that host. Do not create a fake marker or switch projects to bypass the guard.
- **Automatic rollback:** the previous release's images are cached before activation. Failed startup or HTTPS checks reapply its matching manifests and images without a registry pull. A failed deployment still exits nonzero; if rollback also fails or the process is interrupted, `.release-pending` blocks new attempts. A first-install failure has no previous release; keep the instance out of service and inspect with the same Compose project. Never remove its volume as part of routine retry.
- **Manual rollback:** dispatch from `main` with `operation=rollback` and the full `release_tag` SHA already marked verified on this VPS. An old GHCR tag alone is not accepted. If `.release-pending` exists, stop and reconcile the actual containers, last good bundle and DB state under the deploy lock. Clear the marker only after verifying recovery or recording a reviewed new baseline; do not just delete it and retry.
- **Data recovery:** the local pre-deploy dump is private (not an encrypted offsite backup). CD validates the archive by decoding it without a database connection, but does not restore it. Retain the active/last-good bundles, images and pre-migration backups; rotate with an explicit operator policy, not global pruning. Use an encrypted volume or equivalent protection for local dumps and the [encrypted offsite backup and restore runbook](postgresql-backup-restore-runbook.md) for disaster recovery.
- **Flyway:** rehearse new migrations on an isolated DB populated from a representative restored snapshot. Verify prior Core can still work with the upgraded schema for rollback, or plan a maintenance window and a forward fix. Restore into a **separate DB** first and reconcile writes after the backup, including external payment/object state, before approving any cutover. Never run an automatic restore over live data.

## 6. Staging and first-production acceptance

This single-host rollout can briefly interrupt service; it is not a zero-downtime deployment.

1. On staging with isolated volumes and synthetic credentials, record the SHA, three application digests, feature flags and a known-good bundle. Exercise first install, successful update, rejected preflight/backup, and a candidate that fails health checks. Verify previous manifests/images return, the DB volume is unchanged, and rollback does not silently report release success. Separately exercise a clean restore and record recovery time.
   - To repeat the failure case, dispatch **Backend & Gateway staging rehearsal** on the rehearsal branch with `rollback_drill=true` and a new rehearsal SHA. The run must fail but print `Staging rollback verified`. It cannot produce promotion evidence. In the initial Azure rehearsal the logical dump was restored separately by hand into an isolated PostgreSQL instance, not by rollback.
2. Coordinate a short merge freeze on `main` from staging acceptance through the promotion dispatch. Any merge, including a documentation-only change, creates a different SHA; stage and accept that new SHA if `main` changes. Before dispatch, confirm the VPS project's volume identity, free disk, registry pull access, enabled profiles/model, Cloudflare Full (strict), SSH fingerprint, and that only intended listeners are reachable. Keep the saved staging evidence and a named release/rollback owner. Do not use a staging success as proof of production data recovery.
3. After CD is green, probe DNS and HTTPS from an independent network; exercise login and a representative farm workflow using approved test data, plus AI/attachments if enabled. Gateway `/health` is only liveness; use private Core readiness and a real application check as well. Do not expose Core or readiness publicly for monitoring.
4. Have the release owner watch the first 30–60 minutes for availability, 5xx, container restarts/OOMs, disk space and stuck outbox/jobs. Configure recurring HTTPS/private readiness checks, alerts for restart/disk/job failures and backup freshness with a named recipient; test alert delivery before calling production accepted. See [backend operations monitoring](backend-operations-monitoring.md). Keep the last good release and record a follow-up review and restore drill. Compose restart policies alone are not alerting or recovery.

## Vision Service rename cutover (`ai-service` -> `vision-service`)

The release that carries this rename replaces the Compose service, container, image package and Python package names. Do these before promoting it:

1. On the VPS `.env`, change every path that contains `/app/src/ai_service/` (`AI_MODEL_PATH`, `AI_MODEL_METADATA_PATH`, `AI_SCOPE_GATE_*`) to `/app/src/vision_service/`. If these keys are unset, nothing to change. A stale path makes the Vision Service fail readiness.
2. Keep `AI_SERVICE_TOKEN` and `APP_AI_*` as they are. Those names are deployed secrets and were intentionally not renamed.
3. If `APP_AI_BASE_URL` is set explicitly on the VPS, change `http://ai-service:8000` to `http://vision-service:8000`. The default already follows the new name.
4. The first staging run publishes new GHCR packages `smartcattle-vision` and `smartcattle-vision-staging`. Confirm the VPS read token can pull them. The old `smartcattle-ai*` packages stay in GHCR until you delete them manually.
5. Rolling back to a release built before the rename needs the old `.env` values from steps 1 and 3.
