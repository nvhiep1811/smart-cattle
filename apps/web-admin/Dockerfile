# ==================================================
# Stage 1: Build React Vite Application
# ==================================================
FROM node:24.22.1-alpine3.24 AS builder

# Enable the package-manager version declared by the workspace
RUN corepack enable

WORKDIR /app

# Copy root workspace files for PNPM Monorepo support
COPY package.json pnpm-workspace.yaml pnpm-lock.yaml ./
RUN corepack install
COPY apps/web-admin/package.json ./apps/web-admin/package.json
COPY packages/i18n/package.json ./packages/i18n/package.json
COPY packages/support-core/package.json ./packages/support-core/package.json
COPY packages/task-core/package.json ./packages/task-core/package.json

# Install workspace dependencies before copying source so this layer can be reused
RUN pnpm install --frozen-lockfile --filter web-admin...

# Copy source code after dependencies are installed
COPY apps/web-admin ./apps/web-admin
COPY packages/i18n ./packages/i18n
COPY packages/support-core ./packages/support-core
COPY packages/task-core ./packages/task-core

# Re-link the workspace package after the full manifest is present
RUN pnpm install --offline --frozen-lockfile --filter web-admin...

# Default to same-origin /api/v1 so the gateway container works across custom domains without rebuilding
ARG VITE_API_URL=/api/v1
ENV VITE_API_URL=${VITE_API_URL}

# Build the web application
RUN pnpm --filter web-admin build

# ==================================================
# Stage 2: Serve Static Assets via NGINX Alpine
# ==================================================
FROM nginx:1.30.9-alpine3.24 AS runner
RUN apk --no-cache upgrade busybox busybox-binsh ssl_client

# Copy compiled static assets from builder stage
COPY --from=builder /app/apps/web-admin/dist /usr/share/nginx/html

EXPOSE 80

CMD ["nginx", "-g", "daemon off;"]

# ==================================================
# Production gateway: config and Web Admin are one versioned release artifact.
# No startup copy into a shared volume, so rollback also restores matching assets.
# ==================================================
FROM runner AS gateway
ENV GATEWAY_NGINX_CONF=/run/sc-gateway/nginx.conf \
    GATEWAY_NGINX_CONF_TEMPLATE=/etc/nginx/nginx.prod.conf \
    GATEWAY_WEB_ROOT=/run/sc-gateway/web
COPY infrastructure/nginx/nginx.prod.conf /etc/nginx/nginx.prod.conf
COPY infrastructure/nginx/docker-entrypoint.d/14-render-gateway-roles.sh /docker-entrypoint.d/14-render-gateway-roles.sh
COPY infrastructure/nginx/docker-entrypoint.d/15-render-gateway-domains.sh /docker-entrypoint.d/15-render-gateway-domains.sh
COPY infrastructure/nginx/docker-entrypoint.d/16-cloudflare-realip.sh /docker-entrypoint.d/16-cloudflare-realip.sh
COPY infrastructure/nginx/docker-entrypoint.d/17-render-runtime-config.sh /docker-entrypoint.d/17-render-runtime-config.sh
RUN sed -i 's/\r$//' /docker-entrypoint.d/14-render-gateway-roles.sh /docker-entrypoint.d/15-render-gateway-domains.sh /docker-entrypoint.d/16-cloudflare-realip.sh /docker-entrypoint.d/17-render-runtime-config.sh \
    && chmod +x /docker-entrypoint.d/14-render-gateway-roles.sh /docker-entrypoint.d/15-render-gateway-domains.sh /docker-entrypoint.d/16-cloudflare-realip.sh /docker-entrypoint.d/17-render-runtime-config.sh \
    && mkdir -p /etc/nginx/gateway-roles.d /run/sc-gateway/web \
    && printf 'pid /run/sc-gateway/nginx.pid;\ninclude /run/sc-gateway/nginx.conf;\n' > /etc/nginx/nginx.conf \
    && cp /etc/nginx/nginx.prod.conf /run/sc-gateway/nginx.conf \
    && mv /usr/share/nginx/html/runtime-config.js /run/sc-gateway/web/ \
    && ln -s /run/sc-gateway/web/runtime-config.js /usr/share/nginx/html/runtime-config.js \
    && chown 10081:10081 /run/sc-gateway /run/sc-gateway/web /run/sc-gateway/web/runtime-config.js \
        /etc/nginx/gateway-roles.d /etc/nginx/conf.d /var/cache/nginx
# Keep the pristine template, entrypoint scripts and bundled frontend root-owned.
USER 10081:10081
EXPOSE 443
