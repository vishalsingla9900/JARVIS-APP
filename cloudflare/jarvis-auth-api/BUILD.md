# JARVIS Auth API Worker

This directory contains the Cloudflare Worker source and deployment configuration. Cloudflare Workers Builds watches this directory on the `main` branch. The Android APK workflow is separate.

## Required bindings and secrets

- D1 binding: `USERS_DB` -> `jarvis-users`.
- Required secrets: `GOOGLE_CLIENT_ID`, `GOOGLE_CLIENT_SECRET`, `JARVIS_GOOGLE_TOKEN_KEY`.
- `OPENAI_API_KEY` is optional. Realtime sessions can use the API key supplied from JARVIS Settings; if configured as a Worker secret, it takes precedence.

Never commit secret values.

## D1 migrations

- New database: `npx wrangler d1 migrations apply jarvis-users --remote`.
- Local database: `npx wrangler d1 migrations apply jarvis-users --local`.
- The baseline migration uses `CREATE TABLE IF NOT EXISTS`; the conversation-history migration follows it.
- The currently connected D1 database already has the required tables. The migration files document and validate reproducible setup; do not apply production migrations casually.

## Checks

- `npm run build`
- `npm test`
- `python test_migrations.py`
