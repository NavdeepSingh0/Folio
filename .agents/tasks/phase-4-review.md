# Mobile chat, real upload, paginated /files, and Android folder create

Phase 4 fixes several mobile features that were broken or only stubbed. Mobile chat now parses the backend's JSON reply and keeps the backend session for each file. Library upload now calls `/upload` instead of a 1s fake delay. `/files` changes from a hard-coded 20 rows to limit/offset paging, and both clients gain a `fetchAllFiles` loop. Multipart calls no longer set a manual Content-Type. On Android, `Alert.prompt` is replaced by a Modal. The folder-screen trash button now deletes the note. The stale `CARD_W` import is removed. The diff stays inside the Phase 4 plan items, and QA (phase-4-qa.md) reports PASS with backend pagination harness evidence and tsc baselines.

Watch for: the chat transcript is not reset when `fileId` changes, so history from one note shows up while the session (correctly) switches. This is likely and non-blocking. On-device manual checks are still pending.

**Verdict**: APPROVED

## High-level view

Pagination is server-driven. `/files` orders by `created_at desc, id desc` so pages are stable, and limit is capped at 500. Clients that need only the recent list ask for `getAllFiles(6)`. The note reader and mobile Home, which need the full list for neighbour navigation and search, loop pages of 100 until they get a short page. The default page size goes from the old 20 to 100. Any caller that relied on 20 now gets more rows, and only the clients in this diff call the endpoint.

The chat fix matches the backend contract `{session_id, message}` and sends `session_id` on follow-ups. Message keys are now stable ids. History is still one array per component instance, while sessions are per file.

The multipart fix depends on `apiFetch` never adding a JSON Content-Type for FormData. QA confirmed this by static reading. Removing the `!res.ok` branches is correct because `apiFetch` already throws on non-OK responses.

The folder screen and library screen changes are UI wiring: confirm, call the API, update state and cache. The nested `GestureHandlerRootView` was removed because the root layout already provides one.

<details>
<summary>Issues (2)</summary>

1. **Chat history leaks across notes** (likely). `chatHistory` is not keyed by `fileId`, so switching notes shows the old transcript under the new session. Key the history by file, or reset it when `fileId` changes. This can be a follow-up.
2. **Manual device QA outstanding** (confirmed). None of these have been exercised on a device yet: chat follow-up context, real `.md`/`.pdf` upload, folder create on Android, note delete, or a reader with more than 100 files. Run them before release.

</details>

<details><summary>Details</summary>

### Paging contract and callers

The backend adds `Query(100, ge=1, le=500)` and `offset ge=0`. The `id desc` tiebreaker matters because uploads can share `created_at`. QA's 250-row harness covered ties, page boundaries, user isolation, and 422 for out-of-range parameters. The client loop ends on a short page, so a total that is an exact multiple of 100 costs one extra empty request. Mobile Home still loads every page to support search and slices 6 for the recents list. That costs ⌈N/100⌉ sequential requests on each Home load. QA noted it, and it matches the plan's "Home search" use.

### Chat session vs transcript

`sessionByFile[fileId]` is passed as the third argument to `sendMessage`, which matches the existing `(message, file_id, session_id, attachments)` signature. The transcript in `chatHistory` is shared across files, so the UI can show context the backend session doesn't have (likely). The plan only asked for the session to be keyed per file, so this is not a scope violation.

### Upload and folder flows

`handleUpload` now invalidates `all_files`, which the reader's full list depends on. The folder Modal disables Create for an empty name and catches API errors. Note delete in `[folderId].tsx` writes the filtered list to `folder_files_${folderId}` inside the functional setter and invalidates `all_files`, `home_data`, and `library_folders`, which covers the dependent caches named in the plan.

</details>

<details>
<summary>File map</summary>

- `Backend/app/api/library.py`: `/files` limit/offset, stable ordering
- `Frontend/src/api.ts`, `Mobile/src/api.ts`: paged `getAllFiles`, `fetchAllFiles`; mobile multipart headers and dead `!res.ok` removed; `sendMessage` returns JSON
- `Frontend/src/pages/Home.tsx`, `Mobile/src/components/MobileSidebar.tsx`: `getAllFiles(6)`
- `Mobile/app/index.tsx`, `Mobile/app/note/[fileId].tsx`: `fetchAllFiles`; `CARD_W` and unused imports removed
- `Mobile/src/components/mobile/ChatBottomSheet.tsx`: JSON reply, per-file session, stable keys
- `Mobile/app/library/index.tsx`: real upload, Modal folder prompt
- `Mobile/app/library/[folderId].tsx`: note delete handler, nested GestureHandlerRootView removed

Full diff: `git diff` against HEAD `d3bd5fa`.
</details>
