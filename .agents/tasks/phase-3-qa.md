# Phase 3 QA (re-run 2, after the regex and orphan-cleanup fixes): payloads and images (#4, #5, #11)

Scope: the uncommitted Phase 3 diff. Backend: `api/library.py`, `api/upload.py`, new `services/image_extraction.py`. In that file the whitespace continuation in the regex now applies only when the URI is anchored after `](`, `<`, `src="` or `src='` and followed by a closer. A bare URI stops at the first non-base64 character. `store_attachment` now removes the storage object when the DB commit fails. Web: `StudyMarkdown.tsx`, `lib/cache.ts`, `pages/StudyScreen.tsx`. Mobile: `MobileMarkdown.tsx`.

## What ran
1. Backend: an AST parse of the 3 changed files, then a plain `import app.main` in `Backend/venv`. I then ran a temporary harness (`%TEMP%\folio_qa3\qa_phase3.py`, now deleted). It used FastAPI TestClient with a throwaway SQLite DB, a fake Supabase storage client, an auth override and a stubbed `extract_facts`. Uploads went to a temp dir, and nothing touched the network. I also ran the existing offline test scripts. `PYTHONDONTWRITEBYTECODE=1` was set throughout.
2. Web, in `Frontend`: `tsc --noEmit -p tsconfig.app.json`, `oxlint src`, and `vite build --outDir %TEMP%\folio_qa3_dist` (deleted afterwards). A temporary Vite SSR script (`Frontend/qa_phase3_tmp.mjs`, deleted) loaded the real `cache.ts` against a fake `localStorage`, then rendered the real `StudyMarkdown` with `react-dom/server`.
3. Mobile, in `Mobile`: `node node_modules/typescript/bin/tsc --noEmit` (TypeScript is already installed; `npx tsc` resolves to the wrong package). Mobile has no lint script.

## Results
| # | Check | Result |
|---|-------|--------|
| 1 | AST parse of `image_extraction.py`, `library.py`, `upload.py` | PASS |
| 2 | Plain `import app.main` in the venv | FAIL (environment, existed before Phase 3): `ModuleNotFoundError: dotenv`. It imports fine in the harness once the user site-packages are added and SQLite is swapped in. |
| 3 | `PUT /api/files/{id}` rename returns 200 with exactly the `FileSummaryResponse` keys, no `markdown_content`, and the DB body unchanged | PASS |
| 4 | PUT with a 600 KB body returns a summary under 1 KB, and the body is saved | PASS |
| 5 | Save with `![alt](data: "title")`, `<img alt src="data:">` and a duplicate. Result: no `data:image` left, 3 https refs, 2 uploads, 2 Attachment rows at `attachments/{uid}/{fid}/<sha32>.png` with type `image/png`, and uploaded bytes equal the decoded images. Alt, title and `<img alt>` are kept. | PASS |
| 6 | Re-saving the same buffer causes no re-upload, adds no rows, and gives the same body (dedupe) | PASS |
| 7 | Storage failure: PUT returns 200, the data URI is kept, and no Attachment row is created | PASS |
| 8 | An image over 10 MB, invalid base64 (`@@@@` and bad length `AAAAA`), `bmp` and `svg+xml` are left as-is and not uploaded | PASS |
| 9 | Markdown with no images (including the text `data:`) is unchanged; saving an empty body works | PASS |
| 10 | Legacy data-URI note: `GET /api/files/{id}` returns it unchanged, with no migration and no upload on read | PASS |
| 11 | Bare unpadded `[img1]: data:...`, a blank line, then `Note that.`, `Note that more` or `abcd efgh ijkl`: the prose is kept and the uploaded hash matches the clean image | PASS |
| 12 | `[img1]: <data:...>` is converted and the prose is kept | PASS |
| 13 | `[img1]: data:... "Title"` is converted; the title and the following prose are kept | PASS |
| 14 | Base64 wrapped over lines inside `![](...)` is extracted with the correct bytes | PASS |
| 14b | Base64 wrapped over lines inside `<img src="...">` is extracted with the correct bytes | PASS |
| 15 | **Previously FAIL.** Bare unpadded ref def followed by `Note that "quoted"`, `Note that > x` or `So here it's fine.`: the prose is kept and the hash matches the clean image | PASS |
| 15b | New probes: a bare inline URI followed by `it's (a) test`, `He said "hi" > ok` or `x) y` keeps the prose | PASS |
| 15c | Two images on one line (`![a](..) ![b](..)`) are both extracted, with 2 uploads | PASS |
| 15d | Informational: an unclosed `![x](data:...` followed by prose containing `(here)` keeps the prose and uploads the clean bytes | PASS |
| 16 | `.md` upload with an embedded image: the response and DB hold an https URL, with 1 upload and 1 row, and `extract_facts` receives the rewritten text | PASS |
| 16b | `.md` upload with no images: the body is unchanged (apart from the parser's existing trailing-newline trim) and nothing is uploaded | PASS |
| 17 | The attachment route, via the shared `store_attachment`, returns 200 with an https `public_url` and creates a row | PASS |
| 17b | The attachment route returns 500 on storage failure and adds no row | PASS |
| 17c | **New fix.** When `store_attachment`'s commit fails, it removes the uploaded object (`remove([path])`), re-raises, and leaves no row | PASS |
| 18 | Web `tsc --noEmit -p tsconfig.app.json` | PASS (exit 0) |
| 19 | Web `oxlint src` | PASS: 0 errors, 33 warnings. The only warning in a changed file is the existing unused `SAMPLE_MARKDOWN` (`StudyScreen.tsx:17`). |
| 20 | Web `vite build` | PASS (exit 0). The existing >500 kB chunk warning is still there (707 kB). |
| 21 | Web `cache.ts` load-time cleanup removes `study_file_*` entries over 100 KB, both scoped and legacy unscoped. It keeps a small `study_file_*` entry, a 200 KB `library_folders` and `theme`. | PASS (SSR) |
| 22 | Web no longer writes note bodies to localStorage: both `study_file_*` writes go through `stripBody`. Cached entries that still contain `markdown_content` are ignored on load, and the editor shows a spinner until the network body arrives. Every other `cache.set`/`localStorage.setItem` holds no bodies: tabs, home/library lists (summaries), attachments, workspace settings, theme. No caller of `api.updateFile` (web or mobile) reads the PUT response body. | PASS (grep + code review) |
| 23 | Web legacy render: `StudyMarkdown` SSR outputs `<img src="data:image/png;base64,...">` for both `![]()` and `<img>` and renders the https storage URL. Every `<img>` has `loading="lazy"` and `decoding="async"`, and `data:image/svg+xml` is still blocked. | PASS (SSR) |
| 24 | Mobile `tsc --noEmit` | PASS (no new errors). There are 11 errors, the same as the Phase 1 baseline: `_layout` 1, `index` 1, `library/index` 3, `note/[fileId]` 2, `notifications` 4. None are in `MobileMarkdown.tsx`. |
| 25 | Mobile renderer: the only change is `img.setAttribute('decoding','async')`. `SAFE_DATA_IMAGE` is unchanged, so legacy data URIs still pass. | PASS (static review) |
| 26 | Existing backend scripts | Stale and unrelated to Phase 3, unchanged from Phase 2: `test_parser.py` fails with `ImportError: TopicConcept`, `benchmark/test_renderer.py` fails with `No module named app.services.renderer`, and `benchmark/test_schema.py` fails a pydantic `comparison_table` check. The live-LLM scripts were not run, and there is no pytest suite. |

## Observations (not blocking)
- After a save, the web buffer keeps its data URIs, because PUT returns a summary. Later saves of a legacy note in the same session re-send the full base64. The server dedupes these (check 6), so there is no duplicate storage, only repeated payload size.

## Limitations
- `Backend/venv` lacks `python-dotenv` and `supabase`, so the harness added the user site-packages. `database.py` passes Postgres-only `connect_args`, so the harness patched `create_engine` for SQLite. A real `import app.main` runs `create_all` against the live DB, so it can't run offline. All of this predates Phase 3.
- Supabase was faked. Real uploads and public URL formats were not exercised.
- Mobile bundling and the WebView script were not run; the `lightningcss` native binary issue from Phase 1 still applies. Mobile is covered by static review and tsc only.
- Not verified: images rendering in a real browser or on a device, the DevTools localStorage view in a live session, and the save-then-reload flow in the live app.

Cleanup: the temp harness, SQLite DB, upload temp dir, SSR script and `%TEMP%\folio_qa3_dist` are deleted. `git status` matches the state before QA (only the Phase 3 changes and `.agents/`).

## Overall: PASS
Check 15, the previous blocker, now passes, along with the new bare-context probes. The orphan-cleanup fix is verified, and all web and mobile checks pass. The only failures left are environment issues and stale scripts that existed before Phase 3.
