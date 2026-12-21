# JARVIS Privacy Notice

## Scope
This notice describes the current Android app behavior documented in this repository. It is a technical product notice, not a legal certification or a promise that every Android device behaves identically.

## On-device information
- JARVIS and NOVA maintain separate assistant memory partitions.
- Saved memory can be disabled for the active assistant or cleared from Settings → Privacy & security.
- The Activity history switch controls whether new requests and replies are added to the in-app Activity tab.
- API credentials are stored using Android Keystore-backed AES-GCM encryption where supported by the device.

## Information sent to services
When a user submits a request, the selected AI provider receives the request content needed to generate a response. If screen-text sharing is enabled and screen text is available, that context may also be included. If a cloud speech-transcription provider is configured, voice audio may be sent to that provider for transcription.

The app does not claim that cloud AI or transcription requests remain on the device. Provider retention and processing are governed by that provider's own terms and privacy policy.

## Screen access
Screen-based automation and screen summaries require the app's screen context setting to be enabled and the relevant Android permissions/service to be granted. Turning screen context off blocks these screen-based AI flows in the app.

## User controls
Users can:
- Disable memory for the active assistant.
- Clear one assistant's memory or both assistants' memories.
- Disable screen context sharing.
- Disable new Activity history entries.
- Remove configured API keys from the relevant AI settings.

## Limitations
Android system services, installed keyboards, accessibility services, selected AI providers and device vendors may process information under their own policies. This notice does not cover third-party apps or Android system logging.

Last updated: 2026-12-21.
