# Autocorrect plugins

## Purpose and boundaries

The host discovers a user-selected Android service, sends bounded snapshots and
validates replies. It owns the UI, editor changes, Android intents, FlorisBoard
preferences, document pickers, and personal-dictionary access. The provider runs
in its own process, separate from `.flex` extensions, and owns its models,
dictionaries, ranking, and saved settings. The [provider guide](../../../AUTOCORRECT_PLUGIN_API.md)
defines the wire format and provider responsibilities.

## Source map

| Area | Source |
| --- | --- |
| Public message IDs, limits, models, and codecs | [`lib/autocorrect-api`](../../../lib/autocorrect-api/src/main/kotlin/org/florisboard/autocorrect/api/) |
| Provider-side Messenger service | [`AutocorrectPluginService.kt`](../../../lib/autocorrect-api/src/main/kotlin/org/florisboard/autocorrect/api/AutocorrectPluginService.kt) |
| Platform-neutral host state and transition rules | [`lib/autocorrect-host-core`](../../../lib/autocorrect-host-core/src/main/kotlin/org/florisboard/autocorrect/host/core/) |
| Android discovery, binding, session transport, and dictionary access checks | [`AutocorrectPluginManager.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/plugin/AutocorrectPluginManager.kt) |
| Authorized dictionary requests and storage conversion | [`AutocorrectDictionaryStorage.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/plugin/AutocorrectDictionaryStorage.kt) |
| Bounded content-free bind and reply history | [`AutocorrectPluginDiagnostics.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/plugin/AutocorrectPluginDiagnostics.kt) |
| Host UI entry point and shared item rendering | [`AutocorrectPluginUi.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/plugin/AutocorrectPluginUi.kt), [`AutocorrectPluginUiPresentation.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/plugin/AutocorrectPluginUiPresentation.kt) |
| App settings renderer | [`AutocorrectPluginUiApp.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/plugin/AutocorrectPluginUiApp.kt) |
| Keyboard renderer | [`AutocorrectPluginUiKeyboard.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/plugin/AutocorrectPluginUiKeyboard.kt) |
| Provider selection and app settings surface | [`AutocorrectPluginScreen.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/app/settings/typing/AutocorrectPluginScreen.kt) |
| Provider requests, built-in fallback, and request freshness | [`NlpManager.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/NlpManager.kt) |
| Candidate assembly, clipboard suggestions, and visible/auto-commit publication | [`SmartbarCandidateController.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/smartbar/SmartbarCandidateController.kt) |
| Tap trace capture | [`TextKeyboardLayout.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/keyboard/TextKeyboardLayout.kt) |
| Gesture trace and fallback | [`GlideTypingManager.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/gestures/GlideTypingManager.kt) |

## Data and lifecycle

Typing needs enabled suggestions, a selected provider, and an
[eligible editor](#privacy-and-trust-boundary). The session records normalized
language, input, caps, learning, editor, and emoji traits. UI can keep the service
bound without a typing session.

Before granting prediction hints or building a suggestion or final request,
the host reads an immutable snapshot of the shared keyboard state without
constructing `KeyboardManager`. New hints must honor current incognito state,
and request caps must reflect current shift. The host uses live editor-info and
content readers and captures final content when the session closes.

NLP owns requests and their lifecycle and reads live editor content, including
pending edits. The [Smartbar controller](../smartbar-candidates/README.md) owns
candidate publication and shared actions. `KeyboardManager` takes a lazy
suggestion-session port and a live auto-commit reader without starting either owner.

The built-in catalog serializes lookup and preload for the shared Latin and Han
providers. Lookup waits without creating a provider. Preload creates each
configured key once, retrying if creation fails.
The editor and NLP use a separate composing policy that reads those instances,
the active subtype, and suggestion preferences on each call. Selecting an
external provider keeps the default word boundary and never forces suggestions
on, even if it is unavailable; NLP still handles requests and fallback. The Han
provider refreshes its bindings when the subtype list or lazy language-pack flow
changes.

The host binds but never starts a provider service. See [callback order](../../../AUTOCORRECT_PLUGIN_API.md#suggestions-and-learning)
and [binding leases](../../architecture/autocorrect-host-core.md#current-boundary).
The adapter attempts to unbind each retired Android connection, even after a
false bind result or permission error.

Each binding has one reply endpoint with a weak reference to the host manager.
Late replies still pass sender and binding checks. The SDK detaches retired
endpoints: late messages still get rejection and document cleanup, and
admitted callbacks keep cancellation and ordered cleanup.

## State and concurrency rules

The adapter checks the expected sender UID. The [core invariants](../../architecture/autocorrect-host-core.md#invariants)
govern epochs, editor generations, and stale replies. Request and session IDs
are opaque and increase within each stream for the life of the host process.

- Each provider candidate carries its request lease. Publication and commit
  recheck the latest request, active and admitted session, provider, and editor generation.
- UI, dictionary work, and host setting mutations are guarded outside the reducer.
  UI reads, mutations, and documents share one ledger; a matched reply retires the
  request and any dictionary grant. Pickers and resolver jobs keep separate binding leases.
- Provider work is asynchronous. Never wait for a reply on Main or under the
  manager lock. Editor, disk, and resolver work must not block that lock; see
  [effect execution](../../architecture/autocorrect-host-core.md#effect-execution).
- New input cancels the exact old request, never newer work. Cancellation
  stays distinct from provider failure.

## Privacy and trust boundary

- Incognito, password, and raw editors do not open a typing session. The
  [privacy contract](../../../AUTOCORRECT_PLUGIN_API.md#privacy-and-battery-contract)
  caps text at 512 UTF-16 code units and replies at 16 candidates. Tap and gesture
  positions are layout-normalized; no screen coordinates or target-app identity
  cross the protocol. `AutocorrectPluginContract` bounds candidate fields, traces,
  language tags, dictionary pages, UI, and URLs. `NO_PERSONALIZED_LEARNING`
  suppresses persistent-learning text events and is reported to the provider.
- The keyboard validates replacement ranges and performs the edit. Provider
  UI is data, not executable Android UI; external links are HTTPS-only and
  document access uses a short-lived host-opened descriptor.
- Do not record request text, candidate text, dictionary data, touch traces, or
  raw Bundles in logs, tests based on real input, or diagnostic exports.

## Failure and fallback

`Unhandled`, discovery failure, bind failure, disconnection, provider death, or
send failure lets the built-in language provider handle ordinary suggestions.
An authenticated malformed reply fails the matching current request; if its ID
is missing or unreadable, it fails the current request on that binding so typing
does not wait forever. A stale same-binding reply without an ID can therefore
fail newer work. Replies with a recoverable stale or unknown ID leave newer work
alone. A handled empty result is authoritative and must stay empty.

The SDK returns `Unhandled` for suggestions in inactive sessions. A silent active
provider has no timeout: newer input or lifecycle cleanup cancels the request.
A deadline needs measured latency, a late-reply policy, and a separately tested binding/finish watchdog.

Glide uses the built-in classifier when the external provider does not handle a
gesture or its current result cannot be committed. UI mutations keep the last
valid snapshot or expose a typed error state; they must not change typing
state. Closing a page cancels UI-only observation and picker ownership.
Malformed current UI replies keep that snapshot, end the affected operation and
dictionary-action grant, and show an error. A reply without a readable ID fails
all pending UI operations without revoking document-picker ownership.

## Performance budget

- No synchronous provider, disk, or dictionary wait on the main thread.
- Never exceed the public payload limits or create an unbounded pending-request
  collection.

## Verification

Fast host behavior:

```shell
./gradlew :lib:autocorrect-host-core:test :app:testDebugUnitTest
```

JUnit and Kotest use the same Gradle class filters; repeat `--tests` to select
several classes. Check named test results, not just a successful task. Nested
or method-level Kotest selectors still need their own verified command.

Public API codecs and Robolectric service lifecycle:

```shell
./gradlew :lib:autocorrect-api:testDebugUnitTest
```

Normal checks compare the wire and JVM API snapshots without rewriting them.
Use `./gradlew :lib:autocorrect-api:updateAutocorrectApiSnapshots` only for a
deliberate refresh, then review both diffs.

Use the [touch-input device commands](../touch-input/README.md#verification):
the editor suite covers replacement and one-shot revert through Android's input
connection and selection acknowledgement; the touch suite covers trace and
gesture integration.

For real cross-process provider behavior, install the separate
[Binder fixture](../../../autocorrect-provider-fixture/README.md), then run:

```shell
./gradlew :autocorrect-provider-fixture:installDebug
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=dev.patrickgold.florisboard.ime.nlp.plugin.AutocorrectHostBinderAndroidTest
```

With multiple devices connected, set `ANDROID_SERIAL` to the intended device for both commands.

Also build the minified host and API AAR after protocol or consumer-rule
changes:

```shell
./gradlew :app:assembleBeta :lib:autocorrect-api:assembleRelease
```

## Debugging and fault injection

Use the [debugging checklist](../../debugging.md#external-autocorrect-checklist)
and the linked host/Binder tests.
Include handled-empty versus `Unhandled`, oversized replies, and replies with
missing or stale IDs.
Inspect `diagnosticsSnapshot()` and, for a lingering bind, typing, UI/picker,
document, and finish-acknowledgement demand.
The ring does not record successful operations, session history, or latency metrics.

## Known limits

- Discovery currently requires the exact protocol version; there is no
  capability negotiation or supported-version range.
- Cross-process provider failure coverage is still smaller than codec/unit
  coverage.
- An idle-finish watchdog still needs a compatibility decision; see
  [binding leases](../../architecture/autocorrect-host-core.md#current-boundary).
