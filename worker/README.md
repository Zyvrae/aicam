# The coach's server

A Cloudflare Worker named `aicam`. It takes one small picture, asks an AI what is worth photographing, and works out the crop.

## Files
- `src/index.ts`: addresses, limits and the daily counter
- `src/scan.ts`: checks a request, in order, and writes the reply
- `src/providers.ts`: Groq, then Workers AI. One try each
- `src/answer.ts`: the instructions for the model, and the checks on its answer
- `src/crop.ts`: from box to crop and zoom. Pure maths
- `src/look.ts`: the ten Looks, and the bounds on the automatic one
- `src/try.html`: the page at `/try`
- `wrangler.jsonc`: every setting, including model names, limits and the switch

## `POST /v1/scan?shape=0.75&front=0&photo=3024x4032`
- `shape`: finder width / height, 0.4 to 2.5
- `front`: 1 for the front camera, else 0
- `photo`: pixels the saved photo would have if taken from exactly the sent view. Auto zoom keeps about 3 megapixels of it. Without it, 2x is the most
- `lens` and `lens_photo`: a real longer lens, as the zoom it starts at (from the sent view) and its photo's pixels there, such as `lens=3&lens_photo=3024x4032`
- `most`: how far this camera zooms, from the sent view. No crop asks for more
- `zoom`: only if the user set a limit, 1 to 20. It then replaces the 3 megapixel rule. `zoom=1` keeps the view as close as it is
- `think`: `none` or `low`, for `/try` only
- Headers: `content-type: image/jpeg` and `x-install-id` (16 to 64 letters, digits or dashes)
- Body: the JPEG itself, upright, 600,000 bytes at most

The reply is always JSON with a `result`:

| `result` | Status | Also has |
|---|---|---|
| `found`, `already_good` | 200 | `ideas`, `look`, `strength`, `adjust`, `provider`, `ms`, `test` |
| `nothing_found` | 200 | `tip`, `provider`, `ms`, `test` |
| `slow_down` | 429 | `again`: too many in a minute |
| `limit_reached` | 429 | `again`: out for this install, or for everyone |
| `switched_off` | 503 | |
| `failed` | 502 | `test` |
| `bad_request` | 400, 413, 415 | `why` |

`ideas` holds one to three different photos, best first. Each has `subject`, `tip` (can be empty), `tip_kind`, `crop`, `zoom`, `megapixels` (null if `photo` was not sent) and `already_good`. `result` follows the first.

`crop` is `x`, `y`, `width`, `height` as shares of the sent picture. It stays inside the picture, except with `zoom=1`, where only turning the phone is left and it may reach outside. `zoom` is relative to the sent view.

`look` is one of our ten names or `none`, `strength` 0 to 100, and `adjust` holds exposure, contrast, highlights, shadows, warmth and saturation, -30 to 30. The app draws them.

`test` is for tuning and never shown in the finder. `test.errors` lists what each AI answered when it failed, as a status and short code.

## When Groq does not answer
`/try` shows the errors, and "Groq key: found" or "missing" at the top.

| Error | Meaning |
|---|---|
| `groq:no_key` | The running Worker has no key. See below |
| `groq:http_401` | Groq refuses the key |
| `groq:http_400` with a code | Groq refuses the request. If the code is about the schema, set `GROQ_FORMAT` to `json` |
| `groq:http_429` | The shared free limit is used up for now |
| `groq:timeout` | No answer within `GROQ_TIMEOUT_MS` |
| `groq:cut_off`, `groq:invalid` | An answer we could not use |

**Where the key goes:** Settings, Variables and Secrets, type **Secret**, name `GROQ_API_KEY`. Not under Build: variables there exist only while the Worker is being built. A plain **Text** variable would work only because of `keep_vars`, and anyone with access to the dashboard could read it.

## Settings
Change `wrangler.jsonc` and merge. `keep_vars` keeps variables added in the dashboard, but the ones in this file win at every deploy.
- Stop scanning for everyone: `SCANNING` to `off`
- Daily scans per install: `DAILY_SCANS`
- What Groq's boxes are measured against: `GROQ_BOXES`
- How long Groq's model thinks first: `GROQ_THINKING`

The only secret is `GROQ_API_KEY`. Without it, Workers AI answers alone, with one idea instead of three because it is slower.

## What was measured
On 2026-12-23, with a cabin at a known place in tall, wide and in-between pictures. Overlap is shared area over total area.
- **Padding pictures to a square** was tried and dropped. Workers AI got 85 to 90% overlap without it (4 of 4 answers) and 81% with it, and 2 of its 4 padded tries ran out of time, because a square costs a third more tokens. Groq was no better with it: 79% against 89% on the wide picture, 12% against 82% on the tall one. Few scans, but nothing spoke for padding.
- **Groq's boxes** are measured against the longer side both ways, so they are corrected. If a new model stops doing that, set `GROQ_BOXES` to `each_side`.
- **Thinking stays off.** On low, a scan took about 3.4 s instead of 1.3 to 2.5 s, close to the 4 s limit, and 3,300 tokens instead of 2,300, so a third fewer scans fit in the shared free limit. The boxes were the same. It missed the same odd detail.

## Privacy
Nothing about a scan is stored except a count per install, under a hash of its ID, deleted at 00:00 UTC. Logs hold provider, time, result and error type. Cloudflare's own invocation logs are off, because they would record addresses.

## Work on it
`npm ci`, then `npm test`: type check, build, and all tests. The tests run the built Worker in Cloudflare's runtime with made-up AI answers.
