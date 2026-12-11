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

`./gradlew qualityGate` is the local merge gate. It runs formatting, Detekt,
privacy checks, Android lint, JVM/Robolectric tests, debug packaging, a minified
beta build, profile/benchmark source compilation, and the autocorrect API checks.
The profile-capture test is compiled separately against an unminified,
non-debuggable `.profile` app variant; the startup benchmarks still measure the
minified `.bench` variant. Run profile capture only on a dedicated API 33+ device
with an explicit ADB serial. The gate checks source profile rules against code
defined in the profile and minified beta APKs. Exact-owner selectors for all
methods, an exact name, or a terminal name prefix must not overlap; each needs
a matching method in AGP's actual pre-R8 expansion. Their reviewed digest
covers every class/method/flag on those owners, not just the matched methods,
so dependency changes cannot silently broaden coverage.
Family selectors group direct package members or nested classes (such as
`Lexample/*;` or `Lexample/Outer$*;`), optionally with one exact method signature.
The `family-coverage-v1` header pins each selector's effective Beta rules and
the raw matching declarations in Profile DEX separately. Hash sorted UTF-8
`selector<TAB>target` rows with LF endings; Beta appends a tab and a decimal flag
mask (`H=1`, `S=2`, `P=4`, class `2`). Refresh either coverage header only after
comparing with an independent literal control:
check the selector-only matches, full expansion, packaged profiles, API-routed
metadata and mappings. Do not take expected hashes from the output being
checked. The gate does not measure startup speed.
The startup benchmark selects the IME once per test, before its per-iteration
setup, so cold launches are not disrupted by repeatedly selecting the service.

Edit `app/baseline-prof.txt.in`. `@class Lowner; HSP <init>()V` emits one exact
class and its first method. Add more literal methods for that class on
two-space-indented lines as `HSP method()V`, each with its own flags. The next
unindented line ends the group. The first method may also use `**(**)**` or
`<init>(**)**`; keep other wildcards and methods without a preceding class
rule literal.
An `@lambdas` block uses an exact class prefix,
ordered suffixes (e.g. `ids 10,11`), a `class` row, and shared methods with their
flags (e.g. `HSP invoke()V`), followed by `@end`. Indent the rows inside the
block two spaces. Keep suffix and method order; leave exceptions as literal rules.
`./gradlew :app:generateBaselineProfile` emits the native `baseline-prof.txt`
used by Android packaging and the verifier. Keep only the source in Git.

When updating the profile, retain live rules missed by the new capture. Remove
dependency duplicates only when their class and method flags survive beta's
actual wildcard expansion. Compare the full and reduced profiles' packaged contents,
API-routed profile metadata, and mappings in both profile and minified beta
builds. Building the test APK alone does not refresh the checked-in file.
The platform-neutral host core additionally enforces minimum coverage of 85%
for lines and 65% for branches. These are regression floors, not a reason to
write tests which merely execute code without proving behavior.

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

## Failure reports

CI uploads test XML/HTML, lint/Detekt output, mapping files, and built artifacts.
When a test fails, report the first causal failure, command, variant, and seed
or fixture. Do not paste typed input or raw keyboard logs into an issue.
