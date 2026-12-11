# Text-keyboard touch input

## Purpose and boundaries

Touch input turns Android `MotionEvent` streams into taps, long presses, popups,
swipes, multi-pointer actions, glide, feedback, and editor actions. It can
capture a bounded, normalized tap trace for an eligible provider request.
It does not rank words or own editor text. See [glide](../glide-typing/README.md)
for classification and [autocorrect](../autocorrect-plugins/README.md) for provider behavior.

## Source map

| Area | Source |
| --- | --- |
| Compose surface, event controller, pointer state, swipes, trace capture | [`TextKeyboardLayout.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/keyboard/TextKeyboardLayout.kt) |
| Pure key-transition policies | [`TextKeyboardInteractionPolicy.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/keyboard/TextKeyboardInteractionPolicy.kt) |
| Key layout and hit testing | [`TextKeyboard.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/keyboard/TextKeyboard.kt) |
| Key model and visible/touch bounds | [`TextKey.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/keyboard/TextKey.kt) |
| Popup ordering and drag hit testing | [`PopupUiController.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/popup/PopupUiController.kt) |
| Swipe detector | [`SwipeGesture.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/gestures/SwipeGesture.kt) |
| Glide detector | [`GlideTypingGesture.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/gestures/GlideTypingGesture.kt) |
| Semantic key dispatch | [`KeyboardManager.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/keyboard/KeyboardManager.kt) |
| Shared packed state, snapshots and publication | [`KeyboardState.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/keyboard/KeyboardState.kt) |
| Audio/haptic feedback and service-owned worker jobs | [`InputFeedbackController.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/input/InputFeedbackController.kt) |
| Localized IME-action labels and Android fallback | [`FlorisImeService.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/FlorisImeService.kt) |
| Fast state and hit-test tests | [`app/src/test/.../keyboard`](../../../app/src/test/kotlin/dev/patrickgold/florisboard/ime/text/keyboard/) |
| Popup position tests | [`PopupUiControllerGeometryTest.kt`](../../../app/src/test/kotlin/dev/patrickgold/florisboard/ime/popup/PopupUiControllerGeometryTest.kt) |
| Real MotionEvent scenarios | [`TextKeyboardTouchE2eTest.kt`](../../../app/src/androidTest/kotlin/dev/patrickgold/florisboard/ime/text/keyboard/TextKeyboardTouchE2eTest.kt) |

## Data, state, and lifecycle

`TextKey` and `TextKeyboard` own computed keys and layouts, separate from the
serialized `AbstractKeyData` and `KeyData`. A density change refreshes key
spacing and sizes even when the keyboard's pixel bounds stay the same.
`PopupSet` holds the serialized choices; `MutablePopupSet` resolves and caches them per key.

```text
MotionEvent → pointer registry → swipe/glide arbitration → key hit test
                    │                        │
                    │                        └─ gesture owner or ordinary touch
                    ▼
       active key + popup + long press → semantic input event → editor
                    │
                    └─ eligible word tap → bounded normalized trace
```

Each remembered `TextKeyboard` has one controller for active pointers, presses,
gesture detectors, popups, selection drags, glide drawing, and the input-layout snapshot.
Pause, disposal, layout disablement, `ACTION_CANCEL`, or an unexpected fresh down
resets the sequence: cancel pending input, release keys, hide popups, and clear gestures.

Each pointer holds at most one active key. Moving outside the key plus its
hysteresis margin transfers the press to another hit target or cancels it. Adding a pointer
commits applicable active text keys before admitting the new pointer. Glide
claims the sequence only after its threshold, then cancels ordinary key state.
Extended popups keep the highest-priority choices near the held key. Left and
right anchors use the same hit rule, including the existing selection at cell
edges and a small margin outside the drawn popup.
Key iteration visits populated rows in layout order. Empty rows keep their
spacing but do not hide the keys after them.

## Concurrency and ordering

Main owns pointers and drawing. Each trail reads its duration once per draw.
Managers handle expensive suggestion and glide work. Long-press callbacks and
delayed work must re-check that their pointer and key are still active.

`FlorisImeService` owns the feedback scope. Audio and haptics run asynchronously on
`Dispatchers.Default`. Each accepted window show starts one settings read on
`Dispatchers.IO`; keys never query Settings. Refresh and request admission happen on Main.
Before the first show, Respect is disabled. Respect waits asynchronously for the
snapshot captured at key admission; Ignore bypasses it. A newer refresh cannot
cancel an accepted key or be overwritten by an older result.
Hiding the keyboard keeps the scope. Destruction cancels readers and waiting
feedback, but platform calls already entered may finish. The worker samples Settings, so first-key
feedback may be delayed. Read failures aren't converted to false. They surface
when a Respect request waits, never from the window callback, and may go unreported without a waiter.

Semantic input order is more important than callback completion order.
Multi-pointer transitions, gesture completion, and selection dragging must
resolve or cancel their pending editor event exactly once. A stale prediction
hint or trace may improve neither hit testing nor suggestions.
Each key callback sees the event history from before its own key; nested input
advances that history before the outer callback returns.
Forward deletion stages the unchanged cursor before editing, so its selection
acknowledgement can consume the expected content before the next input.

`FlorisLocale` gates automatic shift and default suggestion/phantom spacing.
Japanese `ja`, including regional variants, disables both; explicit suggestion
separator choices still apply.

`FlorisApplication` owns the shared keyboard state and dispatcher.
`KeyboardManager` is the dispatcher receiver. The editor reads live Shift
from the dispatcher without sending another event or looking up the keyboard
manager. It rechecks Shift on content publication and invalid selections.
The editor's composing policy uses the active subtype and built-in providers
without looking up NLP; punctuation comes from the keyboard-extension snapshot.
Clipboard paste enters the ordered input queue. Editor content and window
changes return through flow collectors, not recursive manager calls.

One reentrant monitor protects packed keyboard fields, snapshots, and publication.
The read-only `snapshots` flow publishes only after all nested or overlapping
batches end; `snapshot()` copies live state, including unpublished writes. `batchEdit` runs its
callback without holding the lock and is not a transaction. Synchronous observers
already hold the monitor and may re-enter on the same thread, but must not wait
for another thread that needs this state.

The app gives the editor and keyboard live callbacks for the current input
connection and IME actions. Neither retains the service or connection. Each
key event uses one service snapshot for feedback, window controls, IME
switching, and Settings. With no service, key-up does nothing and the
evaluator treats the window as fixed.

## Privacy

Raw `MotionEvent` objects and physical coordinates stay in the keyboard process.
The optional tap trace contains only normalized key bounds and tap positions plus
emitted key text. A content, layout, session, or eligibility mismatch clears it.
See [external typing eligibility](../autocorrect-plugins/README.md#privacy-and-trust-boundary).
Follow the [diagnostics rules](../../debugging.md): never log `MotionEvent.toString()`,
key output, coordinates, popup or editor text, or traces. Debug views may draw local
touch bounds but must not persist or export input.

## Failure and fallback

- A long press suppresses incompatible glide ownership.
- Invalid selection-drag state cancels the gesture rather than guessing an
  editor range.
- A trace mismatch discards the trace; normal typing and built-in suggestions
  continue.
- External prediction hints are optional and leased to a pointer. Ordinary hit
  testing remains the fallback.
- Missing Android IME-action labels fall back to the platform label; `NONE`
  has no label.

No cleanup path may commit a key merely to make internal state consistent.

## Performance budget

- `ACTION_DOWN`, `MOVE`, and `UP` processing must not perform disk access,
  Binder waits, model inference, or blocking coroutine work.
- Allocation count per move event must remain effectively constant with
  gesture length; bounded history is processed incrementally.

## Verification

Run the [app JVM suite](../../testing.md) for state, hit testing, and transitions.

For feedback's audio output, settings readiness, and lifecycle-job ownership:

```shell
./gradlew :app:testDebugUnitTest \
  --tests 'dev.patrickgold.florisboard.ime.input.InputFeedbackControllerTest'
```

Run the focused device suite only when real Android touch dispatch, timing,
multi-pointer behavior, popups, or editor integration changes:

```shell
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=dev.patrickgold.florisboard.ime.text.keyboard.TextKeyboardTouchE2eTest
```

For editor-to-keyboard state wiring and shift callback ordering:

```shell
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=dev.patrickgold.florisboard.ime.editor.EditorKeyboardStateAndroidTest
```

Use one independent, named gesture scenario per test; see [test design](../../testing.md#test-design).
After seeding editor text, wait for editor/window focus, a fresh live connection,
and the IME's published snapshot before dispatching the next event.

## Debugging and fault injection

Use the [debugging guide](../../debugging.md) and the linked real-MotionEvent
suite. Exercise down in key gaps, boundary hysteresis, long-press/popup
transitions, missing pointer indexes, delete/spacebar selection drags,
accessibility, and stale prediction hints.

## Known limits

- View-based haptics still run off Main. Moving them needs separate responsiveness
  proof: API26 uses synchronous Binder here. The JVM audio test does not prove
  haptic hardware, fallback behavior, or timing.
- The real-touch fixture currently assumes a fixed keyboard window; floating mode adds a caption row below the keys.
- Rendering, touch control, glide trail, swipe actions, selection drag, popups,
  and autocorrect trace capture still share one large source file.
- Some cleanup catches broad failures to protect the IME; this makes defects
  hard to distinguish without typed invariant reporting.
- Full MotionEvent coverage is instrumented and therefore slower than the
  desired semantic JVM fixture.
