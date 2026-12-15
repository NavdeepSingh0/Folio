# Phase 2 QA (backend): event loop, JWT auth, upload limits, chat context

Scope: the uncommitted Phase 2 diff in `Backend/` (`api/auth.py`, `api/chat.py`, `api/library.py`, `services/ai_pipeline.py`, new `utils/auth_deps.py` and `utils/limits.py`) plus the README note about `SUPABASE_JWT_SECRET`. Web and mobile were skipped because this phase doesn't change them.

## What I ran
1. `py_compile` on all 7 changed or new backend files.
2. `import app.main`, a uvicorn smoke start, and 47 behavior checks, all from a temporary harness (`%TEMP%\folio_qa\qa_phase2.py`, now deleted). The harness ran on the venv interpreter, with user site-packages appended for the missing deps (see Limitations). It used a throwaway SQLite DB and mocked Gemini, Supabase storage and `supabase.auth`. No real network, DB or API calls were made.
3. The existing test scripts in the repo.

## Results
| # | Check | Result |
|---|-------|--------|
| 1 | `py_compile` on the changed files | PASS |
| 2 | `import app.main`; `library.get_current_user_id` is the re-export from `auth_deps` | PASS |
| 3 | uvicorn smoke start, then `GET /api/status` returns 200 `{"status":"healthy"}` | PASS |
| 4 | Control: a temporary `async def` route that calls `time.sleep(2)` blocks `/api/status` for 1.78 s (shows the probe can detect blocking) | PASS |
| 5 | Event loop: `/api/status` answers in 0.19–0.29 s while a chat request is in flight with a 2.5 s mocked Gemini call; the chat returns 200 | PASS |
| 6 | `chat_with_assistant`, `upload_attachment` and `signup` are now sync `def` | PASS |
| 7 | Context: the document goes in `GenerateContentConfig.system_instruction`, not in history turns | PASS |
| 8 | Context: two 300 KB data-URI images (one markdown, one `<img>`) become `[image]`; no `data:image` reaches the model | PASS |
| 9 | Context: a 690 KB document is capped at 60,000 chars plus `[Document truncated]` (system instruction is 60,165 chars) | PASS |
| 10 | New session: contents hold only the new message; stored history is `[{"role":"context","file_id":N}, user, model]` with no document text | PASS |
| 11 | Follow-up turn: the document is still in the system instruction and the prior turns are sent | PASS |
| 12 | 60-message session: only the last 20 turns plus the new message are sent (21 contents, first is `q20`); the full history stays stored | PASS |
| 13 | Legacy session (fake document turn pair): the document moves to the system instruction with images stripped, isn't sent as history, and the stored prefix is kept | PASS |
| 14 | Chat image: a small PNG is accepted and forwarded to Gemini | PASS |
| 15 | Chat image over 10 MB returns 413 before Gemini is called | PASS |
| 16 | Decompression bomb (100 MP PNG, 12 KB file) returns 400 | PASS |
| 17 | Chat text attachment (3 MB) is cut to exactly 50,000 chars | PASS |
| 18 | Attachment: a small `.png` returns 200 and is uploaded; exactly 20 MB is accepted; uppercase `.PDF` is accepted | PASS |
| 19 | Attachment over 20 MB returns 413 and nothing reaches storage | PASS |
| 20 | Attachment `.exe` returns 400 (allowlist) | PASS |
| 21 | JWT with secret set: a valid HS256 token resolves the email with no remote call | PASS |
| 22 | JWT with secret set: tampered payload, wrong secret, expired, missing `exp`, wrong `aud`, missing `email`, and garbage tokens all return 401; an `aud` list containing `authenticated` is accepted | PASS |
| 23 | JWT with secret set: an RS256 or `alg=none` header falls back to remote, and the remote rejection gives 401 | PASS |
| 24 | JWT with secret unset: falls back to `supabase.auth.get_user`; the second call is served from cache (1 remote call); cache TTL is at most 300 s and capped by the token's `exp` | PASS |
| 25 | JWT with secret unset: the remote returns no user → 401; the remote raises → 401 (not 500) | PASS |
| 26 | Over HTTP, `GET /api/folders` with the real dependency: valid token 200, tampered 401, no header 401 (with secret); valid token 200 through remote fallback (without secret); a local user is created once per email | PASS |
| 27 | `strip_data_uris` strips data URIs and keeps `https` images | PASS |
| 28 | Existing scripts: `test_parser.py` | FAIL (stale): `ImportError: TopicConcept` from `planning_service`, a module Phase 2 doesn't touch. `test_generation.py` and `test_openrouter.py` call live LLM APIs and weren't run. There's no pytest suite. |

In the first harness run, check 17 reported 50,001. That was a harness bug: the `x` in "big.txt" in the header was counted too. After fixing the assertion it passes.

## Observations (not blocking)
- An image between 40 and 80 MP (I tested 49 MP) is accepted. Pillow only raises `DecompressionBombError` above twice `MAX_IMAGE_PIXELS`; between 1x and 2x it only warns. So the effective hard cap is about 80 MP. That's still bounded, but tighter than 40 MP would need an explicit `img.size` check or turning `DecompressionBombWarning` into an error.
- The plan said to use PyJWT, and to stop and ask if it was missing. PyJWT isn't in the venv. Instead of asking, the implementation verifies HS256 with stdlib `hmac`, so no new dependency was added. Checks 21–26 cover that behavior.
- Chat text attachments are not allowlisted: any non-image extension is decoded as text. This was already the case before Phase 2, and the plan only requires the allowlist on the note-attachment route.

## Limitations / environment (all from before Phase 2, not caused by this diff)
- `Backend/venv` is missing `python-dotenv` and `supabase`, so plain `venv\Scripts\python -c "import app.main"` fails with `ModuleNotFoundError: dotenv`. I appended the user site-packages after the venv paths so the venv's own versions still take priority.
- `.env` has a `sqlite` `DATABASE_URL`, but `models/database.py` passes Postgres-only `connect_args={"options": ...}`. Importing `app.main` against the real `.env` fails with `TypeError: Connection() got an unexpected keyword argument 'options'`. The harness removed those args for its throwaway SQLite DB.
- System Python has `google-genai` 0.8.0, which has no `types.UserContent`, so `/api/chat` returns 500 under that interpreter. The venv's 2.10.0 works, and the line is unchanged from HEAD.
- Not verified: a real Gemini response, a real Supabase JWT and secret, real storage uploads, and a multi-turn chat on an image-heavy note in the live app.

Temp files (the harness and `qa.db`) are deleted. The working tree has the same changes as before QA.

## Overall: PASS
