# Phase 8 QA (re-run after fix round): low-priority cleanup, all stacks

This QA covers the uncommitted working tree on top of `0fd04d3` (Phase 7), including the fix round for the earlier M1 failure. I only ran checks; I changed no source code.

## Results

| # | Check | Result | Specifics |
|---|---|---|---|
| B1 | `import app.main` (Backend venv) | PASS (env caveat) | Prints `IMPORT_OK`. Routes include `/`, `/api/status` and the library, upload, auth and chat routers. A bare `venv\Scripts\python -c "import app.main"` still fails with `ModuleNotFoundError: dotenv` because `python-dotenv` is missing from the venv. That gap predates Phase 8 and was also reported in Phase 7. With `%APPDATA%\Python\Python313\site-packages` appended to `sys.path`, the import succeeds. Fix: `pip install -r requirements.txt` in the venv. |
| B2 | Deleting dead modules broke no live import | PASS | All 20 modules from plan item 4 are deleted (8 `api/*`, 11 `services/*`, `utils/parser.py`). The import lists of every live module (`main`, `api/{library,upload,auth,chat}`, `ai_pipeline`, `document_parser`, `image_extraction`, `utils/*`, `models/database`, `models/pydantic_schemas`) reference only modules that still exist. A regex scan of `Backend/**/*.py` (venv excluded) found no deleted module imported from live code. |
| B3 | Orphaned importers of deleted modules | NOTE (non-blocking, unchanged) | These now fail with `ModuleNotFoundError`, but nothing live imports them: `services/planning_service.py` and `advanced_practice_service.py` (import `gemini_service`), `services/generation_service.py` (imports `utils.parser` and `gemini_service`), `test_parser.py`, `benchmark_engines.py`, `benchmark_final.py`, and 10 scripts under `benchmark/`. The user can delete this legacy cascade or accept it as dead code. |
| B4 | Backend tests | N/A | There is no test suite and `pytest` isn't installed. The root `test_*.py` files are ad-hoc LLM scripts. |
| W1 | `tsc --noEmit -p tsconfig.app.json` | PASS | Exit 0. |
| W2 | `oxlint src` | PASS | Exit 0, 0 errors. 4 warnings, all unused identifiers: `navigate` (UploadScreen), `Filter` (KnowledgeBaseScreen), `ChevronRight` (Home), `MoreVertical` (LibraryScreen). |
| W3 | `vite build` to a temp outDir | PASS | Exit 0, built in 497 ms into `%TEMP%\folio-web-p8qa`, which was then deleted. The `StudyScreen` chunk is 203 kB and `index` is 442 kB. |
| W4 | No reference to deleted web files | PASS | Searching `Frontend/src`, `Mobile/app` and `Mobile/src` for `CustomSelect`, `MarkdownRenderer`, `SettingsModal`, `components/Sidebar`, `ui/(Button\|Command\|Dialog\|Input\|Slot\|Tooltip\|accordion)`, `useWorkspaceSettings`, `useZoom` and `SAMPLE_MARKDOWN` returns no matches. The tsc and vite build passing confirms this. |
| M1 | `npm run typecheck` (Mobile, tsc 6.0.3) | PASS | Exit 0, 0 errors. The fix round resolved the earlier 6 errors without changing behaviour. It added `Mobile/global.d.ts` with `declare module '*.css';`. It removed `estimatedItemSize`, a FlashList v1 prop that does nothing in v2. It added `shouldShowBanner` and `shouldShowList` to the notification handler, and switched the trigger type to `Notifications.SchedulableTriggerInputTypes.DATE`. It also typed `SkeletonBlock` `width` as `DimensionValue` in `index.tsx`, `library/index.tsx` and `note/[fileId].tsx`. |
| M2 | Mobile lint | N/A | `Mobile/package.json` has no lint script and there is no linter config in `Mobile/`. |
| M3 | Mobile bundle (`expo export --platform android`) | PASS | Exit 0, producing a 7.4 MB `.hbc` bundle. The output in `%TEMP%\folio-export-p8qa` was deleted. |
| M4 | WebView libs load locally, marked pinned | PASS (planned exceptions) | `MobileMarkdown.tsx` inlines four libraries from `src/assets/webview/*.ts`: `marked` (the embedded banner reads `marked v12.0.2`), `marked-katex-extension@5.0.1`, `highlight.js` (`Highlight.js v11.9.0`) and its `github-dark` CSS. `scripts/build-webview-assets.mjs` generates these files from pinned URLs. It escapes closing tags, and none of the asset files contain a raw `</script` or `</style`. The unpinned `cdn.jsdelivr.net/npm/marked/marked.min.js` is gone. Two things stay on a pinned CDN, as the plan chose: KaTeX 0.16.9 (CSS and JS) and `github-markdown-css` 5.5.0. The plan didn't call out the CSS. `marked.use(markedKatex)` is guarded by `window.katex && window.markedKatex`, so math falls back to plain text offline. Offline, the markdown CSS loses only styling. |
| M5 | TypeScript devDependency | PASS (note) | `typescript` is pinned exactly at `6.0.3` (it was `~6.0.3` at HEAD for Expo SDK 56, while the plan assumed `~5.x`), and the `"typecheck": "tsc --noEmit"` script was added. The lock-file diff only adds peer entries the stale lock was missing. `Frontend/package.json` and `Backend/requirements.txt` are untouched. |
| T1 | Null `concept` doesn't crash KnowledgeBase | PASS | The filter uses `(f.concept ?? "")` and `(f.description ?? "")`. A Node replay on `[{concept:null,...},{description:null,...},{}]` with query `tcp` returns 1 match. The old expression throws `TypeError`. |
| T2 | API errors surface | PASS | `Home.tsx` loads with `Promise.all([getFolders(), getAllFiles(6)])`. On failure it sets `loadError`, and when there's no cached data the pinned and recent sections show "Couldn't load …" with a Retry button styled like the empty states. `StudyChatsScreen.tsx` shows the same kind of error with Retry when history is empty, and coerces non-array responses to `[]`. `KnowledgeBaseScreen` still only logs fetch errors, but the plan didn't include it. |
| T3 | Stable keys / auth subscription | PASS | No `key={i}` remains on dynamic chat or attachment lists. Web and mobile `authStore.initialize` keep the `onAuthStateChange` subscription in a module variable and unsubscribe it before re-subscribing. |

## Files deleted (staged)

- Backend: `app/api/{generate,generation,hierarchy,projects,revision,settings,status,study}.py`, `app/services/{capability_mapper,embeddings_service,gemini_service,generation_engine,job_service,llm_service,parsers,pdf_service,revision_engine,revision_service,study_assistant_service}.py`, `app/utils/parser.py`.
- Web: `src/components/{CustomSelect,MarkdownRenderer,SettingsModal,Sidebar}.tsx`, `src/components/ui/{Button,Command,Dialog,Input,Slot,Tooltip,accordion}.tsx`, `src/hooks/{useWorkspaceSettings,useZoom}.ts`. `SAMPLE_MARKDOWN` was removed from `StudyScreen.tsx`.

## Limitations

- I ran nothing on a device or in a browser. These need manual checks:
  - Android: open a note online and in airplane mode. Code highlighting should work in both. Math should render online and appear as plain text offline.
  - Web: block the API (DevTools offline) on Home and Chats, and confirm the error and Retry appear and that Retry recovers.
- The venv is missing `python-dotenv` (B1). It predates this phase.
- Tracked `__pycache__/*.pyc` files and `Frontend/tsconfig.app.tsbuildinfo` are modified in the working tree. This is a hygiene issue that predates the phase. Consider leaving them out of the Phase 8 commit.
- The Backend has no automated tests, and Mobile has no linter.
- Temp outputs (`%TEMP%\folio-web-p8qa`, `%TEMP%\folio-export-p8qa`) were deleted, and no `folio-*` temp dirs remain.

## Overall: PASS

All gated checks pass: web tsc, oxlint and vite build, mobile `npm run typecheck`, the mobile Android bundle, and the backend import (with the existing dotenv env caveat). The earlier M1 blocker is fixed. B3 (orphaned legacy modules and scripts) is a non-blocking decision left to the user.

Report path: `c:/Projects/Hackathon/Folio/.agents/tasks/phase-8-qa.md`
