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

### Implemented on `feature/video-creator-studio`
- Home sidebar entry **Video Creator** below Connectors.
- Native Android Video Creator workspace activity.
- Local video import through Android document picker, including multi-select and persisted read permission.
- Non-destructive clip project model with source URI, source trim range, timeline position, and track assignment.
- Multi-track project model with Video, Audio, Text, and Effects track types; video clips can be moved between video tracks.
- Track mute/lock state and track ordering are stored in project state; locked video tracks reject clip edits.
- Timeline operations: add, delete, reorder within a track, move between video tracks, trim, split, undo, and redo across both clip and track state.
- Versioned JSON project persistence upgraded to format v3, retaining v1/v2 compatibility, atomic replacement, and backup fallback.
- Local audio import through Android document picker with persisted URI permission and multi-select.
- Non-destructive audio clip model with source trim range, timeline position, audio-track assignment, and per-clip gain (0–200%).
- Audio clip add/delete/reorder/trim/gain operations participate in project undo/redo and are persisted in project JSON.
- Audio clips are listed on audio tracks with timeline/source duration and gain controls; audio track mute/lock state is retained.
- Video preview for the selected source clip.
- MP4 export of the selected clip using Android MediaExtractor and MediaMuxer.

### Not yet implemented
- Full multi-clip timeline render/export; current export is explicitly for the selected clip.
- Audio clip import, project storage, track placement, basic metadata editing, and gain controls are implemented; audio playback/mixing into the project render is not yet implemented.
- Text/effect tracks remain structural scaffolding; text/effect clip items and visual timeline gestures are not yet implemented.
- Real-time GPU effect graph, transitions, chroma key, compositing, LUT/color tools.
- Audio waveform/beat detection and audio processing.
- Captions/transcription, background segmentation, and other on-device smart tools.
- Speed curves, optical-flow interpolation, keyframe graph editor.
- Proxy generation, thumbnail cache, background render queue, project thumbnails, and cloud sync.
- Device capability probing and export presets for 4K/60fps.

## Development sequence

1. Stabilize the local project model, import, preview, clip operations, and selected-clip export.
2. Add unit tests for JSON round-trip, backup recovery, split/trim boundaries, and undo/redo.
3. Add audio playback/mixing and audio waveform generation, beat markers, and background audio jobs.
4. Add a deterministic render graph and full-project export pipeline that combines multiple video clips and audio tracks.
5. Add text/effect clip items and interactive timeline positioning.
6. Add effect, transition, color/LUT, text, and keyframe systems.
7. Add proxies, caching, crash recovery tests, and device-aware export profiles.
8. Add on-device smart tools only where they can run reliably without a mandatory separate AI backend.

## Verification rule

Do not describe a feature as complete until its implementation and relevant build/tests have been verified. Do not merge this feature branch into `main` until the Android build and focused tests pass.
