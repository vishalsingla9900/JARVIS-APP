# AI Data Processing in JARVIS

## Request flow
1. The user provides a text or voice request.
2. JARVIS selects the configured AI provider and assistant profile.
3. The app may attach the active assistant's memory context if memory is enabled.
4. Screen text may be attached only when screen context sharing is enabled and screen text is available.
5. The provider returns a response; JARVIS parses the response and may execute supported actions.

## Two assistants, separate memory
JARVIS and NOVA use separate memory partitions. The active assistant profile is captured for each request so that a request is not intentionally switched to another assistant's memory while processing.

## Voice
Voice input may be processed on-device by Android speech recognition or sent to a configured cloud transcription provider, depending on the selected speech mode and device support. The app does not promise fully offline speech recognition on every Android version.

## Automation
AI-generated actions are subject to local app guards. Actions involving financial apps and sensitive credential fields are blocked by the current safety checks. Automation may still fail due to app layout changes, Android permissions, or device-specific behavior. Review consequential actions yourself.

## Provider privacy
The selected provider processes the content sent to its API under its own policies. Review the provider's privacy and retention terms before entering sensitive information.

Last updated: 2026-12-21.
