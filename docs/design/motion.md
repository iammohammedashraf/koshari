# Motion specification

**Status: design rule set by the Owner.** This is not a per-screen choice and not a suggestion. Every
screen uses these tokens, this transform and these frame rules. A screen that needs something the
spec does not cover asks for the spec to change; it does not invent its own motion.

The intent, in the Owner's words: the card you tap becomes the screen you land on, the data appears
from where the tapped element sits rather than sliding in from an edge, and every tap uses the same
springs so the app feels like one system.

## 1. Tokens

Three springs and one stagger unit. Nothing else. A screen may not add a fourth spring, a bespoke
`tween` or a hand-picked duration.

| Token | Compose value | Used for |
| --- | --- | --- |
| `Motion.Container` | `spring(dampingRatio = 0.85f, stiffness = 380f)` | The container transform: card to detail, card to sheet, anything that opens. Also the reverse on back. |
| `Motion.Press` | `spring(dampingRatio = 0.90f, stiffness = 700f)` | Press and release feedback on any tappable surface. Fast, almost no overshoot. |
| `Motion.Gentle` | `spring(dampingRatio = 1.0f, stiffness = 220f)` | Sheets, list item placement, and content reveal inside a destination. No bounce. |
| `Motion.Stagger` | `40 ms` per item, capped at 5 items (200 ms) | Sequential reveal of content inside a destination, and list entrance. |

`Motion.Container` is the only spring with any visible overshoot and it is subtle by design (0.85
damping). If a transform feels slow, the answer is a shorter distance, not a different spring.

## 2. The container transform is the default way anything opens

Opening a detail view, a form, a statement or a sheet is a container transform from the tapped
element, never a slide from an edge and never a fade alone.

- The tapped element's bounds and the destination's container are the same shared bounds. The card's
  surface, corner radius and background travel with it; the destination is the card, grown.
- **Key:** the shared bounds key is the stable identity of the thing being opened, not the position in
  a list and not the composable instance: `account/<accountId>`, `statement/<accountId>/<date>`. A key
  built from an index or a random id breaks the transform on recomposition and must not be used.
- **Forward:** the tap starts the transform immediately, on the same frame as the press release. There
  is no delay waiting for data; the destination composes with its container in the incoming state and
  fills its content when it arrives.
- **Interrupt:** a second tap during the transform does not queue. The transform re-targets from its
  current progress to the new destination with `Motion.Container`, or, if the tap is outside the
  transforming container, it reverses from the current progress. No transform is ever restarted from
  zero mid-flight.
- **Back:** the same transform in reverse, from the current state, with `Motion.Container`, to the
  bounds of the element that opened it. If that element is no longer on screen (scrolled away, list
  reloaded), the transform returns to the bounds that element last occupied in its list, and if even
  that is unknown it returns to the centre of the screen with the same spring. The system back gesture
  and the on-screen back affordance behave identically.
- **Source of truth for bounds:** the element's bounds in the shared transition layout's coordinate
  space. A screen does not compute offsets itself.

## 3. Content inside the destination reveals on the same transform

The destination's content does not animate separately from the container. It is tied to the transform
progress:

- The hero content (the title, the amount, the thing the card was showing) is part of the shared
  bounds and travels with the container.
- The rest of the content reveals with `Motion.Gentle`, staggered by `Motion.Stagger` in reading
  order, and its reveal starts when the transform is already in flight, not after it completes.
- The reveal is `alpha` 0 to 1 plus `translationY` of at most 8 dp. Nothing scales, nothing slides in
  from the side, nothing changes height.
- On back, the reveal reverses in reverse order with the same stagger. Content does not wait for the
  container to land before leaving.

## 4. Press feedback

- Press feedback is the surface responding to the touch: scale to `0.97` with `Motion.Press` while
  pressed, back to `1.0` with `Motion.Press` on release. `0.97` is the value; a screen does not pick
  its own.
- **No ripple.** Compose's default indication is removed on tappable surfaces in this app:
  `Modifier.clickable(interactionSource = ..., indication = null)`. The press scale is the feedback.
  Long-press and drag states use the same scale plus `alpha` 0.9, no other effect.
- Press feedback starts on the down event, not on the up event, so a slow tap still feels connected.
- Disabled surfaces do not animate and do not scale.

## 5. Lists, sheets, entrance and exit

- **Lists:** items enter with `alpha` 0 to 1 and `translationY` 8 dp to 0, staggered by
  `Motion.Stagger`, using `Modifier.animateItem()` for placement and appearance in `LazyColumn`. A
  list that is already on screen when a screen is entered does not re-run its entrance on every
  recomposition; entrance runs once per screen entry.
- **Sheets:** a modal sheet is a container transform from its trigger when the trigger is a card or a
  row (section 2), otherwise it rises with `Motion.Gentle` from the bottom edge. Dismissal is the same
  motion in reverse. A sheet never uses `Motion.Container` for the rise; the spring is gentle because
  a sheet is not a card becoming a screen.
- **Exit:** items leaving a list fade and translate down 8 dp with `Motion.Gentle`. A screen that is
  dismissed without a transform (deep link landing, process restore) fades with `Motion.Gentle`; it
  does not fabricate a transform to an element that was never tapped.

## 6. Frame rules

These are hard rules. They exist so scrolling never drops frames and so the transform is the only
thing that moves the layout.

- **May animate:** `alpha`, `translationX/Y`, `scale`, `rotation` and shared bounds, all of which are
  drawn in `Modifier.graphicsLayer` and do not relayout.
- **Must never animate during a scroll or in a scrolling list:** `size`, `padding`, `offset` used as
  layout (as opposed to graphics-layer translation), `height`, `width`, font size, and
  `Modifier.animateContentSize`. An item that changes height in a `LazyColumn` while the user scrolls
  is a defect, not a style.
- **No layout in the frame loop:** the transform must not measure per frame. Shared bounds use
  `ResizeMode.RemeasureToBounds` only where the content genuinely needs it; where it does not, the
  container scales its content instead.
- **One animation per property per frame.** A property driven by both the shared transform and a
  local animation is a bug; the local one is removed.
- **Stagger caps at 5 items.** A list of forty items reveals the first five and the rest appear
  together, so the last item is never late by seconds.
- **Reduced motion:** if the system animation scale is 0, transforms complete immediately and content
  appears without translation. The app reads the system setting; it does not override it.

## 7. Compose mapping, version pin and opt-ins

Pinned by `androidx.compose:compose-bom:2026.11.01`, which resolves in this project to:

- `androidx.compose.ui:ui` **1.13.0**
- `androidx.compose.foundation:foundation` **1.13.0**
- `androidx.compose.animation:animation` **1.13.0** (arrives through foundation; declare it explicitly
  in the module that uses it rather than relying on the transitive dependency)
- `androidx.compose.material3:material3` **1.5.0**

Concrete APIs:

- Container transform: `SharedTransitionLayout` wrapping the navigation host, `rememberSharedContentState(key = ...)`
  on both ends, `Modifier.sharedBounds(...)` on the container and `Modifier.sharedElement(...)` for the
  hero content, inside an `AnimatedContent` or `AnimatedVisibility` scope that supplies the
  `AnimatedVisibilityScope`. The `boundsTransform` is `Motion.Container`:
  `{ _, _ -> spring(dampingRatio = 0.85f, stiffness = 380f) }`.
- The shared element API is **experimental on 1.13.0** (`androidx.compose.animation.ExperimentalSharedTransitionApi`
  is present in the artifact), so every use carries `@OptIn(ExperimentalSharedTransitionApi::class)`
  at the call site, not a module-wide compiler flag. The opt-in is reviewed like any other API use.
- Content reveal: `AnimatedContent`'s `transitionSpec` with `togetherWith`, and
  `transition.animateFloat(...)` inside the destination so the reveal reads the same transition state
  as the container. Stagger comes from `transition.createChildTransition` per item, offset by
  `Motion.Stagger`.
- Press: `MutableInteractionSource` with `collectIsPressedAsState()`, `animateFloatAsState(..., animationSpec = Motion.Press)`,
  applied in `Modifier.graphicsLayer { scaleX = s; scaleY = s }`, with `indication = null` on the
  clickable.
- Lists: `Modifier.animateItem(fadeInSpec = ..., placementSpec = ..., fadeOutSpec = ...)` with
  `Motion.Gentle` and the stagger offset.
- Reduced motion: read `Settings.Global.ANIMATOR_DURATION_SCALE` through the platform API and collapse
  the tokens to `snap()` when it is zero.

### Fallback if the shared element API proves unstable

The shared element API is experimental, so it may misbehave on a given Compose release. If it does,
the fallback is a hand-built container transform:

- measure the source element with `Modifier.onGloballyPositioned` into the root coordinate space;
- draw the destination in an overlay whose bounds are an `Animatable<Rect>` started from the source
  bounds and driven by `Motion.Container` (`Rect` interpolated with a `TwoWayConverter`);
- carry the same surface, radius and background, and reveal content with the same tokens and stagger.

**The fallback must look identical to the shared-element path.** It is not a licence to approximate.
The fallback may only be adopted after a test or recording shows the shared element path failing on the
pinned version, and the reason plus the adoption date is recorded in this document. Until then the
shared element path is the implementation.

## 8. What this document does not cover

Screen layout, colour, typography and content. Those live in their own documents and are unaffected.
This document covers only how things move.
