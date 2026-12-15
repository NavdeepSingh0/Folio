# Folio web frontend: full performance and logic audit (read-only)

## Summary
The working tree has uncommitted fixes for most High items from the earlier audit (`audit-frontend-logic.md`):
- chat router mounted
- per-file `session_id`
- AbortController and a dirty guard in StudyScreen
- sign-out that clears the cache
- user-scoped cache keys

What remains is mostly performance, and it centres on one thing: multi-MB notes with base64 images flow through `localStorage`, React state, a controlled `<textarea>` and a full react-markdown re-parse. On top of that sit a single 707 kB JS bundle with no route splitting, and several smaller race/stale-state bugs in Library, Upload and attachment handling.

Verified by running (on the current working tree):
- `tsc --noEmit -p tsconfig.app.json`: 0 errors.
- `oxlint src`: 0 errors, warnings only (unused imports/vars, `exhaustive-deps` at `LibraryScreen.tsx:27`).
- `vite build` (output to a temp dir, since deleted): passes, with one chunk of 707 kB (202 kB gzip) and the >500 kB warning.

Everything else was found by reading code. Nothing was profiled in a browser.

## Status of earlier findings
| Earlier item | Status now |
|---|---|
| H-1 chat router not mounted | Fixed (uncommitted): `Backend/app/main.py:31` |
| H-2 stateless chat / chat bleeding across files | Fixed: `StudyScreen.tsx` `chatByFile`/`sessionByFile`, `handleSend` |
| H-3 stale fetch / lost edits | Mostly fixed: AbortController, `isDirtyRef`, `confirmDiscard`. Gaps remain (#6, #9) |
| H-4 no logout, unscoped cache | Fixed: `AppLayout.tsx:13-22`, `lib/cache.ts` scoped keys |
| Perf #3: web full re-parse, 3 preview instances | Still holds. Only one of the three instances mounts at a time (ternary), but every parse is still a full parse |
| Bundle >500 kB | Still holds |

Mobile items (H-5 to H-8) are outside this scope and were not re-checked.

## Findings (ranked)

### High
1. **Note bodies, including base64 images, are cached in localStorage** (Perf / Logic)
   - Where: `StudyScreen.tsx` load effect (`cache.get/set('study_file_<id>')`), `lib/cache.ts`.
   - Evidence: every open does a synchronous `JSON.parse` of a multi-MB string on the main thread, and every revalidation does a `JSON.stringify` plus `setItem`. Both block input. Notes over the ~5 MB quota fail silently (`console.warn`), so caching quietly stops working. The cache also grows without bound across notes.
   - Fix: don't persist `markdown_content` in localStorage. Cache metadata only, or use IndexedDB (idb-keyval) asynchronously. Longer term, move images out of the markdown into stored assets (see `markdown-perf-investigation.md`).
2. **Whole document is re-parsed on every edit, and each keystroke re-renders the whole screen** (Perf)
   - Where: `StudyScreen.tsx:78-81` (150 ms debounce), `StudyMarkdown.tsx` (react-markdown + remark-gfm with no incremental parse), textarea `value={markdown}` (~line 449).
   - Evidence: `markdown` lives in StudyScreen state. Each keystroke re-renders the ~750-line component: tabs, the attachments grid, and every chat message. When typing pauses, the full multi-MB doc runs through remark → hast, followed by `convertHtmlImages` (a regex over the whole string, plus `new RegExp` per tag) and `transformUrl` per image.
   - Fix:
     - Move the editor and preview into a child component that owns `markdown`.
     - Use `useDeferredValue` for the preview.
     - Hoist `remarkPlugins` and `components` to module constants.
     - Split rendering by top-level section, with a memoized block per section, so unchanged sections skip re-parsing.
     - Drop `transition-all` on `<article>` (`StudyMarkdown.tsx:61`), which animates font-size reflow across the whole doc on every zoom step.
3. **Single 707 kB bundle, no code splitting** (Perf / bundle)
   - Where: `App.tsx`. All 8 pages are imported statically, and react-markdown, remark-gfm and react-resizable-panels sit in the main chunk. `vite build` reports the warning.
   - Fix: `React.lazy` + `Suspense` per route, so the markdown stack loads only on `/study`. Delete the dead code listed under #18.

### Medium
4. **Every chat message is re-parsed on each keystroke** (Perf)
   - Where: `StudyScreen.tsx` chat list, `<ReactMarkdown remarkPlugins={[remarkGfm]}>{msg.text}</ReactMarkdown>`.
   - Evidence: typing in either the chat input or the editor re-renders StudyScreen, which re-parses all chat messages. The inline array also defeats any memoization.
   - Fix: a `memo` `ChatBubble` component with hoisted plugins. Move the `message` input state into a child component.
5. **Word count is computed from the full buffer on every render** (Perf)
   - Where: Doc Info bar, `markdown.split(/\s+/).length`.
   - Evidence: when Info is open, this splits megabytes of base64 into an array on every keystroke. It also counts base64 as words.
   - Fix: `useMemo` on `previewMarkdown`, and strip image data first.
6. **Image paste/drop upload uses stale `markdown` and is not bound to the file** (Logic)
   - Where: `handleImageUpload`.
   - Evidence:
     - The placeholder insert uses the closure's `markdown` (`markdown.substring(...)`), not the updater form, so keystrokes typed meanwhile can be lost.
     - If the user switches tabs during the upload, the `prev.replace(placeholder, …)` callbacks run against the next note's buffer. Usually this is a no-op, but the image link is lost from the original note.
     - Two images with the same filename share one placeholder string, so links get swapped.
   - Fix: use a unique placeholder id. Capture `fileId` and skip the update if `fileIdRef.current !== id`. Use `setMarkdown(prev => …)` for the insert.
7. **LibraryScreen: fetch race and stale closures** (Logic)
   - Where: `LibraryScreen.tsx:22-56`.
   - Evidence:
     - `loadData` is not in the effect deps (the lint warning), and it has no abort or sequence guard. Fast folder switching can let a slow response for folder A set `files` while folder B is active, and it writes under the wrong cache key.
     - The `?folder=` param is read from `window.location` rather than router state, so it only works on first load.
     - `confirmDeleteFolder` and `confirmDeleteFile` filter the closure's `folders`/`files` instead of using updater functions.
     - `loading` is never shown as false-but-errored. Failures only reach `console.error`.
   - Fix: move the fetch into the effect, keyed on `activeFolder?.id`, with an AbortController (pass `signal`, as `getFile` already does). Use `useSearchParams`. Use functional `setState`. Add an error state.
8. **Upload status keyed by filename** (Logic)
   - Where: `UploadScreen.tsx` `processUploads`.
   - Evidence: `f.name === nf.name` marks every same-named file complete or failed together. Uploads also run serially with no progress or cancel.
   - Fix: give each staged file a generated id and match on it.
9. **Revalidation for a dirty buffer leaves the baseline stale** (Logic)
   - Where: StudyScreen load effect, the `if (isDirtyRef.current) setFileData(data)` branch.
   - Evidence: when the server copy differs from the cached copy, the editor still compares against the old cached baseline. The user's save then silently overwrites the newer server version (last write wins, no conflict check).
   - Fix: when dirty and `data.markdown_content !== baseline`, show a "note changed on server" notice. At minimum, keep a server revision (`updated_at`) and send it with the PUT.
10. **Attachment mutations have no error handling** (Logic)
    - Where: StudyScreen attachments grid. `api.deleteAttachment(f.id)` is not awaited and its error is swallowed, then the item is removed optimistically. The multi-file upload loop only logs failures.
    - Evidence: a failed delete disappears from the UI but reappears on the next load. Rename's `onBlur` and `onKeyDown` can both fire, so the PUT is sent twice.
    - Fix: await the call, roll back on error and show the error. Guard rename with a submitting flag.
11. **Saving echoes the full document back** (Perf / API contract)
    - Where: `api.updateFile`, `Backend/app/api/library.py:151` (`response_model=FileResponse`).
    - Evidence: each save uploads multiple MB and then downloads the same multiple MB. The response is parsed and then ignored.
    - Fix: return the summary schema, or 204, for content updates.

### Low
12. **Exceptions from missing fact fields** (Logic): `KnowledgeBaseScreen.tsx` filter calls `f.concept.toLowerCase()` and `f.description.toLowerCase()`. A null field throws during render and blanks the page. Use `(f.concept ?? "")`.
13. **Errors are swallowed and shown as empty states** (UX / Logic):
    - `Home.loadDashboardData` and `StudyChatsScreen.loadChats` only `console.error`. A backend outage looks like "no data".
    - Home fetches folders and files sequentially (a waterfall). Use `Promise.all`.
    - `StudyChatsScreen` caches nothing and has no loading state.
14. **`saveFileName` uses a stale `fileData` spread and a double-fire path** (Logic): `onBlur` and Enter both call it. Use the functional update.
15. **Panel `defaultSize` changes after mount have no effect** (Logic/UI): main Panel `defaultSize={chatOpen || showAttachments ? 65 : 100}`. react-resizable-panels only reads `defaultSize` on mount, so the layout depends on the order panels were opened. Add `id`/`order` props, or key the group on the side-panel state.
16. **Chat bubbles and the attachments grid use `key={i}`**: deleting an attachment can leave edit state on the wrong card. Use `att.id` as the key.
17. **AuthGuard and onAuthStateChange subscription** (Leak, minor): `authStore.initialize` subscribes and never unsubscribes. It is safe only because `initialized` gates repeat calls, but StrictMode double-invoke or a re-init after sign-out can stack listeners. Keep the subscription handle.
18. **Dead code ships in the repo and adds to lint warnings**: `components/Sidebar.tsx`, `MarkdownRenderer.tsx`, `SettingsModal.tsx`, `CustomSelect.tsx`, `components/ui/*`, `hooks/useZoom.ts`, `hooks/useWorkspaceSettings.ts`, and `SAMPLE_MARKDOWN` in StudyScreen. These are tree-shaken from the bundle because nothing routed imports them, but they confuse maintenance.
19. **Minor polling**: Home's `setInterval` (20 s widget rotation) is cleaned up correctly. Not an issue, listed only so it isn't re-audited.
20. **Attachment code preview fetch has no abort**: the StudyScreen `previewAttachment` effect can let a slow response for attachment A land after the user opens B. Add a cancelled flag.

## Recommendations (priority order)
1. Stop storing note bodies in localStorage, and move embedded images out of markdown into stored assets with URLs. This is the root cause behind most of the lag, on both web and mobile.
2. Split StudyScreen so editor and preview state are isolated. Add a deferred, sectioned markdown render, memoized chat bubbles, and hoisted plugin constants.
3. Route-level `React.lazy` code splitting.
4. Fix the races: Library folder fetch, image upload binding, upload ids, attachment-preview abort.
5. Show API errors in the UI instead of only in the console. Add a server revision check on save.

Also recommended: commit the uncommitted fixes listed under "Status of earlier findings" so they aren't lost.
