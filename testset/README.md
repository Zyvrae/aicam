# Test pictures

`pictures.json` lists 255 openly licensed pictures: where they come from, who took them, and where the people are. **The pictures themselves are never in this repo.**

- Pictures: Open Images V7 validation set, photos from Flickr, each CC BY 2.0. `author` and `page` give the credit.
- People boxes: Open Images MIAP, CC BY 4.0. `people` holds left, top, right, bottom as shares of the picture.
- `held: 1` marks the **unseen** set. Rules are tuned on the others only. If you ever tune on an unseen picture, it is no longer unseen: say so here.

## Run it
```bash
testset/fetch.py ~/aicam-pictures
```
```bash
./gradlew testDebugUnitTest --tests '*FaceTest' -Paicam.pictures=$HOME/aicam-pictures
```

## Pretend bursts, for grain
```bash
testset/bursts.py ~/aicam-pictures ~/aicam-bursts
```
```bash
./gradlew testDebugUnitTest --tests '*BurstTest' -Paicam.bursts=$HOME/aicam-bursts
```
Nine scenes by day, indoors and at night, in all four shapes. The finished photo must be nearer to the clean one than a single photo in every case. Before and after are written beside the frames: look at them at 100%.

## What is expected
| Group | Expected |
|---|---|
| one person | inside the frame, not cut at the head or sides |
| group, children | everyone inside |
| people with a view | everyone inside and no zoom in the first idea |
| low light, backlight | as above if a face can be seen at all |
| food, street, nature, fireworks | no faces found, so the phone says nothing |

A person counts as inside if head and sides are in the frame, give or take 3%, or the picture itself already cut them there. Legs may leave it.

## Scores on 2026-12-23
Shares are of the pictures where a face was found and a frame offered.

| | Main person inside | Everyone inside |
|---|---|---|
| Build 3, without a scan | it did nothing for people | |
| First version of the rules, tuned set | 79.7% | 75.0% |
| Now, tuned set (70 framed) | 95.7% | 95.7% |
| **Now, unseen set (67 framed)** | **94.0%** | **92.5%** |

The unseen set is just under the aim of 95%. The view was kept in 4 of 5 tuned and 7 of 7 unseen pictures. Those numbers are small.

Build 3 with a scan was tried on 3 pictures only: two were called good as they were, with everyone inside, and one scan failed. That is too few for a score.

**No face was found** in 20 of 90 tuned and 69 of 138 unseen pictures with people. Many show backs, silhouettes or people only a few pixels tall. There the phone does nothing by itself, and "Find the shot" still can.

**Backlight:** the 8 pictures are silhouettes, so they prove nothing about dark faces. Instead, pictures of people were darkened: at 12% of the light 66 of 72 faces are still found, at 7% 64.

Two street pictures without marked people gave a face.
