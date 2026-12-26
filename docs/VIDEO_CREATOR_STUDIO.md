# JARVIS Video Creator Studio

## Product constraints

- This is a feature inside the existing JARVIS Android application, not a separate app or website.
- Entry point: immediately below **Connectors** in the JARVIS home sidebar.
- The editing product, timeline, project model, effects orchestration, audio tools, export controller, autosave, undo/redo, and recovery are owned by this codebase.
- Do not depend on an external AI video-editor app or a separate mandatory AI backend.
- Android media APIs and focused codec/rendering libraries may be used as low-level implementation components where needed; they do not replace the JARVIS-owned editor.
- Preserve existing JARVIS functionality. Keep changes isolated and verify the build before merging to `main`.

## Target feature scope

### Editing workspace
1. Multi-track timeline for video, audio, text, and effects; arrange, trim, split, mute, and lock.
2. Transitions and visual effects, including chroma key, motion blur, glow, and compositing.
3. Color correction, exposure, RGB curves, color wheels, and .cube LUT import.
4. Smart local tools such as captions/transcription, background segmentation, and audio denoise where feasible on-device.
5. Audio waveform, beat markers, sync helpers, and voice cleanup.
6. Text, lower thirds, keyframes, easing curves, pan/zoom/rotation/opacity animation.
7. Speed curves, slow motion, and time-lapse.
8. Export profiles for landscape 16:9 and portrait 9:16, with device-supported resolution/frame-rate/bitrate controls.
9. Reusable templates, local stock assets, music, and SFX.

### Core engineering
- Non-destructive JSON project state; source media must never be overwritten by editing operations.
- Undo/redo history with bounded memory and durable project saves.
- Atomic local autosave, last-known-good backup, and project recovery.
- Proxy media and thumbnail/waveform generation for large sources.
- Background work must not block the editor UI.
- Hardware acceleration through Android codec/GPU capabilities when available.
- Modular effect and tool registration so future tools do not require rewriting the editor core.
- Explicit permission handling and safe, user-selected media access.

## Current implementation status

### Implemented on `main`
- Home sidebar entry **Video Creator** below Connectors and a native Android editing workspace.
- Local multi-select video/audio import with persisted URI read access.
- Non-destructive multi-track project model for video, audio, text and effects; trim, split, reorder, track mute/lock, text overlay editing, undo/redo, autosave and versioned JSON recovery.
- PCM waveform generation and synchronized multi-clip audio preview.
- Full-project MP4 export through AndroidX Media3 Transformer, including video-track compositing, audio-track mixing, embedded source audio, timed text overlays, project-wide HSL/brightness/contrast grading and device/resource preflight.
- Timed effect clips on Effects tracks for brightness, contrast, saturation, hue and lightness. Effect boundaries split source clips into render segments so each effect is applied only during its saved timeline range.
- Export cancellation and safe local project persistence.

### Remaining roadmap
- Visual drag-and-drop timeline editing, effect-clip editing, transitions and keyframe animation.
- Chroma key, glow, motion blur, RGB curves, color wheels and .cube LUT import.
- Beat detection, beat markers, audio denoise/voice cleanup and caption transcription.
- Speed curves, slow motion/time-lapse and optical-flow interpolation.
- Device-reported export profile picker for landscape/portrait resolution and frame rate, plus user-adjustable H.264 video bitrate. Media3 applies output scaling with fit/letterboxing and frame-rate limiting during render; hardware encoder fallback remains device-dependent.
- Proxy generation, thumbnail/project preview caching, background render queue and crash/recovery instrumentation.
- On-device background segmentation and other local smart tools where device capability allows.

## Development sequence

1. Stabilize the local project model, import, preview, clip operations, and selected-clip export.
2. Add unit tests for JSON round-trip, backup recovery, split/trim boundaries, and undo/redo.
3. Add audio mixing to the final render, beat markers, and background audio jobs. (PCM waveform generation and synchronized timeline preview are implemented.)
4. Add a deterministic render graph and full-project export pipeline that combines multiple video clips and audio tracks.
5. Expand timed text/effect clips with interactive timeline positioning and editing.
6. Add effect, transition, color/LUT, text, and keyframe systems.
7. Add proxies, caching, crash recovery tests, and device-aware export profiles.
8. Add on-device smart tools only where they can run reliably without a mandatory separate AI backend.

## Verification rule

Do not describe a feature as complete until its implementation and relevant build/tests have been verified. Do not merge this feature branch into `main` until the Android build and focused tests pass.
