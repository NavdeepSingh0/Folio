# Backend security hardening: folder ownership, fail-closed invite, explicit CORS

Phase 5 fixes three backend security issues from the phased plan. `update_file` now refuses to move a file into a folder the caller doesn't own (#15). Signup no longer falls back to the hardcoded `valhalla_2024` invite code: if `INVITE_CODE` is unset or empty it returns 403, the comparison is constant-time on UTF-8 bytes, and Supabase errors are logged on the server with a generic 400 sent to the client (#16). CORS now reads an explicit origin list from `CORS_ORIGINS`, defaulting to the local dev servers. Any `*` entry is removed, so wildcard plus credentials can't come back through config (#31). The diff touches only `auth.py`, `library.py` and `main.py`, plus two tracked `.pyc` files. QA passed 30 out of 30 targeted TestClient checks.

Watch for: the tracked `.pyc` files must stay out of the commit (confirmed). Deployments need `INVITE_CODE` and `CORS_ORIGINS` set, or signup and browser access will be blocked (confirmed, by design).

**Verdict**: APPROVED

## High-level view

The ownership check runs before any field is assigned, so a rejected move leaves the file unchanged. Setting `folder_id` to null still unassigns the file. Unknown folders and foreign folders both return the same 404, so the response doesn't reveal whether another user's folder exists.

The invite path fails closed. `not EXPECTED_CODE` short-circuits before the comparison when the variable is unset or empty, and QA confirmed that `valhalla_2024` gets 403 without calling Supabase. The plan suggested 503 "Signup disabled". This uses 403 instead, which also avoids telling a caller that signup isn't configured.

CORS keeps `allow_credentials=True`, but origins are now an explicit, trimmed list. A config of only `*` becomes an empty list, which fails closed. Native mobile requests send no `Origin` header, so CORS doesn't affect them.

<details>
<summary>Issues (2)</summary>

1. **Tracked pycache in diff** — `main.cpython-313.pyc` and `library.cpython-313.pyc` are modified. Leave them out when staging, and consider untracking `__pycache__` later.
2. **Deploy config required** — set `INVITE_CODE` and `CORS_ORIGINS` in each deployed environment, and note this in the commit message. The defaults don't include Vite preview on port 4173.

</details>

<details>
<summary>Details</summary>

### Scope check

The diff contains only the three planned fixes and nothing unrelated. `extract_inline_images` and the rest of `update_file` are untouched. The wildcard warning uses `print` rather than `logger`, which is cosmetic.

</details>

<details>
<summary>File map</summary>

- `Backend/app/api/library.py`: target-folder ownership check in `update_file`
- `Backend/app/api/auth.py`: invite code required from env, `hmac.compare_digest` on bytes, generic signup error with server-side logging
- `Backend/app/main.py`: `CORS_ORIGINS` env list with local defaults, `*` dropped
- `Backend/app/**/__pycache__/*.pyc`: build artifacts, don't commit

Full diff: `git diff HEAD` (on top of 766010f).

</details>
