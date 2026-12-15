# Folio Frontend + Mobile: code-level audit

Scope: `Folio/Frontend/src` (React 19 + Vite 8 + Tailwind v4) and `Folio/Mobile` (Expo SDK 56 / expo-router / NativeWind). Read-only review. Nothing in the repo was modified.

## Summary

The web frontend is not the app described in `AGENTS.md`. `AGENTS.md` and `CONTEXT-LOG.md` describe StudyForge: a local Ollama tool with a processing timeline, revision workspace, IDE tabs with drag reorder, and an explorer of collections, units and chapters. The live `Frontend/src` is a different product called "Folio". It is a Supabase-authenticated notes library with folders, files, attachments and a Gemini chat. Its 8 routed pages talk only to the `library`, `upload`, `auth` and `chat` routes.

The StudyForge UI survives only as dead code:
- `slice/old_Workspace.tsx` (427 lines)
- the unrouted `components/Sidebar.tsx`, `MarkdownRenderer.tsx`, `SettingsModal.tsx` and `CustomSelect.tsx`
- `hooks/useZoom.ts` and `hooks/useWorkspaceSettings.ts`
- `components/ui/*`, which only the dead Sidebar imports

Most items in the brief (job polling, streaming, mermaid, flashcards, autosave vs. regeneration) therefore don't exist in the shipped web code. I audited what does ship.

The most serious problems:

1. **The Study Assistant and Study Chats are broken against this repo's backend.** `Backend/app/main.py` only mounts `library`, `upload` and `auth`, so `POST /api/chat` and `GET /api/chat/history` return 404.
2. **Even with the router mounted, chat has no memory.** The client never sends `session_id`, so every message opens a new session and re-sends the whole document.
3. **Switching tabs in `StudyScreen` can write one note's content into another note.** There is no stale-response guard and no dirty-state check.
4. **There is no logout on web. On mobile, "Log Out" doesn't sign out.**
5. **Mobile "Upload" is fake.** It waits 1 s and reports success without calling the API.
6. **Mobile renders note Markdown as unsanitized HTML in a WebView**, with a `</script>` breakout.

Build status (verified):

| Check | Result |
|---|---|
| Frontend `tsc --noEmit -p tsconfig.app.json` | passes, 0 errors |
| Frontend `vite build` (output sent to a temp dir, since deleted) | passes. One 705 kB JS chunk (201 kB gzip) with a >500 kB warning |
| Frontend `oxlint` | 0 errors, 33 warnings: unused vars/imports, one `exhaustive-deps` in `LibraryScreen.tsx:28` |
| Mobile `tsc --noEmit` | **fails, 10 errors** (listed in M-9) |

Legend: **[V]** = I traced this in code (and in build output where noted). **[I]** = inferred, not run in a browser or device.

---

## High

### H-1 Chat endpoints aren't mounted, so the assistant and Chats page always fail [V]
- `Backend/app/main.py:27-29` includes only `library_router`, `upload_router` and `auth_router`. `app/api/chat.py` defines `/api/chat`, `/api/chat/context` and `/api/chat/history`, but it is never included.
- The callers are `Frontend/src/pages/StudyScreen.tsx:667` and `:692` (`api.sendMessage`) and `StudyChatsScreen.tsx` (`api.getChatHistory`).
- **What happens:** every question shows "Sorry, I encountered an error." The Chats page always shows "No chat history found", because the 404 is caught and only logged.
- Caveat: the deployed Render backend (`folio-g049.onrender.com`) may run different code. I could not check that.
- **Fix:** add `app.include_router(chat_router)` in `main.py`. Show the error message the API returns in the UI instead of a generic string.

### H-2 Chat is stateless: every message is a new session that re-sends the whole document [V]
- `StudyScreen.tsx:667` and `:692` call `api.sendMessage(text, fileId, undefined, attachments)`. `session_id` is always `undefined`.
- The backend (`chat.py:38-70`) creates a new `ChatSession` and injects the full `markdown_content` whenever `session_id` is missing. It returns `session_id`, but the client ignores it.
- **What happens:**
  - Follow-up questions like "explain that more simply" have no context.
  - Each message adds a row to Study Chats.
  - Every turn pays the token cost of the whole document.
- `chatHistory` (`StudyScreen.tsx:49`) is also not reset when `fileId` changes, so note B's panel shows note A's conversation.
- **Fix:** keep `sessionId` in state keyed by `fileId`. Send it on later calls and reset it when the file changes:
  ```ts
  const [sessionByFile, setSessionByFile] = useState<Record<string, number>>({});
  const res = await api.sendMessage(text, Number(fileId), sessionByFile[fileId], attachments);
  setSessionByFile(s => ({ ...s, [fileId]: res.session_id }));
  ```

### H-3 Stale fetch plus no dirty check: switching tabs loses edits or saves the wrong content [V]
- `StudyScreen.tsx:126-169`: the load effect calls `api.getFile(fileId).then(data => { setMarkdown(...); ... })`. It has no cancellation flag, AbortController or `fileId` comparison.
- Tab clicks (`navigate('/study?file=…')`) keep the same component mounted and only change `fileId`.
- **Scenario A (wrong content saved):**
  1. Open note A. Its request is slow on a Render cold start.
  2. Click tab B. B is served from cache.
  3. A's response lands and overwrites `markdown` with A's text while the URL says B.
  4. The user presses Ctrl+Enter or "Preview". `api.updateFile(B, { markdown_content: A })` (`:310`, `:388`) silently overwrites B.
- **Scenario B (lost edits):** edit A, then click tab B. There is no prompt and no autosave. `setMarkdown(cached B)` throws away A's unsaved edits. `isEditing` also stays `true` across files.
- **Scenario C (edits overwritten by background revalidation):** start typing right after a cache hit. The background revalidation lands and replaces what you typed.
- **Fix:**
  - Guard the effect with `let cancelled = false; … return () => { cancelled = true }`, or use an AbortController passed through `apiFetch`.
  - Track `isDirty = markdown !== fileData.markdown_content`. Confirm before navigation, or keep a per-tab draft map: `drafts[fileId]`.
  - Never let revalidation overwrite a dirty buffer.
  - Pull the save logic into one `handleSave()`. Today it is duplicated at `:307-325` and `:381-402`.

### H-4 Web has no logout, and the cache is never cleared or scoped by user [V]
- `authStore.signOut` is defined (`Frontend/src/store/authStore.ts:25`) but never called. No UI calls it.
- `lib/cache.ts` writes full note bodies to `localStorage` under `folio_study_file_<id>`, plus folder and file lists. Keys are not scoped by user, and `cache.clear()` is never called.
- **What happens:**
  - On a shared machine, the next person who signs in sees the previous user's cached library and note contents before revalidation runs.
  - Notes the user can no longer reach stay readable in `localStorage` indefinitely.
  - Large notes can exceed the ~5 MB quota. `cache.set` then just logs a warning.
- **Fix:**
  - Add a Sign out action that calls `signOut()`, then `cache.clear()`, then `navigate('/auth')`.
  - Prefix cache keys with `user.id`.
  - Store note bodies in IndexedDB, or don't persist them at all.

### H-5 Mobile "Log Out" doesn't sign out [V]
- `Mobile/app/settings/index.tsx:20-29`: the confirm action is `router.replace('/')`. It never calls `supabase.auth.signOut()` or `useAuthStore().signOut()`, and it doesn't clear the MMKV cache.
- **What happens:** the user believes they're logged out, but the session token and cached notes stay on the device.
- **Fix:** `onPress: async () => { await useAuthStore.getState().signOut(); cache.invalidate(); router.replace('/auth'); }`.

### H-6 Mobile upload is a mock that reports success [V]
- `Mobile/app/library/index.tsx:102-120`: after the document picker, it runs `await new Promise(r => setTimeout(r, 1000))` and then `Alert.alert('Upload Successful', …)`. `api.uploadFile` exists in `src/api.ts` but is never called.
- **What happens:** the user picks a PDF, sees "Upload Successful", and the file never reaches the server.
- **Fix:** call `api.uploadFile(result.assets[0])`, and show the server's error on failure.

### H-7 Mobile note renderer: unsanitized HTML plus script-tag breakout in the WebView [V]
- `Mobile/src/components/mobile/MobileMarkdown.tsx:128`: `const rawMarkdown = ${JSON.stringify(content)};` is placed inside an inline `<script>`. `JSON.stringify` does not escape `</script>`. A note containing `</script><script>…</script>` closes the tag and runs arbitrary JS.
- Line 131 then runs `innerHTML = marked.parse(rawMarkdown)` with no sanitizer. `marked` passes raw HTML through, so `<img src=x onerror=…>` in a note also runs.
- The WebView uses `originWhitelist={['*']}` and has `window.ReactNativeWebView.postMessage` available.
- Note content comes from extracted PDF/MD text, so a crafted upload is enough to trigger it.
- The web frontend is safe here. `react-markdown` has no `rehype-raw` and there is no `dangerouslySetInnerHTML` anywhere in `Frontend/src`.
- **Fix:**
  - Pass content via `injectedJavaScriptBeforeContentLoaded` / `postMessage`, or escape `<` as `\u003c` in the embedded JSON.
  - Sanitize the `marked` output with DOMPurify.
  - Restrict `originWhitelist`.

### H-8 Mobile chat shows raw JSON or "No response." [V for parsing; I for which one]
- `Mobile/src/components/mobile/ChatBottomSheet.tsx:98-108` reads `response.body.getReader()` and treats the bytes as the reply text.
- The backend returns JSON: `{"session_id":…, "message":"…"}`.
- **What happens:** if RN's fetch exposes a stream, the bubble shows the raw JSON string. RN's default fetch normally has no `response.body` stream [I], in which case it always shows "No response.".
- It is also stateless (no `session_id`, same as H-2), it creates `new TextDecoder()` per chunk without `{stream:true}`, and H-1 applies too.
- **Fix:** `const { message, session_id } = await res.json();`. Have `api.sendMessage` return parsed JSON, as the web client does.

---

## Medium

### M-1 API layer: one client per app, but bypassed and inconsistent [V]
- `Frontend/src/api.ts` is a reasonable single client (`apiFetch` adds a bearer token and parses `detail`). Problems:
  - **Inconsistent base-URL fallbacks:**
    - `api.ts:1` falls back to `http://localhost:8000/api`.
    - `pages/AuthScreen.tsx:7` falls back to `https://folio-g049.onrender.com/api`.
    - `Frontend/.env` defines no `VITE_API_URL`.
    - In dev, invite signup therefore goes to production while everything else goes to localhost.
    - Dead `Sidebar.tsx:126` hardcodes `http://localhost:8000/api/study/search`.
  - **Bypassed client:** `AuthScreen.tsx:39-49` uses raw `fetch` and calls `res.json()` before checking `res.ok`. A non-JSON 502 from Render throws "Unexpected token…".
  - **Redundant check:** `uploadAttachment` (`api.ts:44-47`) re-checks `!res.ok` after `apiFetch` has already thrown on it.
  - **No AbortSignal support:** `apiFetch(url, options)` forwards `options`, but nothing ever passes a `signal`.
  - **No 401 handling:** an expired or invalid token shows up as generic failures. There is no redirect to `/auth`.
  - **No types:** every response is `any` (`useState<any[]>` in Home, Library and KnowledgeBase, `fileData: any` in StudyScreen). Backend schemas such as `FileResponse`, `FileSummaryResponse`, `FolderResponse` and `AttachmentResponse` in `Backend/app/models/pydantic_schemas.py` are not mirrored. IDs are typed `string` in the client but are `int` on the server, which leads to M-6.
- **Fix:**
  - Use one `src/lib/api.ts` with typed functions: `fetchJson<T>(path, { signal })`.
  - Add a `types/api.ts` hand-mirrored from the pydantic models, or generated from FastAPI's `/openapi.json` with `openapi-typescript`.
  - Route `AuthScreen` through the same client.
  - On 401, call `signOut()` and redirect.
- Mobile `src/api.ts` is a near-verbatim copy with different fallbacks and a different `sendMessage` return type (raw `Response`). That copy is how H-8 crept in. Share one typed client module, or at least one types file.

### M-2 Library: Cancel and the Check button both create a folder, and Check creates it twice [V]
- `LibraryScreen.tsx:280`: the new-folder input has `onBlur={submitNewFolder}`.
- Clicking **Cancel (X)** (`:268`) blurs the input first, so `submitNewFolder` runs and the folder is created anyway.
- Clicking **Check** blurs first (POST #1). Then the click fires `submitNewFolder` again (POST #2). `setIsCreatingFolder(false)` only runs after the `await`, so the second call still sees a non-empty name. Result: two folders.
- The same blur-plus-Enter double-submit pattern appears in:
  - the StudyScreen tab rename (`:244-246`)
  - the attachment rename (`:539-566`, two copies of the same async logic)
  - the dead Sidebar
- **Fix:** submit only from Enter or the button. On blur, cancel, or guard with an `isSubmitting` ref. Use `onMouseDown={e => e.preventDefault()}` on the Cancel button.

### M-3 Library: deep link traps the user in a folder; empty folders hide the way back [V]
- `LibraryScreen.tsx:40-48`: `loadData` re-reads `?folder=` from `window.location.search` whenever `activeFolder` is null. The URL is never updated.
- After arriving from Home (`/library?folder=3`), clicking "View Unassigned" sets `activeFolder=null`. The effect re-runs `loadData`, which finds `?folder=3` again and re-selects it. The user can't get back to unassigned files.
- `:382`: the entire files section (including the "View Unassigned" button) only renders when `files.length > 0`. Opening an empty folder leaves no way back except a full navigation. The "All files have been assigned" message at `:397` is unreachable.
- Fast folder switching also races, because responses aren't checked against the current `activeFolder`.
- **Fix:** make the URL the source of truth: `const [params, setParams] = useSearchParams(); const folderId = params.get('folder');`. Fetch in an effect keyed on `folderId` with a cancel guard. Always render the section header.

### M-4 Library: folder color classes come from the server and never exist in the CSS [V, checked in build output]
- `LibraryScreen.tsx:353` renders `className={… ${folder.color}}`. The server default is `"bg-slate-500/10 text-slate-600"` (`Backend/app/models/schema.py:24`).
- Tailwind v4 only generates classes it finds in source. The built CSS contains neither `bg-slate-500` nor `text-slate-600`, so folder icons render unstyled.
- **Fix:** store a color token such as `"slate"` and map it client-side (`const FOLDER_COLORS = { slate: 'bg-slate-500/10 text-slate-600', … }`), or add an `@source inline(...)` safelist.

### M-5 Pins are tracked by folder name, not id [V]
- `LibraryScreen.tsx:290` and `:174`: `pinnedFolders: string[]` holds names. Two folders called "Math" pin or unpin together. A rename has to patch the names list by hand.
- **Fix:** derive pins: `const pinned = folders.filter(f => f.is_pinned)`. Don't keep a parallel state.

### M-6 Library counts drift because number/string ids are compared with `===` [V]
- `moveToFolder` (`:200`) and `handleDrop` (`:211`) compare `f.id === folderId`.
  - In `moveToFolder`, `folderId` comes from `<select>.value`, a string, while `f.id` is a number. The target's `notes_count` never increments.
  - In `handleDrop`, `folderId` is `folder.id` (a number), so the target's count does update.
- Neither decrements the source folder when moving out of an active folder. Dropping a file onto its own folder removes it from the list and increments the count.
- `confirmDeleteFile` (`:91`) doesn't decrement counts, and doesn't remove the deleted file from the StudyScreen `folio_open_tabs` list or the cache. A stale tab then 404s.
- **Fix:** after a mutation, refetch the folders, or normalize ids with `String(id)` everywhere.

### M-7 Upload screen: no processing feedback, no link to the result, name-keyed status [V]
- `UploadScreen.tsx:41-43`: the status update matches on `f.name === nf.name`, so two files with the same name flip together.
- Rows can be removed (`:97`) while they upload.
- After "complete", there is no link to `/study?file=<id>`, even though the API returns the new file. `navigate` is declared and unused.
- Errors are swallowed to an icon with no message.
- The 50 MB limit and formats are advertised (`:79`) but not enforced. There is no `accept` attribute.
- The backend marks files `status="processing"` and updates it in a background task. Nothing polls it, and Home shows the raw `status` string, which can be `"failed: <exception text>"`.
- **Fix:** key rows by a generated id. Store the returned `id`. Show "Open" on completion. Add `accept=".pdf,.md,.txt,.png,.jpg"` and a size check. Poll `GET /files/{id}` until `status` settles, with `clearInterval` on unmount.

### M-8 StudyScreen is a 690-line god component [V]
- One component owns:
  - the tab bar
  - the toolbar
  - the editor and preview
  - the "split view"
  - the attachments drawer, including preview, rename, delete and upload
  - chat, including attachments and send
  - zoom
- It has 25+ `useState` hooks.
- Every keystroke in the textarea re-renders the whole tree, including the chat list (which runs a fresh `ReactMarkdown` for every message) and the attachment grid. The preview itself is debounced (`:60-64`) and memoized (`StudyMarkdown` is `memo`), which is good.
- The send logic is copy-pasted (`:654-676` and `:680-702`), as is the save logic (H-3).
- "Split View" (`:410-432`) is a stub. The second pane always says "No secondary file selected".
- **Fix:**
  - Extract `<EditorTabs>`, `<NoteToolbar>`, `<NoteEditor>`, `<AttachmentsPanel>` and `<StudyChatPanel>`.
  - Move file-loading into a `useNote(fileId)` hook, and the chat into `useChatSession(fileId)`.
  - Use one `handleSend` and one `handleSave`.
  - Hide or remove Split View until it works.

### M-9 Mobile: TypeScript fails, mock data shown as real, and other logic issues [V]
- **`tsc --noEmit` fails with 10 errors:**
  - `app/_layout.tsx:1`: missing `global.css` declaration.
  - `app/index.tsx:19`, `library/index.tsx:16` and `note/[fileId].tsx:24`: `SkeletonBlock` `width: string|number` vs. `DimensionValue`.
  - `library/index.tsx:132`: implicit `any`.
  - `library/index.tsx:211`: `estimatedItemSize` was removed in FlashList v2.
  - `note/[fileId].tsx:17`: `CARD_W` is not a named export.
  - `services/notifications.ts:7`: needs `shouldShowBanner`/`shouldShowList`.
  - `services/notifications.ts:85`, `:92` and `:112`: trigger `type:'date'` should be `SchedulableTriggerInputTypes.DATE`.
- **Fake attachments shown as real:** `note/[fileId].tsx:152-157` injects fake attachments (`study_guide.pdf`, `reference.pdf`) when offline. `:293-296` shows `Syllabus.pdf` and `diagram.png` whenever a note has no attachments.
- **Same stale-response race as H-3:** `note/[fileId].tsx:89-161`, `loadNote` on `router.setParams({fileId})`.
- **Scroll position:** `initialScrollY` (`:60`) is captured once via `useRef`, so switching notes in place reuses the first note's scroll [I].
- **Render cost:** `:190` runs `cache.get(\`note_${id}\`)`, a synchronous MMKV read plus `JSON.parse` of the full note, for every open note on every render.
- **Keep-alive pings:** `src/api.ts:23-29` `startServerKeepalive()` runs at module load, before auth. It pings an authed endpoint every 10 min, so it returns 403 until login and then makes a real DB query.
- **Exam reminders wiped:** `services/notifications.ts:54` calls `cancelAllScheduledNotificationsAsync()` on every launch, which also deletes any reminders made by `scheduleExamReminder`.
- **CDN dependencies:** `MobileMarkdown.tsx` loads marked, KaTeX, highlight.js and github-markdown-css from CDNs. `marked` is unpinned (`cdn.jsdelivr.net/npm/marked/marked.min.js`), so a major release can break rendering. Reading needs network access, which conflicts with the "offline fallback" cache. `CONTEXT-LOG.md` already lists bundling these assets as the next step.

---

## Low

- **L-1 Dead code [V].** Nothing imports:
  - `components/Sidebar.tsx`, `MarkdownRenderer.tsx`, `SettingsModal.tsx` and `CustomSelect.tsx`
  - `components/ui/*` (only imported by the dead Sidebar)
  - `hooks/useZoom.ts` and `hooks/useWorkspaceSettings.ts`
  - `src/App.css` (Vite template `.counter` styles)
  - `assets/react.svg`, `assets/vite.svg` and `assets/hero.png`
  - `api.highlightToAsk`
  - `SAMPLE_MARKDOWN` (`StudyScreen.tsx:13`)

  `SettingsModal` and `CustomSelect` reference CSS vars that don't exist (`--color-text-primary`, `--radius-base`). `README.md` is the Vite template. Delete these, or move them to an archive with `slice/old_Workspace.tsx`.
- **L-2 Placeholder UI presented as real [V].**
  - Home search (`Home.tsx:10`, `searchQuery` is never used).
  - Home calendar hardcodes "July 2026", 31 days and a 2-day offset, and the `<`/`>` buttons do nothing.
  - "Recently Opened" is actually "recently created" (`getAllFiles().slice(0,6)`, and the server already caps it at 20). Its two requests run one after the other, so a folders failure also blanks recents. Use `Promise.allSettled`.
  - Study Chats search does nothing, and clicking a chat runs `alert("…Phase 7!")`.
  - Knowledge Base cards have a dead ExternalLink button.
  - `SettingsScreen.tsx` is entirely static: nothing persists, the theme buttons don't work (the theme toggle lives in AppLayout), the model list says "Gemini 1.5", and "Delete Account" does nothing.

  Either wire these up or label them "coming soon" so users don't trust them.
- **L-3 Fragile filters and keys [V].**
  - `KnowledgeBaseScreen.tsx:18-21` calls `f.concept.toLowerCase()` with no null guard.
  - Index keys: `key={i}` on attachments (`StudyScreen.tsx:524`) and upload rows (`UploadScreen.tsx:84`). Deleting an item reuses component state.
  - Word count `markdown.split(/\s+/).length` (`:339`) counts leading or trailing whitespace as a word. Use `.trim().split(/\s+/).filter(Boolean).length`.
- **L-4 Fire-and-forget mutations [V].**
  - Attachment delete (`StudyScreen.tsx:525`) removes the card optimistically without awaiting or handling the error. A failed delete leaves a ghost and an unhandled promise rejection.
  - The code-preview fetch (`:116`) has no abort, so quickly switching previews can show the previous file's text.
  - `alert()` is used for validation (`LibraryScreen.tsx:107`).
- **L-5 Panels [I].** `react-resizable-panels` panels are added and removed conditionally (`StudyScreen.tsx:346`, `:460`) without `id`/`order` props, which the library needs for stable layouts. Sizes also aren't persisted with `autoSaveId`, even though "panel widths persist" was a slice goal.
- **L-6 Auth init [V/I].** `authStore.initialize` subscribes with `onAuthStateChange` and never unsubscribes. Under StrictMode in dev, it can run twice before `initialized` flips, which registers two listeners.
- **L-7 Theme [V/I].**
  - Dark mode is applied in `AppLayout`'s `useEffect` (`:16-23`), so first paint and `/auth` can flash light. Set the class in `index.html` with an inline script.
  - `github-markdown-css` (imported in `StudyScreen.tsx`) ships `prefers-color-scheme` media queries (2 found in the built CSS). Rendered notes therefore follow the OS theme for any property not overridden in `index.css`, while the app follows its own toggle [I]. Import `github-markdown-light.css` and `github-markdown-dark.css` scoped under `.dark`, or switch to the already-installed `@tailwindcss/typography` `prose`.
- **L-8 Bundle [V].** Everything ships in one 705 kB chunk. Use `React.lazy` for routes, especially `StudyScreen` with react-markdown, remark-gfm and the resizable panels. `public/folio.apk` (53 MB) is deployed with every Vercel build. Host it as a release asset.
- **L-9 Accessibility [V].**
  - Clickable `div`s with no keyboard support or role:
    - StudyScreen tabs (`:232`)
    - attachment cards (`:524`)
    - the collapsed AppLayout logo (`:48-49`)
    - Library folder cards and file rows (`:296`, `:401`)
  - Hover-only actions (`opacity-0 group-hover:opacity-100`) are invisible to keyboard focus. Add `focus-within:opacity-100`.
  - Icon-only buttons rely on `title`, or have no label at all (attachment delete, chat send and paperclip, upload-row remove). Add `aria-label`.
  - Library's delete modals (`:476-512`) are hand-rolled with no focus trap, Escape or `role="dialog"`. Radix `ui/Dialog` is already installed but only the dead Sidebar uses it.
  - `AuthScreen` `<label>`s aren't tied to inputs (no `htmlFor`/`id`).
  - Home carousel dots have no labels.
  - Full WCAG validation needs manual testing with assistive technology.
- **L-10 Design-system drift vs `AGENTS.md` [V].**
  - `index.css` `@theme` sets primary `#121212` (monochrome) instead of `#2563EB`, and secondary `#F0F0F2` instead of `#0EA5A4`.
  - Radius tokens are 4/8/12/16 px, not 10 px. Components mix `rounded-md`, `-lg`, `-xl`, `-2xl`, `rounded-[14px]` and `rounded-[20px]`.
  - Inter is named but never loaded (no font `<link>` in `index.html`), and headings use `font-serif`.
  - `AuthScreen` is its own dark theme with hardcoded `#111111`, `#1A1A1A` and `#333` and themed copy ("PROVE THYSELF! ⚔️"). `AuthGuard` uses `bg-[#111111]` too.
  - Destructive actions use raw `red-500`/`red-600` instead of `--color-destructive`.
  - Mobile duplicates the same monochrome palette in `_layout.tsx` plus hardcoded hex colors in components.

  The decision here is whether `AGENTS.md` or `index.css` is the source of truth. The code has clearly moved to a monochrome "Folio" look, so update `AGENTS.md` to match, or re-theme.
- **L-11 Doc/product mismatch [V].** `AGENTS.md` says "Auth: None, local app, Ollama, no API key". The code uses Supabase auth, Gemini (`chat.py`, KB empty state "when a Gemini API key is configured"), CORS `*` and a Render deployment. This will mislead any agent that follows `AGENTS.md` (naming rules such as default exports and `use-kebab-case.ts` hooks are also not followed). Flagging this for the structure agent.

---

## Top-10 prioritized fixes

1. **Mount the chat router** (`Backend/app/main.py`: `include_router(chat_router)`) and surface API errors in the chat UI. (H-1)
2. **Persist and send `session_id` per file** on web and mobile. Reset chat state when `fileId` changes. On mobile, parse JSON with `res.json()` instead of reading the body stream. (H-2, H-8)
3. **Make StudyScreen loading race-safe and dirty-aware:** cancel guard or AbortController on `getFile`, an `isDirty` check before switching tabs, no revalidation over a dirty buffer, and a single `handleSave`. (H-3)
4. **Add real logout on both clients** that calls `signOut()`, clears the cache and redirects to `/auth`. Scope cache keys by user. (H-4, H-5)
5. **Wire mobile upload to `api.uploadFile`** and remove the mock delay and the fake attachments. (H-6, M-9)
6. **Fix the mobile WebView injection:** escape `</` in the embedded JSON, sanitize `marked` output with DOMPurify, bundle and pin the renderer assets locally. (H-7, M-9)
7. **Unify and type the API client:** one base-URL source with `VITE_API_URL` in `.env`, `AuthScreen` routed through it, `AbortSignal` support, 401 handling, and response types mirrored from `pydantic_schemas.py`. (M-1)
8. **Fix Library state:** blur/submit double-creates, URL-driven `?folder` state, always-visible section header, folder color token mapping, pins derived from `is_pinned`, refetch after mutations. (M-2 to M-6)
9. **Split `StudyScreen` into components and hooks** (`useNote`, `useChatSession`, `AttachmentsPanel`, …), and remove or hide the Split View stub. (M-8)
10. **Delete dead code and fix Mobile `tsc`:** remove the dead components, hooks and template assets, fix the 10 Mobile type errors (FlashList v2 and expo-notifications API changes), and add `npm run typecheck` to both apps. (L-1, M-9)

---

## What I didn't verify
- Runtime behavior in a browser or device. The race and double-submit scenarios come from tracing the code, not from reproducing them.
- The deployed backend at `folio-g049.onrender.com`. H-1 is certain for this repo's `main.py`, but production may differ.
- Whether RN 0.85's global fetch exposes `response.body` (it decides which H-8 symptom appears).
- `Mobile/src/components/NoteStackViewer.tsx`, `AttachmentEdgeTab.tsx`, `FilePickerModal.tsx`, `MobileSidebar.tsx` and `app/index.tsx`. I only skimmed or partly read these.
