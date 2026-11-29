# Autocorrect host architecture

## Decision

A platform-neutral reducer makes host decisions; Android executes the effects.
The reducer owns discovery revisions, provider selection, and UI-only binding demand.
Provider payloads and Android objects stay at that boundary.

## Ownership

| Layer | Owns | Must not own |
| --- | --- | --- |
| `lib/autocorrect-host-core` | Immutable state, typed IDs, events, effects, invariants, circuit policy | Android, coroutines, Binder, payload text, candidates |
| `lib/autocorrect-api` | Provider-facing models, limits, message IDs, Bundle codecs | Host lifecycle decisions |
| Android host adapter | Package queries, `ServiceConnection`, `Messenger`, coroutine scope, transport payloads | Duplicate request admission or stale-reply rules |
| Feature facade | Existing calls from NLP, keyboard, glide, settings, and IME lifecycle | Transport details |

The core transition is:

```text
(HostState, HostEvent) → HostTransition(new state, ordered effects)
```

The adapter installs the returned state before executing effects. Any
asynchronous result returns as a token-bearing event through the same
serialized dispatcher. An effect is a command, never a callback.

## Invariants

- A binding epoch identifies one attempt. Any binding and session belong to the selected provider.
- A session belongs to one provider, editor generation, and configuration.
  Invalidating the editor or changing providers advances that generation.
- At most one suggestion request is current; issuing another retires and
  cancels the old lease.
- A reply is publishable only when provider, binding epoch, session, request,
  and editor generation all match.
- Retired request history is bounded and is used only to classify late replies.
- Provider health is per provider. Repeated transport failures open a circuit;
  one half-open probe may test recovery.
- Destruction clears all retained work and emits resource release last.
- The reducer validates the input state and every returned transition.

Core state contains no request text, candidate, dictionary entry, touch point,
package metadata beyond the opaque provider ID, `Throwable`, clock, or Android
handle.

## Effect execution

Effects are processed in order:

- discovery and binding effects start Android work;
- session/request effects serialize bounded API payloads;
- cancellation and unbind effects are best effort and idempotent;
- accepted replies release the separately held payload to the feature facade;
- circuit recovery effects schedule a monotonic retry;
- the adapter records binding and rejected replies in [content-free diagnostics](../debugging.md#external-autocorrect-checklist);
- resource release cancels scopes, receivers, timers, and transport.

The reducer has no locks or Binder calls. After installing the new state, the
adapter handles request effects synchronously and queues lifecycle effects. Its
monitor keeps the physical lease and privacy checks with the relevant sends,
including START admission. A synchronous failure becomes an event.

## Current boundary

A queued START is checked again before sending it. A session that never sends
START cannot emit FINISH.

The manager keeps Binder handles, UI/document leases, and bounded wire payloads,
but no second binding or session decision state. A normal binding stays while
typing, UI/documents, or an unacknowledged FINISH need it. Changing providers
sends FINISH best-effort, then unbinds immediately even without an acknowledgement.
Wire session data comes from the reducer; a queued FINISH keeps the old
configuration even after a new session opens. Final editor content is captured
at session close in a small runtime-only map, never in the effect queue or
diagnostics. Repeated non-private editor teardown keeps that
closure snapshot. A private or ineligible editor observed at the manager-locked
send decision gets an empty final request; privacy, connection loss, and
incompatible session events clear queued snapshots.
An open typing circuit can still bind for a visible provider page, but it does
not start or admit typing again until cooldown.

## Verification

Run the [feature verification commands](../features/autocorrect-plugins/README.md#verification).

State-machine tests should cover table-driven examples and generated event
sequences. The main generated invariant is that no old epoch, session, request,
or editor generation can produce an accepted reply.
