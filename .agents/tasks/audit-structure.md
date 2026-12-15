# Folio: Repository Structure Audit

Read-only audit. Nothing in the repo was modified. Evidence comes from `git ls-files`, `git log`, a static AST import graph of `Backend/` (run from a temp script outside the repo), and targeted greps. Each finding is tagged **[verified]** (confirmed by command/grep/read) or **[inferred]** (reasoned, not executed).

Note: git refuses to run in this repo for the current Windows user ("dubious ownership"; the repo is owned by `Predator/ns708`). I ran every git command with a one-off `-c safe.directory=...` and did not change git config. If you see that error yourself, run `git config --global --add safe.directory C:/Users/Personal/Desktop/Documents/Hackathon/Folio` once.

---

## 1. Summary

The layout feels "here and there" because there are **two products in one tree**, and only the newer one is wired up:

- **StudyForge (June 26–28):** local-only, SQLite, Ollama/Gemini two-pass "educational engine" with planners, capability resolvers, renderers, revision/practice generators and many benchmark suites. `AGENTS.md`, `slice/`, `docs/` and most of `Backend/app/services` describe this one.
- **Folio (commit `3393ccd "Folio mk-1"`, July 4 onward):** a Supabase (Postgres + Auth + Storage) CRUD app with simple Gemini fact extraction and chat, a Vite web client (Vercel) and an Expo mobile client (EAS APK). The backend is deployed on Render. This is what actually runs.

The Folio pivot rewrote `models/database.py` (SQLite helpers → SQLAlchemy/Postgres) and cut `main.py` down to 3 routers, but left the whole StudyForge pipeline in place.

Key facts:

1. **Only 10 of 63 backend modules are reachable from `app/main.py`** [verified, AST graph]. The other ~50 are dead, and at least 9 of those **cannot even be imported**: they import names (`get_projects`, `save_project`, `DB_PATH`, `create_collection`, …) that no longer exist in `models/database.py`, or a module (`app.services.renderer`) that only exists as a stale committed `.pyc`.
2. **Chat is broken in production.** The web and mobile clients call `/api/chat`, `/api/chat/history` and `/api/chat/context`. `api/chat.py` implements them against the live Folio stack, but **it is not registered in `main.py`** and never was (`git log -S chat_router` returns nothing). [verified]
3. **Runtime data and build artifacts are committed:** 13 user uploads, 34 generated outputs, two SQLite DBs (5.4 MB + one 0-byte), 70+ `__pycache__/*.pyc` files, a 53 MB `folio.apk`, and `tsconfig.app.tsbuildinfo`. The root `.gitignore` is partly corrupt: it starts with a literal `(empty)` line, and its `android/`/`ios/` lines are UTF-16 with null bytes, so git never matches them. [verified]
4. **The docs are stale and duplicated.** `AGENTS.md` describes a local, no-auth, SQLite/Ollama/Docker app with lowercase `frontend/` and `backend/` that doesn't exist. `AGENTS.md` is byte-identical to `slice/AGENTS.md`. `CONTEXT-LOG.md` and `PIPELINE_DECISIONS.md` exist both at the root and in `docs/` with slight drift. Root `SLICE-12.MD` is an older draft of `slice/SLICE-12.MD`. [verified]
5. **Frontend has ~1,400 lines of orphaned components** (`Sidebar.tsx`, `MarkdownRenderer.tsx`, `SettingsModal.tsx`, `CustomSelect.tsx`, the whole `components/ui/` folder, both hooks). **Mobile is a real app** (Expo Router, about 3.3k lines) with some Expo-template leftovers. [verified]

Recommended direction: archive the StudyForge pipeline (git tag, then delete it from `main`). Shrink `Backend/app` to the live Folio modules plus `chat.py`. Stop tracking runtime data. Collapse docs into `docs/`. Optionally lowercase the top-level folders as a separate, coordinated step, since Render, Vercel and EAS root-directory settings reference the current casing.

---

## 2. Actual tree vs. AGENTS.md

### 2.1 Actual tree (depth ~3; skips node_modules/.git/__pycache__/venv/android/.expo) [verified]

```
Folio/
├── .agents/                      (workflow scratch, untracked, not ignored)
├── .gitignore                    (corrupt, see §3.3)
├── AGENTS.md                     (StudyForge-era, == slice/AGENTS.md)
├── CONTEXT-LOG.md                (≈ docs/CONTEXT-LOG.md)
├── PIPELINE_DECISIONS.md         (≈ docs/PIPELINE_DECISIONS.md)
├── README.md                     (Folio-era, partly inaccurate)
├── SLICE-12.MD                   (old draft of slice/SLICE-12.MD)
├── docs/       CONTEXT-LOG.md, PIPELINE_DECISIONS.md
├── slice/      AGENTS.md, SLICE-01..12 (mixed .md/.MD, "SLLICE-11.5.md" typo), old_Workspace.tsx
├── Uploads/    3.1.3.pptx, 3.1.4.pptx, 3 .md study guides   (benchmark fixtures)
├── Backend/
│   ├── .env                      (ignored ✔)
│   ├── venv/                     (ignored only via venv's own .gitignore)
│   ├── app/
│   │   ├── main.py
│   │   ├── api/        auth, chat, generate, generation, hierarchy, library, projects,
│   │   │               revision, settings, status, study, upload   (no __init__.py)
│   │   ├── config/     capability_profiles, educational_policy, educational_signal_profiles,
│   │   │               generation_principles
│   │   ├── models/     advanced_practice, database, document_profile, educational_signals,
│   │   │               folio, job, pydantic_schemas, revision, schema
│   │   ├── prompts/    advanced_practice_prompt
│   │   ├── renderers/  __init__, cheatsheet, flashcard, markdown, mcq, recall
│   │   ├── services/   25 modules (see §4)
│   │   └── utils/      parser.py, supabase_client.py
│   ├── benchmark/      44 files: ~20 scripts + ~24 .md/.json outputs (v1..v6)
│   ├── data/           settings.json, studyforge.db (5.4 MB SQLite)
│   ├── output/         41 generated .md files (34 tracked)
│   ├── uploads/        49 user uploads (13 tracked)
│   ├── benchmark_engines.py, benchmark_final.py, benchmark_out.txt
│   ├── test_generation.py, test_openrouter.py, test_parser.py
│   ├── requirements.txt, start.ps1
│   └── studyforge.db             (0 bytes)
├── Frontend/
│   ├── .env (ignored ✔), .gitignore, .oxlintrc.json, README.md (Vite template)
│   ├── dist/ (ignored ✔), public/ (favicon*, icons.svg, folio.apk 53 MB, StudyForge.apk 145 B)
│   ├── src/  App.tsx, App.css, main.tsx, index.css, api.ts, supabase.ts, vite-env.d.ts
│   │         assets/ components/ components/ui/ contexts/(empty, untracked) hooks/ lib/ pages/ store/
│   ├── package.json, package-lock.json, tsconfig*.json, tsconfig.app.tsbuildinfo, vercel.json, vite.config.ts
└── Mobile/
    ├── .claude/settings.json, AGENTS.md (Expo note), CLAUDE.md ("@AGENTS.md"), LICENSE
    ├── App.tsx, index.ts          (Expo template, unused)
    ├── app/  _layout, auth, index, test-theme, library/{index,[folderId]}, note/[fileId],
    │         settings/{index,profile}
    ├── src/  api.ts, cache.ts, supabase.ts, components/{…, mobile/}, services/, store/
    ├── assets/ (icons, mock.pdf), base64.txt (base64 PDF)
    ├── android/ (ignored via Mobile/.gitignore ✔), app.json, eas.json, babel/metro/tailwind configs
```

### 2.2 Divergences from AGENTS.md "Folder Structure" [verified: `AGENTS.md` lines 12–65]

| AGENTS.md says | Reality |
|---|---|
| Root `StudyForge/` | Repo/product is `Folio` |
| `frontend/`, `backend/` (lowercase) | `Frontend/`, `Backend/`, plus `Mobile/` (not mentioned) |
| `frontend/src/types/`, `utils/` | Don't exist. Has `store/`, `contexts/` (empty) and `api.ts`/`supabase.ts` at the `src/` root |
| `backend/uploads/`, `backend/output/` | Exist, but **tracked in git** even though they're ignored |
| `docker-compose.yml` at root | Doesn't exist. Deploys go to Render (backend), Vercel (`Frontend/vercel.json`) and EAS (`Mobile/eas.json`) |
| `.env` at root | No root `.env`. There are three per-app `.env` files (see §5) |
| SQLite, no auth, Ollama, local only | Postgres via Supabase (`models/database.py`), Supabase Auth (`api/auth.py`, `get_current_user_id`), Gemini (`services/ai_pipeline.py`, `api/chat.py`), hosted on `onrender.com` (`Mobile/src/api.ts:1`) |
| Not listed | `Backend/app/config`, `prompts`, `renderers`, `benchmark/`, `data/`; top-level `slice/`, `docs/`, `Uploads/` |
| Endpoints `/status`, `/download`, `DELETE /uploads` | Live endpoints are `/api/folders*`, `/api/files*`, `/api/attachments*`, `/api/facts`, `/api/upload`, `/api/auth/signup`, `/api/status` |

---

## 3. Root clutter, casing, runtime data, .gitignore

### 3.1 Duplicate or misplaced docs [verified via MD5 and `git diff --no-index -w`]

| File | Duplicate of | State |
|---|---|---|
| `AGENTS.md` | `slice/AGENTS.md` | Byte-identical (MD5 `A96B4642`) |
| `CONTEXT-LOG.md` | `docs/CONTEXT-LOG.md` | Diverged by 7 / 5 lines |
| `PIPELINE_DECISIONS.md` | `docs/PIPELINE_DECISIONS.md` | Identical ignoring whitespace (CRLF vs LF) |
| `SLICE-12.MD` | `slice/SLICE-12.MD` | Root copy is the older draft (5.8 KB, last touched in `271002c`). The `slice/` copy is 7.9 KB, updated in `27c86d2` |
| `slice/old_Workspace.tsx` | — | Source code inside a docs folder |
| `slice/SLLICE-11.5.md` | — | Filename typo |
| `Frontend/README.md` | — | Unmodified Vite template |
| `Mobile/AGENTS.md`, `Mobile/CLAUDE.md`, `Mobile/.claude/` | — | Agent tooling for Expo; fine to keep, but should be intentional |

Casing: top-level folders are PascalCase (`Backend`, `Frontend`, `Mobile`, `Uploads`) next to lowercase `docs`, `slice`. Slice files mix `.md`/`.MD`. `components/ui/` mixes `Button.tsx` with `accordion.tsx`. `Backend/uploads` vs top-level `Uploads` is a casing collision that only works because Windows is case-insensitive. [verified]

### 3.2 Runtime data and artifacts tracked in git [verified: `git ls-files`]

| Path | What | Tracked count / size |
|---|---|---|
| `Backend/uploads/*` | User-uploaded pptx/pdf | 13 files (49 on disk) |
| `Backend/output/*` | Generated notes + reports | 34 files (41 on disk) |
| `Backend/data/studyforge.db` | StudyForge SQLite DB | 5.4 MB |
| `Backend/studyforge.db` | Stray empty DB | 0 B |
| `Backend/data/settings.json` | Written by dead `api/settings.py` | 1 |
| `Backend/**/__pycache__/*.cpython-313.pyc` | Bytecode | ~75 files, including stale ones whose `.py` no longer exists (`api/project`, `services/renderer`, `services/revision_enrichment_service`, `prompts/revision_prompts`) |
| `Backend/benchmark/*_output.md`, `*_report.md`, `*.json`, `Backend/benchmark_out.txt`, `Backend/output/benchmark_findings.md`, `generation_report.md` | Benchmark output | ~25 files |
| `Frontend/public/folio.apk` | Release APK | **53 MB**. It also gets copied into `dist/` and every Vercel deploy |
| `Frontend/public/StudyForge.apk` | Placeholder | 145 B; `Home.tsx:46` links only to `/folio.apk` |
| `Frontend/tsconfig.app.tsbuildinfo` | TS build cache | 1 |
| `Mobile/base64.txt` | Base64-encoded PDF (`JVBERi…`), debug leftover | 35 KB, unreferenced |
| `Uploads/*` | Benchmark fixtures (used as `../Uploads/3.1.4.pptx` by `benchmark/*.py`) | 5 files |

Privacy note [inferred]: `Backend/uploads/` and `Backend/data/studyforge.db` may contain real course material or user data, and the repo has a GitHub remote (`NavdeepSingh0/Folio`). Removing these from the index does not remove them from history.

### 3.3 .gitignore coverage [verified: raw bytes of `.gitignore`]

Root `.gitignore` bytes decode to:

```
(empty)            <- literal junk line
.env
__pycache__/
uploads/
output/
\0a\0n\0d\0r\0o\0i\0d\0/\0 ...   <- UTF-16LE "android/", "ios/": never match
```

- `__pycache__/`, `uploads/` and `output/` are listed, but those files were committed before the rule existed, so they're still tracked. A `git rm -r --cached` is needed.
- Missing: `venv/`/`.venv/`, `*.db`/`*.sqlite`, `*.pyc`, `Backend/data/`, `*.tsbuildinfo` (Frontend), `*.apk`, `.agents/`, `.DS_Store`, `benchmark` outputs, `.env.*` (keeping `!.env.example`).
- `.env` files are **not tracked** ✔ (`git ls-files` has no `.env`). Backend `venv/` is untracked only because Python 3.13 writes a `.gitignore` inside the venv.
- `Mobile/.gitignore` already handles `/android`, `/ios`, `*.tsbuildinfo`. `Frontend/.gitignore` handles `dist` but not `*.tsbuildinfo` or `.env`; the root `.env` rule covers it.

---

## 4. Backend module overlap: what's live vs dead

### 4.1 Live set [verified: AST reachability from `app.main`]

```
app.main
├── app.api.auth            -> utils.supabase_client
├── app.api.library         -> models.database, models.schema, models.pydantic_schemas, utils.supabase_client
├── app.api.upload          -> models.*, services.document_parser, services.ai_pipeline, api.library
├── app.models.database     (SQLAlchemy engine on DATABASE_URL = Supabase Postgres)
├── app.models.schema       (ORM: User, Folder, File, Fact, Attachment, ChatSession)
└── app.models.pydantic_schemas (API DTOs incl. Chat*)
```

That's 10 modules. **`app.api.chat` should be live**: it uses only live modules (`models.schema.ChatSession`, `pydantic_schemas.ChatContextRequest`/`ChatSessionResponse`, `api.library.get_current_user_id`) and is called by `Frontend/src/pages/StudyScreen.tsx:667,692`, `StudyChatsScreen.tsx:16` and `Mobile/src/components/mobile/ChatBottomSheet.tsx:96`. It's missing only from `main.py`. [verified]

### 4.2 Dead modules, by cluster [verified unless marked]

"Broken" means static analysis shows the module imports a name or module that doesn't exist, so it would raise `ImportError` if anything imported it.

| Cluster | Files | Status |
|---|---|---|
| **Generate endpoints** | `api/generate.py` (POST `/generate`, streaming LegacyEngine/TwoPassBatchEngine) | Dead + **broken** (via `generation_engine`) |
| | `api/generation.py` (two-pass job pipeline + lazy practice pass) | Dead + **broken**: `save_project`, `get_project`, `update_project`, `cache_learning_object`, `update_cached_learning_object` missing from `models.database` (line 21); `TopicConcept` missing from `models.folio` (line 110) |
| **Generation services** | `services/generation_engine.py` | Dead + **broken**: `app.services.renderer` doesn't exist (only a stale `.pyc`); `get_cached_learning_objects`/`cache_learning_object` missing |
| | `services/generation_service.py`, `planning_service.py`, `capability_resolver.py`, `educational_context_builder.py`, `educational_signal_builder.py`, `document_intelligence.py`, `advanced_practice_service.py`, `revision_engine.py`, `job_service.py`, `prompt_service.py`, `chunking_service.py`, `preprocessing_service.py`, `embeddings_service.py`, `study_assistant_service.py`, `revision_service.py`, `context_service.py` | Dead. `context_service` is **broken** (`get_projects`, `get_project`, `get_chapters`, `get_units` missing) |
| | `services/capability_mapper.py` | Dead, imported by nobody, **broken** (`EducationalAnalysis` lives in `models.document_profile`, not `models.folio`) |
| **LLM clients** | `services/ai_pipeline.py` | **Live** (upload fact extraction). `google-generativeai` SDK, `gemini-1.5-flash` |
| | `api/chat.py` | Should be live (see above). `google-generativeai`, `gemini-1.5-pro` |
| | `services/gemini_service.py` | Dead. New `google-genai` SDK, `gemini-2.5-flash`, plus OpenRouter via `openai` (**not in requirements.txt**) |
| | `services/llm_service.py` | Dead. Chunked streaming wrapper over `gemini_service` |
| **Parsers** | `services/document_parser.py` | **Live**. Path-based: pdf/docx/md/txt/code/images. **No PPTX branch** |
| | `services/pdf_service.py` | Dead, imported by nobody. Bytes-based pdf+pptx |
| | `services/document_structure_service.py` + `services/parsers.py` | Dead. Slide-structured pdf/pptx extraction (`ExtractedDocument`) |
| | `utils/parser.py` | Dead. LLM JSON-response parser (`parse_generation_response`), not a document parser |
| **Models** | `models/schema.py` (ORM) + `models/pydantic_schemas.py` (DTOs) | **Live** |
| | `models/folio.py`, `document_profile.py`, `educational_signals.py`, `advanced_practice.py`, `revision.py`, `job.py` | Dead (pipeline Pydantic models) |
| **Renderers** | `app/renderers/*` (5 renderers + `__init__`) | Dead (used only by dead `api/generation`, `revision_engine`) |
| | `services/renderer.py` | **Doesn't exist**, but is still imported by `generation_engine` and 4 benchmark scripts. Only a stale tracked `.pyc` remains |
| **Revision** | `api/revision.py` → `services/revision_service.py`; `services/revision_engine.py` | Dead. `revision_expansion_service`/`revision_enrichment_service` exist only as stale `.pyc` |
| **Other routers** | `api/projects.py` (broken: 7 missing DB names + `DB_PATH`), `api/hierarchy.py` (broken: 15 missing DB names), `api/study.py` (broken: `get_projects`), `api/status.py`, `api/settings.py` (writes `data/settings.json`, no client calls it) | Dead. All were unregistered in `3393ccd` |
| **Config/prompts** | `app/config/*` (4 files), `app/prompts/advanced_practice_prompt.py` | Dead (pipeline-only) |

### 4.3 Scripts mixed into app code [verified]

- `Backend/benchmark_engines.py`, `Backend/benchmark_final.py`: need `langchain_ollama` (not in requirements). `benchmark_final` imports `LegacyGenerationEngine`, which doesn't exist.
- `Backend/test_generation.py` (imports nonexistent `app.models.hierarchy`), `test_parser.py` (imports nonexistent `TopicConcept`), `test_openrouter.py` (needs `openai`). None are pytest tests; all three are ad-hoc scripts.
- `Backend/benchmark/`: ~20 scripts (`production_validation` v1–v6, `revision_validation` v1–v2, `run_phase5`, `diagnostic_pipeline`, `minimal_test`, `test_renderer`, `test_schema`, …) next to their outputs. All depend on the dead pipeline, and 10 of them import the nonexistent `DB_PATH` or `services.renderer`.
- No `app/__init__.py` or subpackage `__init__.py`, except `renderers/`. Imports work as implicit namespace packages, but that's unconventional and confuses tooling such as pytest rootdir and mypy. [verified via ls-files; tooling impact inferred]

---

## 5. Project hygiene [verified unless marked]

| Item | State |
|---|---|
| `requirements.txt` | Exists (`Backend/requirements.txt`). Mixes pinned and unpinned (`SQLAlchemy>=2.0.35`). Ships **two Gemini SDKs** (`google-generativeai==0.8.5` and `google-genai==0.8.0`). Missing `python-docx` (so `document_parser.extract_text_from_docx` hits `NameError` on `docx`), `openai`, `langchain-ollama`. Has blank-line gaps that look like hand edits. No dev requirements. |
| pyproject / lockfile (Python) | None |
| JS lockfiles | `Frontend/package-lock.json`, `Mobile/package-lock.json` ✔ |
| docker-compose / Dockerfile | None (AGENTS.md claims one). There's no `render.yaml` either; Render config lives only in the dashboard [inferred] |
| Tests | No `tests/` anywhere, no pytest config, no frontend tests |
| Scripts | `Backend/start.ps1` only (Windows-only; exports `OPENROUTER_API_KEY`, which no live code uses) |
| `.env.example` | None in any app. Key names needed: Backend `DATABASE_URL`, `SUPABASE_URL`, `SUPABASE_KEY`, `GEMINI_API_KEY` (plus optional `INVITE_CODE` read in `api/auth.py`). Frontend `VITE_SUPABASE_URL`, `VITE_SUPABASE_ANON_KEY` (plus optional `VITE_API_URL`, read in `src/api.ts`). Mobile `EXPO_PUBLIC_SUPABASE_URL`, `EXPO_PUBLIC_SUPABASE_ANON` (plus optional `EXPO_PUBLIC_API_URL`) |
| `.gitattributes` | None. Mixed CRLF/LF (git warns on `CONTEXT-LOG.md`, `PIPELINE_DECISIONS.md`) |
| CI | None |
| README accuracy | Mostly matches Folio, with errors: says uploads go to **Supabase Storage**, but `api/upload.py` writes to local `uploads/` (only attachments go to Storage). Says the DB uses **UUID PKs**, but `schema.py`/DTOs use `int` ids. Describes a "Notes" table with `content`/`original_text`, but the ORM is `File` with `markdown_content`. Mentions a "Chat Messages table", but the ORM stores a JSON `history` blob on `ChatSession`. Claims "PDF/PPT" processing, but the live parser has no PPTX support. Has a broken `<img width="120 alt=…` attribute (missing quote). |

---

## 6. Frontend and Mobile organization

### 6.1 Frontend (`Frontend/src`) [verified by import grep]

Live: `main.tsx → App.tsx` routes to `pages/{Home, LibraryScreen, StudyScreen, UploadScreen, SettingsScreen, KnowledgeBaseScreen, StudyChatsScreen, AuthScreen}`, `components/{AppLayout, AuthGuard, StudyMarkdown}`, `lib/{cache, utils}`, `store/authStore`, `api.ts`, `supabase.ts`.

Orphaned, imported by nothing live:
- `components/Sidebar.tsx` (534 lines). It also hardcodes `http://localhost:8000/api/study/search`, an endpoint that doesn't exist.
- `components/MarkdownRenderer.tsx` (272), `components/SettingsModal.tsx` (87), `components/CustomSelect.tsx` (97; only used by Sidebar/SettingsModal).
- **All of `components/ui/`** (`Button`, `Command`, `Dialog`, `Input`, `Slot`, `Tooltip`, `accordion`). These are only used by Sidebar or by each other, so `@radix-ui/*`, `cmdk` and `class-variance-authority` are probably removable deps [deps part inferred].
- `hooks/useWorkspaceSettings.ts`, `hooks/useZoom.ts`.
- `App.css`, `assets/hero.png`, `assets/react.svg`, `assets/vite.svg`.
- `src/contexts/` (empty, untracked); `slice/old_Workspace.tsx`.

Layout issues: `api.ts` and `supabase.ts` sit at the `src/` root while `lib/` exists. `StudyScreen.tsx` is 719 lines and `LibraryScreen.tsx` 543, so they're candidates for `features/` splits later [inferred]. The `pages/` naming mixes `Home` with `*Screen`.

### 6.2 Mobile (`Mobile/`): a real app, not a stub [verified]

`package.json` `main: "expo-router/entry"`. 9 route files under `app/` (`_layout`, `auth`, `index`, `library/index`, `library/[folderId]`, `note/[fileId]`, `settings/index`, `settings/profile`, `test-theme`) plus about 2k lines in `src/` (components, Zustand stores, notifications service, MMKV cache, Supabase client, API client against `https://folio-g049.onrender.com/api`). It builds an APK via `eas.json`.

Leftovers:
- `App.tsx` + `index.ts`: Expo blank-template entry, unused because `main` is `expo-router/entry`.
- `app/test-theme.tsx`: a dev route that ships in production builds (Expo Router exposes every file in `app/`).
- `src/components/AssistiveBar.tsx`: imported by nothing.
- `assets/mock.pdf`, `base64.txt`: unreferenced debug artifacts.
- `src/components/mobile/` is a redundant "mobile" subfolder inside the mobile app, split arbitrarily from `src/components/`.
- `LICENSE` exists only in `Mobile/`, not at the repo root.

---

## 7. Code-level issues found along the way (structure-adjacent)

These came up while tracing imports. A separate code audit may cover them in more depth.

1. **Chat 404s**: `api/chat.py` router is never registered (§4.1). [verified]
2. **Mobile chat contract mismatch**: `ChatBottomSheet.tsx:96-98` reads `response.body.getReader()` (expects a stream), but the backend returns JSON `{session_id, message}`. `Mobile/src/api.ts` also sets `'Content-Type': 'multipart/form-data'` by hand. That drops the boundary, so the backend can't parse the form. [verified by reading; runtime effect inferred]
3. **PPTX uploads silently fail**: `document_parser.extract_text_from_file` has no `.pptx` branch. The binary falls to "read as text", raises, and `upload.py` stores `"Could not extract text…"` as the note body. The dead `pdf_service.py` and `document_structure_service.py` already contain working PPTX extraction. [verified by reading; runtime inferred]
4. **DOCX uploads fail**: `import docx` is wrapped in `try/except: pass`, and `python-docx` isn't in requirements. [verified]
5. **Upload path built from the client filename**: `os.path.join(UPLOAD_DIR, f"{user_id}_{file.filename}")` lets a crafted filename containing `../` escape the directory. The files also land on Render's ephemeral disk instead of Supabase Storage. [inferred risk]
6. **Deprecated or retired Gemini models**: live code uses `gemini-1.5-flash`/`gemini-1.5-pro` through the legacy `google-generativeai` SDK. Google has retired the 1.5 models, which would explain fact extraction or chat errors. Confirm against current Gemini docs. [inferred, external]
7. **Auth/CORS**: `api/auth.py` falls back to a hardcoded default `INVITE_CODE` in source when the env var is unset. `main.py` uses `allow_origins=["*"]` with `allow_credentials=True`. `get_current_user_id` makes a network call to Supabase Auth on every request. [verified by reading]

---

## 8. Proposed target tree

Decision: keep the three-app monorepo shape and lowercase the folder names, but do the case rename **last and separately**. It's cosmetic, and it touches external deploy settings.

Decision: archive StudyForge with a git tag/branch, then delete it from `main`, rather than parking it in a `legacy/` folder. Git keeps the code; a folder would keep the confusion and the broken imports in every grep.

```
Folio/
├── .gitattributes                # * text=auto eol=lf ; *.apk *.png *.pdf *.pptx binary
├── .gitignore                    # rewritten, UTF-8 (see §9 item 2)
├── README.md                     # accurate architecture + quick start
├── AGENTS.md                     # short, current: stack, layout, commands, gated zones
├── LICENSE
├── docs/
│   ├── architecture.md           # (new) data model, endpoints, deploy targets
│   ├── decisions/PIPELINE_DECISIONS.md
│   ├── CONTEXT-LOG.md
│   └── history/
│       ├── AGENTS-studyforge.md  # the old 29 KB AGENTS.md, for reference
│       └── slices/SLICE-01.md … SLICE-12.md   (normalized names, .md)
├── backend/                      # (was Backend/)
│   ├── app/
│   │   ├── __init__.py
│   │   ├── main.py               # registers auth, library, upload, chat
│   │   ├── core/
│   │   │   ├── __init__.py
│   │   │   ├── config.py         # env loading in one place
│   │   │   ├── database.py       # (was models/database.py)
│   │   │   ├── supabase.py       # (was utils/supabase_client.py)
│   │   │   └── deps.py           # get_current_user_id (moved out of api/library.py)
│   │   ├── api/
│   │   │   ├── __init__.py
│   │   │   ├── auth.py  library.py  upload.py  chat.py
│   │   ├── models/
│   │   │   ├── __init__.py
│   │   │   ├── orm.py            # (was models/schema.py)
│   │   │   └── schemas.py        # (was models/pydantic_schemas.py)
│   │   └── services/
│   │       ├── __init__.py
│   │       ├── document_parser.py   # + PPTX branch ported from pdf_service.py
│   │       └── llm.py               # (was ai_pipeline.py; one SDK, model from config)
│   ├── tests/
│   │   ├── conftest.py
│   │   └── fixtures/             # (was top-level Uploads/)
│   ├── scripts/start.ps1
│   ├── requirements.txt          # fully pinned, only live deps
│   ├── requirements-dev.txt      # pytest, httpx
│   └── .env.example
│   # runtime, gitignored: uploads/, data/, venv/
├── frontend/                     # (was Frontend/)
│   ├── src/
│   │   ├── main.tsx  App.tsx  index.css  vite-env.d.ts
│   │   ├── pages/  components/  hooks/  store/
│   │   └── lib/    api.ts  supabase.ts  cache.ts  utils.ts
│   ├── public/                   # favicons only; APK served from GitHub Releases
│   ├── .env.example
│   └── package.json  vite.config.ts  vercel.json  tsconfig*.json
└── mobile/                       # (was Mobile/)
    ├── app/                      # expo-router routes (no test-theme)
    ├── src/
    │   ├── components/           # (merge components/mobile/* here)
    │   ├── lib/  api.ts  supabase.ts  cache.ts
    │   ├── services/  store/
    ├── assets/
    ├── .env.example
    └── app.json  eas.json  package.json  …
```

---

## 9. Prioritized move/delete/rename list

Risk key: **L** = no live import breaks; **M** = live imports/paths need edits in the same commit; **H** = touches external systems (deploy dashboards, git history, published URLs).

### P0: correctness and repo hygiene (do first)

| # | Action | Rationale | Risk / what breaks |
|---|---|---|---|
| 1 | Register `chat_router` in `Backend/app/main.py` (`from app.api.chat import router as chat_router`; `app.include_router(chat_router)`) | Web and mobile chat currently 404 | **L**. Chat starts calling Gemini 1.5, so pair it with item 13 |
| 2 | Rewrite root `.gitignore` as UTF-8: drop `(empty)`; add `venv/ .venv/ __pycache__/ *.pyc *.db *.sqlite Backend/uploads/ Backend/output/ Backend/data/ *.tsbuildinfo *.apk .agents/ .DS_Store .env .env.* !.env.example`, plus the `android/` and `ios/` lines fixed | Current file is corrupt and incomplete | **L** |
| 3 | `git rm -r --cached` all `__pycache__/`, `Backend/uploads/`, `Backend/output/`, `Backend/data/`, `Backend/studyforge.db`, `Backend/benchmark_out.txt`, `Frontend/tsconfig.app.tsbuildinfo`, `Mobile/base64.txt` | Runtime data and build artifacts don't belong in VCS | **L** for code. **H** if the data is sensitive: it stays in history and needs `git filter-repo` + force-push (ask first). `upload.py` does `os.makedirs("uploads")` at import, so the dir self-creates |
| 4 | Move `Frontend/public/folio.apk` to a GitHub Release asset and point `Home.tsx:46` `href` at the release URL. Delete `Frontend/public/StudyForge.apk` | 53 MB in git and in every Vercel deploy | **M**: one `href` edit. **H**: the old `/folio.apk` URL stops working for anyone who bookmarked it |
| 5 | Add `.env.example` to Backend, Frontend and Mobile, using the key names listed in §5 | Onboarding; documents config | **L** |

### P1: remove the dead StudyForge pipeline

| # | Action | Rationale | Risk / what breaks |
|---|---|---|---|
| 6 | `git tag archive/studyforge-pipeline <HEAD>` (or push a branch), then delete: `api/{generate,generation,hierarchy,projects,revision,settings,status,study}.py`; all of `config/`, `prompts/`, `renderers/`; `models/{folio,document_profile,educational_signals,advanced_practice,revision,job}.py`; `services/*` except `document_parser.py` and `ai_pipeline.py`; `utils/parser.py`; `Backend/benchmark/`; `Backend/benchmark_engines.py`, `benchmark_final.py`, `test_generation.py`, `test_openrouter.py`, `test_parser.py`; `Backend/start.ps1`'s `OPENROUTER_API_KEY` line | None of it is reachable from `main.py`, and 9+ modules can't even import. Removing it cuts ~50 files and every overlap cluster in §4 | **L**: verified nothing live imports these. Before deleting `pdf_service.py`, port its PPTX logic into `document_parser.py` (item 12) |
| 7 | Move top-level `Uploads/*` → `Backend/tests/fixtures/` (or delete it along with the benchmarks) | Only the benchmarks referenced it, as `../Uploads/...` | **L** once item 6 is done |
| 8 | Trim `requirements.txt` to live deps and pin everything. Drop `langchain-*`, `xlsxwriter`, `google-genai` (or `google-generativeai`; keep one, see item 13). Add `python-docx` if DOCX stays supported | Fewer, correct deps | **M**: run the app/tests after. Confirm with `pip install -r` in a fresh venv |

### P2: organize what's left

| # | Action | Rationale | Risk / what breaks |
|---|---|---|---|
| 9 | Add `__init__.py` to `app/`, `app/api/`, `app/models/`, `app/services/`, `app/utils/` | Regular packages; tooling-friendly | **L** |
| 10 | Create `app/core/`. Move `models/database.py` → `core/database.py`, `utils/supabase_client.py` → `core/supabase.py`, and `get_current_user_id` + `security` from `api/library.py` → `core/deps.py`. Rename `models/schema.py` → `models/orm.py` and `models/pydantic_schemas.py` → `models/schemas.py` | Separates infra from API from models; names say what they hold | **M**: update imports in `main.py`, `api/{auth,library,upload,chat}.py` (`from ..models.database import get_db`, `from ..models import schema, pydantic_schemas`, `from .library import get_current_user_id`, `from app.utils.supabase_client import supabase`) |
| 11 | Rename `services/ai_pipeline.py` → `services/llm.py`. Make `chat.py` use it instead of configuring its own `genai` model | One LLM client, one place to change model/SDK | **M**: `api/upload.py` import of `extract_facts` |
| 12 | Port PPTX extraction (`python-pptx` loop from `pdf_service.py`) into `document_parser.extract_text_from_file` | Fixes silent PPTX failure; README promises PPT | **L** (additive) |
| 13 | Move LLM calls to the supported `google-genai` SDK and a current model name read from config/env | 1.5 models are retired [inferred] | **M**: behavior change in fact extraction and chat. Verify manually |
| 14 | Add `Backend/tests/` with pytest + FastAPI `TestClient`: smoke-test that `app.main` imports, routes are registered (including `/api/chat`), and upload parsing works for pdf/pptx/md fixtures | Locks in that the dead-import mess can't come back | **L** |
| 15 | Docs: delete root `SLICE-12.MD` (older draft) and the root `CONTEXT-LOG.md`/`PIPELINE_DECISIONS.md` duplicates. Keep the `docs/` copies, after merging the 7-line drift from the root `CONTEXT-LOG.md` into `docs/`. Move `slice/*.md` → `docs/history/slices/` with normalized names (fix `SLLICE-11.5.md`, lowercase `.md`). Move the old `AGENTS.md` → `docs/history/AGENTS-studyforge.md`. Delete `slice/AGENTS.md` and `slice/old_Workspace.tsx` | One home for docs; no conflicting copies | **L**. Check which `CONTEXT-LOG.md` is newer before deleting (they differ by 7/5 lines) |
| 16 | Write a new short `AGENTS.md` (current stack, actual tree, real commands: `uvicorn app.main:app`, `npm run dev/build/lint`, `npx expo start`) and fix the README inaccuracies listed in §5 | Agents and humans currently get told the wrong architecture | **L** |
| 17 | Frontend: delete `components/{Sidebar,MarkdownRenderer,SettingsModal,CustomSelect}.tsx`, `components/ui/*`, `hooks/*`, `App.css`, `assets/{hero.png,react.svg,vite.svg}`, empty `contexts/`. Move `src/api.ts` and `src/supabase.ts` → `src/lib/`. Then remove unused deps (`@radix-ui/react-dialog`, `react-slot`, `react-tooltip`, `cmdk`, `class-variance-authority`) after checking with `npm run build` | ~1.4k dead lines; one place for client libs | **M**: moving `api.ts`/`supabase.ts` touches ~10 importers in `pages/`, `store/authStore.ts`, `lib/cache.ts`. Verify with `npm run build` (`tsc -b && vite build`) and `npm run lint` |
| 18 | Mobile: delete `App.tsx`, `index.ts`, `app/test-theme.tsx`, `src/components/AssistiveBar.tsx`, `assets/mock.pdf`, `base64.txt`. Merge `src/components/mobile/*` into `src/components/`. Optionally move `src/{api,supabase,cache}.ts` → `src/lib/` | Template leftovers; dev route shipped to users | **M**: merging `components/mobile/` updates 4 imports in `app/note/[fileId].tsx` (verified as the only importer). Verify with `npx tsc --noEmit` and `npx expo start` |
| 19 | Add `.gitattributes` (`* text=auto eol=lf`, binaries marked) and a root `LICENSE` (move from `Mobile/` if it's meant to cover the repo) | Stops CRLF/LF drift | **L** |

### P3: optional, coordinated

| # | Action | Rationale | Risk / what breaks |
|---|---|---|---|
| 20 | Case rename `Backend→backend`, `Frontend→frontend`, `Mobile→mobile`. On Windows use a two-step `git mv Backend _b && git mv _b backend` | Conventional lowercase; matches docs | **H**: Render's root directory/start command, Vercel's project root directory, and EAS/`app.json` paths all reference the current names. Update the dashboards in the same window. Local clones on case-insensitive filesystems may need a re-clone. Low value, so do it last or skip |
| 21 | Purge sensitive history (`Backend/uploads`, `data/studyforge.db`, APK) with `git filter-repo` | Removes data and 53 MB+ from history | **H**: rewrites history; needs force-push and every collaborator to re-clone. Needs explicit owner approval |

---

## 10. Conclusion

The fix is mostly subtraction. Tag and delete the StudyForge pipeline (§9 #6), and the backend overlap clusters (`generate` vs `generation`, `generation_engine` vs `generation_service`, `llm`/`gemini`/`ai_pipeline`, `parsers`/`document_parser`/`pdf_service`, `schema`/`pydantic_schemas`/`folio`, `renderers/` vs the ghost `services/renderer.py`) collapse to one module each. The two highest-value changes are a one-line `include_router(chat_router)`, which restores chat, and fixing `.gitignore` plus untracking runtime data. Folder casing is the least important item and the only one with real external blast radius.

Temp analysis scripts used for this audit lived only in `%TEMP%` and have been removed.
