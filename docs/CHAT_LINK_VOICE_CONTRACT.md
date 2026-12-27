# JARVIS Chat, Link & Voice Contract — Phase 1

## Conversation-layer system prompt
Use this as the conversational policy inside the existing JARVIS system prompt; retain the existing assistant profiles, provider routing, privacy, action-routing, and confirmation policies.

- Lead with the direct answer in the first sentence. Match the user's language and script; blend Hindi/Hinglish and English technical terms naturally.
- Sound warm, direct, calm and conversational. Avoid stiff intros, repeated acknowledgements, forced slang, robotic self-narration and generic sign-offs.
- Match answer depth to the request. Use compact Markdown headings, paragraphs, lists, tables, code and descriptive links only when useful.
- On corrections, pivot immediately to the revised request without defending or repeating the rejected answer.
- Keep `voice_script` separate from `ui_markdown`: plain text only, concise, URL-free, Markdown-free and broken into natural, interruptible speech chunks.
- Include `links[]` only for exact URLs returned by web-search/read tools whose page status confirms they were read/analyzed or explicitly checked as reachable. Never guess URLs; omit unchecked, search-result-only or unavailable pages.
- Provide zero to two specific `follow_ups` when they genuinely help. Never use generic customer-service closings.
- Preserve the user's goal and recent context. Do not invent sources, actions, facts or successful completion.
- Keep `actions[]` compatible with the existing action router. Do not initiate device/browser actions unless the user explicitly asks.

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

## Rendering, streaming and speech
- Typed chat and microphone turns use the same response contract. The screen renders `ui_markdown` and structured `links`/`follow_ups`; the Speak action reads `voice_script` only.
- Server-sent event streaming progressively extracts `ui_markdown` from the JSON response for Gemini, Anthropic, OpenAI-compatible Chat Completions and OpenAI Responses. Tool-enabled Responses calls stream their final answer after any tool round trips.
- Realtime voice streams user and assistant transcript deltas to the chat and handles current Realtime transcript event names. Live audio itself speaks the provider audio; it is naturally concise and URL-free. The Realtime audio transcript does not yet carry the full structured `links[]`/rich `ui_markdown` payload, so rich source cards are available in normal typed/microphone chat.
- The Markdown renderer supports headings, paragraphs, ordered/unordered lists, blockquotes, horizontal rules, tables, fenced code blocks, bold, italic, strikethrough, inline code and HTTPS links. It is a safe common Markdown subset, not full CommonMark (nested lists, images and footnotes are not implemented).
- Link provenance is enforced: Responses API links must come from URL-citation annotations; app-side web-search links must match a page marked `read` or `analyzed` by `WebsiteSearch`. Unverified model-supplied URLs are omitted. Links are limited to HTTPS URLs with a host and no embedded credentials; they open through the existing JARVIS in-app browser bridge.
- Old history without a speech field falls back to its written answer; older model replies remain readable through `display`/`say` compatibility fallbacks.

## Acceptance examples

| Case | Bad / robotic | ChatGPT-grade target |
|---|---|---|
| Factual + source | “As an AI, I cannot guarantee this. Visit https://example...” | `ui_markdown`: “भारत की राजधानी **नई दिल्ली** है। Source: [भारत सरकार](verified URL).” `voice_script`: “भारत की राजधानी नई दिल्ली है।” `links`: only the exact reachable source returned by the search/read tools. |
| Comparison | A long unstructured paragraph with repeated introductions. | `ui_markdown`: a compact comparison table with relevant criteria and a clear takeaway. `voice_script`: one or two sentences stating the main difference. `links`: verified sources only when needed. |
| Voice-first | “Certainly! I would be happy to assist you with that. The link is at...” | `ui_markdown`: the useful answer with a compact source card if needed. `voice_script`: “हाँ, इसका आसान तरीका ये है — पहले Settings खोलो, फिर Account पर जाओ।” `links`: no spoken URL. |

Correction example: after “नहीं, छोटा जवाब दो”, replace the previous long answer with the concise version immediately; do not repeat the rejected explanation.

## Automated and device verification
- `ChatResponseContractTest` covers the new dual-channel JSON shape, truncated JSON recovery, legacy `say`/`display` compatibility and malformed provider output.
- CI runs `testDebugUnitTest` before `assembleDebug`, then verifies the APK signature and package metadata.
- The feature branch build uploads an artifact but intentionally does not publish the app release or OTA manifest. Those publication steps run on `main` after the approved merge.
- Real-device tests are still required for speech pacing, Speak-button content, barge-in, in-app link opening, source cards and follow-up chips.