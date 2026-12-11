# Autocorrect plugins

## Purpose and boundaries

The host discovers the user-selected Android service, sends bounded snapshots, and
validates replies. It owns UI, editor changes, Android intents, FlorisBoard preferences,
document pickers, and personal-dictionary access. The provider owns models, dictionaries,
ranking, and saved settings in a separate process, outside `.flex` extensions.
The [provider guide](../../../AUTOCORRECT_PLUGIN_API.md) defines its responsibilities and wire format.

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
| App settings and keyboard renderers | [`AutocorrectPluginUiApp.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/plugin/AutocorrectPluginUiApp.kt), [`AutocorrectPluginUiKeyboard.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/plugin/AutocorrectPluginUiKeyboard.kt) |
| Provider selection and app settings surface | [`AutocorrectPluginScreen.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/app/settings/typing/AutocorrectPluginScreen.kt) |
| Provider requests, built-in fallback, and request freshness | [`NlpManager.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/NlpManager.kt) |
| Candidate assembly, clipboard suggestions, and visible/auto-commit publication | [`SmartbarCandidateController.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/smartbar/SmartbarCandidateController.kt) |
| Tap capture and bounded recording | [`TextKeyboardLayout.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/keyboard/TextKeyboardLayout.kt), [`AutocorrectTapTrace.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/plugin/AutocorrectTapTrace.kt) |
| Gesture trace and fallback | [`GlideTypingManager.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/gestures/GlideTypingManager.kt) |

## Data and lifecycle

Typing needs enabled suggestions, a selected provider, and an
[eligible editor](#privacy-and-trust-boundary). The session records normalized
language, input, caps, learning, editor, and emoji traits. UI can keep the service
bound without a typing session.

Before granting hints or building a suggestion or final request, the host reads an
immutable keyboard snapshot without constructing `KeyboardManager`. New hints honor
the current incognito state and request caps use current shift. Live editor-info and content
readers supply data; session close captures final content.

NLP owns requests and their lifecycle and reads live editor content, including
pending edits. The [Smartbar controller](../smartbar-candidates/README.md) owns
candidate publication and shared actions. `KeyboardManager` receives lazy
suggestions and a live auto-commit reader. Passing those does not start their
owners, but the first observer updates can.

The built-in catalog serializes lookup and preload for shared Latin and Han
providers. Lookup waits without creating a provider; preload creates each configured key
once and retries creation failures. The editor and NLP use a separate composing
policy that reads those instances, the active subtype, and suggestion preferences
on each call. External selection keeps the default word boundary and never forces
suggestions on, even if the provider is unavailable. NLP still handles requests and
fallback. Han refreshes bindings when the subtype list or lazy language-pack flow changes.

The host binds but never starts the service. The adapter attempts to unbind every retired
Android connection, even after a false bind result or permission error. See
[callback order](../../../AUTOCORRECT_PLUGIN_API.md#suggestions-and-learning) and [binding leases](../../architecture/autocorrect-host-core.md#current-boundary).

Each physical binding keeps both messengers together. The reply endpoint holds
a weak reference to the host; late replies still pass sender and binding checks.
The SDK detaches retired endpoints: late messages still get rejection and
document cleanup, and admitted callbacks keep cancellation and ordered cleanup.

## State and concurrency rules

The adapter checks the expected sender UID. [Core invariants](../../architecture/autocorrect-host-core.md#invariants)
govern epochs, editor generations, and stale replies. Opaque request and session
IDs increase in their own streams for the life of the host process.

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

- The [privacy contract](../../../AUTOCORRECT_PLUGIN_API.md#privacy-and-battery-contract)
  excludes incognito, password, and raw editors from typing sessions. It caps text
  at 512 UTF-16 code units and replies at 16 candidates. Tap and gesture positions are
  layout-normalized; neither screen coordinates nor target-app identity cross the protocol. `AutocorrectPluginContract`
  bounds candidate fields, traces, language tags, dictionary pages, UI, and URLs.
  With `NO_PERSONALIZED_LEARNING`, the host reports the flag and suppresses persistent-learning text events.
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

[Glide fallback and commits](../glide-typing/README.md#gesture-and-commit) have
their own rules. UI mutations keep the last valid snapshot or expose a typed
error without changing typing state. Closing a page cancels UI-only observation
and picker ownership.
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

See [class filtering and test results](../../testing.md#test-design).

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
