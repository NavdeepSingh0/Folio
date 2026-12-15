# Phase 6 QA: Web render performance (#12, #13, #29)

Scope: the uncommitted changes in `Frontend/src/App.tsx`, `Frontend/src/components/StudyMarkdown.tsx` and `Frontend/src/pages/StudyScreen.tsx`, plus the new `NoteEditorPane.tsx`, `ChatBubble.tsx` and `ChatInput.tsx`. Backend and mobile didn't change in this phase, so I skipped them.

## What ran (in `Frontend`)
1. `npx tsc --noEmit -p tsconfig.app.json`
2. `npx oxlint src`
3. `npx vite build --outDir %TEMP%\folio-p6-qa --emptyOutDir`, run twice. The second run used `--logLevel info` and logged to a temp file so I could capture the chunk table and any warnings. I deleted both the output folder and the log afterwards.
4. A static review of the diff, plus a scan of the built chunks for where the markdown and panel libraries ended up.

## Results

| Check | Result | Details |
|---|---|---|
| tsc | PASS | Exit 0, no errors. |
| oxlint | PASS | 0 errors, 33 warnings. That is the same count as the Phase 3 baseline. None of the warnings are in the new files. The only warning in a changed file is the existing unused `SAMPLE_MARKDOWN` at `StudyScreen.tsx:17`. |
| vite build | PASS | Exit 0. The ">500 kB chunk" warning no longer appears. |
| Route splitting | PASS | 24 JS chunks, where the baseline had a single 707 kB bundle. Every page is its own chunk. |
| Main chunk under 500 kB | PASS | `index-*.js` is 442.36 kB (gzip 128.5 kB), down from 707 kB. |

### Bundle and chunk sizes (raw / gzip)
- `index.js` (entry): 442.36 kB / 128.52 kB
- `StudyScreen.js`: 202.34 kB / 61.13 kB
- `LibraryScreen.js`: 15.39 kB / 4.14 kB
- `SettingsScreen.js`: 10.97 kB / 2.64 kB
- `Home.js`: 10.82 kB / 3.15 kB
- `AppLayout.js` (shared): 8.92 kB / 2.59 kB
- `AuthScreen.js`: 5.98 kB / 2.02 kB
- `UploadScreen.js`: 4.63 kB / 1.78 kB
- `KnowledgeBaseScreen.js`: 3.87 kB / 1.56 kB
- `StudyChatsScreen.js`: 3.18 kB / 1.26 kB
- `api.js` (shared): 2.73 kB / 0.96 kB
- 11 small shared lucide icon chunks, 0.11 to 0.37 kB each
- CSS: `index.css` is 76.57 kB. `StudyScreen.css` is 27.42 kB, and `github-markdown-css` now loads only with the study route.
- Total JS is about 716 kB, close to the baseline. The gain is in the entry chunk: someone opening Home, Library or Auth now downloads about 442 kB instead of 707 kB.
- `index.html` loads only the entry script and its CSS, with no modulepreload of `StudyScreen`. The micromark/mdast/remark code and `react-resizable-panels` appear only in the `StudyScreen` chunk.

## Targeted checks

| Check | Result | Notes |
|---|---|---|
| Editor and preview state isolated from StudyScreen | PASS (code review) | The `markdown` buffer lives in `NoteEditorPane` as local `useState`, and the textarea `onChange` only updates that state. StudyScreen gets the text through `markdownRef` (written synchronously in `updateMarkdown`), so a keystroke sets no state in StudyScreen. Pane-to-parent updates are limited to two cases. `onDirtyChange` fires only when `isDirty` flips; the stable `useCallback` means it fires once per clean→dirty transition. `onWordCount` (`setWordCount`) is debounced 300 ms, so StudyScreen re-renders once per typing pause, not per keystroke. The tabs, toolbar and chat therefore don't re-render while you type. |
| `useDeferredValue` applied | PASS | `const preview = useDeferredValue(markdown)` feeds `StudyMarkdown` in all three modes (edit, split, read). The textarea stays bound to the urgent `markdown`. The old 150 ms `setTimeout` preview debounce and `previewMarkdown` state were removed. |
| Constants hoisted | PASS | `StudyMarkdown.tsx` has `remarkPlugins`, `components` and `transformUrl` at module scope. `ChatBubble.tsx` has `remarkPlugins` at module scope. In `NoteEditorPane.tsx`, `DATA_URI` is a module-level regex. |
| `StudyMarkdown` memoized | PASS | Exported as `memo(StudyMarkdown)`, and `convertHtmlImages` is wrapped in `useMemo([content])`. Because its props are only `content` and `zoom`, re-renders of the unmemoized `NoteEditorPane` don't re-parse the markdown. `transition-all` was removed from `<article>`. |
| ChatBubble and ChatInput (#29) | PASS | `ChatBubble` is `memo`. Bubbles are keyed by a monotonic `id` assigned in `append`, which is the only place `chatByFile` is written, so every message has an id. The chat draft `message` state moved into the `memo`'d `ChatInput`. `handleSend` returns a boolean so the draft is cleared only when the message is accepted. |
| Word count (#29) | PASS | `useMemo` runs on the deferred `preview` with data URIs stripped before `split`. The doc-info bar shows the reported `wordCount` instead of splitting the full buffer on every render. |
| #24 image placeholder (folded in) | PASS | Inserts use a functional `setMarkdown` and a unique `#seq` placeholder. Replace and remove also go through functional updates. |
| Save path | PASS (code review) | `handleSave` reads `isDirtyRef.current` and `markdownRef.current`, so it always saves the latest text even though StudyScreen didn't re-render. Saving sets `baselineMarkdown`, so the pane recomputes `isDirty`. Text typed during an in-flight save keeps the buffer dirty. Loads call `showMessage`, which bumps `loadVersion`. That changes the pane `key` and remounts it with the new content. While a load is in flight the spinner is shown instead of the pane, and dirty buffers are still never overwritten by loads. |

## Limitations
- I couldn't measure renders at runtime. No DOM test environment is installed (`jsdom`, `happy-dom`, `react-test-renderer` and `@testing-library/react` are all absent), and the plan's manual check (React DevTools "highlight updates" while typing in a large note) needs a browser. The isolation findings above come from code review only.
- Minor, not blocking: `wordCount` isn't reset when you switch files, so the old count shows for up to 300 ms until the remounted pane reports. For an empty buffer, `"".split(/\s+/).length` returns 1; that behavior predates this phase.
- Outside this phase: `Frontend/public/folio.apk` (about 53 MB) gets copied into every build output. Its size has nothing to do with the JS bundle.
- When staging the commit, leave out the modified tracked files `Backend/app/__pycache__/*.pyc` and `Frontend/tsconfig.app.tsbuildinfo`.

## Cleanup
I deleted `%TEMP%\folio-p6-qa` and the temp build log. I created nothing inside the repo apart from this report.

## Overall: PASS
