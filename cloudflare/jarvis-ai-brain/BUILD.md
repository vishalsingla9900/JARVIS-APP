# JARVIS AI Brain Worker

This directory tracks the deployed JARVIS AI Brain Worker source.

## Bindings
- AI: Cloudflare Workers AI binding.
- KV_MEMORY: existing KV namespace.
- ELEVENLABS_API_KEY and OPENROUTER_API_KEY: Cloudflare Worker secrets; never commit their values.

## Deploy
Run wrangler deploy from this directory after confirming the account and environment. Set secrets with wrangler secret put ELEVENLABS_API_KEY and wrangler secret put OPENROUTER_API_KEY.

The legacy /tts route is retained for older clients. New JARVIS builds use /tts/v2, which validates the JARVIS bearer session through the Auth Worker. ElevenLabs provider HTTP 402 is passed through so plan/voice entitlement failures are distinguishable from Worker failures.
