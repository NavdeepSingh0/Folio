# Markdown renderer performance investigation (read-only)

## Summary
The jitter is mainly a mobile scroll feedback loop, not commit d2157b4's regex. Every WebView scroll event crosses the RN bridge without throttling, writes to a global zustand store, and the stack viewer feeds that value back into `MobileMarkdown` as `initialScrollY`. That prop is a `useMemo` dependency of the full HTML document, so the whole page gets rebuilt and reloaded. Base64 embedding (4 MB, 53 images) makes every one of those rebuilds, and every web re-parse, much more expensive. d2157b4 added real but secondary costs (whole-DOM attribute walk on mobile, a regex pass on web). The embedding approach works for a demo but scales poorly. Images should be stored as files or URLs.

## Ranked causes

1. **Mobile scroll → store → prop → full WebView reload loop** (highest)
   - `Mobile/src/components/mobile/MobileMarkdown.tsx`: the inline `scroll` listener calls `postMessage` on every scroll event with no throttling or rAF. `onMessage` then runs `JSON.parse` and calls `onScroll`.
   - `Mobile/app/note/[fileId].tsx:60-63`: `handleScroll` → `setScrollPosition` for every event.
   - `Mobile/src/store/scrollStore.ts`: each call creates a new `positions` object, which notifies every subscriber.
   - `Mobile/src/components/NoteStackViewer.tsx:62,129`: subscribes to `positions[note.id]` and passes it as `initialScrollY`.
   - `MobileMarkdown.tsx:180`: `htmlContent` memo deps are `[content, initialScrollY, isDark]`, and `memo` compares `initialScrollY` too. A change rebuilds a ~4 MB string (`JSON.stringify(content)`), creates a new `source`, and makes the WebView reload. That means re-fetching CDN scripts, re-running marked, re-sanitizing, re-highlighting, and decoding 53 images, then `scrollTo` after 50 ms, which shows up as a visible jump. `[fileId].tsx` itself avoids this with `useRef(...).current`, but `NoteStackViewer` does not.
   - Even without the reload, a JS-thread store update per scroll frame competes with gestures and animations (Reanimated `FadeIn`, gesture handler).

2. **Huge base64 payload everywhere** (multiplier for everything else)
   - The 4 MB string goes through the API JSON, the cache, React state, `JSON.stringify` into the HTML, the bridge to native, and the WebView JS heap. Each stage makes another full copy.
   - Base64 is about 33% larger than the binary images, can't be cached separately, and can't be lazy-loaded in practice. `loading="lazy"` on a data URI doesn't avoid the cost because the bytes are already in the DOM. Decoding 53 images up front is memory-heavy on low-end Android.

3. **Web: full re-parse of the whole document on every change** (`Frontend/src/pages/StudyScreen.tsx:78-79`, `Frontend/src/components/StudyMarkdown.tsx`)
   - The preview is debounced by 150 ms and then react-markdown re-parses all 4 MB through remark/mdast/hast with no incremental parsing. The editor holds the same 4 MB in a controlled state, so every keystroke re-renders StudyScreen.
   - The preview can render up to 3 `StudyMarkdown` instances (lines 487, 497, 522), depending on layout.
   - `remarkPlugins={[remarkGfm]}` and `components={{...}}` are inline literals. This is minor because ReactMarkdown re-parses on every render anyway, but it means `zoom` changes also trigger a full re-parse. `transition-all` on the article animates font-size reflow across the whole document.

4. **d2157b4 additions** (secondary)
   - Mobile: `querySelectorAll('*')` plus a per-attribute loop over the entire DOM, and `SAFE_DATA_IMAGE.test` runs over each multi-hundred-KB data URI. This is linear and acceptable once, but it is repeated on every reload from cause 1.
   - Web: `convertHtmlImages` runs a regex over 4 MB, plus `readAttr` creates a `new RegExp` per tag. It is memoized on `content`, so it reruns only when the content changes. `transformUrl` runs the data-URI regex and `replace(/\s+/g)` on every image for every parse.
   - Images have no width or height, so layout shifts as they decode. That contributes to the post-`scrollTo` jitter.

5. **Other mobile setup costs**
   - Five CDN resources are loaded on every WebView load, with no local bundling.
   - `hljs.highlightElement` runs synchronously on all blocks.
   - `min-h-[800px]` wrapper around the WebView.

## Is the approach wrong?
- Regex preprocessing: acceptable, not the root cause.
- Base64 embedding in markdown: wrong for files of this size. Store images as blobs or files (backend storage, or a `/files/:id/assets/:name` endpoint) and reference them by URL in the markdown. Then lazy loading, caching, and a small markdown payload all work again.
- Mobile WebView rebuilt from a full HTML string: the architecture is fine, but content and scroll must never be in the `source` deps.

## Recommended fixes (not applied)
1. Remove `initialScrollY` from the `htmlContent` deps and from the memo comparator. Read it once with a ref, or send it via `injectJavaScript` after load. In `NoteStackViewer`, read the value with `getState()` instead of subscribing.
2. Throttle scroll posting inside the WebView (rAF plus about 200 ms, or only on `scrollend`). Store the position in a ref and commit it to zustand on unmount or blur.
3. Load content into a persistent WebView via `postMessage` or `injectJavaScript` rather than embedding it in `source.html`. Bundle marked, hljs, and KaTeX locally.
4. Move images out of the markdown: extract data URIs at upload into stored assets and rewrite them to URLs. Add width and height (or `aspect-ratio`) to images.
5. Web: memoize the parsed tree, or `useMemo` the `<ReactMarkdown>` element on `[prepared]` with hoisted `plugins` and `components` constants. Render the preview once. Drop `transition-all`. Use `useDeferredValue` for the preview. For very large docs, consider splitting the rendering by top-level section.

## Not measured
I did not run any profiling or timing scripts. The ranking comes from reading the code and tracing the data flow.
