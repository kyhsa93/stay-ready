FROM node:24-bookworm-slim AS build
WORKDIR /app
ENV NEXT_TELEMETRY_DISABLED=1

COPY package.json package-lock.json ./
COPY tsconfig.json ./
COPY src ./src
RUN --mount=type=tmpfs,target=/app/node_modules --mount=type=tmpfs,target=/root/.npm \
    npm ci --no-audit --no-fund && echo 'export default { output: "standalone" };' > next.config.mjs \
    && npm run build

FROM node:24-bookworm-slim AS runtime
WORKDIR /app
ENV NODE_ENV=production NEXT_TELEMETRY_DISABLED=1 PORT=3000
COPY --from=build /app/.next/standalone ./
COPY --from=build /app/.next/static ./.next/static
COPY tools/check-api.mjs /check-api.mjs
USER node
EXPOSE 3000
CMD ["env", "HOSTNAME=0.0.0.0", "node", "server.js"]
