# syntax=docker/dockerfile:1
FROM node:22-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm npm ci --no-audit --no-fund
COPY . .
RUN npm run build

FROM nginx:1.31-alpine
# Security fixes that came out after the base image did. PATCH=false builds without internet access to Alpine.
ARG PATCH=true
RUN if [ "$PATCH" = true ]; then apk upgrade --no-cache; fi
COPY nginx.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /src/dist /usr/share/nginx/html
# The unprivileged user needs to write the rendered config, the pid file and the proxy buffers.
RUN sed -i 's#/run/nginx.pid#/tmp/nginx.pid#; /^user /d; s/worker_connections .*/worker_connections 8192;/; s/^worker_processes.*/worker_processes auto;\nworker_rlimit_nofile 16384;/' /etc/nginx/nginx.conf \
 && chown -R nginx:nginx /etc/nginx/conf.d /var/cache/nginx
ENV BACKEND=backend:8080
USER nginx
EXPOSE 8080
