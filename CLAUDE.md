# AI Cam

Camera app for a small group of friends who are bad at photography. It finds the photo in the scene, nudges the phone into place, then offers a Look, adjustments and save.

- App name **AI Cam**. Package `io.github.zyvrae.aicam`.
- **This phase (checkpoint 3): the real AI coach, photos that save, automatic zoom and Looks.** The full editor and gallery are checkpoint 4.
- `DESIGN.md` is the source of truth for how it looks and moves. `PLAN.md` holds screens, components and checkpoints. If a request contradicts them, update the doc first, then the code.

## Stack
- Kotlin, one module (`app`), Gradle KTS with a version catalog, Jetpack Compose, minSdk 26. Portrait and landscape.
- Newest **stable** AndroidX, Compose and CameraX. Read versions from Google's Maven metadata, never from memory. No alpha, beta or RC.
- No image-loading, animation or icon libraries. Icons are our own vectors.
- Every new dependency: check maintainer, licence, known advisories, and permissions it merges into the manifest. Record it in the table below **before** adding it.

| Dependency | Why | Scope |
|---|---|---|
| AndroidX Compose (ui, foundation, animation), activity-compose, lifecycle | The UI | app |
| CameraX (core, camera2, lifecycle, compose) | Live preview | app |
| JUnit, Robolectric, Roborazzi | Unit and JVM screenshot tests | test only |
| Wrangler 4.177.0 (Cloudflare, MIT or Apache-2.0) | Builds and deploys the Worker; its Miniflare 5 (MIT) runs the Worker in tests | worker, build only |
| TypeScript 7.1.2 (Microsoft, Apache-2.0) | Type checks the Worker | worker, build only |
| `@cloudflare/workers-types`, `@types/node` (MIT) | Types only | worker, build only |

The Worker ships no third-party code. `npm audit` found nothing on 2026-12-23.

Newest stable versions on Google Maven, Maven Central and gradle.org, read 2026-12-23: Compose BOM 2026.12.00, activity-compose 1.13.1, lifecycle 2.11.1, CameraX 1.7.0, Android Gradle Plugin 9.5.3, Kotlin 2.5.0, Gradle 9.9.4, Robolectric 4.18.1, Roborazzi 1.82.0. JUnit 4.13.2. **Proven together** by an empty app that built an APK on 2026-12-23. compileSdk 37.2, targetSdk 37.

Advisories checked against the OSV database on 2026-12-23: the one hit that ships in the app is Guava 33.2.1 (GHSA-xxph-c9ww-hj94, unsafe deserialisation), pulled in by AndroidX. The app deserialises nothing. Update when AndroidX does. The other hits are in build tools only.

Material components are not used: every control is ours.

## Layout
```
app/src/main/kotlin/io/github/zyvrae/aicam/
  design/     tokens, type, squircle, glow, dots, icons, haptics, sound
  control/    ring, shutter, buttons, pills, carousel, frames
  engine/     CameraEngine, CoachEngine, LookEngine, PhotoStore, DeviceCapabilities
  engine/live/ the real camera (CameraX, and Camera2 for manual controls)
  engine/fake/ scripted and sample versions
  coach/      state machine (pure Kotlin, no Android imports)
  screen/     finder, editor, gallery, settings, firstrun
worker/         the coach's server: a Cloudflare Worker in TypeScript (see worker/README.md)
app/src/debug/  component gallery, capability profiles, coach script switcher
app/src/test/   state machine tests, screenshot tests
design/study/   drawn reference for the viewfinder. Not app code
```

## Rules
- **Internet is for the coach only.** `INTERNET`, HTTPS only, and only our Worker's address, set once as `aicam.coachAddress` in `gradle.properties`. `res/xml/network.xml` trusts no other host, and a test keeps the two the same. No other network use, no analytics.
- **No keys anywhere in this repo,** which is public: not in the app, code, logs, tests or commits. The Groq key lives only in Cloudflare, as the secret `GROQ_API_KEY`. Never ask for it.
- The picture goes to the coach only after a tap on "Find the shot", 1024 px at most, without location or other metadata. The Worker never stores or logs the picture, install ID, IP address or answer.
- Permissions now: `CAMERA`, `VIBRATE`, `INTERNET`, and on Android 8 and 9 only `WRITE_EXTERNAL_STORAGE`, without which those cannot save to the gallery. Microphone and location are requested only when their feature is used.
- Camera, coach, Looks and photo storage each sit behind an engine interface.
- If camera access is refused, show the sample scene, labelled as a sample, and a way to turn the camera on.
- Every feature reads `DeviceCapabilities`. Unsupported modes and lenses are not shown, not greyed out.
- **Never show a result that could be mistaken for a real one.** Unwired features are listed in the debug screen, not left as dead buttons.
- The user can shoot in every coach state. Nothing blocks the shutter.
- Sample photos are drawn by us. No copyrighted pictures in the repo, including design references.

- The coach gets the frame the user sees, answers with a `CoachResult`, and has 8 seconds. Movement counts from the moment that frame was taken.
- `contract/scan.json` is a real reply of the Worker. Worker tests produce it and app tests read it, so both agree on the crop.
- The scripted coach is for tests and the debug screen only.
- Keep the camera view on screen under other full-screen views. A CameraX surface request can be used only once.

## Interim
- Sample scenes appear only without camera access. There the flip button steps through them, and tapping the Look name steps through rough colour changes. The real Looks and their carousel come with PR 3.
- Photos from the camera are saved to `Pictures/AI Cam`. Photos of a sample scene stay in memory and say so. The last-photo view shares and deletes until the gallery exists.
- Portrait and Night show the live picture and say what is missing. Night brightens the preview where the phone has low light boost.
- Coach distances and hold time are tuned in the debug tools; defaults live in `CoachTuning`.

## Performance (target: 4 to 6 GB RAM, mid-range chip)
- Animate in `graphicsLayer` or draw phase. Never recompose the viewfinder per frame; read animated values inside draw lambdas.
- No live blur and no `RenderEffect` beside the preview. Glows are cached bitmaps.
- One `drawPoints` call per dot size and colour. No allocation inside draw.
- Coach idle means zero running animations.

## Checking work
- Screenshot every screen at 360x640, 412x915 and landscape, over bright, dark and busy scenes, and at 200% text.
- `./gradlew testDebugUnitTest -Proborazzi.test.record=true` runs all tests and writes the images to `app/build/shots`.
- Worker: `npm test` in `worker/` checks types, builds, and runs all tests. They never call a real AI.
- **Open the images.** List what is weak, fix it, at least two rounds per screen. Then remove one thing.
- Copy: sentence case, plain words, coach tips 3 to 7 words with one instruction.

## Building an APK
`scripts/build-apk.sh` raises the version code, builds, and checks the signing key, so each debug APK installs over the last. The key stays out of git (public repo): see `signing/README.md`. Debug builds use the id `io.github.zyvrae.aicam.debug`.

If Maven Central answers 429, Gradle reports a plugin as "not found". Retry, or use Google's Maven Central mirror from an init script on that machine.

## Git
One feature branch and one PR per checkpoint. Stop at each checkpoint for approval.
