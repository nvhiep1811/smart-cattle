# ==================================================
# Stage 1: Build React Vite Application
# ==================================================
FROM node:22-alpine AS builder

# Enable pnpm
RUN corepack enable && corepack prepare pnpm@latest --activate

WORKDIR /app

# Copy root workspace files for PNPM Monorepo support
COPY package.json pnpm-workspace.yaml pnpm-lock.yaml ./
COPY apps/web-admin/package.json ./apps/web-admin/

# Install workspace dependencies
RUN pnpm install --frozen-lockfile --filter web-admin...

# Copy source code and build
COPY apps/web-admin ./apps/web-admin
RUN pnpm --filter web-admin build

# ==================================================
# Stage 2: Serve Static Assets via NGINX Alpine
# ==================================================
FROM nginx:1.27-alpine AS runner

# Copy compiled static assets from builder stage
COPY --from=builder /app/apps/web-admin/dist /usr/share/nginx/html

EXPOSE 80

CMD ["nginx", "-g", "daemon off;"]
