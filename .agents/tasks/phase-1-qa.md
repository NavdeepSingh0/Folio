# Phase 1 QA (mobile): scroll loop and WebView mounting, re-run

Scope: the uncommitted Phase 1 diff in `Mobile/` (17 files), including the fix for the earlier FAIL (switcher cards now use a text preview). I didn't run the backend or web suites because this phase doesn't touch them.

## Checks run

| # | Check | Result |
|---|-------|--------|
| 1 | `node node_modules/typescript/bin/tsc --noEmit -p .` in `Mobile` (TypeScript is already installed locally, so no temporary install was needed) | PASS (no new errors) |
| 2 | Lint | N/A (no ESLint config or lint script in `Mobile/package.json`) |
| 3 | Bundling: `expo export --platform android` | BLOCKED (environment) |
| 4 | Code read: scroll throttle (`MobileMarkdown.tsx`) | PASS |
| 5 | Code read: `initialScrollY` out of the HTML memo and the `memo` comparator | PASS |
| 6 | Code read: `scrollStore` skips no-op writes | PASS |
| 7 | Code read: carousel mounts only while the switcher is open, with exactly one WebView when closed | PASS |
| 8 | Code read: switcher cards use a lightweight preview, not `MobileMarkdown` (previous FAIL) | PASS |
| 9 | Code read: memoized `notes`, no `cache.get` in render, offline fallback (`[fileId].tsx`) | PASS |
| 10 | Code read: Zustand selectors and the `loadNote` key | PASS |

## Details

1. **tsc**: 11 errors, the same set as the `HEAD` baseline from the previous QA run. They are the `global.css` side-effect import, `SkeletonBlock` width typing (3 errors), the implicit any in `library/index.tsx`, `estimatedItemSize` on FlashList, the missing `CARD_W` export in `[fileId].tsx:17`, and 4 expo-notifications typing errors. None of them sit on lines Phase 1 changed. All are left for Phase 8.
3. **Bundling**: this still fails while loading `metro.config.js` with `Cannot find module '../lightningcss.win32-x64-msvc.node'`, required from `react-native-css-interop/node_modules/lightningcss`. The native binary is missing from the local install, so this is an environment problem, not something the diff caused. Reinstalling in `Mobile` should fix it. The tsc run parses every changed file, so syntax is covered.
4. **Scroll throttle**: there is a single timer path. The first scroll event arms a 150 ms `setTimeout`, and events that arrive while it's pending are dropped. `flush` reads the live `window.scrollY` and posts only when it differs from the last post by more than 4 px. The last event always lands in a pending window, so the resting position is delivered within 150 ms of scrolling stopping. The listener is `passive`.
5. **HTML memo**: `htmlContent` depends only on `[content, isDark]`. `initialScrollY` lives in a ref, and `onLoadEnd` injects `scrollTo` with `Number(y) || 0`, so a non-number can't be injected. The comparator no longer compares `initialScrollY`. Scroll-store writes can't change `source`, which breaks the reload loop.
6. **scrollStore**: when the new value is within 4 px of the old one, the setter returns the same `state` object, and Zustand skips notifying subscribers.
7. **Mount gating**: cards render only when `isOpen || cardsMounted`. On open they mount in the same render. On close they stay mounted for 300 ms, matching `withTiming`, then unmount. Reopening inside that window clears the timer. The `scrollTo`-active call is deferred one frame with `requestAnimationFrame` and cancelled on cleanup. With the switcher closed, the only WebView in the tree is the fullscreen `MobileMarkdown`. `AttachmentEdgeTab` has WebViews only for open office or HTML attachments, which is pre-existing and user-triggered. `useAnimatedStyle` is hoisted into the `NoteCard` body.
8. **Card previews (fixed)**: `NoteCard` no longer imports or renders `MobileMarkdown`, and the `useScrollStore` import is gone. `buildPreview` takes the first 4000 chars of `content`, falling back to `content_preview`. It strips `![..](..)`, `<img>` and `data:` URIs, cuts to 2000 chars, and is memoized on `content` and `content_preview`. The result renders in a `<Text numberOfLines={30}>`. Regex cost is bounded by the slice that runs first. Opening the switcher with N notes now mounts N plain `Text` views and no WebViews.
9. **Notes list**: `notes` is wrapped in `useMemo([openNoteIds, allFiles, fileData, noteContentVersion])`. Parsed bodies live in a `Map` ref, filled by `loadNote` and lazily by an effect on `openNoteIds`. If a note isn't in `allFiles` yet, `fileData` is used instead. The three switcher callbacks are wrapped in `useCallback`. There is no `cache.get` in JSX or render bodies; the remaining `cache.get` calls are inside `loadNote`. Display uses `getOfflineFallback`, and `loadNote` still always refetches.
10. **Selectors**: there are no `useThemeStore()` / `useAuthStore()` destructuring calls left in `Mobile/`. `loadNote` is keyed on `user?.id`. `authStore` sets `user` together with `session` on `onAuthStateChange`, so a token refresh keeps the same id and doesn't reload. `api.ts` reads the token through `useAuthStore.getState()`.

## Observations (not blocking)

- If an embedded data-URI image is longer than about 4000 chars, the 4000-char slice cuts off its closing `)`. The image regex then misses it, and only the `data:` part is stripped, so a stray `![alt](` fragment can show in the card preview. This is cosmetic.
- The preview shows raw markdown syntax (`#`, `**`). The plan accepted plain text here.
- A stale comment in `NoteStackViewer.tsx` (~line 180) still says "Cards (and their WebViews)", but the cards no longer have WebViews.
- `initialScrollY` in `[fileId].tsx` is captured once per screen instance. When you switch notes in place with `setParams`, the new note restores the first note's offset. This existed before Phase 1.

## Needs manual verification (device)

1. Scroll a long note with images: it should scroll smoothly, and the position should be restored after closing and reopening the note.
2. Long-press the title to open the switcher: it should animate and centre on the active note. Cards show text previews. Swiping up dismisses a card. Close All goes back.
3. Pick a note in the switcher: it switches, and the cards unmount after the close animation.
4. Open a previously viewed note offline after its cache TTL has expired: the content should still show.
5. Leave the app idle for more than 1 h (token refresh), then come back: the note should not reload.

## Cleanup

I removed the temporary export directory (`%TEMP%\folio-export-qa`). Nothing else was created. The working tree is unchanged apart from this report.

## Overall: PASS

There are no blocking findings. Bundling is blocked by the missing local `lightningcss` binary, and the device checks above are still to be done manually.
