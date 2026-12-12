# Emoji palette

`MediaInputLayout` shows an empty palette while its bundled emoji data loads.
`EmojiData` owns asset lookup, reading, parsing, and caching. Asset work runs on
IO; the palette's composition owns only the current result and cancels its load
when the keyboard leaves composition or its context changes. A cancelled load
cannot replace the current palette. Emoji support filtering runs in a background
worker and is cancelled when its data, EmojiCompat instance, or editor metadata
changes. The palette shows empty category grids until the current result is
ready. Rendering remains in `EmojiPaletteView`.

The history page renders one saved snapshot, refreshed on page changes and
history actions. The lock message takes precedence over empty or saved history.
Each history edit saves both lists together. Pinned entries take priority when
the same emoji is also in the recent list.

`FlorisEmojiCompat` loads one default font through AndroidX's background loader
and publishes it only after metadata is ready. Without a provider, or when
loading fails, the palette keeps its system-font fallback. `EmojiText` processes
each glyph with the current editor's replacement strategy: all supported emoji,
or only those missing from the system font. It does not switch the global
instance or require a different view when the strategy changes.

Variation popups keep every supported choice except the emoji shown on the
key. Choices wrap after six columns, scroll when taller than four rows, and
stay within the window. Mixed skin-tone choices remain available.

A key commits its displayed skin tone after a live preference change. The tap
handler reads the current choice without restarting an active gesture. An open
variation popup also commits its current displayed choice after a tone change;
choices use normal click semantics without adding press visuals.

The palette's root list uses the glyphs and categories from `en.txt` but drops
names and keywords as the old generated `root.txt` did. The root asset is no
longer stored twice. A golden hash test guards the exact original root rows.

The [source directory](../../../app/emoji-locale-sources) has one TSV per
category without variations, except flags. Each glyph has a name and ordered
`|`-separated keywords for each locale. Edit as UTF-8 text: preserve empty cells,
encoded punctuation and column order. Each locale includes the table once, e.g.
`@annotations(objects)` under `[objects]` in English. English sets category order;
rows in the table set glyph order.

Each locale template declares five tone keywords in light-to-dark order.
A glyph ending in `+tones` gets five variants after its first code point; an
immediately following emoji variation selector is omitted only in the variants.
Keep mixed and irregular glyph lists on tab-indented `@toneVariants([...])` rows.
The other locales put `@inheritEnglishStructure` after their tone header, then provide
glyph-keyed annotations and any literal variations. Record order does not
matter; missing, extra or duplicate glyphs fail the build. A group without
literal variations reuses English's tones. Literal exceptions stay unchanged,
including rows the loader skips. Generated keywords combine base and tone
words, remove repeats, and sort by case-insensitive code-unit order. For five
ordered single tones, a tab-indented `@namedToneVariants;word|word` can supply
shared variation keywords and retain each literal `base name: tone` annotation.
Use `@namedToneVariantsInOrder;word|{tone}|word` when the existing keyword
order matters. The marker puts the tone keyword in that slot without sorting.
Use `@namedToneVariantsByKeywordOrder` with one ordered list of words and all
five slots: `{light}`, `{medium-light}`, `{medium}`, `{medium-dark}`, and
`{dark}`. Each row keeps only its active slots. Use this for all five single
tones or all 25 ordered pairs when a tone’s position among the words varies.
In English this marker derives the five single-tone glyphs from the base.
For a different name order, append `;connector;part|{tones}|part` to the marker.
The parts without `{tones}` must match the base name's ending. Use a connector
such as `et` or `,`; equal tones appear once in the name.
`@namedToneRoles;connector` takes two or four tab-indented
`@role;untoned glyph;name;ordered keywords` rows using those same five slots.
English derives five single tones from the base role. Each paired role joins
two untoned glyphs around a third (like `🧑‍🐰‍🧑`) and generates the 20 unequal pairs
in tone order. Other locales follow that glyph order. Each role keeps its own
name and keyword order.
Use a word like `et` or a comma (`,`) to join tone names. In a paired role,
end the name with `{tones}` to keep the exact punctuation before the tones.
Otherwise use the locale's usual colon spacing, including the French narrow space.
The loader uses the base name. The six asset paths and English's historical
final blank row remain unchanged. When refreshing CLDR data, compare names,
ordered keywords, categories, groups and tone lists before and after generation.

Edit two-letter regional flags in
[`regional-flags.tsv`](../../../app/emoji-locale-sources/regional-flags.tsv).
Each row has one region ID and its six country names. The build expands them in
table order at `@regionalFlags`, keeping each locale's spelling and punctuation.
Other flags stay in the locale files.

Check this build step with
`./gradlew :app:testEmojiLocaleAssetGenerator :app:generateEmojiLocaleAssets`.
The generator check also runs before app unit tests.

The same loader serves emoji suggestions, so callers do not need to choose a
dispatcher. Suggestion ranking runs on Default and stops scoring when a newer
input cancels the request; equal scores keep asset order. The root data, IO,
and ranking contracts are covered by
`./gradlew :app:testDebugUnitTest`.

Run `EmojiTextAndroidTest` with a selected device to check real emoji spans,
plain-text fallback, and replacement-strategy changes:
`ANDROID_SERIAL=<serial> ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=dev.patrickgold.florisboard.ime.media.emoji.EmojiTextAndroidTest`.
Its bundled metadata/font dependency is test-only; the app still uses the
device's default provider rather than shipping an emoji font.

The real-IME key/popup tone and cancelled-press regression is
`TextKeyboardTouchE2eTest#liveEmojiToneCommitsTheDisplayedChoice`. Run it with
`ANDROID_SERIAL=<serial> ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=dev.patrickgold.florisboard.ime.text.keyboard.TextKeyboardTouchE2eTest#liveEmojiToneCommitsTheDisplayedChoice`.
