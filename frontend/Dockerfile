# syntax=docker/dockerfile:1.7

# ---------- Stage 1: build the static bundle ----------
FROM node:22-alpine AS build

WORKDIR /app

# Install dependencies against the lockfile first so this layer is cached
# independently of source changes.
COPY package.json package-lock.json ./
RUN npm ci

# Build the production bundle into dist/. The app talks to the backend over a
# relative `/api` path, so no API URL needs to be baked in at build time — a
# reverse proxy in front of this image routes `/api` to the orchestrator and `/`
# to this image.
COPY . .
RUN npm run build


# ---------- Stage 2: runtime image ----------
# nginx-unprivileged runs as a non-root user (uid 101) and listens on :8080.
FROM nginxinc/nginx-unprivileged:1.27-alpine AS runtime

COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html

EXPOSE 8080