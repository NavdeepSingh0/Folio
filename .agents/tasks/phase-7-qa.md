# Phase 7 QA (re-run after the PDF-cancel fix): races, conflict detection, pagination, stuck processing (#19 to #28, #32 to #34)

Scope: the uncommitted Phase 7 changes on top of `92e4210`, including the fix for the earlier blocking finding in `AttachmentEdgeTab.tsx`. Backend: `api/chat.py`, `api/library.py`, `main.py`, `models/pydantic_schemas.py`. Web: `api.ts`, `KnowledgeBaseScreen.tsx`, `LibraryScreen.tsx`, `StudyScreen.tsx`, `UploadScreen.tsx`. Mobile: `_layout.tsx`, `index.tsx`, `note/[fileId].tsx`, `src/api.ts`, `src/cache.ts`, `AttachmentEdgeTab.tsx`, `services/notifications.ts`.

## Results

| Check | Result | Details |
|---|---|---|
| `import app.main` (Backend venv) | PASS (env caveat) | Prints `IMPORT_OK` with google-genai 2.10.0 (the venv copy). Caveat: `python-dotenv` (pinned at 1.0.1 in `requirements.txt`) is missing from the venv, so the bare `venv\Scripts\python -c "import app.main"` fails with `ModuleNotFoundError: dotenv`. It only passes when the user site-packages are on `sys.path`. Those must be **appended**, because putting them first through `PYTHONPATH` shadows the venv's google-genai with an old 0.8.0 copy that has no `types.UserContent`, and chat then crashes. This setup problem existed before Phase 7; the fix is `pip install -r requirements.txt` in the venv. |
| Backend test suite | N/A | There is no suite. The existing `test_*.py` files are ad-hoc LLM/parser scripts and weren't run. |
| Backend targeted checks (temporary TestClient harness, in-memory SQLite via `StaticPool`, `get_db`/`get_current_user_id` overridden, `chat._generate`, `extract_inline_images` and `supabase` mocked) | PASS (53/53) | Breakdown below. |
| Web `tsc --noEmit -p tsconfig.app.json` | PASS | Exit 0. |
| Web `oxlint src` | PASS | Exit 0. 0 errors and 31 warnings, all old unused-var or unused-import warnings. None are in Phase 7 logic. |
| Web `vite build --outDir %TEMP%\folio-p7r-dist` | PASS | Exit 0. `index-*.js` is 442.36 kB (unchanged), StudyScreen 203.24 kB, LibraryScreen 15.91 kB. |
| Mobile `tsc --noEmit` (local `node_modules/typescript`) | PASS (no new errors) | Exit 2 with 9 errors, the same pre-existing set as in Phase 4 and the first Phase 7 run: the `global.css` side-effect import, Skeleton `width` overloads (`index.tsx`, `library/index.tsx`, `note/[fileId].tsx`), FlashList `estimatedItemSize`, and four expo-notifications typings. None are in `AttachmentEdgeTab.tsx`, `_layout.tsx` or `src/api.ts`. |
| Mobile lint | N/A | There is no lint script or ESLint config in `Mobile/`. |
| Fix for earlier blocker: PDF cancel cleanup (#22) | PASS (static) | The cleanup is now `if (task) { try { task.cancel(); } catch {} }`, with no `.catch` chained on the `undefined` return. The `cancelled` flag still guards every state setter. Failed or cancelled downloads unlink the cached path. HTTP 400 and above unlinks and errors. The saved page is read once per attachment through a ref. |
| Targeted: note-switch abort (#19) | PASS (static) | `loadIdRef` request id, with `isStale()` checked after the await in the success path, in `catch` and in `finally`. A reset effect, declared before the load effect, clears content, fileData, attachments, the active attachment and the edge tab on `fileId` change. The mock attachments are gone from both the offline fallback and `AttachmentPicker`. A request id is used instead of an AbortController, which the plan allows. |
| Targeted: keepalive gated on auth (#20) | PASS (static) | The module-level `startServerKeepalive()` call was removed. `_layout.tsx` starts it only when `userId` is set and `AppState` is `active`. It stops on background, on sign-out (effect cleanup when `userId` changes) and on unmount, and restarts on `active`. It pings `${BASE_URL}/status` with plain `fetch` and no token; `GET /api/status` exists in `main.py` and is unauthenticated. The function is idempotent and returns a stop function. |
| Targeted: save conflict (#27) | PASS | It uses a SHA-256 `content_hash` / `expected_hash` instead of `updated_at`, because `files` has no `updated_at` column. That deviation is documented in the code. All 9 backend conflict cases pass (below). On the web, `apiFetch` attaches `status` to thrown errors. `handleSave` branches on 409, and `window.confirm` offers overwrite (resent without the hash) or cancel. The new hash from the PUT updates `fileData` and the cache, so repeated saves don't conflict with themselves. The `id`, `content` and `fileData` being saved are captured before the await. |
| Targeted: attachment delete rollback (#28) | PASS (static) | Optimistic `filter`, then `await api.deleteAttachment`. `apiFetch` throws on any non-2xx, so a failed delete restores the item (deduplicated by id) and shows "Couldn't delete attachment". The rename and `saveFileName` submit guards are still in place, and the item renders with `key={f.id}`. |
| Other web items (#24, #25, #26) | PASS (static, unchanged since the first run) | Editor image upload is bound to the captured id. The Library fetch is keyed on `useSearchParams` `?folder=`, with AbortController, functional deletes and an error and Retry state. Staged uploads use `crypto.randomUUID()` ids. |
| Other mobile items (#21, #23) | PASS (static, unchanged since the first run) | A home cache hit restores folders and files through the shared `storage`. Reminders use `study-reminder-` identifiers and only those are cancelled, topped up once per day through the MMKV `notifications.lastScheduled` value. |

### Backend harness breakdown (53/53)
- `/facts` (13): returns only the user's facts, newest first. `limit=2`, `limit=2&offset=4` and offset past the end (`[]`) are correct. `file_id` filters, a foreign `file_id` returns `[]`, and `limit=1000` is accepted. `limit=0`, `limit=1001`, `offset=-1` and `limit=abc` each return 422.
- List endpoints (12): `/folders/{id}/files` returns the right default order, slices correctly with limit/offset, returns `[]` for a foreign folder, has no `markdown_content` in summaries, and rejects `limit=501` with 422. `/files/unassigned` returns the right default order and limit/offset slice, and rejects `limit=0` with 422. `/chat/history` is scoped to the user, newest first, slices with limit/offset, and rejects `limit=501` with 422. `/files?limit=3` is correct.
- Chat `file_id` (7): a foreign `file_id` returns 404, and so does a missing one; the model is never called for either. An own `file_id` returns 200, as does a request with no `file_id`. An existing session whose context file was later deleted returns 200. A foreign `session_id` returns 404.
- Save conflict (9): GET returns `content_hash` = sha256(body). PUT with a matching hash returns 200 with the new hash and no body. PUT with a stale hash returns 409 and leaves the content unchanged. PUT with no hash, or with `expected_hash: null`, returns 200. A rename-only PUT returns 200. PUT on a foreign file returns 404, not 409.
- Stuck processing (4): a file stuck for 30 minutes becomes `failed: interrupted`, while one at 2 minutes is untouched. The user-scoped sweep leaves other users' files alone; the global (startup) sweep catches them.
- Bulk delete (8): deleting a file makes one `storage.remove` call with all 3 paths, and the file, attachments and facts are removed. Deleting a foreign file returns 404. Deleting a folder with `keep_notes=false` returns 200 even when storage raises, and the failure is logged once through `logger.warning`. Its files, facts and attachments are gone, and other users' data is untouched.

## Findings

No blocking issues. The earlier blocker, the PDF cancel cleanup throwing a TypeError, is fixed.

Minor issues, none of which block the commit:
1. The stuck-processing sweep keys on `created_at` and runs an `UPDATE` on every file list and file GET, and `status` has no index. An upload that legitimately runs past 15 minutes would be marked failed. This is documented in the code.
2. The web conflict check is skipped if the buffer is dirtied before the first load with no cached hash. This is unlikely.
3. After 409 → Cancel, the "Note changed on server: reload or overwrite" status stays up with no timeout, and the Edit/Preview toggle still leaves edit mode. The buffer is kept.
4. PDF cache edge case: if the app is killed mid-download, a partial `attachment-<id>.pdf` can survive. On the next open, `fs.exists` returns true and the partial file is reused, which shows as a PDF render error. A similar narrow window exists if the attachment is reopened immediately after a cancel, before the async unlink finishes.
5. Commit hygiene: don't stage the tracked `.pyc` files (`app/__pycache__/main`, `api/__pycache__/library`, `models/__pycache__/pydantic_schemas`) or `Frontend/tsconfig.app.tsbuildinfo`. They were already modified before QA.
6. Environment: the Backend venv is missing `python-dotenv`. See the import row above.

## Limitations
- No live backend, Postgres, Supabase or device was used. Backend behavior was checked on in-memory SQLite with storage and the LLM mocked. The sweep's timestamp comparison wasn't tested on Postgres `timestamptz`.
- Mobile coverage is tsc plus static review only. `expo export` wasn't attempted, because it failed on `lightningcss` in earlier phases. None of these were exercised at runtime: the note-switch race, the keepalive `AppState` transitions, PDF cache and cancel, or the notification top-up.
- The plan's manual checks are still outstanding: fast folder switching on web, same-name uploads, a two-tab conflict (409 prompt), and fast note switching on mobile.
- Web and mobile tsc, oxlint and vite were run directly with `node node_modules/...` in background processes that logged to temp files.

## Cleanup
Deleted the temporary harness `Backend/_qa_phase7_tmp.py`, the build output `%TEMP%\folio-p7r-dist` and the `%TEMP%\folio-p7r-*.txt` logs. Restored the three tracked `.pyc` files the QA runs rewrote (`upload`, `ai_pipeline`, `document_parser`) with `git checkout --`. The working tree now holds only the Phase 7 changes, the already-modified `.pyc` and tsbuildinfo files, and `.agents/`.

**Overall: PASS**
