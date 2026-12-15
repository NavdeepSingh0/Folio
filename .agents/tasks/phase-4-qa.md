# Phase 4 QA (re-run after fix): broken features (backend + mobile)

Scope: the uncommitted working tree on `main` (HEAD `d3bd5fa`). 10 files changed: `Backend/app/api/library.py`, `Frontend/src/api.ts`, `Frontend/src/pages/Home.tsx`, and 7 Mobile files.

## Result: PASS

The previous blocker is fixed. `/files` used to order by the non-existent `File.updated_at`. It now orders by `created_at desc, id desc`, both of which exist on the model. Web `Home.tsx` and mobile `MobileSidebar` now call `getAllFiles(6)` instead of paging through everything.

## What ran

| Check | Result | Details |
|---|---|---|
| Backend `python -c "import app.main"` (venv) | PASS | Imports cleanly. The only output is the existing pydantic `ArbitraryTypeWarning`. |
| Backend `py_compile app/api/library.py` | PASS | |
| Backend `/api/files` pagination (TestClient, in-memory SQLite via `StaticPool`, overrides for `get_db` and `get_current_user_id`; 250 files for user 1, ids 101–110 sharing one `created_at`, 1 file for user 2) | PASS (17/17) | Default returns 200 with 100 rows, newest first (250, 249, 248…). `limit=100` at offsets 0/100/200/300 returns pages of 100/100/50/0. The 50-row short page is what ends `fetchAllFiles`. Pages have no duplicates or gaps (exactly ids 1–250). User 2's file never appears. Rows with the same timestamp come back ordered by id desc (110→101). `limit=6` returns the 6 newest. `limit=500` returns all 250. `limit=0`, `limit=501`, `offset=-1` and `limit=abc` each return 422. The response is `FileSummaryResponse`, with no `markdown_content`. |
| Backend tests | N/A | There is no test suite. `test_generation.py`, `test_openrouter.py` and `test_parser.py` are ad-hoc scripts that call external LLM APIs, so they were not run. |
| Mobile `tsc --noEmit` (local `node_modules/typescript` 6.0.3, strict `expo/tsconfig.base`) | PASS (no new errors) | 9 errors in the working tree vs 11 at a HEAD baseline (temp git worktree). Phase 4 removed 2: `CARD_W` not exported in `[fileId].tsx`, and the implicit-any `name` from `Alert.prompt` in `library/index.tsx`. The other 9 predate this phase and none are on changed lines: the `global.css` side-effect import, the Skeleton `width` overload in `index.tsx`/`library/index.tsx`/`[fileId].tsx`, FlashList `estimatedItemSize`, and expo-notifications types. |
| Mobile lint | N/A | Mobile has no lint script or ESLint config. |
| Web `tsc --noEmit -p tsconfig.app.json` | PASS | 0 errors. The brief said to skip web, but `Frontend/src/api.ts` and `Home.tsx` do change in this phase, so I ran a quick typecheck. Web lint and build were not re-run this time. They passed on the previous run, and the only web change since then is `getAllFiles()` → `getAllFiles(6)`. |

## Targeted checks (static review)

- **Chat parses `res.json()` and keeps `session_id`: PASS.** In `Mobile/src/api.ts`, `sendMessage` returns `.then(res => res.json())`. In `ChatBottomSheet.handleSend`, the code reads `d.message` and `d.session_id`, which match the backend `chat.py` return `{"session_id", "message"}`. The session is stored in `sessionByFile[fileId]` and passed as the third argument. `sendMessage` then appends it as the `session_id` form field, which matches `session_id: Optional[int] = Form(None)`. Messages now use stable ids from a ref counter instead of index keys.
- **Multipart without a manual Content-Type: PASS.** `uploadAttachment`, `uploadFile` and `sendMessage` pass a `FormData` body and no `headers`. `apiFetch` only spreads `options.headers` (undefined here) plus `Authorization`. It never adds a Content-Type, so RN fetch generates `multipart/form-data; boundary=…`. JSON routes still set `application/json` explicitly. The `!res.ok` branches were removed as redundant, because `apiFetch` already throws on non-OK responses.
- **Real upload: PASS.** In `library/index.tsx`, `handleUpload` calls `api.uploadFile(result.assets[0])`. The form field is `file`, matching `upload.py`'s `File(...)`, and the part includes `uri`/`name`/`mimeType`. On failure it shows an alert. On success it invalidates `library_folders`, `home_data` and `all_files`, then reloads.
- **Folder create on Android: PASS.** The iOS-only `Alert.prompt` is replaced with a cross-platform `Modal` plus `TextInput`. Create is disabled for empty names, and the API call is wrapped in try/catch.
- **Folder-screen note delete: PASS.** The trash button calls `handleDeleteFile(file)`, which confirms, calls `api.deleteFile`, updates state and cache with a functional `setFiles`, and invalidates the dependent caches. The nested `GestureHandlerRootView` is removed, and the root layout still provides one.
- **`CARD_W` and unused imports in `[fileId].tsx`: PASS.**

## Non-blocking observations

- Mobile Home (`Mobile/app/index.tsx`) still calls `fetchAllFiles()` but only uses `files.slice(0, 6)`. With N files that is ⌈N/100⌉ sequential requests where `getAllFiles(6)` would do; web Home and `MobileSidebar` already made this change. It is cheap to fix, and correctness is fine as it stands.
- `FileSummaryResponse` requires `original_filename`/`file_size` as `str`. Rows with NULLs would 500 the list. This predates the phase, and `upload.py` always sets both, so it is not a real risk for normal data.
- The mobile upload picker allows `.doc`, which the backend rejects with a 400. The 400 does show as an alert. This predates the phase.
- The chat UI history is shared across files while backend sessions are per file. Minor, and outside #6's scope.

## Limitations

- No live backend or Supabase was used. Note that `import app.main` runs `create_all` against the configured `DATABASE_URL`, which does not alter existing tables. The `/files` checks used an in-memory SQLite DB with overridden DB and auth dependencies.
- Mobile bundling (`expo export`) was not attempted. In earlier phases it failed in this environment on a `lightningcss` native module issue. Mobile coverage is tsc plus static review only.
- Manual on-device checks still needed: a chat reply, then a follow-up that keeps context; a real `.md`/`.pdf` upload; creating and deleting a folder on Android; deleting a note from the folder screen; a library with more than 100 files in the note reader.

## Cleanup

I deleted the temp harness script, the tsc output and the temp git worktree (I removed its `node_modules` junction first, and the real `Mobile/node_modules` is intact). The worktree list was pruned. A tracked `__pycache__/library.cpython-313.pyc` rewritten by the Python run was restored with `git checkout --`. The working tree contains only the Phase 4 changes plus `.agents/`.

**Overall: PASS**
