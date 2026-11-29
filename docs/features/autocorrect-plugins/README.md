# Autocorrect plugins

## Purpose and boundaries

The host discovers a user-selected Android service, sends bounded typing
snapshots, validates its replies, renders its declarative settings, and applies
accepted edits. It also exposes controlled document-picker and Android personal
dictionary operations.

The provider owns its models, dictionaries, ranking, and persisted provider
settings. It does not own keyboard UI, editor operations, Android intents, or
FlorisBoard preferences. This feature is not the `.flex` extension system and
does not make a provider part of the keyboard process.

The wire format and provider responsibilities are documented in the
[external autocorrect provider guide](../../../AUTOCORRECT_PLUGIN_API.md).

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

The [host core](../../architecture/autocorrect-host-core.md) owns lifecycle and
reply decisions. The Android manager remains the facade: it runs request effects
synchronously and queues lifecycle effects without redoing those decisions.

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

NLP reads live editor content, including pending edits, and owns provider
requests and lifecycle. The [Smartbar controller](../smartbar-candidates/README.md)
assembles and publishes candidates and owns shared-action expansion and
animation suppression. `KeyboardManager` starts neither owner: it gets a lazy
suggestion-session port and a live auto-commit reader.

NLP creates and preloads the app's shared lazy Latin and Han providers.
The editor and NLP use a separate composing policy that reads those instances,
the active subtype, and suggestion preferences on each call. Selecting an
external provider keeps the default word boundary and never forces suggestions
on, even if it is unavailable; NLP still handles requests and fallback. The Han
provider refreshes its bindings when the subtype list or lazy language-pack flow
changes.

The host binds but never starts a provider service. Session starts, admitted
callbacks, and finish work stay in wire order. Binding demand ends only after
typing, UI/document leases, and pending finish acknowledgements have ended.
Each retired bind attempt releases Android's connection tracking, even when
binding returns false or throws a permission error.

Each host binding uses one reply endpoint with a weak reference to the manager.
Late replies still pass through sender and binding checks.
The SDK detaches retired message endpoints from their service binding owner.
Late messages keep their existing rejection replies and document cleanup;
admitted callbacks keep their cancellation and ordered cleanup.

## State and concurrency rules

- Each bind has an epoch and an expected package UID. Replies from another
  package, an old epoch, unknown request, or superseded request are ignored.
- Request and session IDs are opaque and monotonic within the host process.
- The editor generation changes when the editing context or provider changes.
  A result must match it before publication or commit.
- The reducer owns binding epochs, session admission, pending finishes, and
  request state. The manager derives session wire data from reducer state and
  effects, and keeps physical Android handles and bounded runtime payloads;
  provider UI, dictionary work, and host setting mutations use their own guards.
- Provider UI reads, mutations, and documents share one pending-request ledger;
  matching a reply retires its request and any dictionary grant. Pickers and
  resolver jobs retain the binding separately from sent document requests.
- The reducer-issued request lease follows the reply into each visible
  candidate. Both publication and commit require the latest request ID, active
  session, admitted session, provider, and editor generation.
- Provider work runs asynchronously. Never wait for a provider result on the
  main thread or while holding the manager lock. Binder sends serialize lease
  and privacy checks; editor, disk, and resolver work must not block that lock.
- Superseding input cancels obsolete suggestions. Every cancellation names the
  exact request it retires; a late cancellation for an older request must be a
  no-op after newer work starts. Cancellation must remain distinguishable from
  provider failure.

## Privacy and trust boundary

- The request text is capped at 512 UTF-16 code units and candidates at 16.
  Candidate fields, traces, language tags, dictionary pages, UI structures,
  and URLs have independent limits in `AutocorrectPluginContract`.
- Tap and gesture coordinates are normalized to the keyboard layout. Physical
  screen coordinates and target application identity are not part of the
  protocol.
- Incognito, password, and raw editors do not open a typing session.
- `NO_PERSONALIZED_LEARNING` suppresses persistent-learning text events and is
  also reported to the provider.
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

The SDK answers suggestions for an inactive session with `Unhandled`. A silent
active provider stays pending until newer input or lifecycle cleanup cancels
the request. There is no wall-clock timeout. A future deadline needs measured
latency, a policy for valid late replies, and a separately tested watchdog for
stuck bindings and session finishes.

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

Use the [debugging guide](../../debugging.md) and the linked host/Binder tests.
Include handled-empty versus `Unhandled`, oversized replies, and replies with
missing or stale IDs.
Inspect `diagnosticsSnapshot()` and, for a lingering bind, typing, UI/picker,
document, and finish-acknowledgement demand.
The ring records physical binding, rejected replies and matching malformed
request failures, not successful operations, session history or latency metrics.

## Known limits

- Discovery currently requires the exact protocol version; there is no
  capability negotiation or supported-version range.
- Cross-process provider failure coverage is still smaller than codec/unit
  coverage.
- A provider which never acknowledges an ordinary session finish can retain
  that binding. Explicit provider selection releases it immediately; any
  watchdog for idle finishes still needs a compatibility decision.
