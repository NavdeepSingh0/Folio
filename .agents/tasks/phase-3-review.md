# Inline images moved to storage, slimmer save payload, no note bodies in localStorage

Phase 3 covers plan items #4, #5 and #11. Saving or uploading markdown now pulls base64 `data:image` URIs out into the attachments bucket, at content-addressed paths, and rewrites them to public URLs. `PUT /files/{id}` now returns `FileSummaryResponse` instead of the full body. The web client caches only file metadata in localStorage and runs a one-time purge of old `study_file_*` entries over 100 KB. The image renderers on both platforms gain `decoding="async"`, and lazy loading was already in place. Legacy data-URI notes are not migrated and still render: GET returns them unchanged, and both renderers' data-image allowlists are untouched. QA passed, with every failure traced to environment issues or stale scripts that existed before this phase.

Watch for: the web buffer keeps its data URIs after a save, so a legacy note re-sends the full base64 on every save in a session (confirmed, not blocking). The web load path no longer renders anything instantly from cache, which the plan intends.

**Verdict**: APPROVED

## High-level view

Extraction lives in a new `image_extraction` service. The plain attachment route now goes through the shared `store_attachment`, which also removes the storage object when the DB commit fails. The service is fail-open per image: decode failures, images over 10 MB, SVG and storage errors all leave the data URI in place, so content is never lost. SHA-256 paths dedupe re-saves of the same image.

The PUT contract change is safe because no web or mobile caller reads the response body. QA confirmed this with a grep, and the diff adds a comment to the save handler saying so.

On the web, the load effect now always shows a spinner until the network body arrives, and only seeds metadata (name and similar fields) from cache. Cache entries from older builds that still carry `markdown_content` are ignored, and large ones are purged at module load.

Scope is clean. All six modified files and the one new file map to #4, #5 or #11. The mobile change is a single attribute.

<details>
<summary>Issues (3)</summary>

1. **Repeated base64 payload after save (likely, non-blocking)**: PUT no longer returns the rewritten body, so the web buffer keeps its data URIs and every later save re-uploads them. Server-side dedupe prevents duplicate storage. A follow-up could refetch the body after a save when the content contained `data:image`.
2. **Non-standard `image/jpg` content type (likely, minor)**: `data:image/jpg` URIs are stored with `content-type: image/jpg`. Normalize the subtype to `jpeg` when building the content type.
3. **Commits inside extraction (possible, minor)**: `store_attachment` commits once per image before `update_file` applies its own changes. If the final commit fails, Attachment rows and objects stay behind with no reference. This is harmless because a re-save dedupes them.

</details>

<details><summary>Details</summary>

### Extraction regex and the fail-open strategy

The regex has two alternatives. In anchored contexts (`](`, `<`, `src="`, `src='`) followed by a closer, base64 may wrap across whitespace. A bare URI stops at the first non-base64 character. This closes the earlier prose-swallowing bug (QA check 15 and the new probes). Each image is decoded with `validate=True` and its size is checked before anything is uploaded. On a storage exception the code calls `db.rollback()` and returns the original URI. Rollback is safe in `update_file` because extraction runs before `setattr`, so nothing is pending. In `upload.py`, extraction runs after the file row has been committed, so a failed upload leaves the original body in place.

Paths include `digest[:32]`, which keeps them content-addressed. The query for an existing Attachment is scoped to `file_id`, so the same image in two notes is stored twice. That is acceptable.

### PUT summary and the web cache

`stripBody` removes `markdown_content` both after a load and after a save. When a load fails, `fileData` can be the cached metadata while the editor shows "Failed to load file data." The baseline equals that message, so the editor is not dirty and an accidental save can't overwrite the note. This is the same behavior as the earlier no-cache path.

### Legacy data-URI rendering

GET performs no rewrite on read (QA check 10). Web `transformUrl` and mobile `SAFE_DATA_IMAGE` are unchanged, and SSR confirmed that data URIs render while `svg+xml` stays blocked.

Not tested: real Supabase uploads and public URL formats, rendering in a browser or on a device, and mobile bundling. QA lists all of these as limitations.

</details>

<details>
<summary>File map</summary>

- `Backend/app/services/image_extraction.py`: new. Holds `store_attachment` and `extract_inline_images`.
- `Backend/app/api/library.py`: PUT returns a summary and runs extraction; the attachment route uses `store_attachment`.
- `Backend/app/api/upload.py`: runs extraction on `.md` uploads.
- `Frontend/src/pages/StudyScreen.tsx`: caches metadata only and always loads the body from the network.
- `Frontend/src/lib/cache.ts`: one-time purge of large `study_file_*` entries.
- `Frontend/src/components/StudyMarkdown.tsx`, `Mobile/src/components/mobile/MobileMarkdown.tsx`: add `decoding="async"`.

Full diff: `git diff HEAD` (plus the untracked `image_extraction.py`).
</details>
