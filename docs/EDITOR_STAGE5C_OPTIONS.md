# Video editor stage 5c options: speed curves and smooth slow motion

Date: 21 December 2026
Status: Decision note for Umair (not implemented)

## Why this needs a decision

Stage 5a (`EditorLooks.kt`) models constant clip speed from `0.05x` to `2.00x` in hundredths. Stage 5b adds the editor controls, preview, and export for constant speed, color, bilingual titles, and cut dissolves.

Stage 5c covers two separate items from the editor brief:
1. **Speed curves (ramps, section 7A):** smoothly changing playback speed inside a single clip (for example `1.0x -> 0.25x -> 1.0x`).
2. **Smooth slow motion (frame blending or optical flow, section 7B):** generating intermediate frames at low speeds such as `0.05x` to `0.50x` so slow motion does not look like stepped stills.

Media3 1.8.0 (`Transformer`, `EditedMediaItem`, `Effects`) does not ship frame blending, frame interpolation, or optical flow, and constant `SpeedProvider` ramps can introduce audio-video drift and export-vs-preview mismatch unless designed explicitly.

## Options for smooth slow motion (section 7B)

| Option | How it works | Quality | Export speed and app size | Trade-offs |
| --- | --- | --- | --- | --- |
| **A. Keep frame repeat only (Recommended for now)** | Media3 plays and exports real frames at constant `0.05x` to `2.00x` with no synthetic frames. | Crisp frames; choppy at `0.05x` on 30 fps footage, usable on 60/120 fps clips. | Fast, zero APK size increase, zero extra libraries. | Does not invent intermediate frames on low-fps sources. |
| **B. Custom OpenGL frame blending (cross-fade neighbors)** | A custom Media3 `GlEffect` / `GlShaderProgram` blends adjacent decoded frames weighted by sub-frame time. | Noticeably smoother than frame repeat on slow pans, with mild ghosting on fast motion. | Moderate export cost (CPU/GPU extra texture pass), ~0 KB APK increase, pure Kotlin + GLSL. | Requires careful timestamp handling on Media3 1.8.0, custom unit/device shader tests, and preview parity (ExoPlayer preview needs the same effect). |
| **C. Optical flow / AI interpolation (OpenCV, FFmpeg minterpolate, or TFLite RIFE)** | Estimates pixel motion vectors or runs a neural model to synthesize intermediate frames. | Best visual smoothness on fast motion (when model fits). | Very slow on-phone export (minutes per 10 seconds), hot battery, adds tens of MB to the APK (native `.so` or model weights). | Large dependency, license review required for FFmpeg/OpenCV builds, high RAM and thermal load, complex failure modes across OEM GPUs. |

## Options for speed curves / ramps (section 7A)

| Option | How it works | Complexity | Audio behavior |
| --- | --- | --- | --- |
| **A. Split-clip steps only (no curve editor yet)** | Use the existing Split tool plus stage 5 constant speeds (`0.05x` to `2.00x`). | Zero extra code. | Already exact per piece with Media3. |
| **B. Piecewise speed curve via Media3 `SpeedProvider`** | Store speed control points in source time (`EditorDrafts`), integrate curve area for exact timeline duration, pass `SpeedProvider` to `Effects.createExperimentalSpeedChangingEffect` on export and sample the same curve in preview. | Medium. Needs curve UI, draft serialization, duration integration math, and device verification for A/V sync. | Pitch-preserving audio uses Sonic via Media3; extreme slow speeds (below `0.25x`) should be muted or documented. |
| **C. Curve UI with pre-baked segments** | Split internally into short constant-speed chunks when exporting. | Medium-high. | Avoids experimental `SpeedProvider` bugs, but risks audible clicks or tiny frame gaps at chunk boundaries. |

## Recommendation

1. Ship **stage 5b** first with constant speeds (`0.05x` to `2.00x`) and verify stage 4 and stage 5b on the Pixel 8 Pro (especially layer turn direction, input order, gaps in export, and audio sync at slow speeds).
2. For **smooth slow motion**, pick **Option A** now; revisit **Option B (GLSL frame blending)** only if real phone slow-motion tests feel too choppy. Avoid Option C unless you accept a much larger APK and slow exports.
3. For **speed curves**, pick **Option A** until constant speeds pass phone testing, then consider **Option B (`SpeedProvider`)** once Media3 1.8.0 export timing is proven on your phone.

## Decision needed from Umair

- Confirm which smooth slow-motion option you want for stage 5c: **A (frame repeat only)**, **B (GLSL frame blending)**, or **C (optical flow / native library)**.
- Confirm whether speed curves should stay **deferred (A)** or be queued next as **Option B (`SpeedProvider`)** after the Pixel 8 Pro verifies stage 5b.
