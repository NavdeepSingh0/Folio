# Phase 5 QA: Backend security (#15, #16, #31), re-run after review fixes

Scope: the uncommitted changes in `Backend/app/api/library.py`, `Backend/app/api/auth.py` and `Backend/app/main.py`. This run includes the review fixes: generic signup error with server-side logging, comparing the invite code as bytes, and dropping `*` from `CORS_ORIGINS`. Web and mobile were not changed in this phase, so they were skipped.

## What ran

| Check | Result | Details |
|---|---|---|
| `python -c "import app.main"` (Backend venv) | PASS | Imports cleanly. The only output is the existing pydantic `ArbitraryTypeWarning`, which is unrelated to this phase. Default `cors_origins` = `['http://localhost:3000', 'http://localhost:5173', 'http://localhost:8081']`. |
| Backend test suite | N/A | There is no test suite. `test_generation.py`, `test_openrouter.py` and `test_parser.py` are ad-hoc scripts that call external LLM APIs, so they were not run. |
| Targeted checks (temporary TestClient script, in-memory SQLite via `StaticPool`, `get_db` and `get_current_user_id` overridden to user 1, Supabase `sign_up` mocked) | PASS (30/30) | Breakdown below. |

The first run showed 26/30, with 4 failures as 500s. The traceback showed a `ResponseValidationError` caused by the harness's seed rows: they had `original_filename`/`file_size` set to `None`, but `FileSummaryResponse` requires strings. Real upload rows always set these fields. After fixing the seed data, all 30 checks passed. This was a harness problem, not a defect in the code.

### #15: `update_file` folder ownership (8/8 PASS)
- Moving a file into user 2's folder returns `404 {"detail":"Folder not found"}`, and the file's `folder_id` stays `None`.
- Moving into a folder that doesn't exist returns 404.
- A rejected move that also sends a `name` changes nothing (the name stays `f`). So the check runs before any field is assigned.
- Moving into the user's own folder returns 200 and the change is saved.
- `folder_id: null` (unassign) returns 200. A rename without `folder_id` returns 200.
- Updating another user's file still returns 404, and that file's folder is unchanged.

### #16: Invite code fails closed, no error leak (10/10 PASS)
- With `INVITE_CODE` unset, `secret_code: "valhalla_2024"` gets `403 {"detail":"Thou art not worthy!"}` and `sign_up` is never called. The response doesn't mention the env var or the old default.
- An empty code is rejected whether `INVITE_CODE` is unset or set to `""`.
- With `INVITE_CODE=s3cret`, a wrong code returns 403 and the correct code returns 200 (`sign_up` is called).
- A non-ASCII code (`café`) returns 403, not 500. That fixes earlier finding 3. A non-ASCII `INVITE_CODE` matched with the same value returns 200.
- When Supabase raises `Exception("internal supabase detail XYZ")`, the response is `400 {"detail":"Signup failed"}` with no internal text. That fixes earlier finding 2. The code logs the error with `logger.exception("Signup failed")`; I confirmed this in the diff, but the log output itself was suppressed during the run.
- The comparison uses `hmac.compare_digest` on UTF-8 bytes.

### #31: CORS uses explicit origins (12/12 PASS)
- `allow_origins` is an explicit list with no `*` and no `allow_origin_regex`. `allow_credentials=True`.
- A preflight from `http://localhost:5173` returns 200, echoes the origin and sends `Access-Control-Allow-Credentials: true`.
- A preflight from `https://evil.example` returns 400 with no `Access-Control-Allow-Origin` header. A simple GET from that origin also gets no such header.
- A request with no `Origin` header (native mobile) returns 200.
- `CORS_ORIGINS=" https://folio.example.com , ,https://b.example "` is trimmed and empty entries are dropped. That origin is allowed, and the default `localhost:5173` is rejected (400).
- `CORS_ORIGINS="*,https://folio.example.com"` becomes `['https://folio.example.com']` and prints a warning. `CORS_ORIGINS="*"` becomes `[]`, so foreign origins still get no `Access-Control-Allow-Origin` header. That fixes earlier finding 5.

## Remaining notes (non-blocking)
1. **Differences from `phased-plan.md`:**
   - With `INVITE_CODE` unset, signup returns 403, not 503 "Signup disabled".
   - The env var is `CORS_ORIGINS`, not `ALLOWED_ORIGINS`.
   - The defaults are `3000,5173,8081`, so Vite preview on `4173` isn't allowed by default.

   This all still meets the QA brief.
2. **Signup is disabled locally until configured.** `Backend/.env` contains only `DATABASE_URL`, `SUPABASE_URL`, `SUPABASE_KEY` and `GEMINI_API_KEY` (I checked key names only). Without `INVITE_CODE`, signup returns 403, which is intended. The commit notes should say to set `INVITE_CODE` and to set `CORS_ORIGINS` to the production web origin before deploying.
3. **The wildcard warning uses `print`**, not the logging module. This is cosmetic.
4. **Tracked `.pyc` files are modified** (`app/__pycache__/main.cpython-313.pyc`, `app/api/__pycache__/library.cpython-313.pyc`). Leave them out when staging this phase's commit.

## Limitations
- No live server, Supabase or Postgres was used. The ownership checks ran against in-memory SQLite with dependency overrides, and Supabase `sign_up` was mocked. `import app.main` runs `create_all` against the configured `DATABASE_URL`, which doesn't alter existing tables.
- CORS was checked with Starlette TestClient requests (including preflights), not in a real browser. The env-var cases were tested by reloading `app.main` with patched environment variables.
- Cleanup: the temporary script `Backend/_qa_phase5_tmp.py` was deleted, and no `INVITE_CODE` or `CORS_ORIGINS` variables remain set in the shell.

## Overall: PASS
All three targeted checks pass:
- A move into a folder the user doesn't own is rejected.
- With `INVITE_CODE` unset, signup rejects `valhalla_2024` with a generic error.
- CORS uses an explicit origin list from the environment, with no wildcard.

Review findings 2 (exception leak), 3 (non-ASCII 500) and 5 (`*` via env) are now fixed and verified.
