# The coach's server

A Cloudflare Worker named `aicam`. It takes one small picture, asks an AI what is worth photographing, and works out the crop.

## Files
- `src/index.ts`: addresses, limits and the daily counter
- `src/scan.ts`: checks a request, in order, and writes the reply
- `src/providers.ts`: the AI services from the list, best one ready first. One try each
- `src/board.ts`: what is remembered about each service: quota, speed, trouble
- `src/people.ts`: people and taps come first, whatever the AI says
- `src/answer.ts`: the instructions for the model, and the checks on its answer
- `src/crop.ts`: from box to crop and zoom. Pure maths
- `src/mood.ts`: the words for what a picture shows and how it feels. The phone picks Looks from them
- `src/try.html`: the page at `/try`
- `wrangler.jsonc`: every setting, including model names, limits and the switch

## `POST /v1/scan?shape=0.75&front=0&photo=3024x4032`
- `shape`: finder width / height, 0.4 to 2.5
- `front`: 1 for the front camera, else 0
- `photo`: pixels the saved photo would have if taken from exactly the sent view. Auto zoom keeps about 3 megapixels of it. Without it, 2x is the most
- `lens` and `lens_photo`: a real longer lens, as the zoom it starts at (from the sent view) and its photo's pixels there, such as `lens=3&lens_photo=3024x4032`
- `most`: how far this camera zooms, from the sent view. No crop asks for more
- `zoom`: only if the user set a limit, 1 to 20. It then replaces the 3 megapixel rule. `zoom=1` keeps the view as close as it is
- `private`: 1 for "Private AI only", 0 if the user allows more services. Missing counts as 1
- `people`: 0 if the phone sees nobody, else 1. Missing counts as 1. With people, only private services are asked, whatever `private` says
- `faces`: faces found on the phone, as `x1,y1,x2,y2;...` from 0 to 1000 in the sent picture, 12 at most
- `tap`: the subject the user tapped, as `x,y` from 0 to 1000. It wins over everything
- `provider`: one service by its `id`, for `/try` only
- `think`: `none` or `low`, for `/try` only
- Headers: `content-type: image/jpeg` and `x-install-id` (16 to 64 letters, digits or dashes)
- Header `x-wish`: what the user asked for, percent-encoded UTF-8, 200 letters at most. A wish about the photo, put into the question in quotes and never among the rules. In a header because addresses are more often logged
- Body: the JPEG itself, upright, 600,000 bytes at most

The reply is always JSON with a `result`:

| `result` | Status | Also has |
|---|---|---|
| `found`, `already_good` | 200 | `ideas`, `place`, `mood`, `provider`, `private`, `ms`, `left`, `test` |
| `nothing_found` | 200 | `tip`, `provider`, `private`, `ms`, `left`, `test` |
| `slow_down` | 429 | `again`: too many in a minute |
| `limit_reached` | 429 | `again`: out for this install, or for everyone |
| `switched_off` | 503 | |
| `failed` | 502 | `test` |
| `bad_request` | 400, 413, 415 | `why` |

`left` is how many scans this install has left today. Each idea has a `reason`: why it makes a good photo, or empty.

With `faces`, the first idea always holds every main face, whole. A main face is at least half as tall as the largest. If the AI has no such idea, the Worker builds one from the faces. With `tap`, the first idea is what was tapped.

`ideas` holds one to three different photos, best first. Each has `subject`, `tip` (can be empty), `tip_kind`, `box` (the subject, as shares of the picture: left, top, right, bottom), `kind`, `facing`, `crop`, `zoom`, `megapixels` (null if `photo` was not sent) and `already_good`. `result` follows the first.

`crop` is `x`, `y`, `width`, `height` as shares of the sent picture. It stays inside the picture, except with `zoom=1`, where only turning the phone is left and it may reach outside. `zoom` is relative to the sent view.

The phone tries framings of its own round each `box` and may show those instead of `crop`.

`place` is people, food, nature, city, night, home, animal or thing, and `mood` calm, cheerful, warm, cool, nostalgic or dramatic. Both can be empty. The AI is never told about Looks.

`test` is for tuning and never shown in the finder. `test.errors` lists what each AI answered when it failed, as a status and short code.

## When a service does not answer
`/try` shows the errors, and each service with "ready" or "no key" at the top. The first part is the service's `id`.

| Error | Meaning |
|---|---|
| `groq:no_key` | The running Worker has no key. See below. Shown only when that service was asked for by name |
| `groq:resting` | Out of quota, so it was not asked |
| `groq:http_401` | Groq refuses the key |
| `groq:http_400` with a code | Groq refuses the request. If the code is about the schema, set its `form` to `json` |
| `groq:http_429` | The shared free limit is used up for now |
| `groq:timeout` | No answer within its `timeoutMs` |
| `groq:cut_off`, `groq:invalid` | An answer we could not use |

**Where the key goes:** Settings, Variables and Secrets, type **Secret**, name `GROQ_API_KEY`. Not under Build: variables there exist only while the Worker is being built. A plain **Text** variable would work only because of `keep_vars`, and anyone with access to the dashboard could read it.

## Settings
Change `wrangler.jsonc` and merge. `keep_vars` keeps variables added in the dashboard, but the ones in this file win at every deploy.
- Stop scanning for everyone: `SCANNING` to `off`
- Daily scans per install: `DAILY_SCANS`
- The AI services: `PROVIDERS`

## The AI services
| Service | Trains on pictures | State |
|---|---|---|
| Groq | no | on, needs `GROQ_API_KEY` |
| Cloudflare Workers AI | no | on, needs nothing. One idea instead of three because it is slower |
| SambaNova | no | on once `SAMBANOVA_API_KEY` is set. 20 scans a day for everyone together |
| Z.ai | unknown | off, because it is not private |
| OpenRouter, Mistral, Google Gemini | see their notes | off |

Terms were read on 2026-12-23. Each entry in `wrangler.jsonc` says what was found. Read them again before changing `trains`.

**To add one:** an entry in `PROVIDERS` and its secret in the dashboard. Without the secret it is skipped quietly. Then compare it on `/try` with a picture whose answer you know, above all where its boxes sit.

**Which one is asked:** its usual time plus 1.5 seconds per step of `priority`, lowest first. One that is out of quota is left alone until it resets. One that had trouble goes last for a minute, or for an hour if its key was refused. Each gets `timeoutMs` at most and leaves time for the next, so a scan ends within `TOTAL_TIMEOUT_MS`.

**Use one account per service.** Several accounts to get round a limit break their rules.

**What the privacy rule cannot do:** the phone says whether it sees a face. Someone it misses, such as a person far away or from behind, is not known before the picture is sent. With "Private AI only" on, as it is from the start, this makes no difference.

## What was measured
On 2026-12-23, with a cabin at a known place in tall, wide and in-between pictures. Overlap is shared area over total area.
- **Padding pictures to a square** was tried and dropped. Workers AI got 85 to 90% overlap without it (4 of 4 answers) and 81% with it, and 2 of its 4 padded tries ran out of time, because a square costs a third more tokens. Groq was no better with it: 79% against 89% on the wide picture, 12% against 82% on the tall one. Few scans, but nothing spoke for padding.
- **Groq's boxes** are measured against the longer side both ways, so they are corrected. If a new model stops doing that, set its `boxes` to `each_side`.
- **Thinking stays off.** On low, a scan took about 3.4 s instead of 1.3 to 2.5 s, close to the 4 s limit, and 3,300 tokens instead of 2,300, so a third fewer scans fit in the shared free limit. The boxes were the same. It missed the same odd detail. Tried again later that day with three pictures of people: `low` ran out of its 4 s all three times, `none` answered twice in 1.6 s before the free limit was used up.

## Privacy
Nothing about a scan is stored except a count per install, under a hash of its ID, deleted at 00:00 UTC. For each AI service we keep how often it was asked, its speed and when it has quota again, and nothing about who asked. Logs hold provider, time, result and error type. Cloudflare's own invocation logs are off, because they would record addresses.

## Work on it
`npm ci`, then `npm test`: type check, build, and all tests. The tests run the built Worker in Cloudflare's runtime with made-up AI answers.
