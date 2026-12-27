# JARVIS Chat, Link & Voice Contract — Phase 1

## Runtime response JSON
```json
{
  "heard": "",
  "ui_markdown": "Complete Markdown answer for the screen.",
  "voice_script": "Short plain-text speech version with natural pauses.",
  "links": [{"title": "Descriptive source label", "url": "https://verified.example/path", "description": "Short source context"}],
  "follow_ups": ["One concrete next step"],
  "mood": "friendly",
  "actions": []
}
```

## Runtime rules
- Lead with the direct answer; match the user's language and script, including natural Hindi/Hinglish.
- Keep voice_script concise, plain text, URL-free, Markdown-free and interruptible.
- Keep the complete written answer in ui_markdown; use compact Markdown structure only when useful.
- Include only URLs returned by the search/read pipeline and verified as relevant. Never synthesize URLs or imply a search result was read.
- Render links as compact in-app cards and follow_ups as tappable prompts.
- Provide zero to two concrete follow_ups; never use generic customer-service closings.
- On corrections, pivot immediately without repeating the rejected answer.
- Keep actions[] compatible with the existing action router and never claim an action succeeded without its result.
- Preserve current assistant profile, provider routing, privacy, action-confirmation and voice-engine policies.

## UI and TTS
- Screen renders ui_markdown and structured links/follow_ups.
- TTS reads voice_script only; old history without a speech field falls back to its written answer.
- Older model replies remain readable through display/say compatibility fallbacks.
- Links open through the existing JARVIS in-app browser bridge.
- Progressive token streaming is not implemented by this phase; the existing pending/thinking state remains until a provider response is ready.