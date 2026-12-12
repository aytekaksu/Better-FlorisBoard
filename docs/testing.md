# Testing strategy

Use the cheapest test which proves the behavior. A large device scenario is
not stronger evidence for a pure state rule.

| Layer | Use for | Default command |
| --- | --- | --- |
| Pure JVM | Reducers, policies, Unicode/range logic, lifecycle invariants, deterministic editor behavior | `./gradlew test` or a module `test` task |
| App JVM | App policies and Robolectric tests | `./gradlew :app:testDebugUnitTest` |
| Robolectric | Bundle codecs and small Android service helpers | `./gradlew :lib:autocorrect-api:testDebugUnitTest` |
| Instrumented | Real Binder process boundaries, `MotionEvent`, IME/service lifecycle | Focused `connectedDebugAndroidTest` class |
| Packaging | Shrinker rules, manifest/privacy invariants, benchmark source compilation | `./gradlew ciPackage` |
| Scheduled benchmark | Startup on a controlled device | Benchmark-module instrumentation |

Gradle resolves the Robolectric SDKs before the test workers start. For offline
testing, run the same tests online once on the same JDK to warm the cache.

Run `./gradlew qualityGate` before merging. The [quality guide](../config/quality/README.md)
lists what it runs and which checks block the gate.

## Baseline profiles

Capture on a dedicated API 33+ device with an explicit ADB serial. The capture
test uses unminified, non-debuggable `.profile`; startup benchmarks use minified
`.bench` and select the IME once per test, before per-iteration setup. The gate
checks rules against Profile and minified Beta APK code, not startup speed.

Exact-owner selectors (all methods, exact name, or terminal name prefix) must
not overlap and must match in AGP's pre-R8 expansion. The reviewed digest covers
every class, method, and flag on those owners, not just matching methods.
Family selectors group direct package members or nested classes (such as
`Lexample/*;` or `Lexample/Outer$*;`), optionally with one exact method signature.
The `family-coverage-v1` header pins each selector's effective Beta rules and
the raw matching declarations in Profile DEX separately. Hash sorted UTF-8
`selector<TAB>target` rows with LF endings; Beta appends a tab and a decimal flag
mask (`H=1`, `S=2`, `P=4`, class `2`).

Edit `app/baseline-prof.txt.in`. `@class Lowner; HSP <init>()V` emits one exact
class and its first method. Add more literal methods for that class on
two-space-indented lines as `HSP method()V`, each with its own flags. The next
unindented line ends the group. The first method may also use `**(**)**` or
`<init>(**)**`; keep other wildcards and methods without a preceding class
rule literal.

`@lambda Lowner; 7,2 HSP <init>(I)V invoke/1` lists `$$ExternalSyntheticLambda`
classes 7 then 2. Each gets the given constructor and an optional `invoke/N`
(0–4 `Object` arguments, `Object` result) with the same flags. Keep the ID list
within 64 characters and the row within 1,024. Use `@class` for other signatures
or mixed flags. D8 can renumber these classes: check which callback each calls.

`./gradlew :app:generateBaselineProfile` emits the native `baseline-prof.txt`
used by Android packaging and the verifier. Keep only the source in Git.

When updating the profile, keep live rules missed by the capture. Remove
dependency duplicates only if Beta's actual wildcard expansion preserves class
and method flags. For a reduction or digest refresh, compare with an independent
literal control: selector-only matches, full expansion, packaged profiles,
API-routed metadata, and mappings in Profile and minified Beta. Never take
expected hashes from the candidate. Building the test APK does not refresh
the profile source.

## Test design

JUnit and Kotest use the same Gradle class filters; repeat `--tests` to select
several classes. Check named test results, not just a successful task. Nested
or method-level Kotest selectors still need their own verified command.

- Name one behavior per test and make failures local.
- Assert public behavior and invariants, not private implementation steps.
- Use fixed synthetic text, dictionaries, layouts, and gestures.
- Cover Unicode boundaries, empty state, cancellation, duplicate callbacks,
  stale generations, provider death, and malformed bounded inputs where
  relevant.
- Use fake clocks and explicit synchronization. Never wait with arbitrary
  sleeps.
- A regression test must fail for the old defect for the reason described.
- Property tests should print the seed and smallest failing sequence.
- Golden/API snapshots are reviewed compatibility contracts, not files to
  regenerate automatically on every change.

## Device-test policy

Keep PR device coverage small and focused. A fake provider process should prove
only behavior that cannot be represented faithfully in the core:

- successful bind/session/request/finish;
- sender identity and real `Messenger` serialization;
- death, null binding, disconnect, and rebind;
- one malformed or late reply rejection;
- operation from a minified host build.

Run broader touch matrices and performance tests separately. Record device/API
level and exact class filter when reporting results.

Enable the debug keyboard on the dedicated test device before running
`DictionaryManagerAndroidTest`. The test writes temporary entries to
[Android's system dictionary](https://developer.android.com/reference/android/provider/UserDictionary)
as a keyboard, then removes them.

## Failure reports

CI uploads test XML/HTML, lint/Detekt output, mapping files, and built artifacts.
When a test fails, report the first causal failure, command, variant, and seed
or fixture. Do not paste typed input or raw keyboard logs into an issue.
