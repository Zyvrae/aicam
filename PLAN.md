# Plan

## Screens
1. **First run:** allow camera, align the frames once, done
2. **Viewfinder:** Photo, Video, Portrait, Night, Pro, More; options tray; timer countdown; QR chip
3. **Coach** (over the viewfinder): idle, scanning, guiding, almost, merged, ready, lost, nothing found, offline, limit reached. Plus failed, for errors and no answer within 8 seconds
4. **Photo view:** swipe, details, favourite, share, delete with undo
5. **Editor:** Looks, Adjust, Crop, Frame
6. **Gallery:** by day, pinch size, filters, empty state
7. **Settings:** Coach, Capture, Video, Files, Feel, Privacy, About
8. **Camera refused:** sample scene and a way to turn the camera on
9. **Debug builds only:** component gallery, capability profiles, coach script, list of what is not wired

## Components
- **Base:** glow card, dot digits, dot scale, dot field, number text, icon set, haptics, shutter sound
- **Controls:** ring, shutter, round button, pill with circle, toggle, segmented choice, peeking carousel, undo bar
- **Finder:** live view, fixed and ghost frames, scan field, level, grid, focus point with sun handle, histogram, countdown, edge arrow
- **Editor:** curve, colour mixer, crop frame

## Agreed changes
1. **The coach would lie on a live camera.** A scripted coach would say "Lighthouse" while you point at a sofa. Proposal: over the live view it says "Demo coach" where the subject name goes, and gives no light tips. **Agreed: no subject is ever named over the live camera until the real AI is connected.** Named subjects and tips play only on the sample scene.
2. **The ghost can still be real.** Anchoring it with the phone's motion sensors makes aligning genuinely physical, though it will drift if you walk. Phones without a gyroscope use a simpler version.
3. **3:4 does not fit a 360x640 phone.** The picture would leave about 90 dp for every control. There the top line becomes a side column. Shutter, coach button and zoom stay at the bottom in thumb reach, and every touch target stays 48 dp or more.
4. **"More" appears twice,** in the top line and the mode strip. The top one becomes an unlabelled options icon.
5. **Scanning dots contradict "no dots on the photo".** I treat them as the one exception.
6. **Dots gathering towards the subject** can only happen once the subject is known. During the wait the field drifts evenly; it gathers when the answer arrives.
7. **Panorama, Slow motion, Time lapse, Document** have nothing behind them yet. Hidden for now, and listed under "To build later" below.
8. **QR reading needs a library.** This phase builds the chip only, with sample data in the debug screen.
9. **Privacy text must match the build.** This phase says "nothing leaves your phone", because nothing does. Your wording arrives with the real coach.
10. **Fake capture:** the shutter keeps the preview frame in memory so the thumbnail is what you saw. It is not saved, and the app says so.

## Most likely to look generic
Settings, the Adjust list and the gallery grid. Settings gets the uneven glow grid. Adjust is one ring plus a dotted row, not a stack of sliders. Gallery relies on spacing and dot-matrix day counts.

## To build later
Hidden in this phase, not dropped: **Panorama, Slow motion, Time lapse, Document.** Also real QR reading.

**Your own API key:** a setting for people who want to use their own. The coach address and provider stay replaceable so it fits in.

## Decided at checkpoint 2
- **Merging:** frames within 16 dp for 350 ms. They part again past 40 dp, or when the middle of the subject leaves the view.
- **Portrait and Night** appear only if the phone reports them. Blur and long exposure need real capture.
- **Flash:** a light (torch) for now. Automatic flash comes with real capture.
- **Looks** are not offered over the live camera until the real Look engine can draw them there.
- **"More"** in the mode strip is left out while everything behind it is hidden.
- **Last photo** opens large from the finder; the gallery follows at checkpoint 4.

## Decided at checkpoint 3
- **The real coach comes now.** The scripted demo shots were not useful. Editor, Looks and gallery move to checkpoint 4.
- **PRs, each stopped for approval.** The first Worker (merged). Then: 1, a smarter Worker. 2, the coach in the app. 3, real Looks, applied automatically.
- **No login, no code.** Friends install the APK and it works. A random install ID keeps the daily share fair (25 scans). It can be faked, so it is not security.
- **The model finds, the Worker frames.** The model gives a box, a placement and how much surroundings to keep. Tested code turns that into the crop.
- **Providers:** Groq first, then Cloudflare Workers AI. Both on free limits that all friends share. No retries.
- **Already good:** if the best crop is nearly the current view, the app goes straight to Ready.
- **Subjects cut off by the foot of the view** (a person from the waist up) keep that cut. The crop does not ask to tilt down into something nobody has seen.
- **Privacy text:** "A small copy of this view is sent to an AI to find the shot. AI Cam does not store it." This replaces "nothing leaves your phone" when PR B lands.

- **Up to three ideas per scan,** best first, from one scan. "Another idea" moves to the next without scanning again.
- **Auto zoom,** on by default. It goes as close as the shot needs while the saved photo keeps about 3 megapixels, using a real longer lens before digital zoom. It is dropped when the subject already fills enough. The user's own zoom always wins. A switch in the options tray turns it off.
- **Auto Look** (since build 9 off at first, see there). The model suggests a Look, a strength and small light changes. The Worker keeps every number in bounds and holds back colour when there are people. The app draws it.
- **Our ten Looks:** Chalk, Monsoon, Kulfi, Brass, Night bus, Pepper, Tarmac, Verandah, Neon, Slate. Real 3D LUTs made by our own script. No downloads, no copies of film stocks.
- **One picture engine:** live view, thumbnail and saved photo go through the same GPU code.
- **The untouched original is kept** in the app's own storage, newest 100, so Look, strength and crop can change later.
- **Crops stay inside the picture.** Nobody has seen what is beyond it. A subject in the wrong place gets a small zoom of up to 1.35x, so the frame has room to move.
- **Pictures are not padded to a square.** Measured and dropped, see `worker/README.md`.
- **The Worker's crop is the photo.** In Ready the view is exactly that crop, and the camera itself zooms to it, so the saved photo is the same.
- **After the coach's zoom the ring shows the real zoom.** Turning it or pinching takes over, and the coach leaves the zoom alone from then on.
- **Close shots need steadier aim:** the merge distance shrinks with the square root of the zoom.
- **The view turns with the phone** even when rotation is locked, so sideways photos are saved upright.
- **Selfies are saved as shown,** which is mirrored.
- **Turning the phone or changing the picture shape ends the coach:** its crop was for the old shape.
- **We do not train a model.** Better answers come from what we ask, from checking the answer, and from trying real photos on `/try`.

## Stages from here on
These replace the earlier order (2026-12-23, after build 3 was tried on a phone). One PR each. Stop after each with an APK, screenshots and what to test.

1. **People first, and a list of AI providers.** Faces found on the phone, framing for people without the internet, auto shutter with a burst, "Saved" and a simple gallery, White balance, lock and Steady fixed. In the Worker: a provider list with a privacy switch, and people first in every scan. *Done.*
2. **Build 5: make the photos good.** Asked for after build 4 was tried on a phone. One PR: photo quality, automatic finishing with our ten Looks, a visible Auto button that waits for a good shot, saving on request, "Why this photo", a mic for wishes, better AI choices, and every phone.
3. **Auto photos.** A mode that watches on the phone and takes photos when something happens. A review sheet afterwards.
4. **Video.** Real recording with sound, steady, face following, gentle hints, highlights.
5. **Pro with help.** "Set it for me", each ring on Auto by itself, warnings in plain words.

Later: the full editor, first run, the rest of settings, accessibility and polish.

**Always**
- The online scan is a bonus. Framing people, auto shutter, Auto photos and finishing work in airplane mode.
- Nothing may slow the live view.
- If the phone cannot do something, say so. Never fake it.
- One helper speaks at a time, and never more than one hint is on the screen.

### Decided for build 5
What was wrong, checked in the code: automatic zoom went to about 2x, which enlarged the middle of the picture. The camera was told to put speed before quality. The photo view stopped at 1080 pixels. Stretching is real, but not in our code, where a drawn circle stays round: some cameras squeeze a 16:9 cut into a 4:3 file. See "The right shape" below.
- **Automatic zoom** enlarges by at most 1.5x, and 1.2x in little light. A real longer lens may go further. Past that the app says "Step closer". The user's own zoom stays free. This replaces the 3 megapixel rule.
- **Best quality** for photos, with the phone's best noise reduction where it lists one. There is no fast mode: a photo taken by hand is never worse because Auto is on, and changing modes at the press would make it late. A burst is 2 to 5 photos, as many as fit in about a second.
- **The right shape:** each photo is compared with the live frame of the same moment (`engine/Stretch.kt`). Only 4/3 or 3/4 off counts as stretched, and only if the match is clear. Then the photo is corrected and the original stays untouched. Which of the two is wrong, and what is remembered: see build 10. The squeezed cut lacks two edges, so a corrected photo is narrower than the finder showed.
- **The live view:** if both are stretched alike, only turning the phone tells, so with a gyroscope the picture's movement is compared with the phone's, once for each setup. What is checked is the frames the app reads, which are not the very ones on screen.
- On the 255 test pictures, with a pretend camera: no wrong verdict, about 9 in 10 stretched photos found. **Never tried on a real phone that stretches.**
- **Merging:** see build 8.
- **The photo view** shows only the real photo, never the preview in its place. Pinch, or tap twice, to look closely.
- **Finishing** runs on the phone, on every photo: noise, exposure, highlights and shadows, white balance, contrast, colour, Look, sharpening last. The amounts come from the picture. With people their faces decide the brightness, within limits. Noisy photos are sharpened less.
- **Looks** are real tables, made by `scripts/looks.py`. Since build 7 there are 50.
- **Originals** stay untouched in the app's own storage, with a small file of what happened. The newest 100 of saved photos are kept, and every photo that is not saved yet.
- **The photo view:** hold to see the original, an Auto dial, a Look with its strength, and Off. Saving again writes over the app's own copy in the gallery.
- **Auto shutter** has its own button beside the shutter, off at first. It waits for a score of 80 of 100 that has stopped rising. The score is made of: everybody inside, framing, level, light on the face, eyes open, face sharp, phone steady. One bad part cannot be made up for by the others. A dark face counts as badly lit only with the light behind it, never for dark skin. With people it takes 3 to 5 photos and keeps the best.
- **One photo per scene.** No second one until the people or the view have clearly changed for 1.2 s, or the user taps.
- **While it waits** it names the one part that is missing most. "Good shot" is said only from 80.
- **The user decides what is saved.** After a photo the finished picture covers the live view with Save and Delete. Back, "Later" or the shutter leaves it in the row "Not saved yet": private, in the app, and still there after a restart. Photos that took themselves go there without a card. Setting "Save photos": Ask me (default) or Automatically.
- **Why this photo** (three dots in the photo view) shows only what was written down when it happened: who took and framed it, the idea and its reason, the score and its parts, the wish, zoom and lens, size, and every edit with its amount. Unknown things are left out. It stays on the phone and goes with the photo.

- **Mic:** never listens unless tapped. Speech is turned into words on the phone where Android 12 or newer can, else by the phone's normal service after saying once that the voice may go to its provider. Timer, light, zoom, flip, black and white, auto and "take it" are done on the phone, but only if the words say nothing else. Anything else is a wish.
- **A wish leads**, also over faces, as long as nobody is cut through. A tap on the picture still wins.
- **Ideas are checked on the phone:** one that would cut people or stand worse than the view the user has is dropped, unless they asked for it.
- **The phone's own processing** (CameraX Extensions): in Photo its Auto mode, else HDR; in Night its Night mode; never in Pro or Video. Used only if face finding, every lens, zoom, the exposure slider and at least 60% of the photo's size stay. If it sends no frames, fails, or takes no photo, the app goes back to the plain camera until it is started again. With it on, one photo replaces a burst, the brightness lock is not offered, and focus follows faces through CameraX. Without it several photos are merged, see build 8. **Never tried on a real phone.**
- **Every phone:** `PhonesTest` goes through every mode, a photo by hand and one by itself, on made-up phones (like a Samsung, like a Pixel, one cheap lens without gyroscope or face focus, an old one on Android 8 with a back camera only) and on small, tablet, foldable and cover screens. Settings has "Copy phone report": what the phone's cameras say, frame rate, last error. No photos, no ID, no words.
- **Groq stays on `none`.** On 2026-12-23, with three test pictures of people, `low` ran out of its 4 seconds every time. `none` answered two in 1.6 s, then the shared free limit was used up. Enough for time.
- **`none` on 16 private pictures, 2026-12-24,** with the instructions from before build 5: an answer every time, in 1.1 to 2.8 s. The first idea had the right subject in 15; once it named only the baby of a family of three. It cut nobody off, but in 15 of 16 it was simply the whole view, so that says little about close crops. Mistakes: later ideas cut through a head in 3 pictures, and it called the phone tilted in 12 of 16, though most of them look straight. So the Worker now drops later ideas that cut a head, does not let an idea about one of several people lead, and drops tips about tilt, as the phone measures that. The new instructions have not been tried with a real AI yet.

### Auto photos (build 13)
- A mode of its own, "Auto". Choose Fireworks or People, start, and stop with the big button. A red card and "Auto photos is on" say so. It ends by itself after 30 minutes, or when the app is left. The screen stays on.
- **Fireworks:** the live picture is watched for light jumping up in the dark (`BurstWatch`). Then three photos in a row, and the best stays: a coloured burst that reaches far over a black sky, not burnt white. One fixed light: ISO 200 and 1/30 s in the hand, ISO 100 and 1/8 s on a stand, focus far away. Phones without manual controls get two stops less light. These photos are never merged, cleaned, softened or brightened; the sky is made black by a curve.
- **People:** about one photo a second while somebody is seen and the phone is fairly still. Blurred ones, closed eyes and repeats go.
- At most 15 photos of fireworks or 20 of people stay, "Not saved yet": the user chooses. What something better replaced is deleted at once.
- **Heat:** nothing is merged or cleaned while it runs, and a warm phone takes one photo instead of three, every 4 seconds. **Neither real fireworks nor 15 minutes on a real phone were tried.**

### Colour grading and parts of a photo (build 14)
- "Grade" beside "Look" on a photo. "Grade it for me" gives three grades; each can be changed by hand: light, contrast, highlights, shadows, warmth, tint, colour, six single colours (shift, amount, light) and three wheels. Undo goes back 40 steps, Reset takes all of it away, a long press shows the original, "Save as my Look" keeps it under Look, Yours.
- The Worker's `/v1/grade` uses the same checks, private services and daily scans as a scan. It works only after merging; until then, and offline, the phone suggests three of its own (`suggest`). **The AI's taste was never tried with real photos.**
- **Parts:** a brush and a soft gradient, each with a grade of its own. No one-tap person, background or sky: a model that finds clean edges round hair and fingers was not tried, and bad edges are worse than none.

### Decided for build 12
- **A photo with much grain never goes out uncleaned.** Where merging costs detail, only that part is taken from the first photo alone (`Merge.hold`). If cleaning costs detail, it is done again more softly. Leaving the light uncleaned is only allowed for photos with little grain.
- **A new cleaner for the light** (`Clean.alike`): on five sizes of grain, each place takes the mean of those near it that look the same. Single dark dots are pulled to what is around them. Colour is cleaned as before.
- **Tested on grain like a cheap phone's** after its own JPEG work: coarse, blotchy, with dark dots (`testset/bursts.py <pictures> <folder> phone`). Six dim scenes, five photos each, mean grain left on flat places after finishing: build 11 3.6, build 12 2.9, a basic non-local means on one photo 4.4 to 5.5.
- **"Clean" in the settings:** Strong (at first) or Natural. In good light both clean lightly.
- **Little light:** less sharpening the more grain was cleaned. After the second photo the shutter gets longer and the ISO lower, as far as the gyroscope says the phone is still (smear of about two pixels, a quarter of a second at most). Never tried on a real phone.
- **The quick picture is cleaned too,** by itself, in little light.

### Decided for build 11
Build 10 on the same phone: quick, but in a dim room flat places had about five times the grain of the phone's own camera, with colour specks, and a round sticker came out about 0.8 times as wide as it is. Where this differs from build 10, this counts.
- **Little light: up to eight photos in up to 2.5 seconds,** with "Hold still" until the last one. The first photo is in the corner at once; the large view opens when all are taken, as a lowered phone would spoil them. A burst of raw camera frames is not possible beside a live view on every phone: CameraX takes one photo after the other and warns against using its camera session directly. So a phone that needs 460 ms a photo gets five or six. All that were taken are merged; build 10 merged only three on a slow phone.
- **Flat places are cleaned nearly completely.** Over a wide place grain adds up to a known amount. More than that is cloth, hair, skin or sand, and is treated as gently as before. If cleaning everything would cost threads, flat places alone are cleaned; build 10 then left all the grain in. Colour specks are followed one size wider.
- **Shadows** in little light are lifted only as far as the photos taken together can carry.
- **The shape comes from the photo itself.** A clear measurement on a photo beats what was remembered. Build 10 used the memory even against it, so a photo that was not stretched could be made too narrow. Memory is now kept apart for little light, for zoom and for 16:9, and is not used once a photo contradicts it. What build 10 remembered is forgotten; what the user chose is kept.
- **The real amount** is measured. Only within 3.5%, the measuring error, it counts as exactly none or exactly a whole 16:9 cut.
- **9:16 and Full** use the sensor's own 16:9 size, if it has one as long as the 4:3 photo, but only where 4:3 photos were found stretched. That is asked when the user picks the shape or the camera starts, never in between. These photos are measured too; if they are stretched as well, it goes back.
- **"Why this photo"** says whether it is the quick or the finished version, and if a step was left out. The phone report says for the last three photos how they were corrected, by what, and by whom.

### Decided for build 10
Build 9 on a real phone (OPPO CPH2321) blamed the live view for a photo that was itself 4/3 too wide, and started the camera again and again to look for better sizes, which left the screen black. Where this differs from build 9, this counts.
- **Which one is stretched** follows from one fact: a 16:9 cut squeezed into 4:3 is, held upright, always too wide, never too narrow. Photo 4/3 beside the live view: the photo is wrong. Photo 3/4 beside it: the live view is wrong. Held sideways it is the reverse. How much each of them shows says nothing, as that phone's live view is a piece of the same cut.
- **Alike is not right.** If both match, the photo is proven only once the live view has been checked against the turning of the phone. Until then it says "Not known yet", but nobody waits for it: the photo is finished and shown as it came. It goes to the phone's gallery by itself only when it is known, except on phones without a gyroscope, which can never tell.
- **The camera never starts again for a shape.** One setup, the best size, and the photo is corrected. What was measured is remembered for each lens. Results of build 9 are forgotten.
- **"Photo shape"** in Settings and in "Why this photo": the photo as it came, at 75% and at 133% of its width. The tapped one beats every measurement, counts for that camera and lens and for all its photos that are not saved, and can be undone.
- **Three steps to a photo:** the first frame at once, then the merged and cleaned photo in the size of the screen, then the same in full size behind it. All frames stay until the photo is saved, so a new shape never brings the grain back. The phone report has a time for each step.
- **Find the shot:** if nothing stands out, the phone frames the liveliest part, at most 1.6x closer, if that is better than the view. On a bare wall it says that the view is fine. "Nothing found" from the AI changes nothing on the screen. If the camera has no picture yet, it waits for one.
- **Never tried on a real phone:** all of the above.

### Decided for build 9
Build 8 failed on a real phone: photos 1.34 times too wide, cloth smeared, a Look nobody asked for, a moving hand gone, slow deleting, scans that ended in nothing. Where this differs from build 8, this counts.
- **A shape is proved, never assumed.** Before the first photo the app compares test shots with the live view in the background, and saves none of them (`engine/Shapes.kt`). A pattern that would fit in more than one shape, as a bedsheet or stripes, proves nothing. A photo that cannot be measured is told "Not known yet" and is measured later. New photo sizes are no longer tried.
- **The photo is the first frame.** Another one leads only if the first is blurred and the scene is the same (`Moment`). Nothing that moved is added or taken away.
- **Each step earns its place in each photo** (`Proof`): if merging or cleaning costs detail without a clear win, the photo goes on without it.
- **Cloth in dim light.** Found with a drawn cloth: merging lost two thirds of the faint threads, as each part of the picture followed grain instead of the hand, every other row was read, and good photos were thrown out as blurred. Now all parts share one movement unless one clearly moved by itself. 97% or more of the threads stay, and 72% of the colour specks go. If cleaning the light costs threads, only colour is cleaned.
- **Time.** Frames are taken within one second of the press, fewer on a slow phone. The open photo is worked on first, then the newest. Every step's time is in the phone report.
- **Deleting** hides the photo at once, stops its work and tidies up behind.
- **No Look by itself.** Looks are suggested only. "Auto Look" is a setting, off at first, and then uses gentle Looks at 35%.
- **Full** is the whole screen in its real shape, **9:16** as large as it can be, controls on top. The photo is exactly what the screen showed.
- **Find the shot** shows the phone's own framing within a second, also offline. The AI's answer takes its place if it comes in time, and never after a photo. Only the real daily limit says to try later.
- **Never tried on a real phone:** all of the above.

### Decided for build 8
- **Every photo is several.** Without the phone's own HDR a press takes 3 photos by day, 4 if the shape or zoom enlarges the picture, 5 in little light and 6 in Night; at most 3 on a hot, slow or small phone, or when each photo takes long. Photos taken by themselves are treated the same.
- **The shutter acts when the finger comes down.** The first photo is shown at once and the finished one fades in over it.
- **Merging** (`Merge`): every part of the picture looks for its own way, as people move differently from the room. A part that fits nowhere stays as in the first photo, so nobody appears twice. Blurred photos are left out. Which one leads: see build 9.
- **Bright skies and dark places:** with more than 1% white, one photo two stops darker brings the bright parts back where both agree. In dark scenes with fast enough light one gets a stop more. Only on phones that let apps set the light by hand; the others lift shadows from the merged photo, and less where grain is left.
- **Grain goes before sharpening** (`Clean`): measured between the photos, by size and brightness, then taken out by our own arithmetic: colour specks strongly, brightness gently, calm places more than hair, leaves and letters. Only real edges are sharpened.
- **Enlarged shapes** are cleaned more. A photo is saved smaller (71% or 50%, never under 2,400 pixels long) when the larger size holds nothing but leftover grain.
- **Safe if closed:** all photos of a press are on disk before work starts. Unfinished ones, and saves that were cut off, go on at the next start. After two failed tries the photo stays as the camera gave it.
- **No AI cleaner.** Tried on eight pretend bursts: a tiny net of our own (9,760 numbers) was as good as the arithmetic and 3 to 4 times slower. FFDNet (MIT) was about 1 dB better at night and nowhere clearly by day, with about 25 s for 12 megapixels on this computer. Neither clearly beats the arithmetic within 3 seconds, so no AI touches any photo, faces included.
- **Measured** on 8 pretend bursts in 4 shapes, against a clean picture: better than a single photo in all 32, by 0.9 to 9.7 dB; least by day with someone running, most at night. A single photo without a burst can only be cleaned gently.
- **Never tried on a real phone:** the time between the photos, darker and brighter photos, memory, heat, and real grain.

### Decided for build 7
- **Changing a Look is quick.** A photo is finished up to the Look once, and that is kept while the photo is open. A new Look or strength only looks colours up in a table and sharpens. The graphics chip draws it (`assets/look.frag`, OpenGL ES 3, Android 8 and newer). Before its first use a small pattern is drawn both ways: a chip that does not draw what the processor draws is not used. Then the processor does it, a small picture first and the sharp one after. A new tap ends the slow half of the old one.
- **The saved photo is what was on the screen.** Light and colours are decided once for each photo, always on the same small copy, and both sizes use the same steps. `scripts/check-shader.cjs` runs the app's own shader in a browser against the Kotlin code: 1 step of 255 apart at most. A saved photo made smaller is 0.6 steps from the one shown, on average.
- **50 Looks** in ten groups of five: People, Food, Nature, Night, City, Film, Warm, Cool, Vivid, Black and white. The ten old names stay, each redrawn a little. `scripts/looks.py <picture folder>` measures all 1,275 pairs, "No Look" included, on the test pictures and writes the file only if every pair is at least 3 steps (CIE Lab) apart. The closest are 3.1 apart, the middle one 6.2. Skin, grey and sky are checked as before.
- **"For this photo"** is chosen on the phone from the photo's light and colours, whether there are people, and the scan's scene and mood if there was one. It needs no internet. Looks that move skin colours lose points where people are.
- **Own Looks:** a `.cube` file with 17 to 65 points on each side is read as numbers only and kept in the app. A broken one says what is wrong, with the line. Removing one takes it out of the list; photos already finished with it keep it.
- **The phone frames too.** A scan says what is there and where. The phone tries framings of its own round it (closer, on a third, centred, with more room, the people rules) and scores them with the scan's ideas and the view itself: subject whole, large enough, well placed, little clutter beside it. The view wins unless something is clearly better; then the coach says "Your view is the best one". No idea may cut a head.
- Compared on the same stored answers for 16 good photos and 8 parts of photos cut badly on purpose, by eye, and tuned on those same pictures: the first idea changed in 5, better each time, and was the same in the rest. The numbers are small, and 14 of the 16 good photos rightly keep their view.
- **Tips are things to do:** step left, go lower, turn them to the light, wait for someone to pass. The phone itself says "Go lower, to their eyes" when it looks down steeply at people.
- **Fewer tokens:** the question is 2,600 letters instead of 4,500, without Looks or light corrections. Before: 3,020 tokens a scan on average (8 scans, 2026-12-27). After: about 2,550, an estimate until the new Worker is live. A smaller picture saved nothing.
- **The same view is not scanned again** for three minutes, unless the wish, a tap or the number of faces changed. What is compared is 196 brightness values, in memory only. Of 43 pictures 40 were known again after a small shake, and no turned or other view was taken for the same.
- **No live Looks in the viewfinder yet.** The live picture is drawn by Android itself. A Look on it needs every frame to go through our own drawing, which could not be tried for frames lost, HDR or Night without a phone.
- Goal: under 50 ms from tap to picture. The debug display and "Copy phone report" show the last time and what drew it. **Never measured on a real phone.**

### Decided at stage 1
- **Face finder:** YuNet, a tiny open model (212 KB, BSD-3), run by our own code. Google's ML Kit was dropped because it brings a part that uploads usage data. The phone's own face finder gives no eyes and no direction and can't be tried on stored pictures, so it only shows its count in the debug display, to compare.
- **Without a scan:** in Photo, a ghost frame appears after half a second if a clearly better framing exists. The cross on the picture sends it away until the people or the view change. "Find the shot" stays one tap away.
- **Faces far away** mean the view matters: "Family and view" first, "Closer" as the other idea. If they already stand well no frame appears, only a "Closer" button.
- **Auto shutter:** see build 5.
- **Open eyes** are judged against the same face a moment ago. After 4 s it stops waiting: dark glasses must not block the photo.
- **Light:** only faces in shadow with bright surroundings are lifted, by at most 1.7 EV. Nobody is brightened for having dark skin.
- **Hints in this order:** someone cut off, tilted, horizon through heads, faces too dark.
- **A failed scan** with people in view falls back to the phone's own framing, and says why.
- **Private AI only** is how it is, without a switch: no service that may learn from pictures is on. A picture counts as having people when in doubt.
- **Steady** for photos appears only if the lens itself can move. Most cheap phones have none.

### Done before
1. Foundation and first look. 2. Viewfinder and coach. 3. The Worker, and the real coach in the app with saved photos.
