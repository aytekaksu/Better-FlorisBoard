# Glide typing

Glide typing recognizes a single-finger path across character keys. The selected
external provider or the built-in classifier can suggest a word. The keyboard
owns the commit, and the built-in classifier can also preview a word mid-gesture.

## Owners

| Responsibility | Source |
| --- | --- |
| Arbitrate touch input and draw the trail | [TextKeyboardLayout](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/keyboard/TextKeyboardLayout.kt) |
| Recognize and collect a single-pointer path | [GlideTypingGesture](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/gestures/GlideTypingGesture.kt) |
| Track gesture state, previews, and completion | [GlideTypingManager](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/gestures/GlideTypingManager.kt) |
| Describe physical keys and rank words | [GlideTypingKey](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/gestures/GlideTypingKey.kt), [StatisticalGlideTypingClassifier](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/gestures/StatisticalGlideTypingClassifier.kt) |

See [touch input](../touch-input/README.md) for tap and swipe behavior and
[autocorrect plugins](../autocorrect-plugins/README.md) for provider transport.

## Gesture and commit

Glide requires an enabled setting and a rich, non-password editor on the
character keyboard. The detector checks distance, speed, and eligible keys
during a short recognition window. An unrecognized path stays ordinary touch
input. A second pointer suppresses glide until the next touch sequence.

Detection and drawing run on Main. Provider requests and built-in scoring run
in the background. A mutex lets one preview or completion use the classifier
at a time. Publication and editor commits return to Main.

The manager captures points and the keyboard layout when the finger lifts.
The [input dispatcher](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/input/InputEventDispatcher.kt)
holds later events until the glide finishes. New queued input cancels the
provider attempt so a still-current glide can finish through the built-in
classifier. Completion resolves the queue once, including on failure. Pause,
disposal, or disablement cancels pending work and invalidates queued input.

A layout change cancels active detection and preview. A queued completion still
uses its captured layout. It may commit only while its request, subtype, editor
generation, text, and selection are current. A stale result cannot edit the
current buffer.

- A usable provider result commits its first candidate. Rebase alternatives
  onto the text just committed while each provider candidate remains valid.
- An unhandled request, transport failure, or unusable current result falls
  back to the built-in classifier.
- A handled empty result ends the request without fallback and clears
  suggestions unless a preview owns them.
- An empty or failed built-in result finishes the request without committing.

Preview and completion have separate state. A preview needs the current
layout and editor, and a reset clears only the preview generation it cancelled.
The refresh setting limits preview frequency. An active preview also prevents
another preview from starting.

## Classifier cost and privacy

The classifier caches a word index per subtype, word-data revision, and key
geometry. The index keeps words in input order per physical-key pair and checks
the nearest endpoint keys first. Length pruning caches all possible ideal
lengths for each word, but filters each gesture separately. Scoring builds paths
for the words left after pruning. Tokenization and resampling are bounded.
Keep inference and Binder waits off the touch and drawing paths.

An eligible provider may receive up to 128 sampled points, with normalized
coordinates, bounded elapsed times, and normalized key bounds. The built-in
classifier runs in process. Incognito, password, and raw-editor rules for
external requests live in the [plugin guide](../autocorrect-plugins/README.md#privacy-and-trust-boundary).
Keep paths, coordinates, words, alternatives, editor text, and provider data out
of logs and exports. Use synthetic gestures and non-personal dictionaries.

Before tuning thresholds or pruning, record the corpus, device, cold or warm
state, latency distribution, and accuracy. There is no checked-in cross-language
accuracy corpus or dedicated glide benchmark gate.

## Verification

Run the [JVM gesture tests](../../../app/src/test/kotlin/dev/patrickgold/florisboard/ime/text/gestures/)
for scoring, timing, cancellation, and candidate rebasing.

```shell
./gradlew :app:testDebugUnitTest
```

Use the [detector suite](../../../app/src/androidTest/kotlin/dev/patrickgold/florisboard/ime/text/gestures/GlideTypingGestureDetectorTest.kt)
for Android event interpretation. Use the [touch suite](../../../app/src/androidTest/kotlin/dev/patrickgold/florisboard/ime/text/keyboard/TextKeyboardTouchE2eTest.kt)
when changing gesture arbitration or editor commits.

```shell
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=dev.patrickgold.florisboard.ime.text.gestures.GlideTypingGestureDetectorTest

./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=dev.patrickgold.florisboard.ime.text.keyboard.TextKeyboardTouchE2eTest
```

When debugging, use a slow undecided path, a fast threshold crossing, or
ineligible keys. Check input queued during a provider request, handled-empty
versus unhandled replies, multi-code-point keys, and combining-mark or locale
aliases. See [debugging](../../debugging.md).
