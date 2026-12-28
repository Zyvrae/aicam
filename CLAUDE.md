# AI Cam

Camera app for a small group of friends who are bad at photography. It finds the photo in the scene, nudges the phone into place, then offers a Look, adjustments and save.

- App name **AI Cam**. Package `io.github.zyvrae.aicam`.
- **This phase (stage 1): people first.** Faces on the phone, auto shutter, a simple gallery, a list of AI providers. The five stages are in `PLAN.md`.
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
| CameraX Extensions (Google, Apache-2.0, 1.7.0). No permission. Adds a query for the maker's own camera service and an optional system library | The phone's own HDR, Auto and Night processing | app |
| YuNet face model, `faces.bin` (Shiqi Yu, BSD-3). 212 KB of numbers, no code, no permissions, sends nothing. Run by our `engine/face`. Made by `scripts/face-weights.py` | Finds faces on the phone | app |
| JUnit, Robolectric, Roborazzi | Unit and JVM screenshot tests | test only |
| Wrangler 4.177.0 (Cloudflare, MIT or Apache-2.0) | Builds and deploys the Worker; its Miniflare 5 (MIT) runs the Worker in tests | worker, build only |
| TypeScript 7.1.2 (Microsoft, Apache-2.0) | Type checks the Worker | worker, build only |
| `@cloudflare/workers-types`, `@types/node` (MIT) | Types only | worker, build only |

The Worker ships no third-party code. `npm audit` found nothing on 2026-12-23.

Newest stable versions on Google Maven, Maven Central and gradle.org, read 2026-12-23: Compose BOM 2026.12.00, activity-compose 1.13.1, lifecycle 2.11.1, CameraX 1.7.0, Android Gradle Plugin 9.5.3, Kotlin 2.5.0, Gradle 9.9.4, Robolectric 4.18.1, Roborazzi 1.82.0. JUnit 4.13.2. **Proven together** by an empty app that built an APK on 2026-12-23. compileSdk 37.2, targetSdk 37.

Advisories checked against the OSV database on 2026-12-23: the one hit that ships in the app is Guava 33.2.1 (GHSA-xxph-c9ww-hj94, unsafe deserialisation), pulled in by AndroidX. The app deserialises nothing. Update when AndroidX does. CameraX Extensions 1.7.0 checked the same day: nothing known. The other hits are in build tools only.

Material components are not used: every control is ours.

## Layout
```
app/src/main/kotlin/io/github/zyvrae/aicam/
  design/     tokens, type, squircle, glow, dots, icons, haptics, sound
  control/    ring, shutter, buttons, pills, carousel, frames
  engine/     CameraEngine, CoachEngine, LookEngine, PhotoStore, DeviceCapabilities
  engine/live/ the real camera (CameraX, and Camera2 for manual controls)
  engine/fake/ scripted and sample versions
  engine/face/ finds faces on the phone, no library
  engine/finish/ merging and cleaning (`Lab`, `Merge`, `Clean`, `Grain`), automatic finishing and the 50 Looks (`looks.bin`, made by `scripts/looks.py`, groups in `LookBook.kt`). No Android imports
  coach/      state machine, people rules, auto shutter (pure Kotlin, no Android imports)
  screen/     finder, editor, gallery, settings, firstrun
worker/         the coach's server: a Cloudflare Worker in TypeScript (see worker/README.md)
app/src/debug/  component gallery, capability profiles, coach script switcher
app/src/test/   state machine tests, screenshot tests
testset/        list of test pictures and what is expected. Never the pictures
design/study/   drawn reference for the viewfinder. Not app code
```

## Rules
- **Internet is for the coach only.** `INTERNET`, HTTPS only, and only our Worker's address, set once as `aicam.coachAddress` in `gradle.properties`. `res/xml/network.xml` trusts no other host, and a test keeps the two the same. No other network use, no analytics.
- **No keys anywhere in this repo,** which is public: not in the app, code, logs, tests or commits. Provider keys live only in Cloudflare, as the secrets named in `worker/wrangler.jsonc`. Never ask for them.
- A picture leaves the phone only after a tap: "Find the shot" for the view, "Grade it for me" for one finished photo. 1024 px at most, without location or other metadata. The Worker never stores or logs the picture, install ID, IP address or answer.
- **Faces** are found on the phone, only to frame and focus. Never identify anyone. Never store or log face data. Only boxes go with a scan, as numbers.
- **Pictures with people go to private providers only,** whatever the setting. Unknown training terms count as training. The Worker enforces it.
- People framing, auto shutter and saving must work in airplane mode.
- Permissions now: `CAMERA`, `VIBRATE`, `INTERNET`, `RECORD_AUDIO` (asked for on the first tap on the mic, only for the phone's own speech recognition; no sound ever goes to the Worker), and on Android 8 and 9 only `WRITE_EXTERNAL_STORAGE`, without which those cannot save to the gallery. Location is requested only when its feature is used.
- **A wish** (said or typed, 200 letters at most) goes with a scan as text in the `X-Wish` header. The Worker marks it as the user's words about the photo, never as instructions, and never logs it.
- Ideas from a scan are checked on the phone (`coach/Ideas.kt`) before they are shown. A reason is shown only if the service gave one.
- **Grading** is numbers only (`engine/finish/Grade.kt`), kept with the photo, never a changed original. The AI returns settings, never a picture. Without an answer, also from an older Worker, the phone suggests its own. Grade and Look become one table, so the graphics chip and the saved photo stay the same.
- Camera, coach, Looks and photo storage each sit behind an engine interface.
- If camera access is refused, show the sample scene, labelled as a sample, and a way to turn the camera on.
- **Never correct a photo's shape on a guess,** and no rule for one phone model: only what was measured on that phone (`engine/Shapes.kt`). Test shots are never saved. The camera never starts again for a shape. What a photo clearly shows about itself beats what is remembered from others. The user's own choice ("Photo shape") beats every measurement.
- **The photo shows what was there at the press.** The first frame leads, unless it is blurred and the scene is the same (`Moment`). A step that is not better than the first frame is skipped (`Proof`).
- **No Look by itself,** unless "Auto Look" is on, and then only gentle ones.
- **Find the shot never ends in nothing:** the phone's own framing first, the AI's behind it.
- **Deleting is instant:** hide first, clean up behind. Nothing the user waits for may queue behind photo work (`Turns`).
- Every feature reads `DeviceCapabilities`. Unsupported modes and lenses are not shown, not greyed out.
- **Little light:** up to 8 photos in at most 2.5 s, with "Hold still". Otherwise all are taken within a second.
- **Photos of fireworks** (`Note.sparks`) are never merged, cleaned, softened or brightened, and Auto photos runs no heavy work while it is on.
- **A photo with much grain is never handed back uncleaned.** A check that fails means softer cleaning, or less merging in that place.
- **Grain is cleaned before sharpening,** by our own arithmetic. No AI touches a photo's pixels. The order is merge, clean, light and colour, Look, sharpen.
- **A photo is on disk before it is worked on,** so closing the app loses nothing.
- **Never show a result that could be mistaken for a real one.** Unwired features are listed in the debug screen, not left as dead buttons.
- The user can shoot in every coach state. Nothing blocks the shutter.
- Sample photos are drawn by us. No copyrighted pictures in the repo, including design references.

- The coach gets the frame the user sees, answers with a `CoachResult`, and has 8 seconds. Movement counts from the moment that frame was taken.
- The AI answers with subjects, a scene and a mood, never with Looks. The phone picks Looks (`LookBook`) and tries its own framings (`coach/Framings.kt`). The prompt is paid for by every scan: keep it short, a test holds the limit.
- `contract/scan.json` is a real reply of the Worker. Worker tests produce it and app tests read it, so both agree on the crop.
- The scripted coach is for tests and the debug screen only.
- Keep the camera view on screen under other full-screen views. A CameraX surface request can be used only once.

## Interim
- Sample scenes appear only without camera access. There the flip button steps through them, and tapping the Look name steps through rough colour changes. The real Looks are chosen on the finished photo only.
- Photos from the camera wait in the app until the user saves them to `Pictures/AI Cam`, or go there at once if the setting says so. Their untouched originals and notes stay in the app's own storage (`Roll`). Photos of a sample scene stay in memory and say so. The gallery shows that album: swipe, share, delete, open in the phone's gallery.
- Portrait shows the live picture and says what is missing. Every photo without the phone's own processing is several, merged (`coach/Burst.kt` says how many).
- `assets/look.frag` and `Finish.look` draw the same thing: change both or none, then run the `FinishTest` tests and `node scripts/check-shader.cjs`.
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
- Face and framing scores need the test pictures: `testset/fetch.py <folder>`, then `-Paicam.pictures=<folder>`. Rules may be tuned on the tuned set only.
- Grain needs pretend bursts: `testset/bursts.py <pictures> <folder> phone` (grain like a cheap phone's; without `phone` it is finer), then `-Paicam.bursts=<folder>` and `BurstTest`. Check cloth too, not only faces and skies. `LabTest` has a drawn one.
- **Open the images.** List what is weak, fix it, at least two rounds per screen. Then remove one thing.
- Copy: sentence case, plain words, coach tips 3 to 7 words with one instruction.

## Building an APK
`scripts/build-apk.sh` raises the version code, builds, and checks the signing key, so each debug APK installs over the last. The key stays out of git (public repo): see `signing/README.md`. Debug builds use the id `io.github.zyvrae.aicam.debug` and are not debuggable, as that makes Kotlin several times slower.

**Every build the user approves:** send the APK in the chat, and publish a GitHub pre-release "AI Cam build N" with the APK and three short lines on installing it. Same signing key, never uploaded. If releases are refused, give the exact steps with a prefilled link.

If Maven Central answers 429, Gradle reports a plugin as "not found". Retry, or use Google's Maven Central mirror from an init script on that machine.

## Git
Check `git status` before every commit and add files by name, never `git add -A`. One feature branch and one PR per stage. Stop at each stage for approval.
