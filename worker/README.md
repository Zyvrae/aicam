# The coach's server

A Cloudflare Worker named `aicam`. It takes one small picture, asks an AI what is worth photographing, and works out the crop.

## Files
- `src/index.ts`: addresses, limits and the daily counter
- `src/scan.ts`: checks a request, in order, and writes the reply
- `src/providers.ts`: Groq, then Workers AI. One try each
- `src/answer.ts`: the instructions for the model, and the checks on its answer
- `src/crop.ts`: from box to crop. Pure maths
- `src/try.html`: the page at `/try`
- `wrangler.jsonc`: every setting, including model names, limits and the switch

## `POST /v1/scan?shape=0.75&zoom=2&front=0`
- `shape`: finder width / height, 0.4 to 2.5
- `zoom`: how much closer the camera can still go from this view, 1 to 20
- `front`: 1 for the front camera, else 0
- Headers: `content-type: image/jpeg` and `x-install-id` (16 to 64 letters, digits or dashes)
- Body: the JPEG itself, upright, 600,000 bytes at most

The reply is always JSON with a `result`:

| `result` | Status | Also has |
|---|---|---|
| `found`, `already_good` | 200 | `subject`, `tip`, `crop`, `zoom`, `provider`, `ms`, `test` |
| `nothing_found` | 200 | `tip`, `provider`, `ms` |
| `slow_down` | 429 | `again`: too many in a minute |
| `limit_reached` | 429 | `again`: out for this install, or for everyone |
| `switched_off` | 503 | |
| `failed` | 502 | |
| `bad_request` | 400, 413, 415 | `why` |

`crop` is `x`, `y`, `width`, `height` as shares of the sent picture, and may reach a little outside it. `zoom` is relative to the sent view. `tip` can be empty. `test` is for tuning and is never shown in the finder.

## Settings
Change `wrangler.jsonc` and merge. Changes made to variables in the dashboard are replaced at the next deploy.
- Stop scanning for everyone: `SCANNING` to `off`
- Daily scans per install: `DAILY_SCANS`

The only secret is `GROQ_API_KEY`, set in the dashboard. Without it, Workers AI answers alone.

## Privacy
Nothing about a scan is stored except a count per install, under a hash of its ID, deleted at 00:00 UTC. Logs hold provider, time, result and error type. Cloudflare's own invocation logs are off, because they would record addresses.

## Work on it
`npm ci`, then `npm test`: type check, build, and all tests. The tests run the built Worker in Cloudflare's runtime with made-up AI answers.
