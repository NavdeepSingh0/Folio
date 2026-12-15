# Full backend audit (performance + logic)

Read-only. Everything here comes from reading code at HEAD `d2157b4`. Nothing was executed: no server, no tests, no profiling. `Backend/.env` was not read.

## Summary

The live API is `main.py`, which mounts `library`, `upload`, `auth` and `chat`. Most of the cost comes from four things:

1. **Every request makes a network call to Supabase for auth.** `get_current_user_id` calls `supabase.auth.get_user()` and then queries the users table.
2. **Full note bodies, including base64 images, travel on hot paths.** They are sent on every save (`PUT /files/{id}` returns the whole `markdown_content`), on every file open, and into the chat prompt.
3. **Async routes call blocking SDKs.** Chat (Gemini) and attachment upload (Supabase storage) block the event loop, so one slow LLM call stalls the whole server.
4. **Chat history only grows.** It is stored as one JSON text blob, re-sent to Gemini in full on every turn, and still carries the whole document from the first turn.

Changes since the prior audits:
- H2 from `audit-backend-pipeline.md` is **fixed**. `ai_pipeline.py` now uses `google-genai` and `gemini-2.5-flash`, raises `AIError`, and `upload.py` marks failures properly.
- Chat is now **mounted** and uses the shared client.
- The finding that the dormant pipeline is unmounted and import-broken (generation*, study, revision, projects, hierarchy, status, settings, job_service and others) **still holds**.

## Findings (ranked)

### High

1. **Blocking Gemini call inside an async route.** Performance.
   - Where: `app/api/chat.py:57` `async def chat_with_assistant` calls `_generate()` → `client.models.generate_content` (sync, timeout up to 120 s, `ai_pipeline.py:15`). `db.query`/`commit` are also synchronous.
   - Effect: while one chat reply is generating, the uvicorn event loop is frozen and every other request waits, including library lists and file opens. On both web and mobile this shows up as "general lag".
   - Fix: make it a plain `def` route so it runs in the threadpool (the one `await attachment.read()` can become `attachment.file.read()`), or use `client.aio.models.generate_content`.

2. **Blocking Supabase storage upload inside an async route, with the whole file in memory.** Performance.
   - Where: `app/api/library.py:214-256`. `await file.read()` loads the entire attachment with no size limit, then the sync `supabase.storage...upload()` and sync DB calls run on the event loop.
   - Fix: make it a `def` route, enforce a max size (as `upload.py` does with `MAX_UPLOAD_BYTES`), and validate the content type and extension.

3. **A remote auth round trip plus a DB lookup on every request.** Performance.
   - Where: `app/api/library.py:17-36`. `supabase.auth.get_user(token)` is an HTTP call to Supabase on every authenticated endpoint, then the users table is queried by email.
   - Effect: a screen that fires 4-5 requests pays 4-5 extra network round trips. That is likely a big share of the perceived latency.
   - Fix: verify the JWT locally with the Supabase JWT secret or JWKS (`python-jose`/`PyJWT`), and cache `email → user_id` in-process with a short TTL.

4. **The save endpoint echoes the full markdown back.** Performance.
   - Where: `app/api/library.py:151-163`. `update_file` uses `response_model=FileResponse`, which includes `markdown_content` (`pydantic_schemas.py:42-48`).
   - Effect: with notes holding inline base64 images (multi-MB), each save or autosave uploads the body and then downloads it again. On mobile networks this doubles the cost of every save.
   - Fix: return `FileSummaryResponse` (or 204) from PUT. Store images as attachments (Supabase storage URLs) instead of base64 data URIs inside `markdown_content`.

5. **Inline base64 images stored in `files.markdown_content` (Text).** Performance.
   - Where: `schema.py` `File.markdown_content`; `GET /files/{id}` (`library.py:188`) returns it in full; chat injects it (finding 6).
   - Effect: every open of an image-heavy note transfers megabytes and makes the client parse a huge string. This is the backend half of the mobile renderer jitter. The `Attachment` + storage path already exists and goes unused for embedded images.
   - Fix: on upload or save, extract `data:image/...;base64,` URIs to storage and rewrite them to URLs. Keep the markdown text small.

6. **Chat sends the whole document and the whole history on every turn, and history grows without bound.** Performance and cost.
   - Where: `app/api/chat.py:85-94` puts the full `markdown_content` into history as turn 1, with no truncation (base64 images included). Lines 82 and 137 parse and dump the full history JSON every turn. Line 119 resends all of it.
   - Effect: token cost and latency grow linearly with each turn, and large docs can exceed context limits. Base64 inside the prompt is wasted tokens.
   - Fix: strip data URIs and cap the document (as `FACTS_INPUT_CHAR_LIMIT` does). Pass the document as `system_instruction` instead of a fake history turn. Keep only the last N turns. Store messages as rows, not a single growing text blob.

7. **Moving a file into another user's folder isn't blocked.** Security/Logic.
   - Where: `app/api/library.py:151-163`. `update_file` `setattr`s any `folder_id` without checking that the folder belongs to `user_id`. `get_folders` filters file counts by user, so the file just vanishes from the owner's views, but the cross-tenant FK can be set.
   - Fix: when `folder_id` is set, check that `Folder.id == folder_id AND user_id == user_id`.

8. **Hard-coded invite code fallback.** Security.
   - Where: `app/api/auth.py:15`. `os.environ.get("INVITE_CODE", "valhalla_2024")` means anyone who reads the repo can sign up if the env var is unset. The route is also `async` around a sync Supabase call, and it returns raw exception text (`detail=str(e)`).
   - Fix: fail closed when `INVITE_CODE` is unset, make the route a `def` route, and return a generic error.

### Medium

9. **CORS `allow_origins=["*"]` with `allow_credentials=True`.** Security. `main.py:18-22`. Browsers reject wildcard origins combined with credentials. It only works today because a bearer header is used. Set explicit origins.

10. **`Base.metadata.create_all` at import, with no migrations.** Logic. `main.py:12`. Schema changes such as new columns are never applied to existing tables, and every worker start opens a DB connection. Use Alembic.

11. **`GET /files` silently caps at 20 with no pagination params.** Logic. `library.py:195-200`. The docstring says "all files". Other list endpoints (`/folders/{id}/files`, `/files/unassigned`, `/facts`, `/chat/history`) have no limit at all. Add `limit`/`offset` everywhere and fix the docstring or the cap.

12. **The `/facts` list is unbounded.** Performance. `library.py:202-207`. It returns every fact for the user. Paginate it and filter by `file_id`.

13. **Deletes run N+1 queries and N sequential storage calls, and swallow errors.** Performance/Logic.
    - `library.py:110-127` and `171-178`: per-file and per-attachment queries, plus one storage `remove` call per attachment.
    - `except Exception: pass` hides orphaned storage objects.
    - `delete_file` doesn't delete `ChatSession` rows that reference the file. They only store the name, so that is fine, but the deleted file's content stays in history.
    - Fix: batch the paths into one `remove([...])` call, use bulk deletes or `ON DELETE CASCADE`, and log failures.

14. **The `get_public_url` loop runs once per attachment.** Performance (minor). `library.py:269-272`. It is local string building in supabase-py, so it's cheap. Note: the bucket must be public for these URLs to work, which makes every attachment world-readable if its path is guessable (`attachments/{user_id}/{file_id}/{uuid}`, and the uuid keeps it unguessable). Consider signed URLs for private notes.

15. **Upload parses the document synchronously in the request.** Performance. `upload.py:111-118`. `extract_text_from_file` (PDF/PPTX/DOCX) runs before responding. It is a `def` route so it occupies a threadpool worker, not the loop, but large PDFs make uploads slow. It could move into the background task along with fact extraction.

16. **The background task gets its DB session via `next(get_db())`.** Logic. `upload.py:40`. It works, but it bypasses the generator's `finally` (closed manually at line 66). If the process restarts, a file can sit in `processing` forever, because nothing ever re-queues or times out stuck files. Add a startup sweep, or show "processing for over N minutes" as failed.

17. **Re-uploading never replaces facts, and `markdown_content` edits never re-extract.** Logic. Facts reflect the original upload only. After a user edits a note, `/facts` goes stale. Document this or re-run extraction on save, debounced.

18. **Chat `file_id` that is missing or someone else's is silently ignored.** Logic. `chat.py:86-94`. A bad `file_id` produces a "General Knowledge" chat instead of a 404.

19. **Chat image attachments are unbounded and read via PIL with no size check.** Security/Performance. `chat.py:100-108`. This allows decompression bombs: PIL's default `MAX_IMAGE_PIXELS` only warns. Text attachments are fully decoded into the prompt with no cap.

20. **Pool sizing.** Performance. `database.py:17-23`: `pool_size=5, max_overflow=10`. The comment mentions pgbouncer `prepared_statement_cache_size=0`, but nothing configures it (it's irrelevant for psycopg2, so the comment is misleading). Under a blocked event loop the pool isn't the bottleneck. With many threadpool requests each holding a session during a slow Supabase auth call, connections are held across network I/O. Resolve auth before taking a DB session.

### Low

21. **Dormant, import-broken modules still in the tree.** Logic/maintainability. This still holds from the prior audits:
    - `api/generate.py` vs `api/generation.py`
    - `services/revision_engine.py` vs `revision_service.py`
    - `utils/parser.py` (LLM JSON) vs `services/parsers.py` (wrapper) vs `services/document_parser.py` (live)
    - `pdf_service.py` (orphan)
    - `generation_engine.py`, which imports the deleted `services/renderer`
    - `capability_mapper.py`, which has a wrong import
    - `gemini_service.py`, `llm_service.py`, `job_service.py`, `embeddings_service.py`, `study_assistant_service.py`
    - Routers `projects`, `hierarchy`, `study`, `revision`, `settings`, `status`

    None are mounted. Also, `main.py` defines its own `/api/status`, which duplicates the dead `api/status.py`. Fix: delete them or move them to `legacy/`, and add an import-all smoke test.

22. **`job_service` races and leaks.** Logic (dormant). An in-memory dict means state is lost on restart and isn't shared across workers. Cleanup only runs in `create_job`. Mutations are unsynchronised (`+=` across background threads). `fail_job` doesn't clear progress. This only matters if the pipeline is revived; use DB or Redis then.

23. **`create_folder`/`update_folder` return `db_folder.__dict__`, which includes `_sa_instance_state`.** Logic. `library.py:79-81,96-98`. It works through response_model filtering but is fragile. Also, the `update_folder` count isn't filtered by user (harmless after finding 7 is fixed).

24. **Status is a free-form string (`"failed: <reason>"`).** Logic. `upload.py:23`, `schema.py` File.status. Clients have to prefix-match. Use a separate `status` enum plus a `status_reason` column.

25. **`requirements.txt` drift** (from the prior audit). Pins don't match the venv, and `openai`/`python-docx` are missing. Verify with `pip install -r` in a clean venv.

## Recommendations (order)

1. Make the chat and attachment routes threadpool (`def`) or truly async. This is the cheapest fix and has the most global effect.
2. Verify JWTs locally and cache the user id.
3. Stop returning `markdown_content` from PUT. Move base64 images to storage URLs.
4. Cap and trim chat context and history.
5. Fix the folder ownership check and the invite-code fallback.
6. Add pagination, then clean up the dead modules behind an import smoke test.
