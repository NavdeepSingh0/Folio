# Backend unblocking, local JWT auth, upload limits, trimmed chat context (Phase 2)

Phase 2 changes three blocking `async def` routes (chat, note-attachment upload, signup) to sync `def`, so the sync Gemini and Supabase calls now run in the threadpool. It also adds byte, pixel and extension limits to uploads, moves auth into `utils/auth_deps.py`, and trims the chat context. Auth verifies HS256 tokens locally when `SUPABASE_JWT_SECRET` is set and caches results either way. The chat context change strips inline images, caps the document at 60k chars, sends it as `system_instruction`, and sends only the last 20 turns. The diff contains only items #2, #3, #14 and #30, and the remote `supabase.auth.get_user` fallback is still there. QA ran 47 harness checks and reported PASS.

Watch for: the plan said to use PyJWT or stop and ask, but the coder hand-rolled HS256 verification with `hmac` (confirmed, not blocking). `svg` and `html` are on the attachment allowlist (likely, low). The effective pixel cap is about 80 MP, not 40 MP (confirmed by QA, low).

**Verdict**: APPROVED

## High-level view

The threadpool switch is mechanical. Uploads are now read with `read_limited(max+1)` instead of `await file.read()`, which is what makes the size caps actually bound memory. QA confirmed that `/api/status` stays responsive while a chat request is in flight.

Auth keeps its old contract: invalid tokens get 401, and a local user is created on first sight. When the secret is set, HS256 tokens never cause a network call. Any other algorithm, or a missing secret, falls through to the remote check. Remote results are cached per token hash for at most min(300 s, token exp). Revocation now takes up to 5 minutes to take effect, which is the trade-off the plan accepted.

Chat sessions now store a `{"role":"context","file_id":N}` marker instead of the document text. The document is rebuilt from the DB on every turn, so edits to the note show up in existing sessions. Legacy sessions that stored the document as a fake first user/model turn pair are detected by their prefix. Their document text is moved into the system instruction, and the stored pair is kept unchanged.

<details>
<summary>Issues (3)</summary>

1. **Hand-rolled JWT instead of PyJWT** (confirmed, non-blocking): this departs from the plan's "stop and ask". The implementation checks the signature with constant-time comparison, accepts only `alg=HS256` (other algorithms fall back to remote), and requires `aud` and `exp`. It does not check `nbf`. Either accept this, or add PyJWT once `requirements.txt` changes are approved.
2. **Active content on the attachment allowlist** (likely, low): `svg` and `html` attachments could run script if the storage bucket serves them inline. Consider removing them or forcing a download content type.
3. **Pixel cap is ~80 MP** (confirmed by QA, low): Pillow only raises an error above 2× `MAX_IMAGE_PIXELS`. Add an explicit `img.size` check if 40 MP is meant as a hard limit.

</details>

<details><summary>Details</summary>

### Local HS256 verification in `auth_deps`

`_decode_local` returns `None` for any `alg` other than HS256. That sends the token to the Supabase remote check instead of trusting it, so `alg=none` cannot bypass verification (QA check 23). The signature check runs before the claims are trusted, `aud` may be a string or a list, and a missing `exp` is rejected. Remote failures and exceptions are mapped to 401 instead of 500, which is better than HEAD. The user cache keys on email with a 300 s TTL. If a local user row is deleted, it can be served stale for up to 5 minutes. That's acceptable given that the plan asked for this cache.

### Chat context marker and legacy detection

`prefix = stored[:len(stored) - len(history)]` keeps the marker, or the legacy turn pair, at the front of the stored history. `_history_to_contents` now drops any role other than `user` or `model`, so the marker never reaches Gemini. If the context file has been deleted, the session keeps working without a system instruction. That degrades gracefully.

### Upload limits

The extension check runs before the read. The 413 is returned before storage is touched (QA 19). Chat images go through `verify()` and are then reopened; `HTTPException` is re-raised, and other decode errors are still logged and skipped as before. Chat text attachments read at most 2 MB of raw bytes and keep 50k chars.

</details>

<details>
<summary>File map</summary>

- `Backend/app/api/auth.py`: signup is now sync.
- `Backend/app/api/chat.py`: sync route, context marker and legacy split, system instruction, 20-turn window, image and text limits.
- `Backend/app/api/library.py`: auth moved out and re-exported; attachment upload is sync, allowlisted and size-capped.
- `Backend/app/services/ai_pipeline.py`: `strip_data_uris`, `build_chat_system_instruction`, and the constants.
- `Backend/app/utils/auth_deps.py` (new): local HS256 check, remote fallback, caches.
- `Backend/app/utils/limits.py` (new): limits, allowlist, `read_limited`.
- `README.md`: documents `SUPABASE_JWT_SECRET`.

Full diff: `git diff` plus the two untracked utils files.
</details>
