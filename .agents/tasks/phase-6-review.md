# Isolate web editor state, memoize markdown and chat, split routes

Phase 6 targets web render cost. The editor buffer moves out of StudyScreen into a new `NoteEditorPane`, so a keystroke re-renders only the pane. The preview reads a `useDeferredValue` copy of the buffer instead of a 150 ms timer. `StudyMarkdown` is memoized and its plugin, component and URL-transform references are hoisted. Chat bubbles and the chat draft move into memoized children. Every page is lazy-loaded behind one `Suspense`. QA evidence (`phase-6-qa.md`) shows tsc, oxlint and vite build passing, and the entry chunk drops from 707 kB to 442 kB. The diff stays within #12, #13 and #29. It also includes the #24 placeholder fix, which the plan explicitly allows in this phase. The three reading modes keep the same markup and the same `StudyMarkdown` input, so rendering behaves as before.

Watch for: `ChatInput`'s `memo` does nothing, because both callbacks are recreated on every render (confirmed, non-blocking). There is no runtime render measurement, and QA records that limitation. The modified `.pyc` and `tsbuildinfo` files must not be staged.

**Verdict**: APPROVED

## High-level view

StudyScreen no longer holds the buffer. It holds `markdownRef`, written synchronously by the pane, plus `initialContent`/`baselineMarkdown` and a `loadVersion` counter. Changing that counter remounts the pane through its key whenever a note loads. Dirty state goes up to StudyScreen only when it flips. The word count goes up debounced at 300 ms. `handleSave` reads both refs, so it always saves the latest text without needing a parent re-render. Switching between edit, split and read mode keeps the same key, so the buffer survives toggling.

Markdown and chat memoization work as the plan describes. `StudyMarkdown` re-parses only when `content` or `zoom` changes, and bubbles are keyed by a monotonic id. The one gap is `ChatInput`. Its draft state is local, which is the real win, but the `memo` wrapper never short-circuits.

Route splitting is a mechanical change. It adds `lazy` with named-export adapters and a single full-screen spinner fallback with `role="status"`.

<details>
<summary>Issues (2)</summary>

1. **Ineffective ChatInput memo** (confirmed, non-blocking): `onSend={handleSend}` and the inline `onAttachClick` arrow are new on every StudyScreen render, so `memo(ChatInput)` always re-renders. Wrap both in `useCallback`, or drop the `memo`.
2. **Stray build artifacts in working tree** (confirmed, non-blocking): `Backend/app/__pycache__/*.pyc` and `Frontend/tsconfig.app.tsbuildinfo` are modified. Leave them out of the Phase 6 commit.

</details>

<details><summary>Details</summary>

### Editor isolation and the save/load contract

```
StudyScreen ── key=`${fileId}-${loadVersion}` ──▶ NoteEditorPane (useState markdown)
     ▲  markdownRef (sync write)                       │ useDeferredValue → StudyMarkdown (memo)
     └── onDirtyChange (on flip) / onWordCount (300 ms) ┘
```

`updateMarkdown` writes `contentRef` inside the state updater, which keeps saves current between renders. Image inserts now use functional updates and a `#seq`-tagged placeholder, so concurrent uploads and edits made during an upload no longer clobber each other (#24). When the user switches files mid-upload, the old pane is already unmounted, so its pending update is dropped. The attachment still lands in the original file through the captured `fileId` (likely). A full fileId-ref guard is still listed under Phase 7 #24 and remains open. After switching files, the word count can show the previous note's value for up to 300 ms. QA already notes this.

### Chat input memo

The draft state now lives in `ChatInput`, so typing a question re-renders only the input. That was the goal. The `memo` wrapper never short-circuits, though. StudyScreen passes a fresh `handleSend` closure and a fresh inline arrow on every render, so any StudyScreen update re-renders `ChatInput` anyway (confirmed). The cost is small. Either stabilize the callbacks or remove the `memo` so the code doesn't claim an optimization it doesn't deliver.

</details>

<details>
<summary>File map</summary>

- `Frontend/src/App.tsx`: lazy page imports and a `Suspense` fallback.
- `Frontend/src/components/StudyMarkdown.tsx`: hoisted constants, `transition-all` removed (memo and `useMemo` were already present or are kept).
- `Frontend/src/components/NoteEditorPane.tsx` (new): buffer, deferred preview, word count, image insert.
- `Frontend/src/components/ChatBubble.tsx` (new): memoized bubble.
- `Frontend/src/components/ChatInput.tsx` (new): local draft state.
- `Frontend/src/pages/StudyScreen.tsx`: wiring, message ids, ref-based save.

Full diff: `git diff -- Frontend/src` plus the untracked new components.
</details>
