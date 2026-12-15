# Mobile scroll reload loop and lazy-mounted note switcher

Phase 1 fixes the jitter in the mobile reader. Before this change, each WebView scroll event wrote to the scroll store. That write changed `initialScrollY`, which rebuilt the HTML `source` and reloaded the WebView. On top of that, the hidden switcher carousel kept one WebView mounted per open note. The diff throttles scroll posting inside the page. It moves `initialScrollY` out of the HTML memo into a ref that is applied on `onLoadEnd`. It skips scroll-store writes under 4 px. The switcher cards now mount only while the switcher is open and show plain-text previews instead of WebViews. The notes list is memoized from a content `Map` ref and uses the offline fallback (#10). Zustand destructuring is replaced with selectors across `Mobile/`, and `loadNote` is now keyed on `user.id` instead of `session` (#18). The diff stays inside items #1, #9, #10 and #18; no backend or web files are touched.

Watch for: on-device checks are still outstanding, and QA couldn't bundle because the local `lightningcss` binary is missing (environment issue). `onLoadEnd` also re-applies the initial offset after a theme-triggered reload (likely, minor).

**Verdict**: APPROVED

## High-level view

The reload loop is cut at the source. `htmlContent` now depends only on `[content, isDark]`, and the `memo` comparator no longer compares `initialScrollY`, so scroll-store updates can't reload the WebView. Inside the page, scroll posting uses a single trailing 150 ms timer with a 4 px threshold, so the resting position is still delivered. The store setter returns the same state object for sub-4 px changes, so subscribers aren't notified.

The switcher carousel renders only while `isOpen || cardsMounted`. It stays mounted for the 300 ms close animation, then unmounts. Cards render `buildPreview` text, which means the only WebView left with the switcher closed is the fullscreen reader. The `scrollTo` for the active card waits one frame (`requestAnimationFrame`) so the freshly mounted cards can lay out first.

In `[fileId].tsx`, `notes` is memoized. Its content comes from a `Map` ref filled by `loadNote` and by a lazy effect that reads `getOfflineFallback`. When a note isn't in `allFiles` yet, `fileData` stands in for it. `loadNote` still refetches every time, so serving the offline fallback first doesn't leave content stale.

Selector migration is mechanical. `session` is reduced to a boolean in `_layout` and `index`, which is enough for their gating checks.

<details>
<summary>Issues (2)</summary>

1. **Theme switch re-applies initial scroll** (likely, non-blocking): `handleLoadEnd` runs after every load, including the reload that `isDark` triggers. A theme change mid-read therefore jumps back to the offset captured on mount. Option: apply the offset only on the first load per `content`, or read the latest position from the scroll store via `getState()`.
2. **Stale comment** (confirmed, cosmetic): the `NoteStackViewer.tsx` comment "Cards (and their WebViews)" is now wrong. Update it.

</details>

<details><summary>Details</summary>

## Scroll restoration after the memo change

The restore offset now comes from `initialScrollYRef` and is injected through `onLoadEnd` with `Number(y) || 0`, so it can't inject anything other than a number. Because `onLoadEnd` fires on every load, a reload caused by `isDark` restores the *mount-time* offset rather than where the user currently is (likely). Before this change, the same reload restored the latest store value, because `initialScrollY` was part of the HTML deps. This is a small regression in a rare path. The fix is cheap: read `useScrollStore.getState().positions[id]` at load time. QA already noted the existing problem where `setParams` switches carry over the first note's offset, and that is pre-existing.

## Scope check

Every hunk maps to a plan item. The throttle, ref, comparator and store items are #1. Mount gating, previews and the hoisted `useAnimatedStyle` are #1/#9. The memoized notes, the `Map` ref and the `useCallback` handlers are #9. `getOfflineFallback` is #10. Selectors and the `userId` key are #18. The `cache.get` → `getOfflineFallback` swap at the start of `loadNote` falls under #10's "display uses the fallback" rule. The TTL-gated metadata reads (`files`, `folders`, `attachments`) are unchanged.

## Test coverage

QA ran tsc and got the 11 baseline errors, none of them on changed lines. Lint isn't configured. QA also did a code read of each item. Not tested: bundling (environment blocked), and every device behavior. That covers scroll smoothness, the switcher animation and centring, card unmount after close, offline open past the TTL, and no reload after a token refresh.

</details>

<details>
<summary>File map</summary>

- `Mobile/src/components/mobile/MobileMarkdown.tsx`: throttled scroll script, `initialScrollY` ref plus `onLoadEnd`, memo deps and comparator.
- `Mobile/src/store/scrollStore.ts`: skips sub-4 px writes.
- `Mobile/src/components/NoteStackViewer.tsx`: mount gating, text previews, hoisted animated style, rAF `scrollTo`.
- `Mobile/app/note/[fileId].tsx`: memoized notes, content `Map` ref, offline fallback, `userId` key, `useCallback` handlers.
- Remaining 13 files: Zustand selector migration only.

Full diff: `git diff` in `c:/Projects/Hackathon/Folio`.
</details>
