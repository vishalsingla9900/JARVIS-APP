# JARVIS Privacy, Security & Module Guide

Last updated: 2026-12-21

## 1. Assistant profiles

JARVIS and NOVA are two selectable assistant profiles inside the same Android application and runtime.

- **JARVIS** is the primary voice and phone-task assistant.
- **NOVA** is the secondary analytical and planning assistant.
- Each profile has its own persistent memory partition and its own TTS voice, speed and pitch preferences.
- Switching profiles clears the in-memory conversation buffer so the previous profile's current session is not carried into the other profile.
- The profiles share the configured AI provider/API connection and the Android permissions granted to the app. They are not separate Android processes, separate accounts, or separate model deployments.

## 2. Memory and retention

- Persistent facts and recent turns are stored in app-private Android preferences, partitioned by assistant ID.
- Memory values are encrypted at rest with the app's Android Keystore AES-GCM vault.
- Existing legacy memory is migrated into the JARVIS partition on first access.
- The Privacy & Security section in Settings can disable memory, clear the active assistant's memory, or clear both assistant memories.
- Disabling memory stops new facts and conversation turns from being written and prevents saved memory from being added to normal AI prompts.
- The Activity log is a separate feature. Its setting controls whether new requests and replies are added to the Activity tab.
- The current JSON settings backup does not include the separate encrypted memory partitions.

## 3. Network and API-key security

- API keys are encrypted using Android Keystore-backed AES-GCM before being stored.
- Legacy plaintext API-key values are migrated when read.
- Provider requests require HTTPS. Cleartext traffic is disabled by the Android manifest and network security configuration.
- API URLs containing embedded username/password credentials are rejected.
- HTTP redirects are disabled for provider requests.
- Network timeouts and response-size limits reduce the risk of hanging requests and oversized responses.
- API keys are not included in the app's JSON backup export.

These controls protect local key storage and transport. They do not make a third-party AI provider a private/on-device service. The selected provider still processes the prompts sent to it under that provider's own terms and retention policy.

## 4. What can leave the device

- Text prompts are sent to the configured AI provider when an AI answer or cloud-backed action is requested.
- Screen text is added to normal AI requests only while **Share screen text with AI** is enabled. Turning this setting off also pauses screen-based automation and screen summaries, so those flows do not send screen content.
- Voice audio can be sent to the selected cloud transcription provider when Gemini or Whisper transcription is configured. Android's system recognizer may also use network services depending on the installed recognition service and its settings.
- Screen images are only made available to visual automation while the user has explicitly started Android screen sharing and a visual automation task is running.
- The app does not claim that cloud transcription, cloud LLM requests, or third-party provider retention remain on-device.

For the most private operation, disable screen-text sharing and memory, use an on-device-capable Android speech recognition service, and avoid cloud AI features. Android's offline preference is a request to the recognition service, not a guarantee.

## 5. Voice behaviour and Android versions

- Android 12 (API 31) and later can expose the dedicated on-device SpeechRecognizer API when the installed recognition service supports it.
- Emotional response adaptation is prompt-based: the model may use wording and recent context, and vocal prosody only on providers/requests that receive raw audio. There is no dedicated Hume/SER classifier or validated mood score yet; transcript-only paths cannot measure vocal tone.
- The structured Android assistant response uses `heard`, `say`, `display`, `mood` and `actions`; action entries use the runtime parser's `type`/`arg` fields. The `mood` field is a response-delivery hint, not a diagnosis. It applies bounded speech-rate and playback-pitch adjustments while preserving the selected voice identity.
- The Cloudflare `jarvis-ai-brain` `/tts` endpoint now maps `calm`, `friendly` and `energetic` to bounded ElevenLabs stability/style settings and accepts a bounded speed value. Pitch is applied by Android MediaPlayer playback parameters because the deployed ElevenLabs voice-settings interface does not expose a native pitch parameter.
- Installed launcher apps are resolved from Android's launcher activity list using normalized exact/substring/fuzzy label matching. Close fuzzy matches are rejected to avoid launching the wrong app. App visibility remains subject to Android package-visibility rules and launcher activities.
- Screen context is read from the foreground Accessibility tree only when the Privacy & Security setting permits it. Password fields are excluded, protected apps are blocked, and the screen text is not persisted by the accessibility service.
- Both visual agent loops re-read the screen before actions and wait about 1.5 seconds after a step. Accessibility clicks try `ACTION_CLICK` first and then use the node's current screen bounds for a gesture fallback; screenshot coordinate taps still require active screen sharing. Global Back/Home/Recents and scroll/swipe gestures are routed through the Accessibility service.
- Short local commands such as volume, flashlight, media controls, alarms, timers and installed-app launches are handled before the cloud AI request where supported; this is local routing, not a guaranteed 0.2-second latency on every device.
- Android 11 cannot call that API. It can only request offline recognition through the standard recognizer intent; the provider may ignore that preference.
- Playback protection pauses command recognition while Android reports active music playback. This is a playback gate, not biometric speaker verification. It can also prevent the user from speaking commands while music or a reel is playing.
- Echo cancellation, noise suppression and automatic gain control are enabled when supported by the device's audio stack. Hardware and OEM behaviour varies.

## 6. Automation safety

- The primary Agent plans one UI action at a time and checks the screen again before acting.
- The secondary JarvisAgent now refreshes the screen before actions, checks that the app and target label have not changed, and refuses labelled payment, purchase, account-deletion, password, OTP, PIN and card-detail steps.
- Automation is bounded by a finite step limit and can be cancelled.
- UI labels and app layouts are not always reliable. A safety keyword check is not a formal guarantee and cannot identify every risky action. The user should supervise automation.
- JARVIS must not claim an external action is complete until the app's visible state confirms it.

## 7. Module map

| Module | Responsibility |
| --- | --- |
| `AssistantProfiles.kt` | Active JARVIS/NOVA profile, identity prompt and per-profile voice preferences |
| `JarvisMemory.kt` | Profile-isolated encrypted facts and recent turns |
| `Brain.kt` | Main voice/chat orchestration, privacy-aware context, action dispatch and activity logging |
| `gemini.kt` | LLM provider routing, prompt construction, HTTP transport, speech transcription and cautious context-aware emotional response guidance |
| `JarvisVoice.kt` | TTS, wake word and Android speech-recognizer lifecycle |
| `Ear.kt` | Microphone capture, VAD and optional audio effects |
| `Agent.kt` | Primary one-action-at-a-time visual/accessibility automation |
| `JarvisAgent.kt` | Secondary multi-step automation with stale-screen and sensitive-action guards |
| `MainActivity.kt` | Home/chat/settings UI, profile selection, privacy controls and backup |
| `ApiKeyVault.kt` | Android Keystore AES-GCM encryption for secrets and memory payloads |

## 8. Verification status and known limits

- GitHub Actions Build #353 passed before this feature series.
- A new CI build is required to validate these changes after commit.
- CI compilation does not prove microphone routing, TTS separation, offline recognition, screen automation or privacy behaviour on every Android device. Those require physical-device tests.
- No dedicated NPU/AI-chipset model has been bundled. The app currently uses configured cloud LLM providers or the Android speech-recognition service; hardware-accelerated local LLM inference is a separate future module.
- The two assistant profiles share the same configured LLM provider and API key. Independent provider credentials per profile are not implemented in this update.


## 9. Platform references

- Android SpeechRecognizer API: https://developer.android.com/reference/android/speech/SpeechRecognizer
- Android Keystore system: https://developer.android.com/privacy-and-security/keystore
- Android Network Security Configuration: https://developer.android.com/privacy-and-security/security-config

The Android API reference marks the dedicated on-device recognizer APIs as available from API level 31. Android Keystore keeps key material non-exportable where supported by the device. Network Security Configuration provides the platform-level cleartext-traffic opt-out used by this app.


## Pro upgrade implementation notes
- Accessibility clicks now retry by re-resolving the same visible label and, at most once, scrolling the current scrollable viewport before another label lookup. This is bounded recovery, not an unlimited retry loop.
- Text entry tries ACTION_SET_TEXT first, then ACTION_PASTE through ClipboardManager for editable, visible, non-password nodes. The previous clipboard is restored when present; temporary text is cleared where the Android version supports it.
- Event announcements are opt-in. Say "event alerts on" to enable local battery/charging announcements and open Android Notification access settings; grant JARVIS access there for notification announcements. Say "event alerts off" to disable them. Notifications stay on-device and are filtered for financial/authentication content; announcements require the JARVIS voice session to be active.
- The "undo last action" voice command performs Android Back and stores a short correction hint for the next Agent task. It is a one-step navigation undo, not a general reversal of messages, purchases, or arbitrary app data.
- The wake-word follow-up window now expires after 15 seconds of inactivity and returns to wake-word gating. SpeechRecognizer is not shut down because this build uses it as the wake-word detection path when the alternate Ear engine is unavailable.
- When Screen Sharing is already active, regular text and voice turns can include the current protected-screen-checked JPEG in the multimodal model request. Camera capture via CameraX is not included in this change; it needs a separate foreground camera permission and capture UI.
- Truncated provider JSON is parsed for recoverable spoken fields. If a response still cannot be parsed, the chat shows a short readable format-error message instead of displaying raw JSON.
