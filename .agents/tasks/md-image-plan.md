# Implementation Plan: embedded images in the Markdown previewer (web + app)

## Located previewers
- Web: `Frontend/src/components/StudyMarkdown.tsx`. It uses `react-markdown@10` with `remark-gfm` and is rendered by `Frontend/src/pages/StudyScreen.tsx` (3 call sites). `Frontend/src/components/MarkdownRenderer.tsx` is not imported anywhere, so it is dead code. Leave it alone.
- App: `Mobile/src/components/mobile/MobileMarkdown.tsx` (Expo / React Native). It runs `marked` (CDN) plus `marked-katex-extension` inside a `react-native-webview` that gets an inline `{ html }` source. `Mobile/src/components/NoteStackViewer.tsx` uses it.
- The two previewers share no code because they use different stacks. Each gets its own fix.
- Backend: `Backend/app/services/document_parser.py` passes `.md` text through `process_markdown_frontmatter` and does not touch images. No backend change is needed.

## Root causes, verified in the code
1. Web, `data:` images: react-markdown 10's `defaultUrlTransform` only keeps http, https, mailto, irc, ircs, xmpp and relative URLs. `data:image/...` becomes `""`, so base64 images vanish.
2. Web, HTML `<img>`: there is no `rehype-raw`, so react-markdown drops raw HTML (`skipHtml` behaviour). `<img src="data:...">` never renders.
3. Web, remote and reference-style images (`![a](https://..)`, `![a][ref]`): these already parse through remark and pass the URL transform. There is no `img` styling, so large images overflow. Only the max-width and alt fixes are needed.
4. App: `marked` renders every form, including raw HTML and data URIs, but injects it **unsanitized** through `innerHTML` (an XSS risk with `javascript:`, `onerror` and `data:text/html`). There is no img CSS, so images overflow. Raw `<img>` tags that contain newlines can break the HTML block. The fix is to sanitize the parsed output and add responsive CSS.
5. Relative paths (`![a](img/x.png)`): uploads are single files under `Uploads/`. No sibling image files are stored, so a relative path cannot resolve to real bytes in either client. Decision: do not invent a resolver. Render the `<img>` with its alt text, and fall back to a visible alt-text placeholder when the image fails to load (`onError`). This is a documented limitation.

## Decisions
- No new dependencies. `Frontend/package.json` is human-gated per AGENTS.md, so the web side avoids `rehype-raw` and `rehype-sanitize`. It uses a custom `urlTransform` and a small pre-pass that converts HTML `<img>` tags into Markdown image syntax. That covers the requested `<img>` case and keeps all other raw HTML disabled, which is safe by default.
- Safe URL rule, shared logic in both clients: `/^data:image\/(png|jpe?g|gif|webp|bmp|avif);base64,[a-z0-9+\/=\s]+$/i` is allowed. `data:image/svg+xml` is excluded because SVG can carry script. Every other `data:` URI and every `javascript:` / `vbscript:` URL is blocked. Everything else goes to react-markdown's `defaultUrlTransform` on the web, or to an `https?:` / relative check on mobile.

## Steps

- [ ] 1. Web: add safe image support to `StudyMarkdown`.
      In `Frontend/src/components/StudyMarkdown.tsx`:
      - Import `defaultUrlTransform` from `react-markdown`.
      - Add `const SAFE_DATA_IMAGE = /^data:image\/(png|jpe?g|gif|webp|bmp|avif);base64,[a-z0-9+/=\s]+$/i;`
      - Add `function transformUrl(url: string, key: string)`. When `key === 'src'` and the URL matches `SAFE_DATA_IMAGE`, return the URL with the whitespace removed. Otherwise return `defaultUrlTransform(url)`, which still strips `javascript:` and other `data:` URIs.
      - Add `function convertHtmlImages(md: string)`. Replace `<img\b[^>]*>` (case-insensitive, multiline) with `![alt](src "title")`, extracting `src`, `alt` and `title` with attribute regexes (double, single or unquoted). Escape `]` in alt and `)` in src as `%29`. Drop the tag if it has no `src`. Wrap the call in `useMemo` keyed on `content`.
      - Pass `urlTransform={transformUrl}` and `components={{ img: ... }}`. The custom img renders `<img src alt={alt ?? ''} loading="lazy" style={{maxWidth:'100%', height:'auto'}} className="rounded-[10px] my-4" />`. It holds `useState` failure state, and on `onError` swaps in a `<span role="img" aria-label={alt}>` showing `[image: alt]` in `text-muted-foreground`. Put this in a small inner component (`MarkdownImage`) in the same file because hooks can't run in an inline callback. Strip the `node` prop.
      Files: Frontend/src/components/StudyMarkdown.tsx
      Verify: in `Frontend/`, run `npm run build` (tsc -b + vite build) and confirm it succeeds, then run `npm run lint` and confirm there are no new oxlint errors in the file.

- [ ] 2. App: sanitize and style images in the `MobileMarkdown` WebView.
      In `Mobile/src/components/mobile/MobileMarkdown.tsx`, inside the inline `<script>`:
      - Parse into a detached element first: `const tpl = document.createElement('template'); tpl.innerHTML = marked.parse(rawMarkdown);`. Then sanitize:
        - Remove `script, iframe, object, embed, style, link, meta, base, form` elements.
        - On every element, remove all `on*` attributes.
        - For `href`/`src`/`xlink:href`, remove the attribute when the value (trimmed, lowercased, whitespace and control characters stripped) starts with `javascript:` or `vbscript:`, or starts with `data:` without matching the safe data-image regex.
        - For each `img`: set `alt` to `''` if it is missing, set `loading="lazy"`, and add an `error` listener that replaces the image with `<span class="img-fallback" role="img" aria-label=alt>[image: alt]</span>` built with `textContent`, not innerHTML.
      - Then move `tpl.content` into `#content`.
      - Inside the template literal, the regex `\/` and `\s` need double escaping (`\\/`, `\\s`) so the emitted JS is correct. Keep marked/KaTeX setup and hljs highlighting unchanged, and run them after injection.
      - Add CSS: `.markdown-body img { max-width:100%; height:auto; border-radius:10px; }` and a muted color for `.img-fallback`.
      - Leave `originWhitelist`, the CSP and the WebView props unchanged. An inline html source already loads https and data images.
      Files: Mobile/src/components/mobile/MobileMarkdown.tsx
      Verify: in `Mobile/`, run `npx tsc --noEmit` and confirm there are no new errors in this file (compare against `git stash`-free baseline output if errors already exist elsewhere). To check the emitted script, extract the html string and run it in Node: `node -e` with a quick `new Function` syntax check of the script body, or open the generated HTML in a browser.

- [ ] 3. Manual and functional verification on both clients.
      Create the temporary file `.agents/tasks/md-image-sample.md`, keep it out of the commit, and delete it after testing. Contents:
      ```
      # Image test
      Base64: ![red dot](data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAUAAAAFCAYAAACNbyblAAAAHElEQVQI12P4//8/w38GIAXDIBKE0DHxgljNBAAO9TXL0Y4OHwAAAABJRU5ErkJggg==)
      HTML: <img src="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAUAAAAFCAYAAACNbyblAAAAHElEQVQI12P4//8/w38GIAXDIBKE0DHxgljNBAAO9TXL0Y4OHwAAAABJRU5ErkJggg==" alt="html red dot">
      Remote: ![placeholder](https://via.placeholder.com/1200x300.png)
      Reference: ![ref image][logo]
      Relative: ![relative pic](images/missing.png)
      Blocked: ![x](data:text/html;base64,PHNjcmlwdD5hbGVydCgxKTwvc2NyaXB0Pg==) <img src="x" onerror="alert(1)">

      [logo]: https://via.placeholder.com/150.png
      ```
      Expected on web (`npm run dev`, upload or import the .md, open StudyScreen) and in the app: both red dots render, the remote and reference images render at no more than the container width, the relative image shows `[image: relative pic]`, the data:text/html image is not rendered, and no alert fires.
      Files: none committed
      Verify: run `npm run build` in Frontend and `npx tsc --noEmit` in Mobile, both green, then run the visual check above.

- [ ] 4. Commit and push, as the user requested.
      Stage only `Frontend/src/components/StudyMarkdown.tsx` and `Mobile/src/components/mobile/MobileMarkdown.tsx`. The worktree has many unrelated modified files, so do NOT use `git add -A`. Commit with `fix: render embedded images in markdown previewer (web + app)`, then run `git push` to the current branch's upstream.
      Verify: `git log -1 --stat` shows only the two files, and `git status` shows the branch is up to date with its remote.

## Known gaps and assumptions
- Relative images cannot load because the backend stores single uploaded files only. They degrade to accessible alt text. Real resolution would need zip or folder upload, which is out of scope.
- `data:image/svg+xml` is deliberately blocked.
