# Embedded image support in the web and app Markdown previewers

The change makes images in uploaded `.md` notes render in the web previewer (`StudyMarkdown`, react-markdown) and in the mobile previewer (`MobileMarkdown`, which runs `marked` inside a WebView). On the web, a custom `urlTransform` lets raster `data:image/*;base64` URIs through and passes everything else to react-markdown's default sanitizer. HTML `<img>` tags are rewritten into Markdown image syntax, so raw HTML stays disabled. On mobile, the `marked` output now goes through a detached-template sanitizer before injection, which replaces the previous raw `innerHTML` assignment. Both sides add `max-width:100%`, alt text and an accessible fallback for images that fail to load. Watch for: the web `<img>` rewrite also runs inside code blocks (confirmed), and the mobile sanitizer uses a blocklist, so its coverage is narrower than a library sanitizer's (likely).

**Verdict**: APPROVED

## High-level view

The two previewers share no code, so each gets its own fix. That is correct here. Backend parsing doesn't touch images. Only the two component files change for this task. The other modified files in the worktree were there before this work, and the plan stages only these two files.

The web side never turns on raw HTML. HTML `<img>` tags become `![alt](src)` before parsing, so every image URL, whatever syntax it came from, goes through the same `transformUrl`. `data:image/svg+xml`, `data:text/html` and `javascript:` are all rejected. Remote and reference-style images already worked and now get responsive styling. Because the rewrite is a plain regex over the source text, it also changes `<img>` tags inside fenced and inline code.

The mobile side keeps `marked`'s full HTML rendering and adds a post-parse sanitizer. It removes dangerous elements and all `on*` attributes, and strips `javascript:`/`vbscript:` URLs and non-raster `data:` URLs from `href`/`src`/`xlink:href`. This fixes an XSS hole that existed before, but as a hand-written blocklist it leaves some less common vectors unhandled.

Relative image paths can't resolve because uploads are single files. Both clients show `[image: alt]` instead. This is a documented, reasonable limitation.

<details>
<summary>Issues (3)</summary>

1. **`<img>` rewrite corrupts code samples (web)**: `convertHtmlImages` turns `<img ...>` inside fenced or inline code into `![...](...)`, so HTML examples display wrongly. Skip fenced and backtick spans before rewriting. Non-blocking.
2. **Blocklist sanitizer gaps (mobile)**: attributes such as `srcset`, `formaction`, `action` and `poster`, and SVG `<animate>`/`<set>` that sets `href`, are not handled. Consider also removing `svg animate, set` and checking more URL attributes, or switching to an allowlist. Non-blocking, and still a large improvement over the previous unsanitized `innerHTML`.
3. **Alt text with a backslash or a newline (web)**: the alt escaping only handles `[`/`]`. An HTML alt that contains a newline or a trailing `\` can break the generated Markdown image. Normalize whitespace in the alt text. Minor.

</details>

<details>
<summary>Details</summary>

### Web: URL gate and the HTML-to-Markdown pre-pass

`transformUrl` only relaxes the rule for `key === "src"` with a strict raster base64 pattern. That means `data:` links in `href` are still blocked by `defaultUrlTransform`, and SVG stays out. This is the right security posture, and it was achieved without adding `rehype-raw`/`rehype-sanitize`, which keeps the gated `package.json` unchanged.

The pre-pass is the weak spot (confirmed). `md.replace(/<img\b[^>]*>/gim, ...)` runs over the whole document, including text such as:

````
```html
<img src="logo.png" alt="Logo">
```
````

That block now displays as `![Logo](logo.png)`. For study notes that teach HTML, this changes the code shown to the reader. Skipping fenced blocks and backtick spans before the rewrite would fix it. The rewrite does not create a security issue: whatever it produces still goes through `transformUrl`.

`MarkdownImage` correctly strips `node`, always sets `alt`, and switches to a `role="img"` span with `aria-label` when loading fails.

### Mobile: the sanitizer replaces raw innerHTML

Before, `marked.parse` output went straight into `innerHTML`. The new code parses into a `<template>` (which is inert, so nothing runs during sanitization), removes `script/iframe/object/embed/style/link/meta/base/form`, removes every `on*` attribute, and checks URL attributes after lowercasing and removing whitespace and control characters. That correctly defeats `java\tscript:` obfuscation. The emitted JS regex escaping (`\\/`, `\\s`) checks out, and the headless Edge run in the verification note confirms the script runs.

The gaps are likely low-impact rather than confirmed exploitable. `srcset`, `poster` and `background` are not URL-checked. SVG `<animate attributeName="href" to="javascript:...">` / `<set>` can set an `href` after sanitization has run. Exploiting this needs a user tap inside the WebView. Since the content comes from the user's own uploads, I don't consider it blocking, but an allowlist of tags and attributes would remove the whole class of issues.

### Verification evidence

The note records a green `npm run build` and oxlint for the web, no new `tsc` errors in `MobileMarkdown.tsx` (11 errors already exist in other files), and rendering checks on both clients covering base64 in Markdown and HTML, remote, reference-style, relative, and blocked cases (`data:text/html`, `onerror`, svg, `javascript:`). This evidence covers every required case. I did not re-run anything.

</details>

<details>
<summary>File map</summary>

- `Frontend/src/components/StudyMarkdown.tsx`: safe `urlTransform`, HTML `<img>` → Markdown pre-pass, responsive `MarkdownImage` with alt fallback.
- `Mobile/src/components/mobile/MobileMarkdown.tsx`: template-based sanitizer for `marked` output, img alt/lazy/fallback handling, responsive img CSS.

Full diff: `git diff -- Frontend/src/components/StudyMarkdown.tsx Mobile/src/components/mobile/MobileMarkdown.tsx`

</details>
