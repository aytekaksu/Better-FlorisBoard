# Extensions

Keyboards, themes, and language data use `.flex` ZIP archives. Bundled packages
use the same manifests in trusted APK assets.

## Import and cleanup

[CacheManager](../../../app/src/main/kotlin/dev/patrickgold/florisboard/lib/cache/CacheManager.kt) owns import workspaces and labels.
Provider names, MIME types, sizes, and bytes are untrusted; MIME never authorizes installation.

1. Accept only an unambiguous external `content://` URI with exact read access.
2. Read metadata and bytes in the [disposable worker](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/clipboard/provider/DisposableExternalContentImporter.kt) with a 30-second deadline; cancellation terminates it.
3. Copy once into a generated private `.flex` file, counting the real stream and
   rejecting bytes above 64 MiB. Show only a bounded, sanitized provider label.
4. Validate the ZIP and reserve its workspace budget, then decode and validate
   strict-UTF-8 `extension.json` before extracting or exposing package data.
   Rejecting a package removes its source and extracted data.

A selection allows 64 files, 256 MiB source, 512 MiB expanded data, and 16,384
entries; reads/extraction preserve 128 MiB free-storage headroom. ZIP and
octet-stream import-list labels become the extension MIME type; others pass through.

Selection changes/disposal retire workspaces on app-owned I/O. Cancellation before
handoff awaits cleanup; installation retains extracted files until it finishes.
[Retirement](../../../app/src/main/kotlin/dev/patrickgold/florisboard/lib/cache/ImportWorkspaceRetirement.kt) retries deletion once after a delay.
If both attempts fail, waiting operations receive the failure; the [janitor](../../../app/src/main/kotlin/dev/patrickgold/florisboard/lib/cache/ImportWorkspaceJanitor.kt) retries only failed paths in bounded batches,
skipping active workspaces. Persistent failures log once without paths; steady retries are quiet.

After unlock, the [startup janitor](../../../app/src/main/kotlin/dev/patrickgold/florisboard/lib/cache/StartupCacheJanitor.kt) retires recognized
import/export/editor/backup-restore workspaces and provider/share-preview
stages before settings, sharing, or clipboard cache users start, without blocking
the IME. Unknown entries and links remain. Runtime/theme roots are excluded and
cleaned by their managers on first use, protecting live direct-boot assets.
A failed sweep leaves the app usable and retries next process start.

## Archive and manifest validation

The [ZIP gate](../../../app/src/main/kotlin/dev/patrickgold/florisboard/lib/io/ExtensionZipContainerGate.kt)
checks the latest end record, exact central directory, local/central agreement,
bounded metadata, and UTF-8 names. It rejects multi-disk/ZIP64 before Commons
Compress indexes entries. [Backups](../backup-restore/README.md#validation-and-staging)
share record/path decoding but allow single-disk ZIP64.

| Per-archive budget | Limit |
| --- | ---: |
| ZIP file | 64 MiB |
| Expanded data | 128 MiB |
| Entries | 4,096 |
| One entry | 64 MiB |
| Control-file read | 8 MiB |
| Path / segment | 512 / 255 UTF-8 bytes |
| Depth | 16 segments |

[Extraction](../../../app/src/main/kotlin/dev/patrickgold/florisboard/lib/io/BoundedExtensionArchive.kt) rejects traversal, ambiguous/duplicate paths, file-directory conflicts, links,
special files, encryption, unsupported compression, incorrect sizes, and CRC mismatches.
Private sibling staging publishes by atomic move; failure preserves the previous
destination and removes owned staging. Trusted APK directory copies use the same
all-or-nothing publication.

[Manifest validation](../../../app/src/main/kotlin/dev/patrickgold/florisboard/lib/ext/ExtensionImportValidation.kt) bounds input to 1 MiB plus JSON depth/containers/items/tokens. Type-aware
checks cover metadata/dependencies/links/maintainers, component counts/IDs/labels/authors,
type-local ID uniqueness, resource paths, and SQLite table identifiers. Filesystem
consumers use [trusted-root, no-link resolution](../../../app/src/main/kotlin/dev/patrickgold/florisboard/lib/ext/SafeRelativePath.kt).
Invalid installed packages stay out of indexes without hiding healthy siblings or
stopping later refreshes; corrupted imports cannot be installed.

## Storage and failures

[ExtensionManager](../../../app/src/main/kotlin/dev/patrickgold/florisboard/lib/ext/ExtensionManager.kt) serializes storage mutation. Imports cannot replace bundled IDs or change an
installed package's type. Internal writes/editor saves use a bounded ZIP writer
and atomic archive replacement. The import workspace owns the extracted files
until installation finishes; staging never opens a runtime.

Exports snapshot an installed package's original archive under the storage guard
before writing the destination; bundled exports use isolated materialization.
Temporary export workspaces are created/removed on I/O even on failure or
cancellation. SAF owns the final document, so the app cannot promise an atomic
rename there.

Expected failure UI/logs are content-free: no provider names, URIs, archive or
manifest paths, editor text, or exception messages. Only normal import lists may
show the sanitized provider label.

## Bundled assets

[Build generators](../../../app/build.gradle.kts) run once across requested variants.
They preserve layout IDs, popups, theme paths, preset order, and Unicode code
points. Missing or invalid input stops packaging. Cleanup rejects links at owned
output paths and never follows nested links.

- [Character templates](../../../app/character-layout-sources) use `@autoKeys`,
  `@caseKeys`, and `@kanaKeys` with optional padding. In `@autoKeys`, use
  `caseAware=false` after the optional width for ordinary text. Keep branches explicit;
  only concrete keys supply display and input text. IDs can share `arrangementFile`
  without sharing labels, modifiers, or subtypes. Leave unusual code-label pairs literal.
- [Symbol templates](../../../app/symbol-layout-sources) include full `@key` fragments
  with the original comma. Keep layout-specific keys in the template.
  [IPA](../../../app/character-layout-sources/ipa.json.in) uses `glyph`/`autoGlyph` and
  ordered `main`/`relevant` popups; `dotted` displays the circle but inserts only the mark.
  [CJK](../../../app/symbol-layout-sources/symbols/cjk.json.in) shares a popup in
  `widthPair`; `otherWidth` uses the opposite label. Use separate `glyph` branches
  for different popups. Full case/manual-shift pairs can use this too. Keep order,
  incomplete selectors, and special keys intact.
- [Currency sets](../../../app/currency-set-manifest.json.in) use `primary` plus five
  shared alternatives, or six `slots` when the symbols or order differ. The symbol
  is the code and output; the manifest format stays the same.
- Nine modifier layouts share `charactersMod/default.json`, changing shift and
  punctuation only. JIS, Kurdish, Neo2, and Persian2 stay literal. Two Western Arabic
  pads supply PC digit order and the Bengali advanced and basic phone pads, separate
  from numeric rows. Layout paths and exported bytes stay unchanged.
- [Numeric row popups](../../../app/numeric-row-popups.json) keep choices in order
  and group by script zero and family: Bengali, or Thai/Western Arabic. All Western
  Arabic manual shifts stay literal, including currency and mirrored keys.
  [CJK, Czech, and Neo2](../../../app/numeric-row-explicit.json) are explicit. Czech
  shares its popup with the shifted glyph; `"shifted": null` keeps the default key
  without a manual shift. Neo2's currency popup stays literal.
- [Popup maps](../../../app/popup-mapping-sources) share punctuation. In compact arrays,
  put the main URI suffix or glyph first, then alternatives; `relevant` is alternatives
  only. Use one line per glyph list and one code point per glyph: `auto` is case-aware,
  `text` is literal. Group consecutive alternatives-only entries with
  `@autoRelevant(` or `@textRelevant(`, one `"key": ["glyph", ...]` row per key, then
  `)`. Indent the group four spaces and its rows six. Keep mixed lists and special
  keys explicit.
- [Subtype presets](../../../app/subtype-preset-manifest.json.in) keep Han and Bengali
  exceptions literal. [Themes](../../../app/theme-overlays) use one variant list for
  manifests and overlays. Layer Material You, night, and borderless over the static day
  base. Apply shared borderless before family overrides. Replace whole selector rules;
  merge `@defines` by name. Theme element enum names determine saved selectors:
  `WindowInner` becomes `window-inner`. Treat an enum rename as a stylesheet format change.
- [Telex](../../../app/composer-extension.json.in) lists stems, vowel positions, and
  tone keys; shape rules name both stems and the shape key. Keep exceptions literal.
  Generation preserves rule order and manifest path; only export formatting changes.

## Runtime owners

[KeyboardExtensionRepository](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/keyboard/KeyboardExtensionRepository.kt) publishes metadata/sources together, including archive-only
replacements. Layouts, subtype editing, NLP, and settings consume it directly;
`SubtypeManager` owns saved subtypes/selection. `KeyboardManager` clears computed
keyboards and [LayoutManager](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/keyboard/LayoutManager.kt)
invalidates older decoded layouts/popups. Later duplicate component IDs win;
unknown layout types are skipped; preset order and missing-component fallbacks remain.

[Han language packs](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/LanguagePackExtension.kt) each own a read-only database and a random directory under `extension-runtime`.
Unload closes the database and deletes only that directory, not import or editor files.

[ThemeManager](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/theme/ThemeManager.kt) keeps a two-entry materialization cache with manager/Compose/preview leases. Retirement
waits for every lease; abandoned compositions release theirs. Deletion retries once,
then logs content-free failure; first installed-theme load next process cleans stale
assets. Styles/file fonts compile off Compose before publication, preview compilation
holds its own lease, stale work is cancelled/discarded, and the current theme stays
visible during replacement. Damaged fonts fall back. [Background paths](../../../lib/snygg/src/main/kotlin/org/florisboard/lib/snygg/ui/SnyggBox.kt)
resolve off Main and clear immediately when the theme changes.
Rendering resolves matching rules into a read-only style; mutable property editors
are only used to build or change stylesheets.

The [Han provider](../../../app/src/main/kotlin/dev/patrickgold/florisboard/ime/nlp/han/HanShapeBasedLanguageProvider.kt) serializes refresh/query/teardown, publishes only opened read-only
packs, unloads removals/replacements, and never refreshes per keystroke. Language-pack
lists/theme selectors keep each observed package title and components together.
The locale chooser merges the pack list it observes with system locales, keeps
system entries for matching tags, and sorts by display name. The subtype editor
stores one draft in the existing JSON format. Only final Save checks required choices.

## Editor ownership

[ExtensionEditScreen](../../../app/src/main/kotlin/dev/patrickgold/florisboard/app/ext/ExtensionEditScreen.kt) opens/saves/closes off Main and builds bounded saves. Preview close waits for the
keyboard's asset release before deleting the workspace. One restore-aware effect
closes a saved route and schedules cleanup. Local theme copies preserve stylesheet,
Material You palette/contrast/color specification and choose an unused component ID.

Only the registered workspace owner may operate on files. Creation, operations,
and close share a guard; stale operations cannot use or delete a replacement.
Failed deletion remains retryable. Selected fonts/images cross the disposable
provider boundary; cancel/exit retires their temporary file off Main, and the next
import waits. Invalid names retain the stage for retry.

[Stylesheets](../../../app/src/main/kotlin/dev/patrickgold/florisboard/app/settings/theme/ThemeEditorScreen.kt) and [asset listings](../../../app/src/main/kotlin/dev/patrickgold/florisboard/app/ext/EditorAssetFiles.kt)
load off Main, show progress and discard stale or cancelled results. Stylesheets offer
a lenient or empty retry. The asset store installs, renames and deletes under the close guard.
Unsafe names, links and collisions leave files alone.

[Property drafts](../../../app/src/main/kotlin/dev/patrickgold/florisboard/app/settings/theme/EditPropertyDialog.kt) belong to the theme action: rotation retains target/value/unfinished size input,
not an unsaved workspace after process death. Apply/Delete require the original
property set still attached to its rule. Duplicate Add leaves value/workspace
unchanged; Edit may replace it. Standalone sizes use dp or sp, not percentages.
The editor labels corner sizes in dp or % and padding in dp. Changing type or
editing one or all sides refreshes the draft chips before Apply. Saving updates
rows and variable previews without reopening the component.

## Verification

The stylesheet schema shares definitions for identical Snygg value lists.
After changing the property rules, regenerate it with
`./gradlew :lib:snygg:updateSnyggJsonSchema`.

Follow [testing strategy](../../testing.md). Run focused JVM owners while iterating,
then generated-asset/metadata checks, the full app JVM suite, and the local gate:

```shell
./gradlew :app:testDebugUnitTest \
  --tests 'dev.patrickgold.florisboard.lib.ext.ExtensionIndexIsolationTest' \
  --tests 'dev.patrickgold.florisboard.lib.ext.ExtensionExportWorkspaceTest' \
  --tests 'dev.patrickgold.florisboard.app.ext.EditorAssetFilesTest' \
  --tests 'dev.patrickgold.florisboard.app.settings.theme.ThemePropertyEditTest'
./gradlew :app:testLocalizationAssetGenerator :app:testDebugUnitTest
./gradlew qualityGate
```

Use focused device coverage for theme refresh, URI/stream limits, cancellation,
workspace lifecycles, generated assets, and font/background resolution:

```shell
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=\
dev.patrickgold.florisboard.app.ext.ExtensionEditScreenAndroidTest,\
dev.patrickgold.florisboard.app.settings.theme.ThemeEditorScreenAndroidTest,\
dev.patrickgold.florisboard.lib.cache.CacheManagerAndroidTest,\
dev.patrickgold.florisboard.lib.ext.ExtensionIndexAndroidTest,\
dev.patrickgold.florisboard.lib.ext.ExtensionLifecycleAndroidTest,\
dev.patrickgold.florisboard.ime.keyboard.BundledNumericRowAssetsAndroidTest,\
dev.patrickgold.florisboard.ime.keyboard.LayoutCacheRefreshAndroidTest,\
dev.patrickgold.florisboard.ime.theme.BundledThemeAssetsAndroidTest,\
dev.patrickgold.florisboard.ime.theme.ThemeFontCompilationAndroidTest,\
dev.patrickgold.florisboard.ime.clipboard.provider.ClipboardExternalMediaImporterAndroidTest

./gradlew :lib:snygg:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=\
org.florisboard.lib.snygg.SnyggFileFontAndroidTest,\
org.florisboard.lib.snygg.ui.SnyggBackgroundImagePathAndroidTest
```
