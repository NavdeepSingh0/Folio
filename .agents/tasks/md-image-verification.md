# Verification: embedded images in Markdown previewer

Files changed: `Frontend/src/components/StudyMarkdown.tsx` (web), `Mobile/src/components/mobile/MobileMarkdown.tsx` (app). Backend untouched. (`Frontend/src/components/AppLayout.tsx` was already modified before this step; not mine.)

## Commands
| Command | Result |
|---|---|
| `Frontend: npm run build` (tsc -b + vite build) | PASS (only the existing chunk-size warning) |
| `Frontend: npx oxlint src/components/StudyMarkdown.tsx` | PASS, exit 0, no findings |
| `Mobile: node node_modules/typescript/bin/tsc --noEmit` (`npx tsc` doesn't resolve the local bin here) | 11 errors already present in other files (app/_layout.tsx, app/index.tsx, app/library/index.tsx, ...). None in MobileMarkdown.tsx |

## Functional check
Sample `.agents/tasks/md-image-sample.md` had a base64 PNG in markdown and as an HTML `<img>`, a remote image, a reference-style image, a relative image, and blocked cases (`data:text/html`, `<img onerror>`, `data:image/svg+xml`, `javascript:` link).

- Web: bundled a temp entry with `npx rolldown` and rendered `<StudyMarkdown>` using `react-dom/server` `renderToStaticMarkup`. Output: both base64 images rendered as `<img src="data:image/png;base64,...">` with alt text, `loading="lazy"` and `max-width:100%;height:auto`. The remote and reference images rendered with their https src. The relative image rendered as `<img src="images/missing.png" alt="relative pic">`; the `onError` fallback runs only in a browser, so SSR could not check it. `data:text/html` and svg were blocked and showed the `[image: alt]` span. The `onerror` attribute was dropped. The `javascript:` href came out empty.
- App: extracted the WebView HTML template from MobileMarkdown.tsx using a Node script (content = sample, isDark=false), then loaded it in headless Edge (`msedge --headless --virtual-time-budget=8000 --dump-dom`) with marked and KaTeX from the CDN. The DOM showed both base64 images, the remote and reference images with alt text and `loading="lazy"`. The relative image failed to load and was replaced by `<span class="img-fallback" role="img">[image: relative pic]</span>`. `data:text/html`, `src="x"` (`onerror` removed) and svg were turned into fallback spans. The `javascript:` link lost its href. No alert fired. CSS `.markdown-body img{max-width:100%;height:auto}` was added.

All temp files have been deleted: the sample md, the test tsx/mjs, the cjs and the html.

## Known limitation
Uploads are single files, so relative image paths cannot resolve. They fall back to accessible alt text.
