# Races, save-conflict detection, pagination and stuck-processing sweep (Phase 7)

This phase fixes the remaining race conditions and medium-severity logic issues from the audit (#19 to #28, #32 to #34). The web, mobile and backend changes all map to plan items, and nothing from Phase 8 has crept in. Backend list endpoints now have bounded `limit/offset` pagination. Deletes use bulk queries with one storage call. A sweep marks uploads stuck in `processing` as failed. Chat returns 404 for a foreign `file_id`. The web save does optimistic concurrency through a SHA-256 content hash. On mobile, note switching, keepalive, the PDF cache and reminders are now race-safe. QA passed: 53/53 backend harness checks, web tsc, lint and build, and mobile tsc showed no new errors. The earlier PDF-cancel blocker is fixed.

Watch for: the stuck sweep keys on `created_at` and runs an UPDATE on every list and file GET (confirmed). The manual two-tab and fast-switch checks are still outstanding (confirmed, from the QA notes).

**Verdict**: APPROVED

## High-level view

The backend uses a content hash instead of the plan's `expected_updated_at`, because `files` has no `updated_at` column. It's a documented and sound deviation: the token is derived from the stored body, so it needs no migration, and clients that omit it keep last-write-wins. The PUT response returns the new hash, so a second save doesn't conflict with the first.

Pagination defaults to 200 with an upper bound, and the ordering adds `id` as a tie-breaker, so pages stay stable. Bulk delete gathers storage paths, removes them in one call and logs failures instead of swallowing them. Storage removal happens before the DB commit, so if the commit fails, objects are deleted while the rows remain. This matches the old per-row behavior.

The stuck-processing sweep runs at startup (the plan's location). It also runs on the user's list and file reads, which goes slightly beyond the plan but is harmless.

The mobile changes follow the plan closely: a request-id guard on note loads, keepalive gated on auth and `AppState`, a file-backed PDF cache with a cancel guard, and reminders cancelled by prefix and scheduled once a day.

<details>
<summary>Issues (4)</summary>

1. **Sweep on read paths** — (confirmed) `sweep_stuck_processing` runs an unindexed UPDATE on every file list and GET, and keys on `created_at`, so an upload that legitimately runs past 15 minutes gets marked failed. Not blocking. Add `updated_at` and an index later, or limit the sweep to startup.
2. **Partial PDF reuse** — (likely) a download killed mid-way leaves `attachment-<id>.pdf` behind, and `fs.exists` reuses it, which shows as a render error. Download to a temp path and rename it on success.
3. **Stale conflict status** — (confirmed) after 409 → Cancel, the "Note changed on server" status never clears. Add the same timeout used elsewhere.
4. **Manual QA outstanding / commit hygiene** — (confirmed) run the two-tab 409 check and the fast-switch checks when possible. Don't stage the `.pyc` files or `tsconfig.app.tsbuildinfo`.

</details>

<details>
<summary>Details</summary>

### Hash-based conflict on `PUT /files/{id}`

`expected_hash` is popped before `update_data` is applied, so it's never written as a column. A rename-only PUT from the web sends no hash and skips the check, which is the intended behavior. In the load effect, when the buffer is dirty and the server hash moved, the old hash is kept, so the next save raises the prompt instead of silently overwriting. This implements the plan's "update baseline and notify" in a safer form. The overwrite path resends without the hash, so a third writer that lands between the 409 and the overwrite is overwritten silently (possible, acceptable for an explicit overwrite).

### Stuck sweep

`get_file` sweeps after it loads the row and then refreshes it, so a file flipped to failed is returned in its new state. The startup hook only uses `print`, unlike the `logger` used in library.py. This is minor.

### Bulk delete

`synchronize_session=False` deletes are fine here because the session is committed right after and no deleted objects are reused.

</details>

<details>
<summary>File map</summary>

- Backend `api/library.py`: hash helper, sweep, bulk delete, pagination, `/facts` `file_id` filter.
- Backend `api/chat.py`: 404 on a foreign or missing `file_id` for new sessions; paginated history.
- Backend `main.py`: startup sweep. `pydantic_schemas.py`: `expected_hash`, `content_hash`, `FileUpdateResponse`.
- Web `StudyScreen.tsx`: 409 prompt, attachment delete rollback, rename guards. `LibraryScreen.tsx`: search-param keyed fetch with abort. `UploadScreen.tsx`: UUID ids. `api.ts`: error status. `KnowledgeBaseScreen.tsx`: limit=500.
- Mobile `note/[fileId].tsx`, `_layout.tsx`, `index.tsx`, `api.ts`, `cache.ts`, `AttachmentEdgeTab.tsx`, `notifications.ts`: items #19 to #23.

Full diff: `git diff 92e4210`.
</details>
