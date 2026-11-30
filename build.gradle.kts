/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

import com.android.build.api.dsl.CommonExtension
import com.android.build.api.dsl.LibraryExtension
import com.android.build.gradle.internal.tasks.ExpandArtProfileWildcardsTask
import com.diffplug.gradle.spotless.SpotlessExtension
import dev.detekt.gradle.Detekt
import dev.detekt.gradle.DetektCreateBaselineTask
import org.gradle.process.CommandLineArgumentProvider
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import org.jetbrains.kotlin.gradle.dsl.KotlinAndroidExtension
import org.jetbrains.kotlin.gradle.dsl.KotlinJvmProjectExtension
import java.util.Properties

plugins {
    alias(libs.plugins.agp.application) apply false
    alias(libs.plugins.agp.library) apply false
    alias(libs.plugins.agp.test) apply false
    alias(libs.plugins.detekt)
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.kotlin.plugin.compose) apply false
    alias(libs.plugins.kotlin.serialization) apply false
    alias(libs.plugins.kotlinx.kover) apply false
    alias(libs.plugins.ksp) apply false
    alias(libs.plugins.mikepenz.aboutlibraries) apply false
    alias(libs.plugins.spotless)
}

subprojects {
    for (pluginId in listOf("com.android.application", "com.android.test", "com.android.library")) {
        pluginManager.withPlugin(pluginId) {
            val projectMinSdk: String by project
            val projectCompileSdk: String by project
            extensions.configure<CommonExtension> {
                compileSdk = projectCompileSdk.toInt()
                defaultConfig.minSdk = projectMinSdk.toInt()
                if (this is LibraryExtension) {
                    buildTypes.create("beta")
                }
                compileOptions.sourceCompatibility = JavaVersion.VERSION_11
                compileOptions.targetCompatibility = JavaVersion.VERSION_11
            }
            extensions.configure<KotlinAndroidExtension> {
                compilerOptions.jvmTarget.set(JvmTarget.JVM_11)
            }
        }
    }
    pluginManager.withPlugin("org.jetbrains.kotlin.jvm") {
        pluginManager.withPlugin("java") {
            extensions.configure<JavaPluginExtension> {
                sourceCompatibility = JavaVersion.VERSION_11
                targetCompatibility = JavaVersion.VERSION_11
            }
        }
        extensions.configure<KotlinJvmProjectExtension> {
            compilerOptions.jvmTarget.set(JvmTarget.JVM_11)
        }
    }
}

fun appKotlinSourceFile(sourceSet: String, path: String) =
    file("app/src/$sourceSet/kotlin/dev/patrickgold/florisboard/$path")

/*
 * Start quality enforcement at the fork-owned autocorrect boundary. Inherited
 * FlorisBoard code can be added package-by-package once it has been formatted
 * and its current Detekt findings have been reviewed.
 */
val requiredQualitySourceGroups = mutableListOf<Pair<String, FileCollection>>()

fun requiredQualitySource(name: String, sources: FileCollection) =
    sources.also { requiredQualitySourceGroups += name to it }

fun requiredKotlinTree(name: String, path: String, glob: String = "**/*.kt") =
    requiredQualitySource(name, fileTree(path) { include(glob) })

val backupArchiveKotlinSources =
    requiredKotlinTree("backup archives", "app/src", "**/settings/advanced/BackupArchive*.kt")
val autocorrectPluginKotlinSources = requiredKotlinTree("autocorrect plugins", "app/src", "**/ime/nlp/plugin/**/*.kt")
val autocorrectApiKotlinSources = requiredKotlinTree("autocorrect API", "lib/autocorrect-api/src")
val autocorrectHostCoreKotlinSources = requiredKotlinTree("autocorrect host core", "lib/autocorrect-host-core/src")
val inheritedPlatformUtilityKotlinSources = requiredKotlinTree(
    "inherited platform utilities",
    "app/src/main/kotlin/dev/patrickgold/florisboard/lib/util",
)
val inheritedKotlinCoreSources = requiredKotlinTree("inherited Kotlin core", "lib/kotlin/src")
val inheritedAndroidLibrarySources = requiredKotlinTree(
    "inherited Android library",
    "lib/android/src/main/kotlin/org/florisboard/lib/android",
)
val inheritedSubtypeCoreSources = requiredKotlinTree("inherited subtype core", "app/src", "**/ime/core/**/*.kt")
val inheritedDevtoolsSources = requiredKotlinTree("inherited devtools", "app/src", "**/lib/devtools/**/*.kt")
val inheritedIoSources = requiredKotlinTree("inherited IO", "app/src/main/kotlin/dev/patrickgold/florisboard/lib/io")
val inheritedAppComposeSources = requiredKotlinTree(
    "inherited app Compose",
    "app/src/main/kotlin/dev/patrickgold/florisboard/lib/compose",
)
val imeHeightKotlinSources = requiredQualitySource(
    "IME height owners",
    files(
        "app/src/main/kotlin/dev/patrickgold/florisboard/ime/keyboard/FlorisImeSizing.kt",
        "app/src/main/kotlin/dev/patrickgold/florisboard/ime/window/ImeWindow.kt",
    ),
)

val extensionHardeningKotlinSources = files(
    appKotlinSourceFile("main", "app/ext/ExtensionEditorLifecycle.kt"),
    appKotlinSourceFile("main", "ime/clipboard/provider/DisposableExternalContentImporter.kt"),
    appKotlinSourceFile("main", "ime/keyboard/CurrencySet.kt"),
    appKotlinSourceFile("main", "ime/keyboard/KeyboardExtensionRepository.kt"),
    appKotlinSourceFile("main", "ime/text/composing/Composer.kt"),
    appKotlinSourceFile("main", "ime/theme/ThemeMaterialization.kt"),
    appKotlinSourceFile("main", "lib/ext/ExtensionMaintainer.kt"),
    appKotlinSourceFile("main", "lib/ext/ExtensionImportValidation.kt"),
    appKotlinSourceFile("main", "lib/ext/SafeRelativePath.kt"),
    appKotlinSourceFile("main", "lib/io/BoundedExtensionArchive.kt"),
    appKotlinSourceFile("main", "lib/io/ExtensionImportBudget.kt"),
    appKotlinSourceFile("main", "lib/io/ExtensionZipContainerGate.kt"),
    appKotlinSourceFile("main", "lib/io/ZipRecordReader.kt"),
    appKotlinSourceFile("test", "app/ext/ExtensionEditorLifecycleTest.kt"),
    appKotlinSourceFile("test", "ime/nlp/han/LanguagePackConnectionsTest.kt"),
    appKotlinSourceFile("test", "ime/keyboard/KeyboardExtensionRepositoryTest.kt"),
    appKotlinSourceFile("test", "ime/theme/ThemeMaterializationTest.kt"),
    appKotlinSourceFile("test", "lib/ext/ExtensionAuthorTest.kt"),
    appKotlinSourceFile("test", "lib/ext/ExtensionImportValidationTest.kt"),
    appKotlinSourceFile("test", "lib/ext/SafeRelativePathTest.kt"),
    appKotlinSourceFile("test", "lib/io/BoundedExtensionArchiveTest.kt"),
    appKotlinSourceFile("test", "lib/io/ExtensionImportBudgetTest.kt"),
    appKotlinSourceFile("test", "lib/cache/ImportDisplayLabelTest.kt"),
    appKotlinSourceFile("androidTest", "lib/cache/CacheManagerAndroidTest.kt"),
    appKotlinSourceFile("androidTest", "lib/ext/ExtensionLifecycleAndroidTest.kt"),
)

val cacheCleanupKotlinSources = files(
    appKotlinSourceFile("main", "lib/cache/ImportWorkspaceJanitor.kt"),
    appKotlinSourceFile("main", "lib/cache/ImportWorkspaceRetirement.kt"),
    appKotlinSourceFile("main", "lib/cache/StartupCacheJanitor.kt"),
    appKotlinSourceFile("test", "lib/cache/ImportWorkspaceJanitorTest.kt"),
    appKotlinSourceFile("test", "lib/cache/ImportWorkspaceRetirementTest.kt"),
    appKotlinSourceFile("test", "lib/cache/StartupCacheJanitorTest.kt"),
)

val sharedQualityKotlinSources = files(
    appKotlinSourceFile("test", "app/FlorisPreferenceMigrationTest.kt"),
    appKotlinSourceFile("test", "app/FlorisPreferenceSchemaContractTest.kt"),
    appKotlinSourceFile("main", "app/FlorisPreferencePersistence.kt"),
    appKotlinSourceFile("main", "app/LegacyPreferencePayload.kt"),
    appKotlinSourceFile("main", "app/LegacyPreferencePayloadPreprocessor.kt"),
    appKotlinSourceFile("main", "app/LegacySmartbarPreferenceMigration.kt"),
    appKotlinSourceFile("test", "app/FlorisPreferencePersistenceTest.kt"),
    appKotlinSourceFile("test", "app/LegacyPreferencePayloadPreprocessorTest.kt"),
    appKotlinSourceFile("test", "app/LegacySmartbarPreferencePayloadTest.kt"),
    appKotlinSourceFile("main", "ime/popup/PopupMapping.kt"),
    appKotlinSourceFile("main", "ime/popup/PopupSet.kt"),
    appKotlinSourceFile("test", "ime/popup/PopupSetTest.kt"),
    appKotlinSourceFile("main", "ime/nlp/BreakIteratorGroup.kt"),
    appKotlinSourceFile("main", "ime/nlp/NlpComposingPolicy.kt"),
    appKotlinSourceFile("main", "ime/nlp/NlpProviders.kt"),
    appKotlinSourceFile("test", "ime/nlp/NlpComposingPolicyTest.kt"),
    appKotlinSourceFile("test", "ime/nlp/NlpProviderCapabilityTest.kt"),
    appKotlinSourceFile("test", "ime/editor/AutoCorrectionRevertTest.kt"),
    appKotlinSourceFile("main", "ime/smartbar/SharedActionsController.kt"),
    appKotlinSourceFile("main", "ime/smartbar/SmartbarCandidateController.kt"),
    appKotlinSourceFile("test", "ime/smartbar/SmartbarCandidateControllerTest.kt"),
    appKotlinSourceFile("test", "ime/smartbar/SharedActionsControllerTest.kt"),
    appKotlinSourceFile("test", "ime/smartbar/InlineSuggestionsUiTest.kt"),
    appKotlinSourceFile("test", "ime/smartbar/quickaction/QuickActionPresentationTest.kt"),
    appKotlinSourceFile("main", "ime/text/keyboard/TextKeyboardCache.kt"),
    appKotlinSourceFile("test", "ime/text/keyboard/TextKeyboardCacheTest.kt"),
    appKotlinSourceFile("main", "ime/theme/FlorisImeUi.kt"),
    appKotlinSourceFile("test", "app/settings/theme/ThemeElementCatalogTest.kt"),
    appKotlinSourceFile("main", "lib/Validation.kt"),
    appKotlinSourceFile("main", "lib/ext/ExtensionValidation.kt"),
    appKotlinSourceFile("test", "lib/ValidationRuleTest.kt"),
    file("lib/compose/src/main/kotlin/org/florisboard/lib/compose/ScrollableModifiers.kt"),
    file("lib/compose/src/test/kotlin/org/florisboard/lib/compose/ScrollbarGeometryTest.kt"),
    file("lib/snygg/src/debug/kotlin/org/florisboard/lib/snygg/ui/SnyggUiPreview.kt"),
    file("lib/snygg/src/main/kotlin/org/florisboard/lib/snygg/SnyggRule.kt"),
    file("lib/snygg/src/test/kotlin/org/florisboard/lib/snygg/SnyggAttributesTest.kt"),
    file("lib/snygg/src/main/kotlin/org/florisboard/lib/snygg/value/SnyggShapeValue.kt"),
    file("lib/snygg/src/main/kotlin/org/florisboard/lib/snygg/value/SnyggValueSpec.kt"),
    file("lib/snygg/src/test/kotlin/org/florisboard/lib/snygg/value/SnyggKeywordCodecTest.kt"),
    file("lib/snygg/src/test/kotlin/org/florisboard/lib/snygg/value/SnyggShapeValueTest.kt"),
)

val qualityKotlinSources = files(
    autocorrectPluginKotlinSources,
    sharedQualityKotlinSources,
    appKotlinSourceFile("main", "ime/nlp/PunctuationRule.kt"),
    appKotlinSourceFile("main", "ime/input/InputFeedbackController.kt"),
    appKotlinSourceFile("test", "ime/input/InputFeedbackControllerTest.kt"),
    appKotlinSourceFile("main", "ime/smartbar/quickaction/QuickAction.kt"),
    backupArchiveKotlinSources,
    extensionHardeningKotlinSources,
    cacheCleanupKotlinSources,
    inheritedPlatformUtilityKotlinSources,
    inheritedKotlinCoreSources,
    inheritedAndroidLibrarySources,
    inheritedSubtypeCoreSources,
    inheritedDevtoolsSources,
    inheritedIoSources,
    inheritedAppComposeSources,
    imeHeightKotlinSources,
    autocorrectApiKotlinSources,
    autocorrectHostCoreKotlinSources,
)

val formattedKotlinSources = files(
    autocorrectHostCoreKotlinSources,
    file("lib/autocorrect-api/src/test/kotlin/org/florisboard/autocorrect/api/AutocorrectPluginUiTest.kt"),
    sharedQualityKotlinSources,
    inheritedAppComposeSources,
    imeHeightKotlinSources,
    appKotlinSourceFile("main", "lib/io/FlorisRef.kt"),
    appKotlinSourceFile("main", "lib/io/PortablePathSyntax.kt"),
    appKotlinSourceFile("test", "lib/io/PortablePathSyntaxTest.kt"),
    appKotlinSourceFile("test", "lib/io/ContentResolverWriteTest.kt"),
    appKotlinSourceFile("test", "ime/media/emoji/EmojiRootAssetTest.kt"),
    appKotlinSourceFile("main", "ime/smartbar/quickaction/QuickActionArrangement.kt"),
    appKotlinSourceFile("main", "ime/smartbar/quickaction/QuickActionsOverflowPanel.kt"),
    appKotlinSourceFile("test", "ime/smartbar/quickaction/QuickActionArrangementTest.kt"),
    appKotlinSourceFile("main", "app/devtools/DevtoolsPrivacySummary.kt"),
    appKotlinSourceFile("main", "ime/dictionary/UserDictionary.kt"),
    appKotlinSourceFile("main", "ime/nlp/BuiltInSuggestionProviders.kt"),
    appKotlinSourceFile("main", "ime/text/gestures/GlideTypingKey.kt"),
    appKotlinSourceFile("main", "ime/text/gestures/GlideTypingManager.kt"),
    appKotlinSourceFile("main", "ime/text/gestures/StatisticalGlideTypingClassifier.kt"),
    appKotlinSourceFile("main", "ime/nlp/plugin/AutocorrectPerformanceSection.kt"),
    appKotlinSourceFile("main", "ime/nlp/plugin/AutocorrectPluginDiagnostics.kt"),
    appKotlinSourceFile("main", "ime/nlp/plugin/AutocorrectPluginUi.kt"),
    appKotlinSourceFile("main", "ime/nlp/plugin/AutocorrectPluginUiApp.kt"),
    appKotlinSourceFile("main", "ime/nlp/plugin/AutocorrectPluginUiFormatting.kt"),
    appKotlinSourceFile("main", "ime/nlp/plugin/AutocorrectPluginUiKeyboard.kt"),
    appKotlinSourceFile("main", "ime/nlp/plugin/AutocorrectPluginUiPresentation.kt"),
    appKotlinSourceFile("main", "ime/nlp/plugin/AutocorrectTracePolicy.kt"),
    appKotlinSourceFile("main", "ime/text/keyboard/TextKeyboardInteractionPolicy.kt"),
    file("lib/snygg/src/main/kotlin/org/florisboard/lib/snygg/SnyggTheme.kt"),
    file("lib/snygg/src/test/kotlin/org/florisboard/lib/snygg/SnyggThemeTest.kt"),
    file("app/src/androidTest/kotlin/org/florisboard/lib/kotlin/CurlyFormatAndroidTest.kt"),
    appKotlinSourceFile("test", "app/devtools/DevtoolsPrivacySummaryTest.kt"),
    backupArchiveKotlinSources,
    extensionHardeningKotlinSources,
    appKotlinSourceFile("main", "app/ext/ExtensionEditFilesScreen.kt"),
    appKotlinSourceFile("androidTest", "app/ext/ExtensionEditScreenAndroidTest.kt"),
    appKotlinSourceFile("androidTest", "ime/clipboard/provider/ClipboardExternalMediaImporterAndroidTest.kt"),
    appKotlinSourceFile("androidTest", "ime/clipboard/provider/ClipboardExternalMediaTestSource.kt"),
    appKotlinSourceFile("androidTest", "app/settings/theme/ThemeEditorScreenAndroidTest.kt"),
    appKotlinSourceFile("test", "app/settings/localization/SelectLocaleScreenTest.kt"),
    appKotlinSourceFile("test", "ime/keyboard/KeyDataPrivacyTest.kt"),
    appKotlinSourceFile("test", "ime/keyboard/KeyboardMetadataContractTest.kt"),
    appKotlinSourceFile("test", "ime/keyboard/ObservableKeyboardStateTest.kt"),
    appKotlinSourceFile("test", "ime/input/InputFeedbackControllerTest.kt"),
    appKotlinSourceFile("main", "ime/input/InputFeedbackController.kt"),
    appKotlinSourceFile("test", "ime/nlp/BuiltInSuggestionProvidersTest.kt"),
    appKotlinSourceFile("test", "ime/text/composing/ComposerTest.kt"),
    appKotlinSourceFile("test", "ime/theme/FlorisAssetResolverTest.kt"),
    appKotlinSourceFile("test", "ime/window/ImeWindowControllerEditorMoveTest.kt"),
    appKotlinSourceFile("test", "ime/window/ImeWindowControllerEditorResizeTest.kt"),
    appKotlinSourceFile("test", "ime/window/Matchers.kt"),
    appKotlinSourceFile("test", "ime/nlp/plugin/AutocorrectPluginBindingTest.kt"),
    appKotlinSourceFile("test", "ime/nlp/plugin/AutocorrectPluginDiagnosticsTest.kt"),
    appKotlinSourceFile("test", "ime/nlp/plugin/AutocorrectPluginUiFormattingTest.kt"),
    appKotlinSourceFile("test", "ime/nlp/plugin/AutocorrectPluginUiLeaseTest.kt"),
    appKotlinSourceFile("test", "ime/nlp/plugin/AutocorrectRequestLeaseLookupTest.kt"),
    appKotlinSourceFile("test", "lib/devtools/FlogDiagnosticsTest.kt"),
    appKotlinSourceFile("test", "lib/util/UnitUtilsTest.kt"),
    appKotlinSourceFile("test", "ime/nlp/plugin/AutocorrectTracePolicyTest.kt"),
    appKotlinSourceFile("test", "lib/FlorisLocaleTest.kt"),
    file("lib/kotlin/src/test/kotlin/org/florisboard/lib/kotlin/LibraryTest.kt"),
)

val verifyQualitySourceScope by tasks.registering {
    group = "verification"
    val sources = qualityKotlinSources + formattedKotlinSources
    val sourceRoot = rootDir
    val globs = requiredQualitySourceGroups.toList()
    doLast {
        val missing = sources.files.filterNot { it.isFile }
        check(missing.isEmpty()) {
            "Missing quality sources: ${missing.map { it.relativeTo(sourceRoot).path }.sorted().joinToString()}"
        }
        globs.forEach { (name, files) ->
            check(files.files.isNotEmpty()) { "Empty quality source glob: $name" }
        }
    }
}

configure<SpotlessExtension> {
    kotlin {
        /*
         * New pure-core code starts formatted. Existing fork packages remain
         * under Detekt's baseline ratchet and can join this formatter scope
         * after their next deliberate cleanup, without a repository-wide diff.
         */
        target(formattedKotlinSources)
        ktlint(libs.versions.ktlint.get())
            .editorConfigOverride(
                mapOf(
                    "ktlint_code_style" to "intellij_idea",
                    "ktlint_function_naming_ignore_when_annotated_with" to "Composable",
                    "max_line_length" to "120",
                ),
            )
    }
    kotlinGradle {
        target(
            "build.gradle.kts",
            "app/build.gradle.kts",
            "lib/autocorrect-host-core/build.gradle.kts",
        )
        ktlint(libs.versions.ktlint.get())
            .editorConfigOverride(
                mapOf(
                    "ktlint_code_style" to "intellij_idea",
                    "max_line_length" to "120",
                ),
            )
    }
}

detekt {
    source.setFrom(qualityKotlinSources)
    config.setFrom(files("$rootDir/config/quality/detekt.yml"))
    baseline.set(file("$rootDir/config/quality/detekt-baseline.xml"))
    buildUponDefaultConfig.set(true)
    parallel.set(true)
}

tasks.withType<Detekt>().configureEach {
    include("**/*.kt")
    jvmTarget.set("11")
    reports {
        checkstyle.required.set(true)
        html.required.set(true)
        sarif.required.set(true)
        markdown.required.set(false)
    }
}

tasks.withType<DetektCreateBaselineTask>().configureEach {
    include("**/*.kt")
    jvmTarget.set("11")
}

val formatCheck by tasks.registering {
    group = "verification"
    description = "Checks formatting for fork-owned Kotlin and Gradle Kotlin sources."
    dependsOn(tasks.named("spotlessCheck"))
}

val formatApply by tasks.registering {
    group = "formatting"
    description = "Formats fork-owned Kotlin and Gradle Kotlin sources."
    dependsOn(tasks.named("spotlessApply"))
}

val ciUnitTest by tasks.registering {
    group = "verification"
    description = "Runs every JVM and Robolectric unit-test suite."
    dependsOn(
        ":lib:autocorrect-host-core:koverVerify",
        ":lib:autocorrect-host-core:koverXmlReport",
        ":lib:autocorrect-host-core:koverHtmlReport",
    )
}

abstract class RobolectricSdkArguments : CommandLineArgumentProvider {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NAME_ONLY)
    abstract val sdkJars: ConfigurableFileCollection

    @get:Internal
    abstract val mapping: RegularFileProperty

    override fun asArguments() = listOf("-Drobolectric-deps.properties=${mapping.get().asFile.absolutePath}")

    fun writeMapping() {
        val file = mapping.get().asFile
        val properties = Properties()
        for (jar in sdkJars.files) {
            val version = jar.name.removePrefix("android-all-instrumented-").removeSuffix(".jar")
            properties.setProperty("$MODULE:$version", jar.absolutePath)
        }
        file.parentFile.mkdirs()
        file.outputStream().use { properties.store(it, null) }
    }

    companion object {
        const val MODULE = "org.robolectric:android-all-instrumented"
    }
}

configure(listOf(project(":app"), project(":lib:autocorrect-api"))) {
    // Robolectric 4.16.1: each version resolves on its own so Gradle keeps all selected SDKs.
    val sdkFiles = mapOf(
        28 to "9-robolectric-4913185-2-i7",
        34 to "14-robolectric-10818077-i7",
        35 to "15-robolectric-13954326-i7",
        36 to "16-robolectric-13921718-i7",
    ).mapValues { (_, version) ->
        configurations.detachedConfiguration(dependencies.create("${RobolectricSdkArguments.MODULE}:$version"))
            .apply { isTransitive = false }.elements
    }
    val runtimeSdks = if (path == ":app") listOf(28, 34) else listOf(35)
    tasks.withType<Test>().configureEach {
        val arguments = objects.newInstance<RobolectricSdkArguments>()
        arguments.sdkJars.from(runtimeSdks.map(sdkFiles::getValue))
        // The sandbox separately needs the highest SDK supported by this worker's Java.
        arguments.sdkJars.from(
            javaLauncher.flatMap {
                sdkFiles.getValue(if (it.metadata.languageVersion.asInt() >= 21) 36 else 35)
            },
        )
        arguments.mapping.set(layout.buildDirectory.file("tmp/$name/robolectric-deps.properties"))
        // Recreate machine-local paths on execution; only the JAR names and bytes are test inputs.
        localState.register(arguments.mapping)
        jvmArgumentProviders.add(arguments)
        doFirst { arguments.writeMapping() }
    }
}

val ciLint by tasks.registering {
    group = "verification"
    description = "Runs Android lint for every Android module."
}

val privacySourceCheck by tasks.registering {
    group = "verification"
    description = "Checks common production diagnostic privacy hazards."

    val privacySources = fileTree(rootDir) {
        include("**/src/main/**/*.kt")
        exclude("**/build/**")
    }
    inputs.files(privacySources)

    doLast {
        val logStart = Regex(
            """\b(flog(?:Error|Warning|Info|Debug)|Flog\s*\.\s*log|Log\s*\.\s*(?:wtf|[vdiew]))\b""",
        )
        val forbiddenLogImport = Regex(
            """(?m)^\s*import\s+(?:android\.util\.Log(?:\.(?:wtf|[vdiew]|\*)(?:\s+as\s+\w+)?|\s+as\s+\w+)|""" +
                """.*\.lib\.devtools\.(?:Flog(?:\.log)?|flog(?:Error|Warning|Info|Debug))\s+as\s+\w+)\s*$""",
        )
        val identifier = Regex("""\b[A-Za-z_][A-Za-z0-9_]*\b""")
        val safeProjection = Regex(
            """^\s*(?:[A-Za-z_]\w*\.(?:size|length|count\s*(?:\(\s*\)|\{.*}))|""" +
                """[A-Za-z_]\w*(?:::class|\.javaClass)\.simpleName|""" +
                """(?:[A-Za-z_]\w*\.)*(?:id|(?:enabled|(?:is|has|can|should|use|was|were|will)[A-Z]\w*|""" +
                """\w+Enabled)\.get\s*\(\s*\))|""" +
                """[A-Za-z_]\w*\s*[!=]=\s*null|null\s*[!=]=\s*[A-Za-z_]\w*)\s*$""",
            RegexOption.DOT_MATCHES_ALL,
        )
        val unsafeRendering = Regex(
            """\b(?:debugSummarize|stackTraceToString)\s*\(|\.(?:toString\s*\(\s*\)|message\b|localizedMessage\b)""",
        )
        val safeMetadataName = Regex(
            """^(?:(?:is|has|can|did|does|should|was|were|will)_.+|""" +
                """.+_(?:available|class|count|empty|enabled|kind|length|limit|present|size|state|type))$""",
        )
        val consoleOutput = Regex("""(?<![A-Za-z0-9_])(?:print|println)\s*\(""")
        val stackTraceOutput = Regex("""\.printStackTrace\s*\(""")
        val exportRendering = Regex("""\bstackTraceToString\s*\(|\.(?:message|localizedMessage)\b""")
        val throwableRendering = Regex(
            """\.(?:toString\s*\(\s*\)|getMessage\s*\(\s*\)|getLocalizedMessage\s*\(\s*\)|""" +
                """getCause\s*\(\s*\)|getStackTrace\s*\(\s*\)|message\b|localizedMessage\b|""" +
                """cause\b|stackTrace\b|stackTraceToString\s*\()""",
        )
        val errorMessageArgument = Regex("""["']error_message["']\s+to\s+([^,\n)]+)""")
        val appendStart = Regex("""\b(?:append|appendLine)\s*\(""")
        val rawDebugExport = Regex(
            """\b(?:Runtime\s*\.\s*getRuntime\s*\(\s*\)\s*\.\s*exec|ProcessBuilder\s*\()""",
        )
        val rawLogcatCommand = Regex("""(?i)["']logcat["']""")
        val diagnosticExportDeclaration = Regex(
            """\bfun\s+(?:generateDebugLog|generateDebugLogForGithub|generateDiagnosticDump)\s*\(""",
        )
        val backupRestoreScreens = setOf(
            "app/src/main/kotlin/dev/patrickgold/florisboard/app/settings/advanced/BackupScreen.kt",
            "app/src/main/kotlin/dev/patrickgold/florisboard/app/settings/advanced/RestoreScreen.kt",
        )
        val nonCode = Regex(
            "(?s)/\\*.*?\\*/|//[^\\n]*|\"\"\".*?\"\"\"|'(?:\\\\.|[^'\\\\])*'|\"(?:\\\\.|[^\"\\\\])*\"",
        )
        val logMarker = Regex("""^\s*//\s*quality: allow-sensitive-log\s+--\s+\S.*$""")
        val violations = linkedSetOf<String>()

        fun codeMask(source: String) = nonCode.replace(source) { match ->
            match.value.map { if (it == '\n') '\n' else ' ' }.joinToString("")
        }

        fun balancedEnd(code: String, open: Int): Int? {
            val stack = mutableListOf(code[open])
            for (index in open + 1 until code.length) {
                when (code[index]) {
                    '(', '[', '{' -> stack += code[index]

                    ')', ']', '}' -> {
                        val expected = when (code[index]) {
                            ')' -> '('
                            ']' -> '['
                            else -> '{'
                        }
                        if (stack.lastOrNull() == expected) {
                            stack.removeAt(stack.lastIndex)
                            if (stack.isEmpty()) return index
                        }
                    }
                }
            }
            return null
        }

        fun logCalls(source: String): List<Triple<String, Int, String>> {
            val code = codeMask(source)
            return logStart.findAll(code).mapNotNull { match ->
                val name = match.groupValues[1]
                val normalizedName = name.filterNot(Char::isWhitespace)
                val previous = code.take(match.range.first).trimEnd().takeLastWhile {
                    it.isLetterOrDigit() || it == '_'
                }
                if (previous == "fun") return@mapNotNull null
                var cursor = match.range.last + 1
                while (code.getOrNull(cursor)?.isWhitespace() == true) cursor++
                if (code.getOrNull(cursor) == '(') {
                    cursor = (balancedEnd(code, cursor) ?: return@mapNotNull null) + 1
                    while (code.getOrNull(cursor)?.isWhitespace() == true) cursor++
                } else if (!normalizedName.startsWith("flog")) {
                    return@mapNotNull null
                }
                if (normalizedName.startsWith("flog") && code.getOrNull(cursor) == '{') {
                    cursor = (balancedEnd(code, cursor) ?: return@mapNotNull null) + 1
                }
                Triple(normalizedName, match.range.first, source.substring(match.range.first, cursor))
            }.toList()
        }

        fun topLevelArguments(call: String): List<String> {
            val code = codeMask(call)
            val open = code.indexOf('(')
            if (open < 0) return emptyList()
            val close = balancedEnd(code, open) ?: return emptyList()
            val parts = mutableListOf<String>()
            var start = open + 1
            var index = start
            while (index < close) {
                if (code[index] in "([{") {
                    index = (balancedEnd(code, index) ?: close - 1) + 1
                } else if (code[index] == ',') {
                    parts += call.substring(start, index)
                    start = ++index
                } else {
                    index++
                }
            }
            if (start < close) parts += call.substring(start, close)
            return parts
        }

        fun argumentsAt(source: String, start: Int): List<String> {
            val tail = source.substring(start)
            val code = codeMask(tail)
            val open = code.indexOf('(')
            val close = open.takeIf { it >= 0 }?.let { balancedEnd(code, it) } ?: return emptyList()
            return topLevelArguments(tail.substring(0, close + 1))
        }

        fun templateExpressions(payload: String): List<String> = buildList {
            var cursor = 0
            while (cursor < payload.length) {
                val dollar = payload.indexOf('$', cursor)
                if (dollar < 0 || dollar + 1 >= payload.length) break
                if (payload[dollar + 1] == '{') {
                    val tail = payload.substring(dollar + 1)
                    val close = balancedEnd(codeMask(tail), 0) ?: break
                    val expression = tail.substring(1, close)
                    add(expression)
                    addAll(templateExpressions(expression))
                    cursor = dollar + close + 2
                } else {
                    val match = identifier.find(payload, dollar + 1)
                    if (match?.range?.first == dollar + 1) {
                        add(match.value)
                        cursor = match.range.last + 1
                    } else {
                        cursor = dollar + 1
                    }
                }
            }
        }

        fun nameParts(name: String) = Regex("""[A-Z]+(?=[A-Z][a-z]|\b)|[A-Z]?[a-z]+|\d+""")
            .findAll(name.replace('_', ' '))
            .map { it.value.lowercase() }
            .toList()

        fun isUnsafeName(name: String): Boolean {
            val parts = nameParts(name)
            val normalized = parts.joinToString("")
            if (Regex(
                    """^(?:activeimeids|actionid|actionlabel|contentmimetypes|dx|dy|editorinfo|fieldid|""" +
                        """contentmimetype|defaultimeid|eventx|eventy|failure|fieldname|imeoptions|info|""" +
                        """initialcapsmode|initialselend|initialselstart|inputtype|selectionend|selectionstart|""" +
                        """newselend|newselstart|oldselend|oldselstart|packagename|privateimeoptions|selectedimeid|x|y)$""",
                ).matches(normalized)
            ) {
                return true
            }
            if (safeMetadataName.matches(parts.joinToString("_"))) {
                return false
            }
            val payloadPart = Regex(
                """^(?:bundle|candidates?|clip|clipboard|composing|composition|coordinates?|coords|""" +
                    """dictionary|editor|extras|message|motion|path|payload|pointer|position|raw|suggestions?|""" +
                    """text|touch|uri|velocity|word)$""",
            )
            val throwable = normalized in setOf("e", "err", "error", "exception", "failure", "it", "t", "throwable") ||
                parts.lastOrNull() in setOf("cause", "error", "exception", "failure", "throwable")
            return throwable || parts.any { payloadPart.matches(it) } ||
                normalized in setOf("keydata", "listraw", "primaryclip", "textinfo")
        }

        fun isUnsafePayload(payload: String): Boolean {
            fun unsafe(code: String) = unsafeRendering.containsMatchIn(code) ||
                (!safeProjection.matches(code) && identifier.findAll(code).any { isUnsafeName(it.value) })
            return unsafe(codeMask(payload)) || templateExpressions(payload).any(::unsafe)
        }

        fun isUnsafeLog(name: String, call: String): Boolean {
            val arguments = topLevelArguments(call)
            if (name == "Flog.log") return true
            if (name.startsWith("Log.")) {
                return arguments.size >= 3 || arguments.getOrNull(1)?.let(::isUnsafePayload) == true
            }
            val code = codeMask(call)
            val blockStart = code.indexOf('{')
            val payloads = buildList {
                if (blockStart >= 0) {
                    val end = balancedEnd(code, blockStart)
                    if (end != null) add(call.substring(blockStart + 1, end))
                }
                arguments.getOrNull(1)?.let(::add)
                arguments.firstOrNull { it.trimStart().startsWith("block") }
                    ?.substringAfter('=', "")
                    ?.let(::add)
            }
            return payloads.any(::isUnsafePayload)
        }

        fun previousLineMatches(source: String, offset: Int, marker: Regex): Boolean {
            val lineStart = source.lastIndexOf('\n', offset - 1).let { if (it < 0) 0 else it + 1 }
            if (lineStart == 0) return false
            val previousEnd = lineStart - 1
            val previousStart = source.lastIndexOf('\n', previousEnd - 1).let { if (it < 0) 0 else it + 1 }
            return marker.matches(source.substring(previousStart, previousEnd))
        }

        val unsafeExamples = listOf(
            """flogDebug { "safe=${'$'}candidateCount raw=${'$'}{currentWordText.trim()} message=${'$'}message editor=${'$'}{editorInfo.inputType}" }""",
            """flogDebug { text }""",
            """Log.d(TAG, message)""",
            """flogDebug { "clip=${'$'}clipboardItem bundle=${'$'}rawBundle pointer=${'$'}pointerPosition x=${'$'}x" }""",
            """flogDebug { "length=${'$'}{word.take(3).length}" }""",
            """flogError { error }""",
            """flogError { "${'$'}error" }""",
            """flogError { "${'$'}{error}" }""",
        )
        check(unsafeExamples.all { logCalls(it).single().let { call -> isUnsafeLog(call.first, call.third) } })
        listOf("v", "d", "i", "w", "e", "wtf").forEach {
            val call = logCalls("""Log.$it(TAG, nested("message", value()), error)""").single()
            check(isUnsafeLog(call.first, call.third))
        }
        val safeExamples = listOf(
            """flogDebug { "count=${'$'}candidateCount size=${'$'}{suggestions.size} total=${'$'}{candidates.count()} length=${'$'}{word.length}" }""",
            """flogDebug { "kind=${'$'}{candidate::class.simpleName} failed=${'$'}{error.javaClass.simpleName}" }""",
            """flogDebug { "hasInfo=${'$'}{editorInfo != null} id=${'$'}requestId" }""",
        )
        check(safeExamples.all { logCalls(it).single().let { call -> !isUnsafeLog(call.first, call.third) } })
        val validMarker = "// quality: allow-sensitive-log -- reviewed enum-only value\nflogDebug { text }"
        val invalidMarker = "// quality: allow-sensitive-log -- \nflogDebug { text }"
        val rawErrorMessage = errorMessageArgument.find(""""error_message" to error,""")!!.groupValues[1]
        val interpolatedErrorMessages = listOf(
            """"error_message" to "${'$'}error",""",
            """"error_message" to "${'$'}{error}",""",
        ).map { errorMessageArgument.find(it)!!.groupValues[1] }
        val safeErrorMessage =
            errorMessageArgument.find(""""error_message" to error.javaClass.simpleName,""")!!.groupValues[1]
        check(
            consoleOutput.containsMatchIn("""println("raw")""") &&
                stackTraceOutput.containsMatchIn("error.printStackTrace()") &&
                exportRendering.containsMatchIn("error.localizedMessage") &&
                listOf(
                    "error.toString()",
                    "error.getMessage()",
                    "error.getLocalizedMessage()",
                    "error.getCause()",
                    "error.getStackTrace()",
                    "error.message",
                    "error.localizedMessage",
                    "error.cause",
                    "error.stackTrace",
                    "error.stackTraceToString()",
                ).all(throwableRendering::containsMatchIn) &&
                !throwableRendering.containsMatchIn("error.javaClass.simpleName") &&
                isUnsafePayload(rawErrorMessage) &&
                interpolatedErrorMessages.all(::isUnsafePayload) &&
                !isUnsafePayload(safeErrorMessage) &&
                previousLineMatches(validMarker, validMarker.indexOf("flog"), logMarker) &&
                !previousLineMatches(invalidMarker, invalidMarker.indexOf("flog"), logMarker) &&
                !logMarker.matches("val bypass = 1 // quality: allow-sensitive-log -- reason") &&
                isUnsafeLog("Log.d", logCalls("Log\n . \n d(TAG, text)").single().third) &&
                isUnsafeLog("Flog.log", logCalls("""Flog . log(LEVEL, "redacted")""").single().third) &&
                isUnsafePayload(argumentsAt("appendLine(nested(prefix(), failure))", 0).single()) &&
                !isUnsafePayload(argumentsAt("append(error.javaClass.simpleName)", 0).single()) &&
                rawDebugExport.containsMatchIn(codeMask("""Runtime.getRuntime().exec("logcat")""")) &&
                rawLogcatCommand.containsMatchIn("""arrayOf("logcat")""") &&
                diagnosticExportDeclaration.containsMatchIn(
                    "fun generateDiagnosticDump() = buildString { appendLine() }",
                ),
        )
        check(
            listOf(
                "import android.util.Log.d",
                "import android.util.Log.d as debugLog",
                "import android.util.Log.*",
                "import android.util.Log as AndroidLog",
                "import dev.patrickgold.florisboard.lib.devtools.Flog as PrivateLog",
                "import dev.patrickgold.florisboard.lib.devtools.Flog.log as privateLog",
                "import dev.patrickgold.florisboard.lib.devtools.flogDebug as privateLog",
            ).all(forbiddenLogImport::matches),
        )
        privacySources.files.sorted().forEach { source ->
            val contents = source.readText()
            val path = source.relativeTo(rootDir).invariantSeparatorsPath
            val code = codeMask(contents)
            forbiddenLogImport.findAll(code).forEach {
                violations += "$path:${contents.take(it.range.first).count { char -> char == '\n' } + 1}"
            }
            logCalls(contents).forEach { (name, offset, call) ->
                if (!previousLineMatches(contents, offset, logMarker) && isUnsafeLog(name, call)) {
                    violations += "$path:${contents.take(offset).count { it == '\n' } + 1}"
                }
            }
            stackTraceOutput.findAll(code).forEach {
                violations += "$path:${contents.take(it.range.first).count { char -> char == '\n' } + 1}"
            }
            consoleOutput.findAll(code).forEach {
                violations += "$path:${contents.take(it.range.first).count { char -> char == '\n' } + 1}"
            }
            if (diagnosticExportDeclaration.containsMatchIn(code)) {
                appendStart.findAll(code).forEach {
                    val firstArgument = argumentsAt(contents, it.range.first).firstOrNull()
                    if (firstArgument?.let(::isUnsafePayload) == true) {
                        violations += "$path:${contents.take(it.range.first).count { char -> char == '\n' } + 1}"
                    }
                }
                exportRendering.findAll(code).forEach {
                    violations += "$path:${contents.take(it.range.first).count { char -> char == '\n' } + 1}"
                }
                templateExpressions(contents).filter { expression ->
                    !safeProjection.matches(expression) &&
                        identifier.findAll(expression).any { isUnsafeName(it.value) }
                }.forEach { violations += "$path:export" }
            }
            if (path in backupRestoreScreens) {
                throwableRendering.findAll(code).forEach {
                    violations += "$path:${contents.take(it.range.first).count { char -> char == '\n' } + 1}"
                }
                errorMessageArgument.findAll(contents).forEach {
                    if (isUnsafePayload(it.groupValues[1])) {
                        violations += "$path:${contents.take(it.range.first).count { char -> char == '\n' } + 1}"
                    }
                }
            }
            if (path.contains("/devtools/") &&
                (rawDebugExport.containsMatchIn(code) || rawLogcatCommand.containsMatchIn(contents))
            ) {
                violations += "$path:raw-debug-export"
            }
        }

        if (violations.isNotEmpty()) {
            throw GradleException(
                "Sensitive data must not be written to production diagnostics:\n" +
                    violations.sorted().joinToString(separator = "\n", postfix = "\n") { "  $it" } +
                    "Log only redacted counts, booleans, closed state/type names, opaque IDs, or duration " +
                    "buckets. See config/quality/README.md for the narrow exception marker.",
            )
        }
    }
}

val documentationCheck by tasks.registering {
    group = "verification"
    description = "Checks that local links in canonical Markdown documentation resolve."

    val documentationFiles = files(
        fileTree(rootDir) {
            include("*.md")
        },
        fileTree("$rootDir/docs") {
            include("**/*.md")
        },
    )
    inputs.files(documentationFiles)

    doLast {
        val inlineLink = Regex(
            """!?\[[^]\n]*]\(\s*(?:<([^>\n]+)>|([^\s)\n]+))""",
        )
        val referenceLink = Regex(
            """^\s*\[[^]\n]+]:\s*(?:<([^>\n]+)>|(\S+))""",
        )
        val inlineCode = Regex("""`[^`\n]*`""")
        val uriScheme = Regex("""^[A-Za-z][A-Za-z0-9+.-]*:""")
        val failures = mutableListOf<String>()

        documentationFiles.files.sorted().forEach { markdown ->
            var activeFence: String? = null
            markdown.readLines().forEachIndexed { index, rawLine ->
                val trimmed = rawLine.trimStart()
                val fenceMarker = when {
                    trimmed.startsWith("```") -> "```"
                    trimmed.startsWith("~~~") -> "~~~"
                    else -> null
                }
                if (fenceMarker != null) {
                    activeFence =
                        if (activeFence == null) {
                            fenceMarker
                        } else if (activeFence == fenceMarker) {
                            null
                        } else {
                            activeFence
                        }
                    return@forEachIndexed
                }
                if (activeFence != null) {
                    return@forEachIndexed
                }

                val line = rawLine.replace(inlineCode, "")
                val rawTargets = buildList {
                    inlineLink.findAll(line).forEach { match ->
                        add(match.groupValues[1].ifBlank { match.groupValues[2] })
                    }
                    referenceLink.find(line)?.let { match ->
                        add(match.groupValues[1].ifBlank { match.groupValues[2] })
                    }
                }

                rawTargets.forEach { rawTarget ->
                    val target = rawTarget.trim()
                    if (
                        target.isEmpty() ||
                        target.startsWith("#") ||
                        target.startsWith("//") ||
                        uriScheme.containsMatchIn(target)
                    ) {
                        return@forEach
                    }

                    val pathOnly = target.substringBefore('#').substringBefore('?')
                    if (pathOnly.isEmpty()) {
                        return@forEach
                    }
                    val decodedPath = java.net.URLDecoder.decode(
                        pathOnly.replace("+", "%2B"),
                        java.nio.charset.StandardCharsets.UTF_8,
                    )
                    val resolved = if (decodedPath.startsWith("/")) {
                        rootDir.toPath().resolve(decodedPath.removePrefix("/"))
                    } else {
                        markdown.parentFile.toPath().resolve(decodedPath)
                    }.normalize()

                    if (!resolved.startsWith(rootDir.toPath()) || !resolved.toFile().exists()) {
                        failures += "${markdown.relativeTo(rootDir)}:${index + 1} -> $target"
                    }
                }
            }
        }

        if (failures.isNotEmpty()) {
            throw GradleException(
                buildString {
                    appendLine("Broken local Markdown links:")
                    failures.distinct().sorted().forEach { appendLine("  $it") }
                },
            )
        }
    }
}

val ciStaticAnalysis by tasks.registering {
    group = "verification"
    description = "Runs formatting, Detekt, lint, documentation, privacy, and schema checks."
    dependsOn(
        verifyQualitySourceScope,
        formatCheck,
        tasks.named("detekt"),
        ciLint,
        documentationCheck,
        privacySourceCheck,
        ":lib:snygg:verifySnyggJsonSchema",
    )
}

val testPackagedPrivacyPolicy by tasks.registering(Exec::class) {
    group = "verification"
    description = "Tests the APK privacy check with safe and unsafe manifest fixtures."
    inputs.files(
        "config/quality/verify-packaged-privacy.sh",
        "config/quality/test-verify-packaged-privacy.sh",
    )
    commandLine("bash", file("config/quality/test-verify-packaged-privacy.sh").absolutePath)
}

val verifyPackagedPrivacy by tasks.registering(Exec::class) {
    group = "verification"
    description = "Checks the minified beta APK for forbidden package capabilities."
    dependsOn(":app:assembleBeta", testPackagedPrivacyPolicy)

    val apk = layout.projectDirectory.file("app/build/outputs/apk/beta/app-beta-unsigned.apk")
    val policy = layout.projectDirectory.file("config/quality/verify-packaged-privacy.sh")
    inputs.file(apk)
    inputs.file(policy)

    doFirst {
        val sdkDir = providers.environmentVariable("ANDROID_HOME")
            .orElse(providers.environmentVariable("ANDROID_SDK_ROOT"))
            .orNull
            ?: file("local.properties").takeIf { it.isFile }?.inputStream()?.use { input ->
                Properties().apply { load(input) }.getProperty("sdk.dir")
            }
            ?: throw GradleException("Set ANDROID_HOME or sdk.dir in local.properties to inspect the beta APK.")
        val aapt = file("$sdkDir/build-tools/${tools.versions.buildTools.get()}/aapt")
        commandLine("bash", policy.asFile.absolutePath, apk.asFile.absolutePath, aapt.absolutePath)
    }
}

val testBaselineProfileVerifier by tasks.registering(Exec::class) {
    group = "verification"
    description = "Tests baseline profile verification with synthetic APK inputs."
    inputs.files(
        "config/quality/verify-baseline-profile.py",
        "config/quality/test-verify-baseline-profile.py",
    )
    commandLine("python3", "-B", file("config/quality/test-verify-baseline-profile.py").absolutePath)
}

val verifyBaselineProfile by tasks.registering(Exec::class) {
    group = "verification"
    description = "Checks literal APK rules and reviewed wildcard coverage in AGP's pre-R8 expansion."
    dependsOn(":app:assembleProfile", ":app:assembleBeta", testBaselineProfileVerifier)

    val profileApk = layout.projectDirectory.file("app/build/outputs/apk/profile/app-profile.apk")
    val betaApk = layout.projectDirectory.file("app/build/outputs/apk/beta/app-beta-unsigned.apk")
    val checker = layout.projectDirectory.file("config/quality/verify-baseline-profile.py")
    inputs.files(profileApk, betaApk, checker)
    commandLine(
        "python3",
        checker.asFile.absolutePath,
        "--profile-apk",
        profileApk.asFile.absolutePath,
        "--apk",
        betaApk.asFile.absolutePath,
    )
}

val ciPackage by tasks.registering {
    group = "verification"
    description = "Builds artifacts and checks the beta APK's privacy invariants."
    dependsOn(
        ":app:assembleDebug",
        ":app:assembleBeta",
        ":app:assembleProfile",
        ":benchmark:assembleBenchmark",
        ":benchmark:assembleProfile",
        ":lib:autocorrect-api:checkAutocorrectApi",
        verifyPackagedPrivacy,
        verifyBaselineProfile,
    )
}

tasks.register("qualityGate") {
    group = "verification"
    description = "Runs the complete local merge-safety gate."
    dependsOn(ciUnitTest, ciStaticAnalysis, ciPackage)
}

/*
 * Task discovery happens after every subproject has been evaluated. This keeps
 * the gate current when another Android or pure Kotlin module is added.
 */
gradle.projectsEvaluated {
    val appTasks = project(":app").tasks
    val profileSource = appTasks.named("generateBaselineProfile")
    val profile = profileSource.map { it.outputs.files.singleFile.resolve("baseline-prof.txt") }
    val profileExpansion = appTasks.named<ExpandArtProfileWildcardsTask>("expandBetaArtProfileWildcards")
    val expandedProfile = profileExpansion.flatMap { it.expandedArtProfile }
    verifyBaselineProfile.configure {
        dependsOn(profileSource, profileExpansion)
        inputs.files(profile, expandedProfile)
        doFirst {
            args("--profile", profile.get().absolutePath)
            args("--expanded-profile", expandedProfile.get().asFile.absolutePath)
        }
    }
    for ((gate, candidates) in listOf(
        ciUnitTest to listOf("testDebugUnitTest", "test"),
        ciLint to listOf("lintDebug"),
    )) {
        gate.configure {
            val selected = subprojects.mapNotNull { project ->
                candidates.firstOrNull(project.tasks.names::contains)?.let { project.tasks.named(it) }
            }
            dependsOn(selected)
        }
    }
}
