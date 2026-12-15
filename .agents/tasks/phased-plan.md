# Folio phased fix plan

Work directly on `main` in `c:/Projects/Hackathon/Folio` (no worktree). One phase at a time: implement, then QA, then commit (`fix(phaseN): ...`), then move on. Never push mid-phase. Issue numbers (#N) refer to the consolidated list. Line references come from the audits in `.agents/tasks/audit-full-*.md`, so re-read the current code before editing.

## Standard QA commands (used by every phase)
- Web: `cd Frontend; npx tsc --noEmit -p tsconfig.app.json; npm run lint; npm run build`. Expect 0 type errors and 0 lint errors, and the build must pass.
- Backend: `cd Backend; .\venv\Scripts\python.exe -c "import app.main"`. It must import cleanly. Also check that the changed modules compile with `.\venv\Scripts\python.exe -m py_compile <files>`. If the env allows it, run the smoke server with `.\venv\Scripts\python.exe -m uvicorn app.main:app --port 8001` and confirm `GET /api/status` returns 200, then stop it.
- Mobile: no tsc exists until Phase 8. Until then, run `cd Mobile; npx expo export --platform android --output-dir $env:TEMP\folio-export` as a bundling check (delete the output afterwards). If that can't run, review carefully by reading and state it in the QA notes.
- Device or browser behaviour can't be run by the agent. Record each manual check as "needs manual verification" with the steps.

---

## Phase 1: Mobile scroll loop and WebView mounting (#1, #9, #10, #18)

1. **Throttle scroll posting** (#1). File: `Mobile/src/components/mobile/MobileMarkdown.tsx` (the injected page script's scroll listener).
   - Symptom: every scroll event is posted to RN.
   - Fix: in the page script, coalesce with a trailing timer (~150 ms, plus one final post on idle). Post only if `|y - lastPosted| > 4`.
   - QA: read the script and confirm there is a single timer path. Bundling check passes.
2. **Remove `initialScrollY` from HTML memo deps** (#1). File: same.
   - Fix: build the HTML with `useMemo(..., [content, isDark])`. Keep `initialScrollY` in a ref. In `onLoadEnd`, call `webviewRef.current.injectJavaScript(\`window.scrollTo(0, ${Number(y)||0}); true;\`)`. Remove `initialScrollY` from the `React.memo` comparator.
   - QA: changing the scroll store value does not change `source`.
3. **Scroll store write cost** (#1). File: `Mobile/src/store/scrollStore.ts`.
   - Fix: skip `set` when the new value equals the old one (or is within 4 px of it).
4. **Mount carousel only when open** (#1, #9). File: `Mobile/src/components/NoteStackViewer.tsx`.
   - Fix: render the carousel/`NoteCard` list only when `isOpen` (and keep it mounted during the close animation, then unmount). `NoteCard` reads its scroll once via `useScrollStore.getState().positions[id]` on mount, with no subscription. Cards use a lightweight preview (`content_preview` or the first ~2 KB of text with data URIs stripped) rather than a full `MobileMarkdown`. If you keep a WebView, use it for the centred card only. Hoist the inline `useAnimatedStyle` into the component body (Low #23).
   - QA: with the switcher closed, the tree has exactly one WebView. Manual: reading a long note shows no jitter, and the switcher still opens and animates.
5. **Memoize notes list and stop parsing MMKV in render** (#9). File: `Mobile/app/note/[fileId].tsx`.
   - Fix: keep a `Map` ref of parsed note content. Fill it in `loadNote` and lazily in an effect when `openNoteIds` changes. Build `notes` with `useMemo([openNoteIds, allFiles, currentFile, content])`, using `currentFile` as a fallback when the id isn't in `allFiles` (this partly addresses #7). Wrap the callbacks in `useCallback`.
   - QA: there are no `cache.get` calls inside JSX or render bodies.
6. **Offline fallback for card content** (#10). Files: `[fileId].tsx`, `Mobile/src/lib/cache.ts` (existing `getOfflineFallback`).
   - Fix: display uses `getOfflineFallback`. The TTL `get` is used only to decide whether to refetch.
7. **Zustand selectors and loadNote key** (#18). Files: `[fileId].tsx`, `NoteStackViewer.tsx`, `Mobile/app/_layout.tsx`, `Mobile/app/(tabs)/index.tsx`, and other screens that use `useThemeStore()`/`useAuthStore()` destructuring.
   - Fix: switch to `useStore(s => s.x)` selectors. In `loadNote`, change the deps from `session` to `userId = useAuthStore(s => s.user?.id)` and read the token via `getState()`.
   - QA: a token refresh doesn't re-run `loadNote`. Manual: leaving the app for longer than an hour doesn't reload the note.

Phase 1 QA: bundling check, then manual device check (scroll smoothness, switcher, note switching, offline open). Commit message: `fix(mobile): break scroll reload loop and lazy-mount note stack`.

---

## Phase 2: Backend blocking and latency (#2, #3, #14, #30)

1. **Threadpool routes** (#2). Files: `Backend/app/api/chat.py` (`chat_with_assistant`), `Backend/app/api/library.py` (attachment upload, ~214-256), `Backend/app/api/auth.py` (signup).
   - Fix: change `async def` to `def`, and `await file.read()` to `file.file.read(MAX+1)`. Keep the sync Gemini and Supabase calls (they now run in the threadpool). Don't switch to `client.aio`; the `def` route is simpler and consistent with `upload.py`.
   - QA: the import check passes. A manual concurrency check confirms that `GET /api/status` answers while a chat request is in flight.
2. **Size limits and decompression bombs** (#30). Files: `library.py`, `chat.py`.
   - Fix: reuse `MAX_UPLOAD_BYTES` from `upload.py` (import it, or move it to `app/utils/limits.py`). Add `MAX_ATTACHMENT_BYTES = 20 MB` and `MAX_CHAT_IMAGE_BYTES = 10 MB`. Return 413 when a limit is exceeded. In `chat.py`, set `Image.MAX_IMAGE_PIXELS = 40_000_000`, then call `Image.open` followed by `.verify()`, and catch `DecompressionBombError` → 400. Cap decoded text attachments at 50k chars. Validate the attachment extension against an allowlist (images, pdf, text/code, docx/pptx).
   - QA: py_compile. Manual: upload more than 20 MB → 413.
3. **Local JWT verification and user cache** (#3). File: `Backend/app/api/library.py` `get_current_user_id`. It may move to `app/utils/auth_deps.py` and be re-exported.
   - Fix: if the env var `SUPABASE_JWT_SECRET` is set, call `jwt.decode(token, secret, algorithms=["HS256"], audience="authenticated")` with PyJWT. Check first whether `jwt` is already in the venv (`python -c "import jwt"`). If it isn't, **stop and ask**, because `requirements.txt` is human-gated. Take the email and sub from the claims. Map them to a user id via a module-level dict cache `{email: (user_id, expires)}` with a 300 s TTL, protected by a `threading.Lock`. If the secret is unset, fall back to the current `supabase.auth.get_user`, still using the cache keyed by a token hash with a TTL of min(300 s, token exp). Invalid or expired token → 401. Document `SUPABASE_JWT_SECRET` in the README or `.env.example`; don't edit `.env`.
   - QA: import check. Manual: an authenticated request works with and without the secret, and a tampered token returns 401.
4. **Trim chat context** (#14). Files: `chat.py`, `Backend/app/services/ai_pipeline.py`.
   - Fix: add `strip_data_uris(md)` in `ai_pipeline.py`, which replaces `!\[...\]\(data:...\)` and `<img src="data:...">` with `[image]`. Cap the document at `CHAT_DOC_CHAR_LIMIT = 60_000`. Pass the document via `GenerateContentConfig(system_instruction=...)` instead of as fake history turn 1. Send only the last `CHAT_HISTORY_TURNS = 20` messages. Stored history no longer contains the document; when loading an old session, filter out a leading document turn if one is present. Keep the single JSON blob storage; rows are out of scope.
   - QA: py_compile. Manual: a multi-turn chat on an image-heavy note still answers correctly about the note.

Phase 2 QA: backend import check plus a uvicorn smoke start, then web build (unchanged). Commit message: `fix(backend): unblock event loop, local JWT auth, upload limits, trimmed chat context`.

---

## Phase 3: Payloads and images (#4, #5, #11)

1. **PUT returns a summary** (#5). File: `Backend/app/api/library.py` `update_file` → `response_model=FileSummaryResponse` (from `app/models/pydantic_schemas.py`). Clients: `Frontend/src/lib/api.ts` `updateFile` and `Mobile/src/lib/api.ts` `updateFile`. Check that no caller reads `markdown_content` from the PUT result (StudyScreen save handler, mobile rename). Callers keep their local buffer.
   - QA: web build. The save then reload flow keeps content (manual).
2. **Extract base64 images to storage** (#4). New helper `Backend/app/services/image_extraction.py`: `extract_inline_images(db, user_id, file_id, markdown) -> str`.
   - Fix: regex for `data:image/(png|jpe?g|gif|webp|svg\+xml);base64,...` inside `![]()` and `<img src>`. Decode each image, enforce the 10 MB limit, and upload it to the existing attachments bucket at `attachments/{user_id}/{file_id}/{uuid}.{ext}` using the same code path as the attachment upload route (factor that into a shared function). Create an `Attachment` row and replace the URI with the public URL. Call it in `upload.py` after markdown is produced (for .md uploads) and in `update_file` when `markdown_content` is present. On a storage failure, keep the data URI and log it, so content is never lost. Existing data-URI notes are not migrated and still render.
   - QA: py_compile. Manual: upload an .md with an embedded image → the stored markdown contains an https URL, and the image renders on web and mobile.
3. **Web stops caching bodies in localStorage** (#11). Files: `Frontend/src/pages/StudyScreen.tsx` load effect and `Frontend/src/lib/cache.ts`.
   - Fix: cache `study_file_<id>` without `markdown_content`; keep metadata only. Content always comes from the network, and the in-memory tab state acts as the session cache. Add a one-time cleanup that removes old `study_file_*` keys whose value is larger than 100 KB. Don't add IndexedDB, since that would mean a new dependency in a human-gated `package.json`.
   - QA: web build. Manual: DevTools localStorage shows no large entries.
4. **Image styling and lazy load** (#4). Files: `Frontend/src/components/StudyMarkdown.tsx` (`img` component: `loading="lazy" decoding="async"`, `max-width:100%; height:auto`) and the `MobileMarkdown.tsx` page CSS (`img{max-width:100%;height:auto}`, with `loading="lazy"` set via the marked renderer). Keep the existing `transformUrl` allowing `data:image`.
   - QA: web build and mobile bundling check.

Phase 3 commit message: `perf: move inline images to storage, slim save payload, stop caching note bodies`.

---

## Phase 4: Broken features (#6, #7, #8, #17, plus Android prompt, folder delete, CARD_W)

1. **Mobile chat** (#6). File: `Mobile/src/components/mobile/ChatBottomSheet.tsx` `handleSend`.
   - Fix: replace the stream reader with `const d = await res.json()`, then `text = d.message`. Keep `sessionId` state, keyed per fileId, and send `session_id` in the form. Replace `ScrollView` index keys with stable ids (Low #28).
   - Manual QA: a reply appears, and the second message has context.
2. **`/files` pagination** (#7). Backend: `library.py` `get_all_files(limit: int = Query(100, le=500), offset: int = 0)`, ordered by `updated_at desc, id`. Fix the docstring. Clients: add `fetchAllFiles()` to `Mobile/src/lib/api.ts` and `Frontend/src/lib/api.ts`, which loops pages until a short page arrives. Use it in mobile `[fileId].tsx`, Home search, `FilePickerModal`, and the web Home or wherever the full list is used.
   - QA: web build, mobile bundling check, backend import check.
3. **Real mobile upload** (#8). File: `Mobile/app/(tabs)/library/index.tsx` `handleUpload` → `await api.uploadFile(result.assets[0])`, with an error alert and a refresh of the list and cache.
4. **Multipart headers** (#17). File: `Mobile/src/lib/api.ts` (`uploadAttachment`, `uploadFile`, `sendMessage`). Remove the manual `Content-Type`, and make sure `apiFetch` doesn't add a JSON content type when the body is `FormData`. Remove the dead `!res.ok` branches.
5. **Android folder create.** File: `library/index.tsx` `handleCreateFolder`. Replace `Alert.prompt` with a small `Modal` plus `TextInput`, defined in the same file or as a new `Mobile/src/components/mobile/PromptModal.tsx`.
6. **Folder delete handler.** File: `Mobile/app/(tabs)/library/[folderId].tsx` `handleDeleteFolder`/trash handler. Implement a confirm, then `api.deleteFile` (or the matching API), then remove the item and invalidate `folder_files_*`, `all_files` and `home_data` (#16 mobile). Remove the nested `GestureHandlerRootView` (Low #26).
7. **CARD_W import.** File: `[fileId].tsx`. Remove the `CARD_W` import and unused imports.

Phase 4 QA: all three standard checks. Manual: chat, upload, create and delete folders on Android, and a library with more than 20 files. Commit message: `fix: mobile chat, real upload, files pagination, multipart`.

---

## Phase 5: Security (#15, #16, #31)

1. **Folder ownership** (#15). File: `library.py` `update_file`. If `folder_id` is in the payload and not null, query `Folder` by id and user_id. If there's no match, return 404 "Folder not found".
2. **Invite code fails closed** (#16). File: `Backend/app/api/auth.py`. Read `INVITE_CODE = os.environ.get("INVITE_CODE")`. If it's unset, return 503 "Signup disabled". Compare with `hmac.compare_digest`. Replace `detail=str(e)` with a generic "Signup failed", and log the exception.
3. **CORS** (#31). File: `Backend/app/main.py`. `ALLOWED_ORIGINS` env var, comma-separated, defaulting to `http://localhost:5173,http://localhost:4173`. Pass `allow_origins=list`. Document the variable. Leave `create_all` as is and note in the plan that Alembic is out of scope.
   - Gap: production web origins are unknown. The user must set `ALLOWED_ORIGINS` before deploying. Flag this in the commit summary. Mobile isn't affected (it's not a browser).

QA: backend import check, plus manual checks: a foreign `folder_id` → 404, signup without the env var → 503, and a preflight from a non-allowed origin is rejected. Commit message: `fix(backend): folder ownership, fail-closed invite, explicit CORS`.

---

## Phase 6: Web render performance (#12, #13, #29)

1. **Isolate editor and preview** (#12). New `Frontend/src/components/NoteEditorPane.tsx`, which owns its local `markdown` state, the textarea, `useDeferredValue(markdown)` for the preview, and the word count. Signal dirty and changed content to StudyScreen through `onChange` refs, debounced, rather than as per-keystroke parent state. StudyScreen holds a `markdownRef` for save. Move `handleImageUpload` insert logic here as well (and fix #24 here: functional `setMarkdown`, unique placeholder id).
   - QA: tsc, lint, build. Manual: typing in a large note no longer re-renders the tabs or chat (check with React DevTools highlight).
2. **StudyMarkdown constants** (#12). File: `Frontend/src/components/StudyMarkdown.tsx`. Hoist `remarkPlugins` and `components` to module scope (`urlTransform` too). Wrap the component in `React.memo`. Remove `transition-all` from `<article>`. Memoize `convertHtmlImages(content)` with `useMemo`.
3. **Memoized ChatBubble and chat input** (#29). New `Frontend/src/components/ChatBubble.tsx` (`React.memo`, hoisted plugins, key by message id). Move the chat input `message` state into a small `ChatInput.tsx` child.
4. **Word count** (#29). Inside NoteEditorPane, use `useMemo` on the deferred value, with data URIs stripped before splitting.
5. **Route splitting** (#13). File: `Frontend/src/App.tsx`. Use `React.lazy` for every page and wrap the routes in `<Suspense fallback={...}>`.
   - QA: `npm run build` produces multiple chunks, and the main chunk is under 500 kB (no warning).

Commit message: `perf(web): isolate editor state, memoize markdown and chat, split routes`.

---

## Phase 7: Remaining races and medium logic (#19 to #28, #32 to #34)

1. **#19 note-switch race.** `[fileId].tsx` `loadNote`: request-id ref (or AbortController passed to `apiFetch`). Reset `content`/`fileData` when `fileId` changes.
2. **#20 keepalive.** `Mobile/src/lib/api.ts` `startServerKeepalive` returns a stop function. In `_layout.tsx`, start it only when `userId` exists. Stop it on `AppState` background and on sign-out, and resume when the app is active. Ping `/api/status` (unauthenticated).
3. **#21 mock data and home cache.** Remove the mock attachments in `[fileId].tsx` and the placeholders in `AttachmentPicker` (show an empty state instead). In `Mobile/app/(tabs)/index.tsx` `loadData`, restore `cached.folders/files` on a cache hit, and use the shared `cache.ts` MMKV instance (Low #29).
4. **#22 PDF to file.** `Mobile/src/components/mobile/AttachmentEdgeTab.tsx`: use `ReactNativeBlobUtil.config({ fileCache: true, path: cacheDir/attachment-<id>.pdf })`, reusing the file if it exists. Add a cancelled flag in the effect. Read `savedPage` once into a ref.
   - Check that `react-native-blob-util` is already in `Mobile/package.json`. If it isn't, use `expo-file-system` `downloadAsync` if present. Otherwise **ask** before adding a dependency.
4b. **#23 notifications.** `Mobile/src/lib/notifications.ts`: give the scheduled study reminders an identifier prefix and cancel only those (iterate `getAllScheduledNotificationsAsync`, filter by prefix). Run this once per day, not every launch (store the last-scheduled date in MMKV).
5. **#24 web image upload binding.** If not already done in Phase 6: capture the fileId and skip the update when it no longer matches `fileIdRef.current`.
6. **#25 Library race.** `Frontend/src/pages/LibraryScreen.tsx`: move the fetch into the effect keyed on the active folder id, with an AbortController. Use `useSearchParams` for `?folder=`, functional `setState` for deletes, and an error state.
7. **#26 upload ids.** `Frontend/src/pages/UploadScreen.tsx`: give each staged file `id: crypto.randomUUID()` and match status on the id.
8. **#27 save conflict.** Backend `update_file` accepts an optional `expected_updated_at` in the payload schema (`FileUpdate` in `pydantic_schemas.py`). If it differs from the DB value, return 409. The web save sends `fileData.updated_at`. On 409, show a "Note changed on server: reload or overwrite" prompt (overwrite resends without the field). The PUT summary response supplies the new `updated_at`. In the load effect, when the buffer is dirty, update the baseline revision and show a notice. Mobile doesn't edit content, so it's unchanged.
9. **#28 attachment delete and rename.** StudyScreen attachments: `await api.deleteAttachment`, roll back and show the error on failure. Add an `isSubmitting` ref guard on rename (blur+Enter) for attachments and `saveFileName` (Low #14). Use `key={att.id}`.
10. **#32 pagination and batch deletes.** `library.py`: add `limit/offset` (default 200) and an optional `file_id` filter to `/facts`. Add `limit/offset` to `/folders/{id}/files`, `/files/unassigned` and `/chat/history`. Clients don't need changes if the defaults cover current use, but update web KnowledgeBase to pass `limit=500`. For deletes, collect storage paths and make one `storage.remove([...])` call. Use bulk `query(...).filter(...in_(...)).delete(synchronize_session=False)`, and log storage failures with `logger.warning` instead of `pass`.
11. **#33 stuck processing.** `main.py` startup event: mark files with `status == "processing"` and `updated_at` older than 15 min as `"failed: interrupted"`. Re-extracting facts on edit is out of scope; document it.
12. **#34 chat file_id.** `chat.py`: if `file_id` is provided and isn't found for the user, return 404.

QA: all standard checks. Manual: fast folder switching on web, same-name uploads, a two-tab conflict (409 prompt), and mobile fast note switching. Commit message: `fix: races, conflict detection, pagination, stuck processing`. If the phase is too large to QA in one go, split the commits into 7a (mobile 1-4b), 7b (web 5-9) and 7c (backend 10-12). QA each part, then commit.

---

## Phase 8: Low-priority cleanup

1. **KnowledgeBase null-safety.** `Frontend/src/pages/KnowledgeBaseScreen.tsx`: `(f.concept ?? "").toLowerCase()` and the same for `description`.
2. **Surface API errors.** Web `Home.tsx` (also `Promise.all` for folders and files) and `StudyChatsScreen.tsx`: add an error state with a retry, styled like the existing empty states.
3. **Stable keys.** Remaining `key={i}` in chat bubbles and attachments on web, plus mobile lists. Use ids.
4. **Dead code.**
   - Backend: for each module listed in audit backend #21 (`api/generate.py`, `api/generation.py`, `projects`, `hierarchy`, `study`, `revision`, `settings`, `status` routers, `services/revision_engine.py`, `revision_service.py`, `utils/parser.py`, `services/parsers.py`, `pdf_service.py`, `generation_engine.py`, `capability_mapper.py`, `gemini_service.py`, `llm_service.py`, `job_service.py`, `embeddings_service.py`, `study_assistant_service.py`), run `grep_search` for imports from live code (`main.py`, `library`, `upload`, `auth`, `chat`, `ai_pipeline`, `document_parser` and their imports). Delete only the modules nothing live imports.
   - Web: `components/Sidebar.tsx`, `MarkdownRenderer.tsx`, `SettingsModal.tsx`, `CustomSelect.tsx`, unused `components/ui/*`, `hooks/useZoom.ts`, `hooks/useWorkspaceSettings.ts`, and `SAMPLE_MARKDOWN`. Same import check before deleting.
   - This is a multi-file deletion: list the files in the QA notes. git keeps them recoverable.
5. **Bundle WebView libraries.** `MobileMarkdown.tsx`: replace the CDN `<script>`/`<link>` tags with pinned local copies. Put the minified marked (pinned version, e.g. 12.0.2), KaTeX, hljs and CSS as string modules under `Mobile/src/assets/webview/*.ts`, generated by a small script `Mobile/scripts/build-webview-assets.mjs` from `node_modules` or downloaded once, and inline them. If the size is unacceptable, at minimum pin the CDN versions (`marked@12.0.2`) and record this in the plan. Choice: pin the versions and inline marked plus the hljs core (small). Keep KaTeX on a pinned CDN with a graceful fallback, because the KaTeX fonts make inlining heavy.
6. **Mobile TypeScript.** `Mobile/package.json`: add `typescript` (exact version matching the Expo SDK's expected `~5.x`, pinned) as a devDependency and a `"typecheck": "tsc --noEmit"` script. Mobile `package.json` isn't in AGENTS.md's gated list (only `frontend/package.json` is), but mention the change. Run `npm install`, then `npm run typecheck`, and fix the errors it reveals in the files touched in phases 1, 4 and 7. Leave unrelated pre-existing errors listed if there are too many.
7. Also: the AuthGuard subscription handle (web Low #17, mobile #11). Keep the unsubscribe handle in `authStore.initialize` on both web and mobile.

QA: all standard checks, plus `npm run typecheck` in Mobile. Commit message: `chore: low-priority cleanup, dead code removal, mobile typecheck`.

---

## Notes and assumptions
- AGENTS.md says "the developer commits". The user explicitly asked for commits after each passing phase, so per-phase commits are authorised. Push only at the end, if the user asks.
- Human-gated files: `Frontend/package.json` and `Backend/requirements.txt`. Phase 2 (PyJWT) is the only likely gated change. Ask if PyJWT is missing from the venv.
- Deployed environment variables (`SUPABASE_JWT_SECRET`, `ALLOWED_ORIGINS`, `INVITE_CODE`) must be set by the user. Every new variable needs a safe default or fallback, except `INVITE_CODE`, which fails closed by design.
