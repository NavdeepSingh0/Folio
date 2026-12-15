# Mobile (Expo/RN) audit — performance and logic

## Summary
The main cause of the reader jitter is confirmed, and it's worse than the earlier note described. Every WebView `scroll` event (no throttle) writes to `scrollStore`. That re-renders the hidden `NoteCard` in the switcher carousel, which is always mounted at opacity 0. The card passes the new `scrollY` as `initialScrollY` to its own `MobileMarkdown`. `initialScrollY` is a `useMemo` dependency of the HTML, so the hidden WebView rebuilds and reloads the whole document (CDN scripts, marked, KaTeX, hljs, inline base64 images) on every scroll tick. The visible reader is not reloaded, because it freezes `initialScrollY` via `useRef`. But a second full WebView is re-parsing the same multi-MB note in the background, and each open note re-reads and `JSON.parse`s its MMKV cache entry on every parent render. Other significant problems: chat is broken (the client expects a stream but the backend returns JSON), only 20 files ever reach the app, and the upload button is fake.

What I verified: everything here comes from reading code. `npx tsc --noEmit` could not run because `typescript` is not installed in `Mobile/` ("This is not the tsc command you are looking for"). I found no lint script. Nothing was run on a device.

## Findings (ranked)

### High
1. **The scroll loop reloads a hidden WebView on every scroll event.** Category: perf.
   - Evidence: `MobileMarkdown.tsx` scroll listener posts every event. `[fileId].tsx` `handleScroll` calls `setScrollPosition`, which spreads `positions` into a new object (`scrollStore.ts:10`). `NoteStackViewer.tsx` `NoteCard` subscribes to `s.positions[note.id]` and passes it as `initialScrollY`. That value is in the `useMemo` deps `[content, initialScrollY, isDark]`, so a new `source` is created and the WebView reloads. The carousel is never unmounted, only faded (`backdropStyle`), so this happens while you read.
   - Fix: throttle with rAF or about 150 ms in the page, and only post on scroll end. Drop `initialScrollY` from the HTML memo and apply it via `injectJavaScript` after `onLoadEnd`. Give `NoteCard` a non-reactive read (`getState()` when the switcher opens), or render cards only while `isOpen`.
2. **Duplicate full WebViews for each open note, always mounted.** Category: perf/memory.
   - Evidence: `NoteStackViewer` renders a `MobileMarkdown` for every open note inside the carousel, plus the active reader. With N open notes, N+1 WebViews hold multi-MB HTML at the same time.
   - Fix: mount the carousel only when `isOpen`, and use a static snapshot or text preview for the cards.
3. **Cache is parsed in render.** Category: perf.
   - Evidence: `[fileId].tsx`, `notes={openNoteIds.map(... cache.get(\`note_${id}\`))}`. Every render of the screen does a synchronous MMKV read plus `JSON.parse` of each full note (with base64 images that's MBs), and also creates a new `notes` array and new callbacks. So `NoteStackViewer` and the cards always re-render. Typing in the search box triggers this on every keystroke.
   - Fix: `useMemo` keyed on `openNoteIds/allFiles/content`, and keep the parsed content in state or a Map ref.
4. **The 5-minute freshness rule breaks stack cards.** Category: logic.
   - Evidence: `cache.get` returns `null` after `FRESH_TTL_MS`, so after 5 minutes `content` is undefined and cards fall back to `content_preview`. Behaviour depends on wall-clock time. The reader also rewrites `note_${id}` on each load.
   - Fix: use `getOfflineFallback` for display, and use the TTL only to decide whether to refetch.
5. **Chat contract mismatch: chat never shows replies.** Category: logic/API.
   - Evidence: `ChatBottomSheet.handleSend` calls `response.body?.getReader()`. React Native `fetch` has no `ReadableStream` body, so `body` is undefined and the result is `'No response.'`. The backend `Backend/app/api/chat.py` `chat_with_assistant` returns JSON `{session_id, message}`, not a stream. `session_id` is also never kept, so each message starts a new server session with no history.
   - Fix: `const d = await res.json(); text = d.message`, then store `d.session_id` in state and send it on the next call.
6. **Only 20 files ever reach the app.** Category: logic/API.
   - Evidence: the backend `GET /files` (`library.py` `get_all_files`) does `.limit(20)`. Mobile treats this as "all files": `[fileId].tsx` `allFiles.find` builds the stack, so a note outside the top 20 silently disappears from the switcher (`filter(Boolean)`). Home search and `FilePickerModal` also miss notes.
   - Fix: add pagination or a `limit` param, and build stack entries from the fetched `currentFile` rather than from `allFiles`.
7. **The upload button is a fake.** Category: logic.
   - Evidence: `library/index.tsx` `handleUpload` waits 1 s, then alerts "Upload Successful" without calling `api.uploadFile`.
   - Fix: call `api.uploadFile(result.assets[0])` and handle errors.

### Medium
8. **`multipart/form-data` header set manually** in `api.ts` (`uploadAttachment`, `uploadFile`, `sendMessage`). Category: logic.
   - Evidence: this drops the boundary, and on Android especially the backend can fail to parse the form.
   - Fix: remove the header and let fetch set it.
9. **Dead `!res.ok` checks** in `api.ts` (`uploadAttachment`, `getAttachments`, `getFileContent`). Category: logic.
   - Evidence: `apiFetch` already throws on non-OK responses, so these branches never run (harmless, but misleading).
10. **Keepalive pings before auth and forever.** `api.ts startServerKeepalive`, called at module load in `_layout.tsx`. Category: perf/logic.
    - Evidence: the first ping runs before the session is restored and gets a 401. The interval is never cleared and keeps running in the background, using battery.
    - Fix: start after the session exists, pause on `AppState` background, and use a cheap `/health` route.
11. **`onAuthStateChange` subscription is never unsubscribed.** `authStore.ts initialize`. Category: leak.
    - Evidence: re-calling `initialize` (for example under Fast Refresh) stacks listeners.
    - Fix: keep the subscription and guard against double init.
12. **Whole-store zustand destructuring.** `useThemeStore()` / `useAuthStore()` in every screen and in each `NoteCard`. Category: perf.
    - Evidence: any token refresh (`session` changes about hourly) re-renders the home, reader and layout screens. In `[fileId].tsx` it also re-triggers `loadNote`, because `session` is in its deps, which causes a full refetch and a WebView reload when content changes.
    - Fix: use selectors (`s => s.theme`), and depend on `!!session` or `user?.id`.
13. **Race on note switch.** `[fileId].tsx loadNote`. Category: logic.
    - Evidence: there is no abort or "latest request" guard, and switching notes quickly lets an older response overwrite `content` or `fileData` for the new `fileId`. On cache miss, `content` from the previous note stays visible until the fetch resolves, because it is not reset.
    - Fix: use an AbortController or request id, and reset state on `fileId` change.
14. **Mock data shown as real.** `[fileId].tsx` offline fallback injects `study_guide.pdf/reference.pdf`, and `AttachmentPicker` gets `Syllabus.pdf/diagram.png` placeholders when the list is empty. Category: logic.
    - Evidence: tapping these opens nothing (there is no URL).
    - Fix: show an empty state.
15. **Home cache drops data.** `index.tsx loadData`. Category: logic.
    - Evidence: on a fresh cache hit, `allFolders` and `allFiles` are not restored (only pinned and recent are), so home search returns nothing for 5 minutes after the first load.
    - Fix: also set `cached.folders/files`.
16. **Edits don't invalidate the reader cache.** Category: logic.
    - Evidence: folder pin and delete invalidate `library_folders` and `home_data`, but not `all_files` or `folder_files_*`. The note cache keys are never invalidated after delete or rename.
17. **PDF download into a base64 data URI.** `AttachmentEdgeTab.tsx` effect. Category: perf/memory.
    - Evidence: the whole PDF is held as a JS string (about 1.33× its size) and passed over the bridge. The effect has no cancel, so a late response after close or attachment change still sets state. It also re-downloads on every reopen.
    - Fix: use `ReactNativeBlobUtil.config({fileCache:true})` to save to a file path, and add a cancelled flag.
18. **`savedPage` is read from MMKV on every render**, and `page={savedPage}` can snap the PDF back to the cached page on re-render. Category: perf/logic.
    - Fix: read once in a ref.
19. **Notification scheduling runs on every launch.** `notifications.ts` (cancel all, then 14 awaits). Category: perf.
    - Evidence: it runs at startup alongside the splash screen. `cancelAllScheduledNotificationsAsync` also wipes exam reminders from `scheduleExamReminder`.
    - Fix: cancel only by identifier or tag.

### Low
20. **WebView depends on CDNs.** `MobileMarkdown.tsx` loads 5 scripts and 3 styles from cdnjs and jsdelivr on every load, and `marked` is unpinned (`npm/marked/marked.min.js`, latest version). Offline, notes render blank. Category: perf/logic.
    - Fix: bundle the assets locally (inline them or use `baseUrl` to app assets) and pin versions.
21. **Markdown is parsed synchronously on the WebView main thread**, then `hljs` runs on every block. For large notes, consider `requestIdleCallback` chunking or pre-rendering HTML server-side. Category: perf.
22. **Unused or missing import:** `[fileId].tsx` imports `CARD_W` from `NoteStackViewer`, which doesn't export it. Plus unused imports (`Gesture`, `useDerivedValue`, etc.). This is a compile-time type error that tsc would catch. Category: logic.
23. **`useAnimatedStyle` called inline inside the JSX style array** in `NoteCard`. It works, but it's fragile (hook order). Hoist it. Category: perf/correctness.
24. **`FlashList` / `DraggableFlatList` items** use inline `renderItem` with per-item `FadeInDown.delay(index*50)` entering animations. These replay on recycle and refresh, and long lists get long cumulative delays. Category: perf.
25. **Folder screen trash icon** calls `handleDeleteFolder`, which has an empty handler (it doesn't delete the file). Drag reorder is persisted only to local cache, not to the API. Category: logic.
26. **Nested `GestureHandlerRootView`** in `library/[folderId].tsx` (the root already provides one). Category: perf, minor.
27. **`Alert.prompt` in `handleCreateFolder`** is iOS-only, so creating a folder silently does nothing on Android. Category: logic.
28. **Chat uses `ScrollView` with index keys** and a new `TextDecoder` per chunk. Use `FlatList`. Category: perf, minor.
29. **`index.tsx` creates its own `createMMKV()` instance** at module scope, alongside the one in `cache.ts`. It's the same default store, so this is harmless but duplicated. Category: low.

## Recommendations (priority order)
1. Break the scroll loop. Throttle in the page, keep `initialScrollY` out of the HTML memo, and don't mount the carousel or its WebViews unless the switcher is open. This alone should remove most of the jitter.
2. Memoize `notes` for the stack, and stop parsing MMKV in render.
3. Fix the chat contract (`res.json()`, keep `session_id`).
4. Fix the `/files` limit, the fake upload, and the multipart headers.
5. Switch zustand reads to selectors, and key `loadNote` on the user id, not the session object.
6. Bundle the WebView libraries locally and pin versions.
7. Add `typescript` as a devDependency and a `tsc --noEmit` script so these errors get caught.
