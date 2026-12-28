# AI Cam

A camera app that finds the photo in the scene and nudges the phone into place.

- [PLAN.md](PLAN.md): screens, components, checkpoints
- [DESIGN.md](DESIGN.md): how it looks and moves
- [CLAUDE.md](CLAUDE.md): stack and rules

## What it does now (build 13)
- Finds faces on the phone, frames people and can take the photo by itself. This works without internet.
- "Find the shot" asks an AI service through our own Worker, only after a tap.
- Takes several photos at each press, merges them and cleans the grain on the phone. "Clean" in the settings: Strong or Natural.
- "Auto" takes good moments by itself, for fireworks and for people. You choose what to save.
- 50 Looks, your own `.cube` Looks, a gallery, and the untouched original of every photo.

Not there yet: colour grading with AI, grading only a person or the sky.

To build: `scripts/build-apk.sh` (see [signing/README.md](signing/README.md)).
