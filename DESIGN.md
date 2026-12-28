# AI Cam design

Reference: `design/study/viewfinder-states.png` (our own drawn study of five viewfinder states). Values are dp unless noted.

## Principles
1. **Two frames become one.** The rangefinder merge is the signature. Boldness goes there.
2. **The photo stays clean.** No glow, tint or dot grid over the live view. One exception: the scanning dots, for the 1 to 4 seconds a scan lasts.
3. **Colour says where you are.** One job per colour, at most two coloured cards on a screen.
4. **Dots are measurements.** Numbers, scales and levels are dots. Words never are.
5. **One ring for every value.**

## Colour
| Token | Hex | Job | On black |
|---|---|---|---|
| Black | `#000000` | every background | |
| Surface | `#141416` | round buttons, pills | |
| White | `#FFFFFF` | text, dots, shutter | 21:1 |
| Muted | `#9A9AA2` | secondary text; nothing darker | 7.5:1 |
| Lime | `#E3EE4A` | current value mark only | 16.6:1 |
| Orchid | `#D85A9E` | the coach | 5.9:1 |
| Indigo | `#3A3FB8`, rim `#8F8CE0` | Pro and video | 2.6:1, rim 7.0:1 |
| Ember | `#F0532D` | recording, warnings, delete | 6.0:1 |
| Sand | `#E9C48A` | Looks and editor | 12.7:1 |
| Graphite | `#3A3A3E` | neutral cards | |

- Indigo is a glow, never text or an icon. Use the rim tone for those.
- **Text sits in the dark middle of a card, never on the rim.** White on orchid is 3.6:1 and on ember 3.5:1; muted on either is about 1.3:1. Muted text is allowed only over black, Surface or a card core.
- Never colour alone: orchid is also dotted, recording also has a word and a clock, warnings also have text.

## Glow card
Squircle, corner 34, p-norm exponent 2.7. Colour is strongest at the rim and falls to near-black.

For each pixel, `d` is the distance in from the edge of a squircle with radius `min(0.42h, 96)`, so the dark centre is softly rounded.
```
v     = y / height
depth = (1.05 - 0.6 * smoothstep(v)) * min(height, 190) * reach   // deep at the top, shallow at the foot
e     = 1 - (1 - clamp(d / depth))^1.7
colour = core + (rim - core)*(1-e)^1.5*strength + (turn - core)*(1-e)*e*1.5   + about 1 level of noise against banding
```
| Card | Rim | Turn (hue shifted) | Core |
|---|---|---|---|
| Graphite | 78,78,84 | 36,36,40 | 9,9,10 |
| Orchid | 216,90,158 | 104,34,112 | 20,5,17 |
| Ember | 240,83,45 | 128,34,20 | 22,6,4 |
| Indigo | 143,140,224 | 58,63,184 | 7,8,24 |
| Sand | 233,196,138 | 122,78,40 | 18,12,7 |

`reach` and `strength`: Graphite and Sand 0.33 and 1; Orchid 0.28 and 0.82; Indigo 0.30 and 0.85; Ember 0.27 and 0.80. The loud colours are held back because they sit beside the photo.

Render once per size and colour into a small bitmap, scale up, clip to the squircle. A card changes colour by cross-fading two bitmaps over 240 ms. A flat gradient or a coloured outline is wrong.

## Dots
- **Digits:** 5x7 grid, dot radius 0.41 of the pitch. Pitch 4 for ring values, 6 for the recording clock, up to 24 for the countdown. Set: `0-9 . : x + - / s`.
- Units, `Auto`, `K`, `EV`, `ISO` and `f` are Urbanist beside the digits.
- Changing value: dots switch one by one, 120 ms in total. While the ring is moving fast they switch at once, so the number never lags the finger.
- Not used below 24 sp. TalkBack reads the whole value as normal text.
- **Scales:** pitch 9, radius 1.3, every fifth 2.1, fading towards the ends. Current value is a lime line 2.6 wide, 18 tall.
- **Background grid:** pitch 9, white at 7%, empty black areas only.

## Type: Urbanist (OFL), Latin subset, weight axis
| Role | Size / weight |
|---|---|
| Coach line, screen title | 24 / 600 |
| Mode, value unit | 16 to 17 / 600 to 700 |
| Body, buttons | 14 to 16 / 500 to 600 |
| Smallest allowed | 14 |

Urbanist has **no tabular figures** (its 1 is less than half as wide as its 0). Changing small numbers are drawn with each digit centred in a fixed 0.6 em cell.
Sentence case everywhere.

## Icons
24 grid, 1.7 stroke, round caps and joins, no fills. No sparkles. The coach icon is two overlapping frames.

## Frames
- **Fixed frame:** white corners, 2.2 stroke, radius 18, on a dark outline 5.6 wide at 85%, so it holds on snow. Idle: 1.6 on 4.4, at 75%.
- **Subject out of view:** an orchid arrow at the edge, built like the ghost, pointing the way back.
- **Focus point:** four white corners and a sun handle on a line, all with a dark edge. A round lock button 8 below them, above them near the foot of the view. White when locked.
- **Ghost frame:** three layers, so it reads on warm clouds, snow and night. An orchid line; a thin dark outline around it; a fine light line on its inner edge. The orchid layer is dotted while far away and closes to solid as the frames approach. Widths: outline 6.6 at 82%, orchid 4.4, light edge 1.1 set 2.9 inwards.
- Test it on bright, dark, busy and pink/orange scenes. The outline carries it on snow, the light edge at night, both on orange.
- **Sample label:** a small dark pill inside the view. It goes away with the live camera.
- Both take the size of the final crop when guiding starts, so they can truly coincide.
- As they approach, the dots close up and the corners lean towards each other. Pull starts within 48 and is strongest within 16.
- Merge: dots lock into one closed white line, one firm haptic, then the view zooms to exactly the crop in about 420 ms. The closed line then sits 8 inside the edge of the view.
- **Faces** the phone follows: four small white dots with a dark edge around each. Not while a frame is shown.
- Nothing of the scene is drawn outside the live view.
- **Another idea:** a dark pill at the foot of the view, only while there is more than one.

## Ring
Horizontal dotted scale. Inertia, snap at real stops, light haptic per detent, firm at natural stops (1x, 0 EV, Auto). Double tap resets to auto. Lens stops are printed on the scale and tappable. While the coach guides, the scale shows how far the two frames are apart. In Ready the zoom ring returns under the tip.
Stops are never closer than their word plus 10, or 48. Choices such as white balance have a small icon above each name, and more dots in between.

## Viewfinder layout
Tall phone (412x915): status, top line 48, live view 396 wide at the photo's ratio, gap 8, control card 212, mode strip.
The mode dot sits 10 above the foot of the strip, clear of the phone's gesture bar.
**Full and 9:16:** the picture lies under the controls. Full is the whole screen, edge to edge, in its own shape, with square corners. 9:16 is as wide or as high as fits. The top line, card and mode strip are see-through black (80%), so words stay readable over snow. Hints and the ghost frame's buttons keep to the free part. The resting corner marks are left out, as they would run under the card.
Pro adds 48 to the card for the row of dials. On narrow cards the coach button drops its icon so the words fit on one line.
Short phone (360x640): the top line becomes a column beside the live view. Otherwise a 3:4 picture leaves no room for controls.
At text sizes above 130%, and on cards under 330 wide, the coach button takes its own full-width row above the shutter.
Landscape: card on the thumb side, live view fills the height. Left-handed layout mirrors it.

| Control card | When |
|---|---|
| Graphite | default |
| Orchid | coach scanning, guiding, almost, merged, ready, lost. Its messages (nothing found, offline, limit, failed) are Graphite |
| Indigo | Pro and Video |
| Ember | recording |

**Auto button:** beside the shutter, "Auto" over "on" or "off". White when on. It is the only switch for the auto shutter. In large text it stands on the other side of the shutter. The button to switch cameras is in the line of options.
**After a photo** the finished picture covers the live view only, with Save, Delete and Later below it. The shutter below stays free. A small number on the last photo counts what is not saved yet. The first frame shows at once, and the finished photo fades in over it in 350 ms.

**Photo shape** (Settings, and a button under "Why this photo"): the same photo three times, equally high, at 75%, 100% and 133% of its width, narrowest first. The one in use has a white rim. One line says which camera and lens it is for, with "Undo" beside it once the user has chosen.

**Little light:** "Hold still" stands under the picture from the press until the last photo is taken, 2.5 seconds at most. The first photo flies to the corner at once. The large view opens after that.

**Find the shot:** the phone's own framing appears within a second, with "The AI is looking too" under the tip while it waits. A better answer glides into its place. There is no failure card, except for the daily limit and a picture without anything to see.

**Mic:** in the line of options, Photo only. Its panel lies over the foot of the live view, never over the shutter: Listening (red mic, the words as they come, Stop), then the words to correct, Say it, Use it. The wish then stays at the top of the live view with a cross.

The live view has rounded corners; the saved photo does not. The corners hidden by the squircle are still in the saved picture.

## Motion, haptics, sound
- Springs, short and firm. No decorative bounce. Response within one frame.
- Shutter: frame closes and opens in 120 ms, then the photo shrinks into the thumbnail.
- Auto shutter: the dots around the shutter fill with orchid in one second. Any movement empties them at once.
- "Saved" for 1.6 s after each photo. The first time: "Saved in your gallery, in the AI Cam album". A failure stays until answered.
- Four haptics: detent, frames merged, shutter, level reached.
- Mechanical shutter sound, can be turned off.
- "Remove animations" on: cross-fades of 0 ms, dots do not travel, merge is a cut plus the haptic.

## Editor and gallery
Everything touching the photo is black or graphite. Sand glow only on the Looks card. Gallery is black. The photo comes first; its controls sit below it, or beside it in landscape: Auto, Look, Off, then Save and Delete. One dial or strip is open at a time.

**Choosing a Look:** a row of small pictures of this very photo, 72 dp, one for each Look, with its name below. "For this photo" comes first with "No Look" and five that suit it, then "Yours", "Favourites" and the ten groups. The group names above the row jump there and follow it. The chosen one has a white border. A heart beside the Look's name makes it a favourite; favourites carry a small heart. Right after "No Look" stands "Add your own (.cube)", with "Yours" as the second group. On low screens Save, Share and Delete make room for the row.

"Why this photo" is a graphite card of plain facts, name left, value right.

## Avoid
Glass panels, glowing buttons, all-caps labels, tiny grey text, emoji, fake camera-body textures, rows of identical cards.
