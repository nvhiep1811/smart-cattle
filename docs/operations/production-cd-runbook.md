# Production CD & VPS Onboarding Runbook

This guide documents the one-time setup for SmartCattle production CD (`.github/workflows/cd.yml`) deploying immutable GHCR release images to a self-hosted Ubuntu 24.04 VPS (AWS Lightsail or EC2) over SSH.

---

## 1. Branch & GitHub Rules (`main`)

1. Enable **`Backend required gate`** in **GitHub → Settings → Rules → Rulesets → `main-rules` → Require status checks to pass before merging**.
2. Keep `Require a pull request before merging` and `Block force pushes` enabled so `main` only advances through CI-verified PRs.
3. On merge to `main`, `.github/workflows/cd.yml` builds, smoke-tests, and publishes three immutable images tagged strictly with `${{ github.sha }}` (never `:latest`):
   - `ghcr.io/<owner>/smartcattle-core:<sha>`
   - `ghcr.io/<owner>/smartcattle-ai:<sha>`
   - `ghcr.io/<owner>/smartcattle-gateway:<sha>` (bundles `apps/web-admin/dist` with `VITE_API_URL=/api/v1` + `nginx.prod.conf`)

---

## 2. GitHub Environment (`production`) Setup

Create **Settings → Environments → `production`** and enable **Required reviewers** (add yourself) so every deployment pauses for manual approval.

Configure these **Environment Secrets** and **Environment Variables**:

| Kind | Name | Example / Notes |
| :--- | :--- | :--- |
| Secret | `VPS_HOST` | Lightsail Static IP or EC2 Elastic IP |
| Secret | `VPS_USER` | `deploy` (non-root user in `docker` group) |
| Secret | `SSH_PRIVATE_KEY` | Dedicated Ed25519 private key for CI deploys |
| Secret | `GHCR_READ_TOKEN` | Fine-grained/classic PAT with `read:packages` (required if GHCR packages are private) |
| Variable | `VPS_SSH_KNOWN_HOSTS` | Output of `ssh-keyscan -p 22 -H <VPS_IP>` (pinned against MITM) |
| Variable | `VPS_PORT` | `22` |
| Variable | `VPS_DEPLOY_DIR` | `/opt/smartcattle` |
| Variable | `GHCR_READ_USER` | GitHub username owning `GHCR_READ_TOKEN` |
| Variable | `PRODUCTION_URL` | `https://smartcattle.id.vn` (landing page; customer workspace runs on `app.<domain>`, Super Admin on `admin.<domain>`) |

---

## 3. VPS Sizing & One-Time Bootstrap (AWS Lightsail / EC2 Ubuntu 24.04)

### Recommended Instance Size
- **Default stack** (`postgres` + `redis` + `core-service` + `ai-service` + `gateway`): **4 GB RAM / 2 vCPU** minimum (e.g. Lightsail 4 GB or EC2 `t3.medium`, x86_64) plus **2 GB swap** as an OOM safety cushion.
- **With ClamAV attachments profile** (`clamav` has `mem_limit: 4g`): **8 GB RAM** minimum.

### Initial Server Setup
1. **Firewall:**
   - Allow TCP `22` (restrict to your IP + GitHub runner IPs if desired).
   - Allow TCP `443` **only from Cloudflare IPv4/IPv6 ranges** (`https://www.cloudflare.com/ips-v4` and `/ips-v6`) so direct IP traffic cannot bypass Cloudflare WAF/DDoS or forge `CF-Connecting-IP`. (Port `80` may remain closed or Cloudflare-only with Always Use HTTPS enabled.)
   - Never expose `5432`, `6379`, `8000`, or `8080`.
2. **Enable 2 GB swap on 4 GB VPS** (`fallocate -l 2G /swapfile && chmod 600 /swapfile && mkswap /swapfile && swapon /swapfile` and persist in `/etc/fstab`).
3. **Install Docker Engine & Compose plugin** (`docker-ce`, `docker-compose-plugin`). *(No Certbot needed when using Cloudflare Origin CA.)*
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
     sudo install -d -m 755 /etc/smartcattle/certs
     # Paste Cloudflare Origin Certificate PEM into fullchain.pem and Private Key PEM into privkey.pem:
     sudo chmod 644 /etc/smartcattle/certs/fullchain.pem
     sudo chmod 600 /etc/smartcattle/certs/privkey.pem
     ```
   - Keep `GATEWAY_TRUST_CLOUDFLARE_REALIP=true` in `/opt/smartcattle/.env.prod` so NGINX restores real client IPs from `CF-Connecting-IP` (only from trusted Cloudflare edge CIDRs) before applying `limit_req` and forwarding `X-Real-IP` to Core.
   > *(Note: If you later disable Cloudflare Proxy and expose the VPS directly, switch `GATEWAY_TRUST_CLOUDFLARE_REALIP=false` and provision Let's Encrypt certs with Certbot using `--pre-hook "docker stop smartcattle-gateway || true"` / `--post-hook "docker start smartcattle-gateway || true"`.)*
6. **Create `/opt/smartcattle/.env.prod`** from `infrastructure/docker/.env.prod.example` (`chmod 600`), filling in all `:?`-required passwords, `JWT_SECRET`, `AI_SERVICE_TOKEN`, `EMAIL_OUTBOX_ENCRYPTION_KEY`, `R2_*`, `MAIL_*`, and domain values.
   > **First-time Postgres note:** `postgres` executes `init.sql` and `02-roles.sh` **only once** when `postgres_data` volume is empty. On your very first deploy, check `docker logs smartcattle-db` to verify `runtime`, `migrator`, and `backup` roles initialized cleanly.

---

## 4. Changing Domains Later Without Rebuilding Images

Because `apps/web-admin/Dockerfile` defaults `VITE_API_URL=/api/v1` and `/docker-entrypoint.d/15-render-gateway-domains.sh` dynamically injects `server_name` on startup:
1. Point proxied Cloudflare `A` records for `<new-domain>`, `app.<new-domain>`, `admin.<new-domain>`, and `api.<new-domain>` to your VPS Static IP.
2. Generate a Cloudflare Origin CA certificate for `<new-domain>` and `*.<new-domain>` into `/etc/smartcattle/certs/{fullchain,privkey}.pem`.
3. Update these variables in `/opt/smartcattle/.env.prod`:
   - `GATEWAY_WEB_DOMAIN`, `GATEWAY_APP_DOMAIN`, `GATEWAY_ADMIN_DOMAIN`, `GATEWAY_API_DOMAIN`
   - `APP_PUBLIC_WEB_ORIGIN`, `CORS_ALLOWED_ORIGINS`, `PASSWORD_RESET_URL`
   - `WEBAUTHN_RP_ID`, `WEBAUTHN_RP_ORIGIN` *(Note: changing `WEBAUTHN_RP_ID` invalidates existing Passkeys on the old domain; users register new Passkeys on the new domain.)*
4. Update `PRODUCTION_URL` in GitHub Environment `production`, then restart gateway/core (`docker compose --env-file .env.prod --env-file .env.release -f infrastructure/docker/docker-compose.prod.yml -f infrastructure/docker/docker-compose.prod.images.yml up -d`).

---

## 5. Rollback Procedure

- **Automatic:** `tools/ci/deploy_vps.sh` creates a compressed `pg_dump` in `/opt/smartcattle/backups/` (retaining the latest 5 dumps) before updating containers and automatically rolls back container tags to `.release-state` if startup or `/ready` healthchecks fail.
- **Manual:** Run **Actions → Backend & Gateway CD → Run workflow**, enter the previous working commit SHA in `release_tag`, and approve the `production` environment prompt.
- **Schema warning:** Keep Flyway migrations backward-compatible (expand-and-contract). If a failed release ran a breaking Flyway migration before failing healthchecks, restore the pre-deploy `.dump` printed in the failed CD log using `pg_restore` before restarting the older release tag.
