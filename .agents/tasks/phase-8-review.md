# Phase 8: low-priority cleanup, dead-code removal, mobile typecheck

This phase covers all seven Phase 8 plan items and nothing else.

- **Null-safety:** the KnowledgeBase filter handles a null `concept` or `description`.
- **API errors:** Home and StudyChats show an error with a Retry button. Home now loads folders and files with `Promise.all`.
- **Stable keys:** list items use stable keys instead of index keys.
- **Auth subscription:** `authStore.initialize` keeps and replaces its subscription on web and mobile.
- **Dead code:** 20 backend modules and 13 web files are deleted, plus `SAMPLE_MARKDOWN`.
- **WebView libraries:** marked, marked-katex and hljs are bundled into the mobile WebView. KaTeX stays on a pinned CDN.
- **Mobile typecheck:** Mobile gets a pinned TypeScript and a `typecheck` script. The small type fixes it needed don't change behaviour.

QA passes across all gated checks.

Watch for:
- **Orphaned legacy modules (confirmed, non-blocking).** Some modules still import the deleted code. Nothing live imports them.
- **Generated files in the working tree (confirmed).** Tracked `__pycache__` files and `tsbuildinfo` are modified. Don't stage them in the commit.

**Verdict**: APPROVED

## High-level view

The deletions follow the plan's import check. QA scanned every live module's imports and ran web tsc, vite build, a mobile Android export and `import app.main`. All passed, so nothing live depended on the deleted files. Some legacy modules still import the deleted code: `planning_service`, `advanced_practice_service`, `generation_service`, and the benchmark and `test_*` scripts. They now fail at import time, but nothing reachable imports them, so this is a decision for later rather than a regression.

On Home, `Promise.all` turns two sequential fetches into one parallel load with one shared error flag. If either call fails, both sections show the error state. That trade-off is fine for a dashboard. The Retry buttons reuse `loadDashboardData`.

The WebView change follows the plan's choice. Inlining removes the unpinned `marked` CDN URL. The KaTeX extension is now registered only when KaTeX is present, so the page works offline with math shown as plain text. `github-markdown-css` stays on a pinned CDN, which the plan didn't mention but is consistent with how KaTeX is handled.

The mobile typecheck fixes line up with the APIs they target and don't change behaviour:
- `estimatedItemSize` was removed. FlashList v2 ignores it.
- The notification handler gains `shouldShowBanner` and `shouldShowList`.
- The trigger type is now `SchedulableTriggerInputTypes.DATE`.
- `DimensionValue` is used for skeleton widths.
- `global.d.ts` declares CSS modules.

TypeScript is pinned at 6.0.3 rather than the plan's assumed `~5.x`, because Expo SDK 56 was already on 6.0.3. That's a correct deviation.

<details>
<summary>Issues (2)</summary>

1. **Orphaned legacy importers** (confirmed): `planning_service.py`, `advanced_practice_service.py`, `generation_service.py`, `benchmark*/` and `test_parser.py` now import deleted modules. Delete them in a later pass, or leave them as known-dead code.
2. **Generated artifacts in the tree** (confirmed): leave the modified `__pycache__/*.pyc` and `Frontend/tsconfig.app.tsbuildinfo` out of the Phase 8 commit.

</details>

<details>
<summary>Details</summary>

### Manual checks still owed

These can't be run by the agent:
- **Android:** open a note online and again in airplane mode. Code highlighting should work in both. Math should render online and show as plain text offline.
- **Web:** turn on DevTools offline mode on Home and on Chats. Check that the error and Retry appear, and that Retry recovers once you're back online.

`KnowledgeBaseScreen` still only logs fetch errors to the console. That screen wasn't in item 2.

</details>

<details>
<summary>File map</summary>

- Backend: 8 `api/*` routers, 11 `services/*` and `utils/parser.py` were deleted.
- Web deletions: `components/{CustomSelect,MarkdownRenderer,SettingsModal,Sidebar}`, `ui/{Button,Command,Dialog,Input,Slot,Tooltip,accordion}`, `hooks/{useZoom,useWorkspaceSettings}`.
- Web edits:
  - `Home.tsx`: error state and `Promise.all`.
  - `StudyChatsScreen.tsx`: error state and Retry.
  - `KnowledgeBaseScreen.tsx`: null-safe filter.
  - `StudyScreen.tsx`: removed `SAMPLE_MARKDOWN` and added stable keys.
  - `authStore.ts`: keeps the subscription handle.
- Mobile:
  - `MobileMarkdown.tsx` and `src/assets/webview/*`: inlined libraries.
  - `scripts/build-webview-assets.mjs`: generates the assets.
  - `package.json`: TypeScript and the `typecheck` script.
  - `global.d.ts`, `notifications.ts` and the skeleton screens: type fixes.
  - `authStore.ts`: subscription handle.
- Full diff: `git diff HEAD` on top of `0fd04d3`.

</details>
