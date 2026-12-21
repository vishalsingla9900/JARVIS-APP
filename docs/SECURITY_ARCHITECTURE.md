# JARVIS Security Architecture

## Credential protection
- API and voice-transcription credentials are encrypted with AES-GCM using a key managed by Android Keystore.
- Legacy plaintext credentials are migrated when read by the current app code.
- Credentials should never be committed to source control or included in logs.

## Network controls
- Cleartext HTTP is disabled by the Android manifest and network security configuration.
- Provider requests require HTTPS and reject embedded URL credentials.
- Redirects are disabled for protected provider requests.
- Network calls use timeouts and bounded response sizes.

## Automation safeguards
- Automation is bounded to a limited number of actions per command chain.
- Duplicate actions are skipped.
- Banking, UPI, wallet and authenticator package contexts are blocked by the current automation guard.
- Sensitive fields such as password, OTP, PIN and card details are guarded against automated submission.

## Important limitations
These safeguards reduce risk; they do not guarantee security against a compromised device, malicious accessibility overlays, a compromised AI provider, rooted-device attacks, or every third-party app. Users should review permissions and avoid granting accessibility or screen-capture access to untrusted apps.

Last updated: 2026-12-21.
