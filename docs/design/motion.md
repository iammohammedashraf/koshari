# Motion specification

**Status: design rule set by the Owner, reconciled with Director Entry 025.** This is not a
per-screen choice and not a suggestion. Every screen uses these tokens, this transform and these frame
rules. A screen that needs something the spec does not cover asks for the spec to change; it does not
invent its own motion.

The intent, in the Owner's words: the card you tap becomes the screen you land on, the data appears
from where the tapped element sits rather than sliding in from an edge, and every tap uses the same
springs so the app feels like one system.

## 1. Tokens

Three springs and one stagger unit, centralised in one file under `ui/motion`. Nothing else. A screen
may not add a fourth spring, a bespoke `tween` or a hand-picked duration.

| Token | Compose value | Used for |
| --- | --- | --- |
| `Motion.Container` | `spring(dampingRatio = 0.85f, stiffness = 380f)` | The container transform: card to detail, anything that opens. Also the reverse on back. |
| `Motion.Press` | `spring(dampingRatio = 0.90f, stiffness = 700f)` | Press and release feedback on tappable surfaces. |
| `Motion.Gentle` | `spring(dampingRatio = 1.0f, stiffness = 220f)` | Sheets, list item placement, content reveal inside a destination. No bounce. |
| `Motion.Stagger` | `40 ms` per item, capped at 5 items (200 ms) | Sequential reveal of content inside a destination, and list entrance. |

**These values are provisional tuning values.** They are the starting point, not a validated feel.
They are confirmed or replaced only against recordings on a real device at 360dp width, with the frame
timing from the motion lane behind the change; the values stay centralised so that change is one edit.
No screen tunes them locally in the meantime.

`Motion.Container` is the only spring with any visible overshoot and it is subtle by design (0.85
damping). If a transform feels slow, the answer is a shorter distance, not a different spring.

## 2. The container transform is the default way anything opens

Opening a detail view or a form is a container transform from the tapped element, never a slide from
an edge and never a fade alone.

- The tapped element's bounds and the destination's container are the same shared bounds. The card's
  surface, corner radius and background travel with it; the destination is the card, grown.
- **Key:** the shared bounds key is the stable identity of the thing being opened, never the position
  in a list and never a composable instance: `account/<accountId>`, `statement/<accountId>/<date>`.
  A key built from an index or a random id breaks the transform on recomposition.
- **Forward:** the tap starts the transform on the same frame as the press release. There is no delay
  waiting for data; the destination composes with its container in the incoming state and fills its
  content when it arrives.
- **Interrupt:** a second tap during the transform does not queue. The transform re-targets from its
  current progress to the new destination with `Motion.Container`, or, if the tap is outside the
  transforming container, reverses from the current progress. No transform restarts from zero
  mid-flight.
- **Bounds source:** the element's bounds in the shared transition layout's coordinate space. A screen
  does not compute offsets itself.

### Back, including when the source element is gone

Back is the same transform in reverse with `Motion.Container`. The target is resolved in this order,
keyed by the same stable key:

1. **The live source element**, if it is composed and visible: its current bounds.
2. **The recorded bounds**: every element that can open a destination records its bounds in the shared
   layout coordinate space when it is tapped and on each layout pass while composed. If the source has
   been disposed, the last recorded bounds are used. This is a bounds registry owned by `ui/motion`,
   keyed by the same stable key, not a per-screen cache.
3. **The list position**: if the source is in a `LazyListState` and is currently outside the composed
   window, the list scrolls to the item's index with an instant, non-animated scroll and the live bounds
   are then used. Back is not synchronous here: the back handler launches a coroutine that performs the
   scroll, waits one layout pass for the item to be placed, reads its live bounds and only then starts
   the reverse transform. The destination stays composed until the transform starts, so nothing pops
   ahead of it. The wait is bounded at two frames; if the item is still not placed by then, step 2's
   recorded bounds are used and the scroll finishes underneath the transform.
4. **The screen centre**, with the same spring, when none of the above resolves. This is the last
   resort and it is logged in debug builds so a missing registration is noticed rather than shipped.

The system back gesture and the on-screen back affordance resolve the target the same way.

## 3. Content inside the destination reveals on the same transform

The destination's content does not animate separately from the container. It is tied to the transform
progress:

- The hero content (the title, the amount, the thing the card was showing) is part of the shared
  bounds and travels with the container.
- The rest of the content reveals on the same transition, not after it completes, with `Motion.Gentle`
  and the stagger in reading order.
- The reveal is `alpha` 0 to 1 plus `translationY` of at most 8 dp. Nothing scales, nothing slides in
  from the side, nothing changes height.
- On back, the reveal reverses in reverse order with the same stagger unit and no additional delay.

### The stagger mechanism

The stagger is not a hand-rolled delay loop and not a separate animation. It is the delay on the
per-item transition spec:

- Each revealable item is driven by a child transition of the container's transition
  (`transition.createChildTransition`), so it reads the same state as the container.
- Entry delay is `Motion.Stagger` multiplied by the item's index, capped at index 5. Items beyond the
  cap share the fifth item's delay, so the last item is never late by seconds. Stated as the formula
  the code evaluates, `Motion.staggerDelayMillis(index)`: **delay = 40 ms × min(index, 5)**, so the
  first item starts at once, the sixth at 200 ms, and every item after it at 200 ms as well. The two
  numbers are `Motion.StaggerMillis` and `Motion.StaggerMaxIndex` in
  `ui/motion/Motion.kt`; they are repeated here because a document that names a constant without its
  value cannot be checked against a running screen.
- **Interruption:** an item already in flight keeps its current value and re-targets to the new state;
  the delay is never re-applied to an item that has already started.
- **Reversal:** on back the order reverses, each item reverses from its current value, and the delay is
  the stagger multiplied by the reversed index. An item that never started does not animate on the way
  out.
- The delay lives in the transition spec, so it is cancelled with the transition when the destination
  is removed.

## 4. Press feedback

Press feedback is part of the interaction, not decoration laid over it, and a surface is classified by
what it actually does.

- **Navigational source.** A card or row that is the source of a container transform into a destination:
  scale to `0.97` while pressed and back to `1.0` on release on `Motion.Press`, and the Material ripple
  or indication is removed from that navigation surface only. The scale and the transform read as one
  interaction, not two effects competing.
- **Ordinary controls.** Buttons, icon buttons, chips, navigation items, switches, checkboxes, radios,
  inline actions, and cards or rows that perform an action without becoming the next destination:
  Material indication stays and the scale effect is not added.
- **Nested controls.** A nested actionable control inside a navigational card keeps its own indication
  and its own semantics.
- **No per-screen deviation.** No screen removes indication from ordinary controls, combines ripple with
  the scale on a navigational source, or introduces its own press spring.
- **Two paths in one layer.** The shared motion layer exposes two reusable paths, one for navigational
  surfaces and one for ordinary controls. Classification is by what the surface actually does, not by
  how it looks and not by preference.
- **Preserved.** Accessibility, focus behaviour, click semantics and touch targets.
- **Reduced motion.** A navigational surface gets an immediate, non-animated pressed affordance, and
  ripple is not reintroduced locally as a workaround.

## 5. Lists, sheets, entrance and exit

- **Lists:** items appear and move with `Modifier.animateItem()` in `LazyColumn`. Its fade and
  placement specs are the only drivers of a list item's alpha and position; there is no second alpha
  animation layered on top. The stagger is the delay inside the fade spec, `Motion.Stagger` times the
  index, capped at 5. Entrance runs once per screen entry, not on every recomposition.
- **Sheets:** there is no supported mechanism for shared bounds into a modal bottom sheet, because the
  sheet is composed in its own window; a card-to-sheet container transform is therefore **not**
  prescribed. A sheet rises and falls with `Motion.Gentle`. When a future Compose version supports it,
  it is proposed as a spec change with a recording, not added locally.
- **Exit:** items leaving a list use `animateItem`'s fade-out and placement specs. A screen dismissed
  without a transform (deep link landing, process restore) fades with `Motion.Gentle`; it does not
  fabricate a transform to an element that was never tapped.

## 6. Frame rules

These are hard rules. They exist so scrolling never drops frames and so the transform is the only
thing that moves the layout.

- **May animate:** `alpha`, `translationX/Y`, `scale`, `rotation` and shared bounds, all drawn in
  `Modifier.graphicsLayer` and all free of relayout.
- **Must never animate during a scroll or in a scrolling list:** `size`, `padding`, layout `offset`,
  `height`, `width`, font size, and `Modifier.animateContentSize`. An item that changes height in a
  `LazyColumn` while the user scrolls is a defect, not a style.
- **Measurement is not per frame.** The transform interpolates bounds on the graphics layer; it does
  not measure on every frame. `ResizeMode.ScaleToBounds` is the default, because it scales the
  destination's content and never re-measures during the transition. `ResizeMode.RemeasureToBounds`
  re-measures the destination's content when its own layout changes at a transition state change, not
  once per frame, and is permitted only where the destination's content must reflow rather than scale,
  with the reason stated at the call site. If a transition is observed measuring per frame, that is a
  defect in the call site's mode choice and is fixed there, not by weakening this rule.
- **One animation per property per frame.** A property driven by both the shared transform and a local
  animation is a bug; the local one is removed.
- **Reduced motion:** when the system animation scale is zero, transforms complete immediately and
  content appears without translation. The app reads the system setting; it does not override it.

## 7. Compose mapping, version pin and opt-ins

Pinned by `androidx.compose:compose-bom:2026.11.01`, which resolves in this project to:

- `androidx.compose.ui:ui` **1.13.0**
- `androidx.compose.foundation:foundation` **1.13.0**
- `androidx.compose.animation:animation` **1.13.0**
- `androidx.compose.material3:material3` **1.5.0**

The BOM stays pinned; no independently versioned Compose artifact is introduced to get a motion API.

Concrete APIs, used through the `ui/motion` abstraction rather than called from screens directly:

- Container transform: `SharedTransitionLayout` wrapping the navigation host, `rememberSharedContentState(key = ...)`
  on both ends, `Modifier.sharedBounds(...)` on the container and `Modifier.sharedElement(...)` for the
  hero content, inside an `AnimatedContent` or `AnimatedVisibility` scope. The `boundsTransform` is
  `Motion.Container`: `{ _, _ -> spring(dampingRatio = 0.85f, stiffness = 380f) }`.
- The shared element API is **experimental on 1.13.0** (`androidx.compose.animation.ExperimentalSharedTransitionApi`
  is present in the artifact). The opt-in is `@OptIn(ExperimentalSharedTransitionApi::class)` at each
  call site inside `ui/motion`, never a module-wide compiler flag, so the experimental surface stays
  small and visible.
- Content reveal: `AnimatedContent`'s `transitionSpec` with `togetherWith`, and
  `transition.createChildTransition` per item for the stagger described in section 3.
- Press: two paths in `ui/motion`. The navigational path keeps its own `MutableInteractionSource`,
  passes `indication = null` to the surface's `clickable` so that surface carries no ripple, and drives
  `animateFloatAsState(..., animationSpec = Motion.Press)` from `collectIsPressedAsState()` into
  `Modifier.graphicsLayer { scaleX = s; scaleY = s }`. The ordinary path leaves the default indication
  in place and adds no scale. Both keep click semantics, focus behaviour and touch targets.
- Lists: `Modifier.animateItem(fadeInSpec = ..., placementSpec = ..., fadeOutSpec = ...)`, with the
  stagger carried in the fade spec's delay.
- Reduced motion: read the system animation scale and collapse the tokens to `snap()` when it is zero.

### If the shared element API fails on the pinned version

The shared element API is the approved route. If it demonstrably fails the acceptance criteria on the
pinned version, the failure is recorded with a reproduction, and a proposed fallback goes to the Owner
for a focused ruling before anything is built. There is no automatic switch, and a hand-built bounds
interpolation is not the first implementation of the transform.

## 8. Acceptance evidence for a transition

A transition is accepted on evidence, not on how it looks in a still:

- a recording of the transition on a device at an effective 360dp width, animations enabled;
- frame timing from the motion lane, reported as P50/P90/P95/P99 with frame duration and overrun, the
  environment and the exact commit recorded;
- deterministic screenshots at start, middle and end;
- the interruption, reversal, back, source-scrolled-out, RTL and reduced-motion cases;
- stills never replace the recording.

Emulator timing is diagnostic. No release-level smoothness claim is made from emulator numbers.

### What the benchmark lane guarantees about its own numbers

A number is only reported when the run is entitled to one. Each of these is a check in
`ci/benchmark.sh`, and `ci/benchmark-selftest.sh` proves each one catches its failure against a fake
device and a fake Gradle, without an emulator:

- the app under test is not debuggable, because `androidx.benchmark` refuses to measure a debuggable
  target and the run would otherwise record no frame timing at all;
- the display size, density and animation scales are read back and compared with what was requested,
  instead of being recorded as though the request had been applied. For size and density that means
  the override line `wm` prints, not the hardware geometry above it: a pixel_6 reports 1080x2400 at
  420 until the override lands, and reading the first line would fail the run on a device that is
  actually configured correctly;
- a failed assemble stops the run before anything is installed, so a reused workspace cannot be
  measured against an APK from an earlier run;
- every Gradle call runs under a timeout and its exit status is checked, so a build that fails and
  then hangs fails the run rather than the job ceiling;
- the artifact names the commit the event asked for, and says whether that commit resolves in the
  checkout;
- the launch is inside the measurement: `startActivityAndWait()` is the first statement of the
  measured block, and the setup block only returns to home. Left in setup, the launch frames sit
  outside the measurement, and the first real run of the lane showed the worse failure: with the
  launch left to setup, no app was on screen at all and the journey failed on its first assertion;
- every adb call is bounded, and the device log is written to a file and then tailed rather than
  piped, because a wedged adb server hung the lane until the job's ceiling;

No frame-timing number is quoted anywhere in this repository from a run that predates these checks.

## 9. Ownership and scope

Instinct owns this document and `app/src/main/java/com/instinctappsv8/koshari/ui/motion`. The spec
binds every Phase 1 screen and every later screen. No screen-specific motion, no fourth spring, no
bespoke tween; an exception is justified in the PR that needs it.

This document covers motion only. Screen layout, colour, typography and content live in their own
documents and are unaffected.
