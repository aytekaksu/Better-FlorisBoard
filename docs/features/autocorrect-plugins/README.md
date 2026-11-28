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
| Android discovery, binding, session transport, and dictionary bridge | [`AutocorrectPluginManager.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/plugin/AutocorrectPluginManager.kt) |
| Bounded content-free bind and reply history | [`AutocorrectPluginDiagnostics.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/plugin/AutocorrectPluginDiagnostics.kt) |
| Host-rendered UI entry point | [`AutocorrectPluginUi.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/plugin/AutocorrectPluginUi.kt) |
| App settings renderer | [`AutocorrectPluginUiApp.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/plugin/AutocorrectPluginUiApp.kt) |
| Keyboard renderer | [`AutocorrectPluginUiKeyboard.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/plugin/AutocorrectPluginUiKeyboard.kt) |
| Provider selection and app settings surface | [`AutocorrectPluginScreen.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/app/settings/typing/AutocorrectPluginScreen.kt) |
| Provider requests, built-in fallback, and request freshness | [`NlpManager.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/NlpManager.kt) |
| Candidate assembly, clipboard suggestions, and visible/auto-commit publication | [`SmartbarCandidateController.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/smartbar/SmartbarCandidateController.kt) |
| Tap trace capture | [`TextKeyboardLayout.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/keyboard/TextKeyboardLayout.kt) |
| Gesture trace and fallback | [`GlideTypingManager.kt`](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/text/gestures/GlideTypingManager.kt) |

The Android manager remains the public facade. The host core decides discovery,
binding and session lifecycle, request identity, reply admission, and circuit
health. The manager applies those transitions and executes their effects through
Android binding, `Messenger`, document pickers, and content resolvers. It handles
request effects synchronously and queues lifecycle effects; do not duplicate
reducer decisions in the adapter.

## Data and lifecycle

```text
editor + subtype + preferences
        │
        ▼
eligibility → discover exact protocol → bind selected component
        │                              │
        └──────── built-in fallback ◀──┤ failure/disconnect
                                       ▼
start session → suggest/callbacks → finish acknowledgement → unbind when idle
                       │
                       ▼
           validate identity + generation + ranges
                       │
                       ▼
          host candidates and editor operations
```

A typing session is eligible only when suggestions are enabled, a provider is
selected, and the editor is neither private/incognito, raw, nor a password
field. The session records normalized language, input, caps, learning, editor,
and emoji traits. A provider UI lease can keep the service bound without a
typing session.

The host samples immutable keyboard traits from the app's shared keyboard
state when leasing prediction hints and building each suggestion or final
request. This reader does not construct `KeyboardManager`. It does not freeze
privacy or shift at session start: incognito changes must deny new hints, and
request caps must reflect the current shift state.

`NlpManager` reads editor content through an app-supplied live reader, including
edits still pending in the editor's expected-content queue.
The app passes `KeyboardManager` a lazy suggestion-session port and a live
candidate-owner auto-commit reader. NLP keeps provider requests and lifecycle;
the candidate owner keeps assembly and publication. Keyboard construction does
not start either lazy owner.
Shared-action expansion and animation suppression belong to the app's shared
[Smartbar controller](../smartbar-candidates/README.md), not NLP.
The app owns one lazy set of built-in Latin and Han provider instances. NLP
retains their create/preload lifecycle, while an independent composing policy
reads the same instances for the editor and NLP suggestion-strip decisions.
The editor no longer resolves NLP to determine composing. The policy reads the
active subtype and suggestion preferences on each call. A selected external
provider uses the default word boundary and does not force suggestions on,
even if that provider is unavailable; NLP still handles actual external
requests and built-in fallback. The Han provider receives the full subtype-list
flow and a lazy language-pack flow, and refreshes bindings when either changes.
`FlorisApplication` also supplies the autocorrect host with live editor-info
and content readers; final content is still captured when the session closes.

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
  dictionary-action grants end with their matching operation.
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

The base service answers suggestions for a non-active session with `Unhandled`
rather than silently dropping them. Request-scoped cancellation retires
superseded work, but a provider that never answers an active request can leave
it pending until supersession or lifecycle cleanup.

Glide uses the built-in classifier when the external provider does not handle a
gesture or its current result cannot be committed. UI mutations keep the last
valid snapshot or expose a typed error state; they must not change typing
state. Closing a page cancels UI-only observation and picker ownership.
Malformed current UI replies keep that snapshot, end the affected operation and
dictionary-action grant, and show an error. A reply without a readable ID fails
all pending UI operations without revoking document-picker ownership.

There is currently no wall-clock suggestion timeout: newer input or lifecycle
cleanup cancels obsolete work. Do not add an arbitrary timeout. A future
presentation deadline must use measured latency, preserve a valid late provider
result policy, and have a separately tested stuck-binding/finalization
watchdog.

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

Real editor replacement and one-shot autocorrection revert through Android's
input connection and selection acknowledgement:

```shell
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=dev.patrickgold.florisboard.ime.editor.EditorKeyboardStateAndroidTest
```

Touch-surface integration when the trace or gesture path changes:

```shell
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=dev.patrickgold.florisboard.ime.text.keyboard.TextKeyboardTouchE2eTest
```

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
