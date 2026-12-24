# AI Data Processing in JARVIS

## Request flow
1. The user provides a text or voice request.
2. JARVIS captures the active assistant profile and selects the configured AI provider.
3. Relevant memory may be attached when memory is enabled.
4. Screen text or images are attached only when the corresponding privacy controls and Android capabilities permit them.
5. The reasoning model interprets intent and conversation context, then selects a supported capability or delegates a multi-step app task to the phone agent.
6. The agent discovers the installed app and current interface at runtime, performs permitted actions, rechecks the interface after actions, and verifies the visible result before reporting completion.

## Runtime app discovery and control
- Launchable apps are discovered through Android launcher-intent visibility; JARVIS does not require a maintained package-name list for individual apps.
- App selection uses the device's current app labels and package metadata. Ambiguous matches must be clarified instead of selecting an arbitrary app.
- The installed-app catalogue is attached to the AI request only when phone automation is requested; it is not included in ordinary chat prompts.
- Multi-step workflows use the same capability-based agent for installed apps. Accessibility nodes and, when explicitly enabled, live screen capture provide the current interface context.
- App behavior is not universal: an app may expose incomplete accessibility information, require sign-in, block automation, or change its interface. JARVIS must report these limitations rather than claiming success.
- Android permissions, package-visibility rules, background-launch restrictions, protected screens, and app-specific policies remain authoritative.

## Separate assistant memory
JARVIS and NOVA use separate memory partitions. The active assistant profile is captured for each request so that a request is not intentionally switched to another assistant's memory while processing.

## Voice and background operation
Voice input may be processed on-device by Android speech recognition or sent to a configured cloud transcription provider, depending on the selected speech mode and device support. The foreground microphone service can keep an active user-started voice session available while another app is in use, subject to Android version, microphone permission, notification permission, battery policy, and operating-system lifecycle restrictions. JARVIS does not promise unrestricted or fully offline always-on listening on every device.

## Automation safety
AI-generated actions are subject to local app guards. Protected financial and authentication screens are not automated. Payments, purchases, money transfers, account deletion, and credential entry require user handling. Automation may still fail because of app layout changes, inaccessible controls, Android permissions, or device-specific behavior. Consequential actions must be verified by the user.

## Provider privacy
The selected provider processes the content sent to its API under its own policies. Review the provider's privacy and retention terms before entering sensitive information.

Last updated: 2026-12-24.
