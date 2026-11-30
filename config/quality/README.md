# Quality checks

Run the complete local merge gate with:

```shell
./gradlew qualityGate
```

CI runs the same three Gradle tasks separately. Neither route starts an emulator.

- `ciUnitTest`: JVM and Robolectric suites, host-core Kover floors (85% lines,
  65% branches), and XML/HTML coverage reports. Test behavior, not just coverage.
- `ciStaticAnalysis`: source scope, formatting, Detekt, Android lint, documentation
  links, diagnostic privacy, and the Snygg schema.
- `ciPackage`: debug, minified beta, and profile app APKs; both benchmark APKs;
  release autocorrect API AAR and baseline profile checks. Beta must not request
  INTERNET, be debuggable, or include the debug editor harness.

The root build sets common SDK and JVM targets by plugin and creates the Android
libraries' beta variant. Keep target SDKs, namespaces, and module options local.

The root `build.gradle.kts` owns the Detekt (`qualityKotlinSources`) and Spotless
(`formattedKotlinSources`) file lists. Both cover `FlorisImeSizing` and `ImeWindow`.
Detekt checks selected fork and inherited code, including the Android library;
Spotless skips that package but formats selected inherited owners such as
`FlorisRef`, fork-owned code, and tests. Add coverage deliberately, without a
repository-wide reformat. Do not lower Detekt thresholds to hide findings; review
each finding before regenerating its baseline.

## Compose naming

Keep Detekt's function-naming rule: Unit-returning composables use PascalCase,
value-returning ones camelCase. Android lint checks only the first letter.

`CurrentIssues` tracks existing debt. `ManuallySuppressedIssues` holds reviewed
naming exceptions, not fixes. IDs use file name and function header, skipping
parameters and bodies; matching overloads share an ID. Re-review if names,
annotations, return types, overloads, or same-named files change. Broad
annotation or function suppressions can hide value-returning functions and
local helpers. On regeneration, keep reviewed exceptions out of `CurrentIssues`.

## Documentation links

`documentationCheck` resolves local links in root Markdown and `docs/` offline,
including repository-relative and percent-encoded paths. It skips external URLs
and does not check anchors. Use relative links that work in forks and checkouts.

## Sensitive logging guard

`privacySourceCheck` is a name-based backstop, not a Kotlin type checker.
Review all logging and report exports manually, including values passed through
helpers. It checks ordinary templates in multiline Flog and Android
`Log.v/d/i/w/e/wtf` calls for sensitive input, editor, clipboard, pointer,
candidate, dictionary, URI/path, message, and Throwable names. It rejects logger
import aliases, static Android Log imports, direct `Flog.log`, and three-argument
Log calls that take a Throwable.

The guard rejects generic `toString()`, exception messages, and stack traces.
It checks `append`/`appendLine` in devtools report entry-point files and blocks
raw process/logcat export from devtools. Production `print`/`println` calls are
always rejected; `printStackTrace()` cannot be suppressed.

Use counts, booleans, opaque IDs, closed state/type names, and duration buckets.
For sensitive values, the whole template expression must be a size, length,
count, simple class name, or null check. `${suggestions.size}` and
`${error::class.simpleName}` pass; `${word.take(3).length}` does not.

For false positives, put a full-line marker immediately above the call. The
`--` and a nonblank reason are required. Never use it for raw user content.

```kotlin
// quality: allow-sensitive-log -- reports an enum name; it cannot contain input
flogDebug { "state=$stateName" }
```

## Temporary Android lint workaround

AGP 9.0.0 lint crashes in `UElementAsPsiDetector` on a lambda in `Flog.kt`.
[`app/lint.xml`](../../app/lint.xml) disables only `UElementAsPsi`; path ignores
do not prevent the crash. `IntentReset`, `ShowToast` and the Android library's
old disables were re-enabled without adding baseline entries. After an AGP/lint
upgrade, remove the remaining ignore and run:

```shell
./gradlew :app:lintDebug --stacktrace
```

Keep the detector enabled when it completes; findings still fail the gate.
Review `app/lint-baseline.xml`, then remove entries once the findings are fixed.

## Dependency update checks

Keep available-version notices informational in lint reports. Baselining them
ties a passing gate to today's release numbers and can break unrelated changes.
Upgrade dependencies, the Gradle wrapper, or AGP in separate changes that pass
the full gate.
