/*
 * Copyright (C) 2022-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

import com.android.build.api.dsl.ApplicationExtension
import groovy.json.JsonGenerator
import groovy.json.JsonOutput
import groovy.json.JsonSlurper
import org.gradle.api.DefaultTask
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.CacheableTask
import org.gradle.api.tasks.InputDirectory
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction
import org.gradle.api.tasks.testing.logging.TestLogEvent
import java.io.IOException
import java.nio.charset.CharacterCodingException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.BasicFileAttributes
import java.text.Normalizer
import java.util.Locale

plugins {
    alias(libs.plugins.agp.application)
    alias(libs.plugins.kotlin.plugin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.mikepenz.aboutlibraries)
}

abstract class GeneratedAssetsTask : DefaultTask() {
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty
}

@CacheableTask
abstract class GenerateBaselineProfile : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val sourceFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val profile = CompactArtProfile.expand(GeneratedAssetSafety.readSource(sourceFile.get().asFile, "ART profile"))
        val output = GeneratedAssetSafety.clearOutputRoot(outputDirectory.get().asFile, "ART profile")
        GeneratedAssetSafety.writeWithCleanup(output) {
            check(output.mkdirs()) { "Unable to create generated ART profile directory" }
            output.resolve("baseline-prof.txt").writeText(profile, Charsets.UTF_8)
        }
    }
}

private object CompactArtProfile {
    private const val CLASS_NAME = "[A-Za-z0-9_$-]+"
    private const val METHOD_FLAGS = "((?=[HSP])H?S?P?)"
    private val ownerPrefix = Regex("""L[A-Za-z0-9_/$-]+[$][$]ExternalSyntheticLambda""")
    private val suffix = Regex("0|[1-9][0-9]*")
    private val fieldType = """\[*(?:[ZBCSIJFD]|L[A-Za-z0-9_/$-]+;)"""
    private val literalSignature = """(?:[A-Za-z0-9_$-]+|<init>|<clinit>)\((?:$fieldType)*\)(?:V|$fieldType)"""
    private val firstSignature = """($literalSignature|(?:\*\*|<init>)\(\*\*\)\*\*)"""
    private val indentedMethod = Regex("  $METHOD_FLAGS ($literalSignature)")
    private val classDirective = Regex("""@class (L(?:$CLASS_NAME/)*$CLASS_NAME;) $METHOD_FLAGS $firstSignature""")

    fun expand(source: String): String = buildString {
        check(source.endsWith('\n') && '\r' !in source) { "ART profile needs LF-terminated lines" }
        val lines = source.removeSuffix("\n").lineSequence().iterator()
        var classOwner: String? = null
        for (line in lines) {
            if (line.startsWith(' ') || line.startsWith('\t')) {
                val owner = checkNotNull(classOwner) { "Misplaced ART profile method" }
                val (flags, signature) = indentedMethod.matchEntire(line)?.destructured
                    ?: error("ART class methods need two-space indentation and literal method rules")
                appendLine("$flags$owner->$signature")
                continue
            }
            classOwner = null
            if (line.startsWith("@class ")) {
                val (owner, flags, signature) = classDirective.matchEntire(line)?.destructured
                    ?: error("ART class directive needs an exact class, method flags, and a supported first method")
                check('*' !in signature || '-' !in owner) { "ART class wildcard needs a native wildcard owner" }
                classOwner = owner
                appendLine(owner)
                appendLine("$flags$owner->$signature")
                continue
            }
            if (!line.startsWith("@lambdas ")) {
                check(!line.startsWith('@')) { "Misplaced ART profile directive" }
                appendLine(line)
                continue
            }
            val prefix = line.removePrefix("@lambdas ")
            check(ownerPrefix.matches(prefix)) { "Invalid synthetic class prefix" }
            val ids = linkedSetOf<String>()
            var row = lines.nextProfileLine()
            while (row.startsWith("  ids ")) {
                for (id in row.removePrefix("  ids ").split(',')) {
                    check(suffix.matches(id) && ids.add(id)) { "Invalid or duplicate synthetic class suffix" }
                }
                row = lines.nextProfileLine()
            }
            check(ids.size >= 2 && row == "  class") { "Synthetic profile block needs suffixes and a class rule" }
            val methods = buildList {
                row = lines.nextProfileLine()
                while (row != "@end") {
                    val (flags, signature) = indentedMethod.matchEntire(row)?.destructured
                        ?: error("Synthetic profile block needs literal method rules")
                    add(flags to signature)
                    row = lines.nextProfileLine()
                }
            }
            check(methods.isNotEmpty()) { "Synthetic profile block needs at least one method" }
            for (id in ids) {
                val owner = "$prefix$id;"
                appendLine(owner)
                for ((flags, signature) in methods) appendLine("$flags$owner->$signature")
            }
        }
    }

    private fun Iterator<String>.nextProfileLine(): String {
        check(hasNext()) { "Unterminated synthetic profile block" }
        return next()
    }
}

@CacheableTask
abstract class GenerateProjectLicenseAsset : GeneratedAssetsTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val licenseFile: RegularFileProperty

    @TaskAction
    fun generate() {
        val target = outputDirectory.file("license/project_license.txt").get().asFile.toPath()
        Files.createDirectories(target.parent)
        Files.copy(licenseFile.get().asFile.toPath(), target, StandardCopyOption.REPLACE_EXISTING)
    }
}

@CacheableTask
abstract class GenerateBuiltInThemeAssets : GeneratedAssetsTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val baseStylesheet: RegularFileProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val overlaysDirectory: DirectoryProperty

    @TaskAction
    fun generate() {
        val targetRoot = GeneratedAssetSafety.clearTarget(outputDirectory.get().asFile, "ime/theme", "theme")
        val base = readObject(baseStylesheet.get().asFile)
        val overlays = overlaysDirectory.get().asFile
        val parsedOverlays = mutableMapOf<String, Map<String, Any?>>()
        fun readOverlay(layer: String) = parsedOverlays.getOrPut(layer) { readObject(overlays.resolve("$layer.json")) }

        for (materialYou in listOf(false, true)) {
            val extensionId = if (materialYou) "org.florisboard.themes.my" else "org.florisboard.themes"
            val variants = Tone.entries.flatMap { tone ->
                listOf(variant(tone, materialYou, borderless = false), variant(tone, materialYou, borderless = true))
            }
            val target = targetRoot.resolve(extensionId)
            val stylesheets = target.resolve("stylesheets")
            check(stylesheets.mkdirs()) { "Unable to create generated theme directory" }
            target.resolve("extension.json").writeText(renderManifest(extensionId, materialYou, variants))
            // Classic Day has no overlays: the base stylesheet is already in the static assets.
            for (variant in variants.filter { it.layers.isNotEmpty() }) {
                writeStylesheet(base, ::readOverlay, stylesheets.resolve("${variant.id}.json"), variant.layers)
            }
        }
    }

    private enum class Tone(val id: String, val label: String, val author: String, val layers: List<String>) {
        DAY("day", "Day", "patrickgold", emptyList()),
        NIGHT("night", "Night", "patrickgold", listOf("night")),
        PURE_NIGHT("pure_night", "Pure Night", "serebit", listOf("night", "pure-night")),
    }

    private data class Variant(
        val id: String,
        val label: String,
        val author: String,
        val isNight: Boolean,
        val layers: List<String>,
    )

    private fun variant(tone: Tone, materialYou: Boolean, borderless: Boolean): Variant {
        val familyId = if (materialYou) "_my" else ""
        val borderId = if (borderless) "_borderless" else ""
        val labelSuffix = when {
            materialYou && borderless -> " Borderless (Material You)"
            materialYou -> " (Material You)"
            borderless -> " (Borderless)"
            else -> ""
        }
        val toneLayers = if (materialYou) {
            listOf("material-you/day") + tone.layers.map { "material-you/$it" }
        } else {
            tone.layers
        }
        val borderLayers = when {
            !borderless -> emptyList()
            materialYou -> listOf("borderless", "material-you/borderless")
            tone == Tone.DAY -> listOf("borderless", "static-borderless", "day-borderless")
            else -> listOf("borderless", "static-borderless")
        }
        return Variant(
            id = "floris_${tone.id}$familyId$borderId",
            label = "Floris ${tone.label}$labelSuffix",
            author = if (materialYou) "lm41" else tone.author,
            isNight = tone != Tone.DAY,
            layers = toneLayers + borderLayers,
        )
    }

    private fun renderManifest(extensionId: String, materialYou: Boolean, variants: List<Variant>): String {
        val title = "FlorisBoard default themes" + if (materialYou) " (Material You)" else ""
        val edition = if (materialYou) "Material You " else ""
        val description = "Default ${edition}themes (both day and night) for the keyboard UI"
        val themes = variants.joinToString(",\n") { variant ->
            """
            |    {
            |      "id": ${JsonOutput.toJson(variant.id)},
            |      "label": ${JsonOutput.toJson(variant.label)},
            |      "authors": [ ${JsonOutput.toJson(variant.author)} ],
            |      "isNight": ${variant.isNight}
            |    }
            """.trimMargin()
        }
        return """
            |{
            |  "${'$'}": "ime.extension.theme",
            |  "meta": {
            |    "id": ${JsonOutput.toJson(extensionId)},
            |    "version": "0.2.0",
            |    "title": ${JsonOutput.toJson(title)},
            |    "description": ${JsonOutput.toJson(description)},
            |    "maintainers": [ "patrickgold <patrick@patrickgold.dev>", "lm41 <lm41@lm41.xyz>" ],
            |    "license": "apache-2.0"
            |  },
            |  "themes": [
            |$themes
            |  ]
            |}
        """.trimMargin() + "\n"
    }

    private fun writeStylesheet(
        base: Map<String, Any?>,
        readOverlay: (String) -> Map<String, Any?>,
        target: File,
        layers: List<String>,
    ) {
        val result = base.toMutableMap()
        for (layer in layers) {
            for ((rule, value) in readOverlay(layer)) {
                result[rule] = if (rule == "@defines") {
                    readObject(result[rule], "base @defines") + readObject(value, "$layer @defines")
                } else {
                    // A selector overlay replaces the rule, including properties it removes.
                    value
                }
            }
        }
        target.writeText(JsonOutput.prettyPrint(JsonOutput.toJson(result)) + "\n")
    }

    private fun readObject(file: File) = readObject(JsonSlurper().parse(file), file.name)

    private fun readObject(value: Any?, label: String): Map<String, Any?> {
        val entries = value as? Map<*, *> ?: error("$label must be a JSON object")
        return entries.mapKeys { (key, _) -> key as? String ?: error("$label has a non-string key") }
    }
}

@CacheableTask
abstract class GenerateNumericRowAssets : GeneratedAssetsTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val popupGlyphsFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val zeroDigitsFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val westernShiftedKeysFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val explicitRowsFile: RegularFileProperty

    @TaskAction
    fun generate() {
        val target = GeneratedAssetSafety.clearTarget(
            outputDirectory.get().asFile,
            "${BundledNumericRows.ASSET_PATH}/layouts/numericRow",
            "numeric row",
        )
        val rows = BundledNumericRows.generate(
            readSource(zeroDigitsFile),
            readSource(popupGlyphsFile),
            readSource(westernShiftedKeysFile),
            readSource(explicitRowsFile),
        )
        GeneratedAssetSafety.writeWithCleanup(target) {
            check(target.mkdirs()) { "Unable to create generated numeric row directory" }
            rows.forEach { (name, layout) ->
                target.resolve("$name.json").writeText(JsonOutput.toJson(layout) + "\n", Charsets.UTF_8)
            }
        }
    }

    private fun readSource(input: RegularFileProperty): Any? =
        JsonSlurper().parseText(GeneratedAssetSafety.readSource(input.get().asFile, "Numeric row"))
}

private object BundledNumericRows {
    const val ASSET_PATH = "ime/keyboard/org.florisboard.layouts"

    fun generate(digitSource: Any?, popupSource: Any?, shiftedSource: Any?, explicitSource: Any?) = buildMap {
        val families = digitSource as? Map<*, *> ?: error("Numeric row digits need family objects")
        val glyphs = popupSource as? Map<*, *> ?: error("Numeric row popups need family arrays")
        val shifted = shiftedSource as? List<*> ?: error("Western shifted keys must be an array")
        check(shifted.size == 10 && shifted.all { it is Map<*, *> }) { "Expected ten Western shifted keys" }
        check(families.isNotEmpty() && families.keys == glyphs.keys) { "Numeric popup and digit families must match" }

        val validName = Regex("[a-z_][a-z0-9_]*")
        fun availableName(value: Any?): String {
            val name = value as? String ?: error("Numeric row name must be a string")
            check(name.matches(validName) && name !in this) { "Invalid or duplicate numeric row name" }
            return name
        }

        for ((family, value) in families) {
            val zeroDigits = value as? Map<*, *> ?: error("Numeric row family must contain named digit sets")
            val popupGlyphs = glyphs[family] as? List<*> ?: error("Numeric row family must contain popups")
            check(popupGlyphs.size == 10) { "Numeric row family needs ten popups" }
            val popups = popupGlyphs.map(::numericPopup)
            for ((nameValue, zeroValue) in zeroDigits) {
                val name = availableName(nameValue)
                val zero = zeroValue as? Int ?: error("Numeric row needs a zero-digit code point")
                check(zero in 0..Character.MAX_CODE_POINT - 9 && (0..9).all { Character.digit(zero + it, 10) == it }) {
                    "Numeric row needs a contiguous set of decimal digits"
                }
                val row = popups.mapIndexed { index, popup ->
                    val key = numericKey(zero + (index + 1) % 10, popup)
                    if (name == "western_arabic") {
                        mapOf("\$" to "shift_state_selector", "shiftedManual" to shifted[index], "default" to key)
                    } else {
                        key
                    }
                }
                put(name, listOf(row))
            }
        }
        check("western_arabic" in this) { "Missing Western Arabic numeric row for the shifted keys" }

        val explicit = explicitSource as? Map<*, *> ?: error("Explicit numeric rows must be an object")
        check(explicit.isNotEmpty()) { "Expected explicit numeric rows" }
        for ((nameValue, value) in explicit) {
            val name = availableName(nameValue)
            check(value is List<*> && value.isNotEmpty()) { "Explicit numeric row $name needs keys" }
            put(name, listOf(value.map(::explicitNumericKey)))
        }
    }

    private fun explicitNumericKey(value: Any?): Map<*, *> {
        val row = value as? Map<*, *> ?: error("Explicit numeric key must be an object")
        if (row.keys == setOf("literal")) {
            val key = row["literal"] as? Map<*, *> ?: error("Literal numeric key must be an object")
            check(
                key.keys == setOf("code", "label", "type", "popup") &&
                    key["code"] is Int && key["label"] is String &&
                    key["type"] == "numeric" && key["popup"] is Map<*, *>,
            ) { "Literal numeric key needs code, label, numeric type, and a popup" }
            return key
        }
        check("key" in row && row.keys.all { it in setOf("key", "main", "alternatives", "shifted") }) {
            "Explicit numeric key has missing or unknown fields"
        }
        val popup = buildMap {
            if ("main" in row) put("main", numericGlyph(glyphCode(row["main"])))
            if ("alternatives" in row) {
                val codes = glyphCodes(row["alternatives"])
                check(codes.isNotEmpty()) { "Numeric alternatives must not be empty" }
                put("relevant", codes.map(::numericGlyph))
            }
        }
        check(popup.isNotEmpty()) { "Explicit numeric key needs a popup" }
        val key = numericKey(glyphCode(row["key"]), popup)
        if ("shifted" !in row) return key
        return buildMap {
            put("\$", "shift_state_selector")
            row["shifted"]?.let { put("shiftedManual", numericKey(glyphCode(it), popup)) }
            put("default", key)
        }
    }

    private fun numericKey(code: Int, popup: Map<String, Any>) =
        numericGlyph(code) + mapOf("type" to "numeric", "popup" to popup)

    private fun numericGlyph(code: Int) = mapOf("code" to code, "label" to String(Character.toChars(code)))

    private fun numericPopup(value: Any?): Map<String, Any> {
        val entry = value as? List<*> ?: error("Numeric popup needs a main glyph and ordered alternatives")
        check(entry.size == 2) { "Invalid numeric popup glyphs" }
        val main = numericGlyph(glyphCode(entry[0]))
        return mapOf("main" to main, "relevant" to glyphCodes(entry[1]).map(::numericGlyph))
    }

    private fun glyphCode(value: Any?): Int = glyphCodes(value).singleOrNull() ?: error("Numeric key needs one glyph")

    private fun glyphCodes(value: Any?): IntArray {
        val glyphs = value as? String ?: error("Numeric glyphs must be a string")
        return glyphs.codePoints().toArray().also { codes ->
            check(codes.none { it in 0xD800..0xDFFF }) { "Invalid Unicode numeric glyph" }
        }
    }
}

private class GeneratedAssetSafety {
    companion object {
        fun removeTreeNoFollow(root: Path) {
            if (!Files.exists(root, LinkOption.NOFOLLOW_LINKS)) return
            Files.walkFileTree(
                root,
                object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        Files.delete(file)
                        return FileVisitResult.CONTINUE
                    }

                    override fun postVisitDirectory(dir: Path, failure: IOException?): FileVisitResult {
                        if (failure != null) throw failure
                        Files.delete(dir)
                        return FileVisitResult.CONTINUE
                    }
                },
            )
        }

        fun writeWithCleanup(target: File, write: () -> Unit) = writeWithCleanup(listOf(target), write)

        fun writeWithCleanup(targets: Collection<File>, write: () -> Unit) {
            try {
                write()
            } catch (cause: Exception) {
                for (target in targets) {
                    try {
                        removeTreeNoFollow(target.toPath())
                    } catch (cleanupFailure: Exception) {
                        cause.addSuppressed(cleanupFailure)
                    }
                }
                throw cause
            }
        }

        fun clearTarget(output: File, assetPath: String, label: String): File {
            val root = checkedOutputRoot(output, label)
            val target = root.resolve(assetPath)
            var component = root
            for (segment in root.relativize(target)) {
                component = component.resolve(segment)
                check(!Files.isSymbolicLink(component)) { "Generated $label output path is linked" }
            }
            removeTreeNoFollow(target)
            return target.toFile()
        }

        fun clearOutputRoot(output: File, label: String): File {
            val root = checkedOutputRoot(output, label)
            removeTreeNoFollow(root)
            return output
        }

        private fun checkedOutputRoot(output: File, label: String): Path {
            val root = output.toPath().toAbsolutePath().normalize()
            // Check the output root and its task-owned generator/generated/build parents.
            generateSequence(root) { it.parent }.take(4).forEach { component ->
                check(!Files.isSymbolicLink(component)) { "Generated $label output path is linked" }
            }
            return root
        }

        fun readSource(file: File, label: String): String {
            check(Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                "$label source is missing or linked: ${file.name}"
            }
            return try {
                Files.readString(file.toPath(), Charsets.UTF_8)
            } catch (cause: CharacterCodingException) {
                throw IllegalStateException("${file.name} contains malformed UTF-8", cause)
            }
        }
    }
}

abstract class BundledExtensionManifestTask : GeneratedAssetsTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val templateFile: RegularFileProperty

    protected fun generateManifest(assetPath: String, kind: String, expand: (String) -> String) {
        val label = kind.lowercase(Locale.ROOT)
        val target = GeneratedAssetSafety.clearTarget(outputDirectory.get().asFile, assetPath, label)
        val manifest = expand(GeneratedAssetSafety.readSource(templateFile.get().asFile, kind))
        GeneratedAssetSafety.writeWithCleanup(target) {
            check(target.mkdirs()) { "Unable to create generated $label directory" }
            target.resolve("extension.json").writeText(manifest)
        }
    }
}

@CacheableTask
abstract class GenerateBundledCurrencySetsAsset : BundledExtensionManifestTask() {
    @TaskAction
    fun generate() = generateManifest(BundledCurrencySets.ASSET_PATH, "Currency", BundledCurrencySets::expand)
}

private object BundledCurrencySets {
    private const val EXTENSION_ID = "org.florisboard.currencysets"
    const val ASSET_PATH = "ime/keyboard/$EXTENSION_ID"

    fun expand(template: String): String {
        val source = JsonSlurper().parseText(template) as? Map<*, *> ?: error("Currency catalog must be an object")
        check(source.keys == setOf("\$", "meta", "sharedAlternatives", "currencySets")) {
            "Unexpected currency catalog fields"
        }
        val meta = source["meta"] as? Map<*, *>
        check(source["\$"] == "ime.extension.keyboard" && meta?.get("id") == EXTENSION_ID) {
            "Invalid bundled currency catalog metadata"
        }
        val alternatives = currencyKeys(source["sharedAlternatives"], 5)
        val rows = source["currencySets"] as? List<*> ?: error("Currency sets must be an array")
        check(rows.isNotEmpty()) { "Currency catalog is empty" }
        val ids = mutableSetOf<String>()
        val sets = rows.map { value ->
            val row = value as? Map<*, *> ?: error("Currency set must be an object")
            val id = row["id"] as? String
            val label = row["label"] as? String
            check(!id.isNullOrBlank() && ids.add(id) && !label.isNullOrBlank()) {
                "Currency sets need a unique ID and nonblank label"
            }
            val slots = when (row.keys) {
                setOf("id", "label", "primary") -> listOf(currencyKey(row["primary"])) + alternatives
                setOf("id", "label", "slots") -> currencyKeys(row["slots"], 6)
                else -> error("Currency set $id needs either a primary symbol or six explicit slots")
            }
            mapOf("id" to id, "label" to label, "slots" to slots)
        }
        val manifest = mapOf("\$" to source["\$"], "meta" to meta, "currencySets" to sets)
        val json = JsonGenerator.Options().disableUnicodeEscaping().build().toJson(manifest)
        return JsonOutput.prettyPrint(json, true) + "\n"
    }

    private fun currencyKeys(value: Any?, count: Int): List<Map<String, Any>> {
        check(value is List<*> && value.size == count) { "Expected $count ordered currency symbols" }
        return value.map(::currencyKey)
    }

    private fun currencyKey(value: Any?): Map<String, Any> {
        val char = (value as? String)?.singleOrNull()
        check(char != null && !char.isSurrogate() && !char.isISOControl()) {
            "Currency keys need one non-control BMP character"
        }
        return mapOf("code" to char.code, "label" to char.toString())
    }
}

@CacheableTask
abstract class GenerateBundledComposerAssets : BundledExtensionManifestTask() {
    @TaskAction
    fun generate() = generateManifest(BundledTelexRules.ASSET_PATH, "Composer", BundledTelexRules::expand)
}

private object BundledTelexRules {
    const val ASSET_PATH = "ime/keyboard/org.florisboard.composers"
    private val toneMarks = "sfrxj".zip("\u0301\u0300\u0309\u0303\u0323").toMap()
    private val vowels = "aăâeêioôơuưy"
    private val shapeCommands = setOf("@shape", "@tone-then-shape", "@shape-then-tone", "@undo-shape")
    private val literalPair = Regex(""""([\p{L} ]+)" *: *"([\p{L} ]+)"""")

    fun expand(template: String): String {
        check(template.endsWith('\n') && '\r' !in template) { "Composer template must use LF-terminated lines" }
        val lines = template.removeSuffix("\n").split('\n')
        val start = lines.indexOf("      \"rules\": {")
        val end = lines.indexOf("      }")
        check(start >= 0 && end > start) { "Composer template needs a rules object" }
        val rows = lines.subList(start + 1, end).flatMap { entry ->
            val line = entry.trim()
            when {
                line.isEmpty() || line.startsWith('#') -> emptyList()

                line.startsWith('@') -> expandCommand(line)

                else -> listOf(
                    line.removeSuffix(",").split(',').map { pair ->
                        val fields = literalPair.matchEntire(pair.trim()) ?: error("Invalid literal Telex rule")
                        fields.groupValues[1] to fields.groupValues[2]
                    },
                )
            }
        }
        val keys = HashSet<String>()
        check(rows.isNotEmpty() && rows.all { row -> row.all { (key, _) -> keys.add(key) } }) {
            "Composer rules are empty or have duplicate keys"
        }
        return buildString {
            lines.take(start + 1).forEach { appendLine(it) }
            rows.forEachIndexed { index, row ->
                append(row.joinToString(", ", prefix = "        ") { (key, value) -> "\"$key\": \"$value\"" })
                if (index != rows.lastIndex) append(',')
                appendLine()
            }
            lines.drop(end).forEach { appendLine(it) }
        }
    }

    private fun accented(stem: String, position: Int, tone: Char): String {
        val vowel = stem.getOrNull(position)
        check(vowel != null && vowel in vowels) { "Telex accent position must point to a vowel" }
        val letter = Normalizer.normalize("$vowel${toneMarks.getValue(tone)}", Normalizer.Form.NFC)
        return stem.replaceRange(position, position + 1, letter)
    }

    private fun expandCommand(line: String): List<List<Pair<String, String>>> = buildList {
        val fields = ArrayDeque(line.split(' '))
        val command = fields.removeFirst()
        val hasShape = command in shapeCommands
        val shapeKey = if (hasShape) {
            fields.removeFirst().also {
                check(it.length == 1 && it.single() in "aeow") { "Invalid Telex shape key" }
            }
        } else {
            ""
        }
        val from = fields.removeFirst().toInt()
        val to = if (hasShape || command == "@move") fields.removeFirst().toInt() else from
        val tones = fields.removeFirst()
        check(
            fields.isNotEmpty() && tones.isNotEmpty() && tones.all(toneMarks::containsKey) &&
                tones.toSet().size == tones.length,
        ) { "Telex commands need stems and distinct tone keys" }
        for (field in fields) {
            val stems = field.split('/')
            check(stems.size == (if (hasShape) 2 else 1) && stems.all { it.isNotEmpty() && it.all(Char::isLetter) }) {
                "Telex commands need letters-only stems or plain/shaped pairs"
            }
            val plain = stems.first()
            val shaped = stems.last()
            fun tone(stem: String, position: Int) = tones.map { "$stem$it" to accented(stem, position, it) }
            fun shape() = tones.map { accented(plain, from, it) + shapeKey to accented(shaped, to, it) }
            when (command) {
                "@tone" -> add(tone(plain, from))

                "@repeat" -> add(tones.map { accented(plain, from, it) + it to "$plain$it" })

                "@strip" -> add(tones.map { accented(plain, from, it) + 'z' to plain })

                "@move" -> add(tones.map { accented(plain, from, it) to accented(plain, to, it) })

                "@change-tone" -> for (before in tones) {
                    val input = accented(plain, from, before)
                    add(toneMarks.keys.filter { it != before }.map { "$input$it" to accented(plain, from, it) })
                }

                "@shape" -> add(shape())

                "@tone-then-shape" -> {
                    add(tone(shaped, to))
                    add(shape())
                }

                "@shape-then-tone" -> {
                    add(shape())
                    add(tone(shaped, to))
                }

                "@undo-shape" -> for (tone in tones) {
                    val tonedPlain = accented(plain, from, tone)
                    val tonedShape = accented(shaped, to, tone)
                    add(
                        listOf(
                            "$tonedShape$tone" to "$shaped$tone",
                            "$tonedShape$shapeKey" to "$tonedPlain$shapeKey",
                            "$shaped$tone$shapeKey" to "$plain$tone$shapeKey",
                            "$tonedPlain$shapeKey$tone" to "$plain$shapeKey$tone",
                        ),
                    )
                }

                else -> error("Unknown Telex command")
            }
        }
    }
}

private object SubtypePresetManifest {
    private val MARKER = Regex("""^    @preset\((\{.*\})\)(,?)$""")
    private val FIELD = Regex("\"([A-Za-z][A-Za-z0-9]*)\": \"([A-Za-z0-9_-]+)\"")
    private val PREFERRED = listOf("characters", "symbols", "symbols2", "numericRow", "numericAdvanced")
    private val ALLOWED = (PREFERRED + listOf("tag", "currency", "popup", "composer")).toSet()

    fun expand(template: File): String {
        val source = GeneratedAssetSafety.readSource(template, "Subtype preset")
        check(source.endsWith('\n') && '\r' !in source) { "Subtype preset source must use LF-terminated lines" }
        var count = 0
        val rendered = source.removeSuffix("\n").split('\n').joinToString("\n") { line ->
            val marker = MARKER.matchEntire(line)
            if (marker == null) {
                check("@preset" !in line) { "Malformed @preset marker" }
                line
            } else {
                count++
                renderPreset(marker.groupValues[1], marker.groupValues[2])
            }
        } + "\n"
        check(count == 71) { "Expected 71 @preset markers, found $count" }
        val manifest = try {
            JsonSlurper().parseText(rendered) as? Map<*, *>
        } catch (cause: Exception) {
            throw IllegalStateException("Generated subtype preset manifest is malformed JSON", cause)
        } ?: error("Generated subtype preset manifest must be an object")
        check((manifest["meta"] as? Map<*, *>)?.get("id") == "org.florisboard.localization") {
            "Generated subtype preset manifest has the wrong extension ID"
        }
        val presets = manifest["subtypePresets"] as? List<*>
            ?: error("Generated subtype preset manifest has no preset list")
        check(presets.size == 73) { "Expected 73 subtype presets, found ${presets.size}" }
        check(presets.all { it is Map<*, *> }) { "Generated subtype preset manifest has invalid presets" }
        check(presets.toSet().size == presets.size) { "Duplicate subtype preset record" }
        return rendered
    }

    private fun renderPreset(data: String, trailingComma: String): String {
        val fields = FIELD.findAll(data).toList()
        check(fields.isNotEmpty() && "{${fields.joinToString(", ") { it.value }}}" == data) {
            "Invalid @preset fields"
        }
        val values = fields.associate { it.groupValues[1] to it.groupValues[2] }
        check(values.size == fields.size) { "Duplicate @preset field" }
        check(values.keys.all(ALLOWED::contains)) { "Unknown @preset field" }
        val tag = values["tag"] ?: error("@preset needs tag")
        val currency = values["currency"] ?: error("@preset needs currency")
        check("characters" in values) { "@preset needs characters" }
        val preferred = PREFERRED.mapNotNull { key -> values[key]?.let { key to it } }
        return buildList {
            add("    {")
            add("      \"languageTag\": \"$tag\",")
            add("      \"composer\": \"org.florisboard.composers:${values["composer"] ?: "appender"}\",")
            add("      \"currencySet\": \"org.florisboard.currencysets:$currency\",")
            values["popup"]?.let { add("      \"popupMapping\": \"org.florisboard.localization:$it\",") }
            add("      \"preferred\": {")
            preferred.forEachIndexed { index, (key, value) ->
                val comma = if (index < preferred.lastIndex) "," else ""
                add("        \"$key\": \"org.florisboard.layouts:$value\"$comma")
            }
            add("      }")
            add("    }$trailingComma")
        }.joinToString("\n")
    }
}

private object BundledGlyphKey {
    fun scalarCode(label: String): Int? {
        if (label.isEmpty()) return null
        val code = label.codePointAt(0)
        return code.takeIf { it !in 0xD800..0xDFFF && label.length == Character.charCount(it) }
    }

    fun key(label: String, code: Int, auto: Boolean): Map<String, Any> {
        val key = mapOf("code" to code, "label" to label)
        return if (auto) mapOf("\$" to "auto_text_key") + key else key
    }
}

@CacheableTask
abstract class GenerateLocalizationAssets : GeneratedAssetsTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirectory: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val fragmentFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val manifestTemplateFile: RegularFileProperty

    @TaskAction
    fun generate() = render(
        sourceDirectory.get().asFile,
        fragmentFile.get().asFile,
        manifestTemplateFile.get().asFile,
        outputDirectory.get().asFile,
    )

    companion object {
        private const val MARKER = "@@COMMON_RIGHT_POPUP@@"
        private const val ASSET_PATH = "ime/keyboard/org.florisboard.localization"
        private const val JSON_STRING = """"(?:[^"\\\r\n]|\\.)*""""
        private const val GLYPH_LIST = """\[(?:$JSON_STRING(?:, $JSON_STRING)*)?]"""
        private const val GLYPH_CHOICES = """\{ "(?:auto|text)": $GLYPH_LIST \}"""
        private val URI_SUFFIX_LIST = Regex("""(?m)^  "uri": (\[[^\r\n]*\])(?=,?$)""")
        private val GLYPH_POPUP = Regex("""(?m)^( *)($JSON_STRING): ($GLYPH_CHOICES)(,?)$""")
        private val RELEVANT_GROUP = Regex("""(?m)^    @(auto|text)Relevant\(\n((?:      [^\r\n]+\n)+)    \)(,?)$""")
        private val RELEVANT_ROW = Regex("""      ($JSON_STRING): ($GLYPH_LIST)(,?)""")
        private val RELEVANT_MARKER = Regex("""(?m)^[ \t]*@(?:auto|text)Relevant\b""")
        private val GLYPH_KINDS = setOf("auto", "text")
        private val glyphJson = JsonGenerator.Options().disableUnicodeEscaping().build()

        fun render(sources: File, fragmentFile: File, manifestTemplateFile: File, output: File) {
            val target = clearOutput(output)

            val fragment = readSource(fragmentFile).removeSuffix("\n")
            check(fragment.startsWith("    \"~right\": {") && fragment.endsWith("    }")) {
                "Shared popup fragment must be one ~right entry"
            }
            val fragmentObject = jsonObject("{\n$fragment\n}", fragmentFile.name)
            check(
                fragmentObject.keys == setOf("~right") &&
                    Regex("\"~right\"\\s*:").findAll(fragment).count() == 1,
            ) {
                "Shared popup fragment must contain only one ~right entry"
            }
            val sharedRight = fragmentObject["~right"]
            check(sharedRight is Map<*, *>) { "Shared popup fragment must contain a ~right object" }

            val expandedManifest = SubtypePresetManifest.expand(manifestTemplateFile)
            val manifest = jsonObject(expandedManifest, manifestTemplateFile.name)
            val components = manifest["popupMappings"] as? List<*>
                ?: error("Popup mappings are missing from extension metadata")
            val expected = components.map { component ->
                val entry = component as? Map<*, *> ?: error("Invalid popup mapping metadata")
                val id = entry["id"] as? String ?: error("Popup mapping needs an ID")
                check(id.matches(Regex("[A-Za-z0-9-]+"))) { "Invalid popup mapping ID: $id" }
                check((entry["mappingFile"] ?: "popupMappings/$id.json") == "popupMappings/$id.json") {
                    "Unexpected popup mapping path for $id"
                }
                "$id.json"
            }
            check(expected.size == expected.toSet().size) { "Duplicate popup mapping ID" }

            check(Files.isDirectory(sources.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                "Popup mapping source directory is missing or linked"
            }
            val files = sources.listFiles()?.sortedBy(File::getName) ?: error("Cannot list popup mapping sources")
            val rendered = mutableMapOf<String, String>()
            for (file in files) {
                val template = file.name.endsWith(".json.in")
                check(template || file.name.endsWith(".json")) {
                    "Unexpected popup mapping source: ${file.name}"
                }
                val name = if (template) file.name.removeSuffix(".in") else file.name
                val input = readSource(file)
                val firstMarker = input.indexOf(MARKER)
                val markerCount = when {
                    firstMarker < 0 -> 0
                    input.indexOf(MARKER, firstMarker + MARKER.length) < 0 -> 1
                    else -> 2
                }
                check(markerCount == if (template) 1 else 0) {
                    "${file.name} must contain ${if (template) "one" else "no"} shared popup marker"
                }
                val source = expandRelevantGroups(if (template) input.replace(MARKER, fragment) else input, file.name)
                val mapping = jsonObject(source, file.name)
                if (template) {
                    val all = mapping["all"] as? Map<*, *>
                    check(all?.get("~right") == sharedRight) {
                        "${file.name} must place the shared popup in all.~right"
                    }
                }
                val withUri = expandUriSuffixes(source, mapping, file.name)
                val withUriMapping = if (withUri === source) mapping else jsonObject(withUri, file.name)
                val text = expandPopupGlyphs(withUri, withUriMapping, file.name)
                check(rendered.putIfAbsent(name, text) == null) { "Duplicate popup mapping file: $name" }
            }
            check(rendered.keys == expected.toSet()) {
                "Popup mapping files differ from extension metadata: " +
                    "missing=${expected.toSet() - rendered.keys}, extra=${rendered.keys - expected.toSet()}"
            }

            GeneratedAssetSafety.writeWithCleanup(target) {
                check(target.mkdirs()) { "Unable to create generated localization directory" }
                target.resolve("extension.json").writeText(expandedManifest, Charsets.UTF_8)
                val popupTarget = target.resolve("popupMappings")
                check(popupTarget.mkdirs()) { "Unable to create generated popup mapping directory" }
                for ((name, text) in rendered.toSortedMap()) {
                    popupTarget.resolve(name).writeText(text, Charsets.UTF_8)
                }
            }
        }

        // Reconstruct the existing shorthand so one path still validates and emits glyphs.
        private fun expandRelevantGroups(source: String, name: String): String {
            val expanded = RELEVANT_GROUP.replace(source) { group ->
                val (kind, body, trailingComma) = group.destructured
                val rows = body.removeSuffix("\n").split('\n')
                check(rows.size >= 2) { "$name popup relevance group needs at least two rows" }
                val entries = rows.mapIndexed { index, row ->
                    val entry = RELEVANT_ROW.matchEntire(row)
                    val comma = if (index == rows.lastIndex) "" else ","
                    check(entry != null && entry.groupValues[3] == comma) {
                        "$name contains a malformed popup relevance row"
                    }
                    val (key, glyphs) = entry.destructured
                    val emittedComma = comma.ifEmpty { trailingComma }
                    "    $key: {\n      \"relevant\": { \"$kind\": $glyphs }\n    }$emittedComma"
                }
                check(jsonObject("{\n$body}", name).size == rows.size) {
                    "$name contains a repeated popup relevance key"
                }
                entries.joinToString("\n")
            }
            check(!RELEVANT_MARKER.containsMatchIn(expanded)) { "$name contains a malformed popup relevance group" }
            return expanded
        }

        private fun expandUriSuffixes(source: String, mapping: Map<*, *>, name: String): String {
            val suffixes = mapping["uri"] as? List<*> ?: return source
            check(suffixes.isNotEmpty() && suffixes.all { it is String && it.isNotEmpty() }) {
                "$name needs a nonempty list of nonempty URI suffix strings"
            }
            val entry = URI_SUFFIX_LIST.findAll(source).singleOrNull()
            check(entry != null && JsonSlurper().parseText(entry.groupValues[1]) == suffixes) {
                "$name must put the URI suffix list on its own line"
            }
            fun key(suffix: Any?) = """{ "code": -255, "label": ${JsonOutput.toJson(suffix)} }"""
            val expanded = buildString {
                appendLine("""  "uri": {""")
                appendLine("""    "~right": {""")
                appendLine("""      "main": ${key(suffixes.first())},""")
                appendLine("""      "relevant": [""")
                if (suffixes.size > 1) {
                    appendLine(suffixes.drop(1).joinToString(",\n") { "        ${key(it)}" })
                }
                append("      ]\n    }\n  }")
            }
            val output = source.replaceRange(entry.range, expanded)
            val result = jsonObject(output, name)
            val otherFieldsUnchanged = result.filterKeys { it != "uri" } == mapping.filterKeys { it != "uri" }
            check(result["uri"] is Map<*, *> && otherFieldsUnchanged) {
                "$name URI suffix list must replace only the top-level uri field"
            }
            return output
        }

        private fun expandPopupGlyphs(source: String, mapping: Map<*, *>, name: String): String {
            fun expandChoices(choices: Map<*, *>): List<Map<String, Any>> {
                val (kind, value) = choices.entries.singleOrNull() ?: error("$name needs one glyph popup key type")
                check(kind in GLYPH_KINDS) { "$name glyph popup type must be auto or text" }
                val glyphs = value as? List<*> ?: error("$name needs a glyph popup list")
                check(glyphs.isNotEmpty()) { "$name needs a nonempty glyph popup list" }
                return glyphs.map { item ->
                    val label = item as? String ?: ""
                    val code = BundledGlyphKey.scalarCode(label)
                    check(code != null) {
                        "$name glyph popup choices must be single Unicode scalars"
                    }
                    BundledGlyphKey.key(label, code, auto = kind == "auto")
                }
            }

            var wholePopups = 0
            val expected = mapping.mapValues { (_, group) ->
                (group as? Map<*, *>)?.mapValues { (_, popup) ->
                    when {
                        popup !is Map<*, *> -> popup

                        popup.keys.any { it in GLYPH_KINDS } -> {
                            wholePopups++
                            popupWithMain(expandChoices(popup))
                        }

                        else -> popup.mapValues { (field, value) ->
                            if (field == "relevant" && value is Map<*, *>) expandChoices(value) else value
                        }
                    }
                } ?: group
            }
            check(!containsGlyphList(expected)) { "$name glyph shorthand must be inside a popup set" }
            var renderedWholePopups = 0
            val output = GLYPH_POPUP.replace(source) { match ->
                val (indent, field, shorthand, comma) = match.destructured
                val keys = expandChoices(jsonObject(shorthand, name))
                if (field != "\"relevant\"") {
                    renderedWholePopups++
                    return@replace "$indent$field: ${glyphJson.toJson(popupWithMain(keys))}$comma"
                }
                val entries = keys.joinToString(",\n") { key ->
                    val type = if ("\$" in key) """ "${'$'}": "auto_text_key",""" else ""
                    """$indent  {$type "code": ${key["code"]}, "label": ${glyphJson.toJson(key["label"])} }"""
                }
                "$indent\"relevant\": [\n$entries\n$indent]$comma"
            }
            if (output != source || expected != mapping) {
                check(renderedWholePopups == wholePopups && jsonObject(output, name) == expected) {
                    "$name must put each glyph popup on its own line inside a popup set"
                }
            }
            return output
        }

        private fun popupWithMain(keys: List<Map<String, Any>>) = buildMap {
            put("main", keys.first())
            if (keys.size > 1) put("relevant", keys.drop(1))
        }

        private fun containsGlyphList(node: Any?): Boolean = when (node) {
            is Map<*, *> -> node.any { (field, value) ->
                (field in GLYPH_KINDS && value is List<*>) || containsGlyphList(value)
            }

            is List<*> -> node.any(::containsGlyphList)

            else -> false
        }

        private fun clearOutput(output: File) =
            GeneratedAssetSafety.clearOutputRoot(output, "localization").resolve(ASSET_PATH)

        private fun readSource(file: File) = GeneratedAssetSafety.readSource(file, "Popup mapping")

        private fun jsonObject(text: String, name: String): Map<*, *> {
            val value = try {
                JsonSlurper().parseText(text)
            } catch (cause: Exception) {
                throw IllegalStateException("$name contains malformed JSON", cause)
            }
            return value as? Map<*, *> ?: error("$name must be a JSON object")
        }
    }
}

@CacheableTask
abstract class GenerateCharacterLayoutAssets : GeneratedAssetsTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirectory: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val symbolSources: DirectoryProperty

    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val staticDirectory: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val extensionFile: RegularFileProperty

    @TaskAction
    fun generate() {
        val static = staticDirectory.get().asFile
        val extension = extensionFile.get().asFile
        val output = outputDirectory.get().asFile
        requireDirectory(static)
        render(sourceDirectory.get().asFile, static.resolve("characters"), extension, output)
        renderSymbols(symbolSources.get().asFile, static, extension, output)
        renderNumberPads(static, extension, output)
        renderCharacterModifiers(static.resolve("charactersMod"), extension, output)
    }

    companion object {
        private const val ASSET_PATH = "ime/keyboard/org.florisboard.layouts/layouts"
        private val MARKER = Regex("""^    @autoKeys\("([^"]+)"(?:, width=([4-7]))?(, caseAware=false)?\)(,?)$""")
        private const val CASE_ROW = """("(?:[^"\\]|\\["\\])+")"""
        private val CASE_MARKER = Regex("""^    @caseKeys\($CASE_ROW, $CASE_ROW(?:, width=([4-7]))?\)(,?)$""")
        private val KANA_MARKER =
            Regex("""^    @kanaKeys\($CASE_ROW, $CASE_ROW, $CASE_ROW(?:, width=([4-7]))?\)(,?)$""")
        private val SYMBOL_MARKER = Regex("""^    @key\("([a-z0-9_]+)"\)(,?)$""", RegexOption.MULTILINE)
        private val COMPACT_KEY_FIELD = Regex("""(?<!\\)"(?:glyph|autoGlyph|widthPair)"\s*:""")
        private val glyphJson = JsonGenerator.Options().disableUnicodeEscaping().build()
        private const val FRAGMENT_PLACEHOLDER = "__florisboard_symbol_key"
        private val FILE_NAME = Regex("[a-z0-9_]+\\.json")
        private val SOURCE_NAME = Regex("[a-z0-9_]+")
        private val PAD_DIGIT =
            Regex("""(?m)^(    \{ "code": +)([0-9]+)(, "label": ")([0-9])(?=", "type": "numeric")""")
        private val MODIFIER_VARIATION =
            Regex("""(?m)^    \{ "[$]": "variation_selector",\n(?:      [^\n]+\n)+    \},\n""")

        fun render(sources: File, staticFiles: File, extensionFile: File, output: File) {
            val target = GeneratedAssetSafety.clearTarget(output, "$ASSET_PATH/characters", "character layout")
            val layouts = prepareLayouts("characters", sources, staticFiles, extensionFile, ::expand)
            GeneratedAssetSafety.writeWithCleanup(target) { writeLayouts(target, layouts) }
        }

        fun renderSymbols(sources: File, staticFiles: File, extensionFile: File, output: File) {
            val targets = listOf("symbols", "symbols2", "symbolsMod", "symbols2Mod").associateWith { type ->
                GeneratedAssetSafety.clearTarget(output, "$ASSET_PATH/$type", "$type layout")
            }
            requireDirectory(sources)
            val fragments = listFiles(sources.resolve("fragments"), ".json").associate { file ->
                val text = readSource(file)
                check(text.startsWith("    {") && text.endsWith("}\n") && '\r' !in text) {
                    "${file.name} must contain one LF-terminated key object"
                }
                check("@key" !in text && FRAGMENT_PLACEHOLDER !in text) { "${file.name} contains a layout marker" }
                val fragment = text.removeSuffix("\n")
                // The sentinel proves the parser consumed the whole fragment, not just its first object.
                val objects = JsonSlurper().parseText("""[$fragment,"$FRAGMENT_PLACEHOLDER"]""") as? List<*>
                check(
                    objects != null && objects.size == 2 &&
                        objects[0] is Map<*, *> && objects[1] == FRAGMENT_PLACEHOLDER,
                ) {
                    "${file.name} must contain one key object"
                }
                file.name.removeSuffix(".json") to fragment
            }
            val layouts = targets.keys.associateWith { type ->
                val templates = sources.resolve(type)
                prepareLayouts(type, templates, staticFiles.resolve(type), extensionFile) { template, name ->
                    expandSymbolKeys(template, name, fragments)
                }
            }
            GeneratedAssetSafety.writeWithCleanup(targets.values) {
                targets.forEach { (type, target) -> writeLayouts(target, layouts.getValue(type)) }
            }
        }

        private fun renderNumberPads(static: File, extensionFile: File, output: File) {
            val targets = listOf("numeric", "numericAdvanced", "phone").associateWith { type ->
                GeneratedAssetSafety.clearTarget(output, "$ASSET_PATH/$type", "$type layout")
            }
            val staticNames = targets.keys.associateWith { type -> staticLayoutNames(static.resolve(type)) }
            val simple = readSource(static.resolve("numeric/western_arabic.json"))
            val advanced = readSource(static.resolve("numericAdvanced/western_arabic.json"))
            val bengali = advanced.mapPadDigits { '০' + it }
                .replaceLayoutPart("""{ "code":   42, "label": "*" }""", """{ "code":   215, "label": "×" }""")
                .replaceLayoutPart("""{ "code":   47, "label": "/" }""", """{ "code":   247, "label": "÷" }""")
                .removeSuffix("\n") // Keep the existing bundled asset bytes for export.
            val phone = simple.replaceLayoutPart(
                """{ "code":   44, "label": "," }""",
                """{ "code": -207, "label": "view_phone2", "type": "system_gui" }""",
            )
            val generated = mapOf(
                "numeric" to mapOf("western_arabic_pc.json" to simple.mapPadDigits(::pcDigit)),
                "numericAdvanced" to mapOf(
                    "western_arabic_pc.json" to advanced.mapPadDigits(::pcDigit),
                    "bengali.json" to bengali,
                ),
                "phone" to mapOf("telpad.json" to phone),
            )
            for ((type, layouts) in generated) {
                val label = "$type layout"
                val expected = expectedFiles(extensionFile, type, label)
                checkLayoutFiles(label, expected, staticNames.getValue(type), layouts.keys)
                layouts.forEach { (name, text) -> validateLayout(text, name) }
            }
            GeneratedAssetSafety.writeWithCleanup(targets.values) {
                generated.forEach { (type, layouts) -> writeLayouts(targets.getValue(type), layouts) }
            }
        }

        private fun pcDigit(digit: Int): Char = '0' + when (digit) {
            in 1..3 -> digit + 6
            in 7..9 -> digit - 6
            else -> digit
        }

        private fun String.mapPadDigits(transform: (Int) -> Char): String {
            val digits = mutableSetOf<Int>()
            val result = PAD_DIGIT.replace(this) { match ->
                val (prefix, code, labelStart, label) = match.destructured
                val digit = label.single() - '0'
                check(digits.add(digit) && code.toIntOrNull() == '0'.code + digit) {
                    "Number pad needs each ASCII digit once with its matching code"
                }
                val mapped = transform(digit)
                "$prefix${mapped.code}$labelStart$mapped"
            }
            check(digits.size == 10) { "Number pad needs all ten ASCII digits" }
            return result
        }

        private fun String.replaceLayoutPart(before: String, after: String): String {
            val start = indexOf(before)
            check(start >= 0 && start == lastIndexOf(before)) { "Expected one matching fragment in the base layout" }
            return replaceRange(start, start + before.length, after)
        }

        private fun renderCharacterModifiers(static: File, extensionFile: File, output: File) {
            val label = "character modifier layout"
            val target = GeneratedAssetSafety.clearTarget(output, "$ASSET_PATH/charactersMod", label)
            val staticNames = staticLayoutNames(static)
            val base = readSource(static.resolve("default.json"))
            val layouts = deriveCharacterModifiers(base)
            val expected = expectedFiles(extensionFile, "charactersMod", label)
            checkLayoutFiles(label, expected, staticNames, layouts.keys)
            layouts.forEach { (name, text) -> validateLayout(text, name) }
            GeneratedAssetSafety.writeWithCleanup(target) { writeLayouts(target, layouts) }
        }

        private fun deriveCharacterModifiers(base: String): Map<String, String> {
            val selector = MODIFIER_VARIATION.findAll(base).singleOrNull()?.value
                ?: error("Default modifier layout needs one variation selector")
            val period = """    { "code":   46, "label": ".", "groupId": 2 },""" + "\n"
            val noShift = base.replaceLayoutPart(
                """    { "code":  -11, "label": "shift", "type": "modifier" },""" + "\n",
                "",
            )
            val arabic = noShift.replaceLayoutPart(
                """      "default":  { "code":   44, "label": ",", "groupId": 1 },""",
                """      "default":  { "code": 1548, "label": "،", "groupId": 1 },""",
            )
            fun autoKey(glyph: Char, group: Int?): String {
                val grouping = group?.let { """, "groupId": $it""" }.orEmpty()
                return "    { \"\$\": \"auto_text_key\", \"code\":  ${glyph.code}, " +
                    "\"label\": ${glyphJson.toJson(glyph.toString())}$grouping },\n"
            }
            fun pairedAutoKeys(left: Char, right: Char, grouped: Boolean = true): String =
                base.replaceLayoutPart(selector, autoKey(left, 1.takeIf { grouped }))
                    .replaceLayoutPart(period, autoKey(right, 2.takeIf { grouped }))

            return mapOf(
                "arabic.json" to arabic,
                "armenian.json" to base.replaceLayoutPart(
                    period,
                    """    { "code": 1417, "label": "։", "groupId": 2 },""" + "\n",
                ),
                "bengali_unijoy.json" to base.replaceLayoutPart(
                    period,
                    """    { "code":   2404, "label": "।", "groupId": 2 },""" + "\n",
                ),
                "diktor.json" to pairedAutoKeys('ф', 'ж'),
                "dvorak.json" to pairedAutoKeys('q', 'z'),
                "dvorak_de.json" to pairedAutoKeys('ä', 'ö'),
                "dvorak_se.json" to pairedAutoKeys(',', '.', grouped = false),
                "hebrew.json" to noShift,
                "persian.json" to arabic.replaceLayoutPart(
                    period,
                    """    { "code": 8204, "label": "half_space" },""" + "\n" + period,
                ),
            )
        }

        private fun expandSymbolKeys(template: String, name: String, fragments: Map<String, String>): String {
            check(template.endsWith('\n') && '\r' !in template) { "$name must use LF-terminated lines" }
            check(FRAGMENT_PLACEHOLDER !in template) { "$name contains a reserved layout marker" }
            var count = 0
            val skeleton = SYMBOL_MARKER.replace(template) { marker ->
                count++
                """{"$FRAGMENT_PLACEHOLDER":true}${marker.groupValues[2]}"""
            }
            check("@key" !in skeleton) { "$name contains a malformed @key marker" }
            val placeholder = mapOf(FRAGMENT_PLACEHOLDER to true)
            val keysInRows = validateLayout(skeleton, name).sumOf { row ->
                (row as List<*>).count { it == placeholder }
            }
            check((count > 0 || COMPACT_KEY_FIELD.containsMatchIn(template)) && keysInRows == count) {
                "$name must use @key markers as complete keys in layout rows"
            }
            val text = SYMBOL_MARKER.replace(template) { marker ->
                val (key, comma) = marker.destructured
                (fragments[key] ?: error("$name contains an unknown @key fragment: $key")) + comma
            }
            return expandCompactKeys(text, name, isSymbolLayout = true)
        }

        private fun prepareLayouts(
            type: String,
            sources: File,
            staticFiles: File,
            extensionFile: File,
            expandTemplate: (String, String) -> String,
        ): Map<String, String> {
            val label = if (type == "characters") "character layout" else "$type layout"
            val expected = expectedFiles(extensionFile, type, label)
            val static = staticLayoutNames(staticFiles)
            val generated = listFiles(sources, ".json.in").associate { file ->
                val name = file.name.removeSuffix(".in")
                name to expandTemplate(readSource(file), file.name)
            }
            checkLayoutFiles(label, expected, static, generated.keys)
            return generated
        }

        private fun staticLayoutNames(staticFiles: File): Set<String> {
            val staticLayouts = if (Files.notExists(staticFiles.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                // An entirely generated group has no static directory in a checkout.
                requireDirectory(staticFiles.absoluteFile.parentFile)
                emptyList()
            } else {
                listFiles(staticFiles, ".json")
            }
            return staticLayouts.mapTo(mutableSetOf()) { file ->
                check(!hasCompactKeyField(validateLayout(readSource(file), file.name))) {
                    "${file.name} needs a generated template for compact keys"
                }
                file.name
            }
        }

        private fun checkLayoutFiles(
            label: String,
            expected: Set<String>,
            static: Set<String>,
            generated: Set<String>,
        ) {
            check(static.intersect(generated).isEmpty()) { "Static and generated $label files collide" }
            check(static + generated == expected) {
                "$label files differ from extension metadata: " +
                    "missing=${expected - static - generated}, " +
                    "extra=${(static + generated) - expected}"
            }
        }

        private fun writeLayouts(target: File, layouts: Map<String, String>) {
            check(target.mkdirs()) { "Unable to create generated layout directory: ${target.name}" }
            for ((name, text) in layouts.toSortedMap()) target.resolve(name).writeText(text, Charsets.UTF_8)
        }

        private fun requireDirectory(directory: File) {
            check(Files.isDirectory(directory.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                "Keyboard layout directory is missing or linked: ${directory.name}"
            }
        }

        private fun listFiles(directory: File, suffix: String): List<File> {
            requireDirectory(directory)
            return (directory.listFiles() ?: error("Cannot list keyboard layouts in ${directory.name}"))
                .sortedBy(File::getName).onEach { file ->
                    check(file.name.endsWith(suffix) && file.name.removeSuffix(suffix).matches(SOURCE_NAME)) {
                        "Unexpected keyboard layout source: ${file.name}"
                    }
                    check(Files.isRegularFile(file.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                        "Keyboard layout source is missing or linked: ${file.name}"
                    }
                }
        }

        private fun readSource(file: File) = GeneratedAssetSafety.readSource(file, "Keyboard layout")

        private fun expectedFiles(extensionFile: File, type: String, label: String): Set<String> {
            val extension = jsonObject(readSource(extensionFile), extensionFile.name)
            val layouts = extension["layouts"] as? Map<*, *> ?: error("Extension layouts are missing")
            val entries = layouts[type] as? List<*> ?: error("$label metadata is missing")
            val ids = mutableSetOf<String>()
            val prefix = "layouts/$type/"
            return entries.map { value ->
                val component = value as? Map<*, *> ?: error("Invalid $label metadata")
                val id = component["id"] as? String ?: error("$label needs an ID")
                check(id.matches(SOURCE_NAME)) { "Invalid $label ID: $id" }
                check(ids.add(id)) { "Duplicate $label ID: $id" }
                val path = component["arrangementFile"] ?: "$prefix$id.json"
                check(path is String && path.startsWith(prefix) && path.removePrefix(prefix).matches(FILE_NAME)) {
                    "Unexpected $label path for $id"
                }
                path.removePrefix(prefix)
            }.toSet()
        }

        private fun expand(template: String, name: String): String {
            check(template.endsWith('\n') && '\r' !in template) { "$name must use LF-terminated lines" }
            var count = 0
            val text = template.removeSuffix("\n").split('\n').joinToString("\n") { line ->
                val marker = MARKER.matchEntire(line)
                val caseMarker = CASE_MARKER.matchEntire(line)
                val kanaMarker = KANA_MARKER.matchEntire(line)
                if (caseMarker != null) {
                    count++
                    expandSelectorKeys(caseMarker, name, kana = false)
                } else if (kanaMarker != null) {
                    count++
                    expandSelectorKeys(kanaMarker, name, kana = true)
                } else if (marker == null) {
                    check("@autoKeys" !in line) { "$name contains malformed @autoKeys marker" }
                    check("@caseKeys" !in line) { "$name contains malformed @caseKeys marker" }
                    check("@kanaKeys" !in line) { "$name contains malformed @kanaKeys marker" }
                    line
                } else {
                    count++
                    val (letters, codeWidth, fixedCase, trailingComma) = marker.destructured
                    val keys = letters.codePoints().toArray()
                    check(keys.size in 3..32 && keys.all(Character::isLetter)) {
                        "$name contains invalid @autoKeys characters"
                    }
                    val width = codeWidth.toIntOrNull() ?: 5
                    val typeField = if (fixedCase.isEmpty()) "\"$\": \"auto_text_key\", " else ""
                    keys.mapIndexed { index, codePoint ->
                        val code = codePoint.toString()
                        check(code.length < width) { "$name has an @autoKeys code wider than $width" }
                        val comma = if (index < keys.lastIndex || trailingComma.isNotEmpty()) "," else ""
                        val label = String(Character.toChars(codePoint))
                        "    { $typeField\"code\":${code.padStart(width)}, \"label\": \"$label\" }$comma"
                    }.joinToString("\n")
                }
            } + "\n"
            check(count > 0 || COMPACT_KEY_FIELD.containsMatchIn(template)) { "$name contains no key markers" }
            return expandCompactKeys(text, name)
        }

        private fun isCompactKeyField(field: Any?) = field == "glyph" || field == "autoGlyph" || field == "widthPair"

        private fun hasCompactKeyField(value: Any?): Boolean = when (value) {
            is Map<*, *> -> value.keys.any(::isCompactKeyField) || value.values.any(::hasCompactKeyField)
            is List<*> -> value.any(::hasCompactKeyField)
            else -> false
        }

        private fun expandCompactKeys(text: String, name: String, isSymbolLayout: Boolean = false): String {
            val rows = validateLayout(text, name)
            if (!hasCompactKeyField(rows)) return text
            var expanded = 0
            val layout = rows.map { row ->
                (row as List<*>).map { key ->
                    val fields = key as Map<*, *>
                    if (!hasCompactKeyField(fields)) {
                        fields
                    } else if (fields.keys.any(::isCompactKeyField)) {
                        expanded++
                        if ("widthPair" in fields) {
                            check(isSymbolLayout) { "$name may only use width pairs in symbol layouts" }
                            expandWidthPair(fields, name)
                        } else {
                            expandGlyphKey(fields, name)
                        }
                    } else {
                        val branches = when (fields["\$"]) {
                            "case_selector" -> listOf("lower", "upper").takeUnless { isSymbolLayout }
                            "shift_state_selector" -> listOf("shiftedManual", "default").takeUnless { isSymbolLayout }
                            "char_width_selector" -> listOf("full", "half").takeIf { isSymbolLayout }
                            else -> null
                        }
                        check(branches != null) {
                            "$name must use each compact marker once as a complete key in a layout row"
                        }
                        check(fields.keys.toList() == listOf("\$") + branches) {
                            "$name compact selector needs its two ordered branches"
                        }
                        fields.mapValues { (field, value) ->
                            if (field == "\$") {
                                value
                            } else {
                                val branch = value as? Map<*, *>
                                check(branch != null && "glyph" in branch) {
                                    "$name compact selector needs a glyph key in each branch"
                                }
                                expanded++
                                expandGlyphKey(branch, name)
                            }
                        }
                    }
                }
            }
            check(expanded == COMPACT_KEY_FIELD.findAll(text).count() && !hasCompactKeyField(layout)) {
                "$name must use each compact marker once as a complete key in a layout row"
            }
            return JsonOutput.prettyPrint(glyphJson.toJson(layout), true) + "\n"
        }

        private fun expandGlyphKey(fields: Map<*, *>, name: String): Map<String, Any> {
            val marker = fields.keys.singleOrNull(::isCompactKeyField) ?: error("$name needs one glyph key type")
            check(fields.keys.all { it == marker || it == "main" || it == "relevant" }) {
                "$name compact glyph keys accept only main and relevant alternatives"
            }

            fun atom(value: Any?): Map<String, Any> {
                val label: String
                val code: Int
                if (value is Map<*, *>) {
                    label = value["dotted"] as? String ?: ""
                    val points = label.codePoints().toArray()
                    check(value.size == 1 && points.size == 2 && points[0] == 0x25CC && points[1] !in 0xD800..0xDFFF) {
                        "$name dotted glyph needs the display circle followed by one Unicode scalar"
                    }
                    code = points[1]
                } else {
                    label = value as? String ?: ""
                    code = BundledGlyphKey.scalarCode(label) ?: error("$name glyph needs one Unicode scalar")
                }
                return BundledGlyphKey.key(label, code, auto = marker == "autoGlyph")
            }

            val popup = fields.filterKeys { it != marker }.mapValues { (field, value) ->
                if (field == "main") {
                    atom(value)
                } else {
                    check(value is List<*> && value.isNotEmpty()) { "$name needs a nonempty glyph alternative list" }
                    value.map(::atom)
                }
            }
            val key = atom(fields[marker])
            return if (popup.isEmpty()) key else key + ("popup" to popup)
        }

        private fun expandWidthPair(fields: Map<*, *>, name: String): Map<String, Any> {
            val widths = fields["widthPair"] as? Map<*, *>
            check(
                fields.keys == setOf("widthPair", "popup") && widths != null && widths.keys == setOf("full", "half"),
            ) {
                "$name width pair needs full and half glyphs and one shared popup"
            }
            val popup = fields["popup"] as? Map<*, *>
            check(popup != null && popup.isNotEmpty() && popup.keys.all { it == "main" || it == "relevant" }) {
                "$name width pair popup needs main or relevant choices"
            }
            fun key(value: Any?): Map<String, Any> {
                val label = value as? String ?: ""
                val code = BundledGlyphKey.scalarCode(label) ?: error("$name width pair glyph needs one Unicode scalar")
                return BundledGlyphKey.key(label, code, auto = false)
            }

            val full = key(widths["full"])
            val half = key(widths["half"])
            val otherWidth = mapOf("otherWidth" to true)
            fun branch(own: Map<String, Any>, other: Map<String, Any>): Map<String, Any> {
                fun choice(value: Any?) = if (value == otherWidth) other else key(value)
                val choices = popup.mapValues { (field, value) ->
                    if (field == "main") {
                        choice(value)
                    } else {
                        check(value is List<*> && value.isNotEmpty()) {
                            "$name needs nonempty width pair alternatives"
                        }
                        value.map(::choice)
                    }
                }
                return own + ("popup" to choices)
            }
            return mapOf("\$" to "char_width_selector", "full" to branch(full, half), "half" to branch(half, full))
        }

        private fun expandSelectorKeys(marker: MatchResult, name: String, kana: Boolean): String {
            val branchCount = if (kana) 3 else 2
            val markerName = if (kana) "@kanaKeys" else "@caseKeys"
            val keys = (1..branchCount).map {
                (JsonSlurper().parseText(marker.groupValues[it]) as String).codePoints().toArray()
            }
            check(
                keys[0].size in 3..32 && keys.all { row ->
                    row.size == keys[0].size && row.all { !Character.isISOControl(it) && it !in 0xD800..0xDFFF }
                },
            ) { "$name contains invalid $markerName characters" }
            val width = marker.groupValues[branchCount + 1].toIntOrNull() ?: 5
            val trailingComma = marker.groupValues[branchCount + 2].isNotEmpty()
            return keys[0].indices.joinToString("\n") { index ->
                val branches = keys.map { row ->
                    val code = row[index].toString()
                    check(code.length < width) { "$name has a $markerName code wider than $width" }
                    val label = String(Character.toChars(row[index])).replace("\\", "\\\\").replace("\"", "\\\"")
                    "{ \"code\":${code.padStart(width)}, \"label\": \"$label\" }"
                }
                val comma = if (index < keys[0].lastIndex || trailingComma) "," else ""
                if (kana) {
                    "    { \"$\": \"kana_selector\",\n" +
                        "      \"hira\": ${branches[0]},\n" +
                        "      \"kata\": { \"$\": \"char_width_selector\",\n" +
                        "        \"full\": ${branches[1]},\n" +
                        "        \"half\": ${branches[2]}\n" +
                        "      }\n" +
                        "    }$comma"
                } else {
                    "    { \"$\": \"case_selector\",\n" +
                        "      \"lower\": ${branches[0]},\n" +
                        "      \"upper\": ${branches[1]}\n" +
                        "    }$comma"
                }
            }
        }

        private fun validateLayout(text: String, name: String): List<*> {
            val rows = try {
                JsonSlurper().parseText(text) as? List<*>
            } catch (cause: Exception) {
                throw IllegalStateException("$name contains malformed JSON", cause)
            } ?: error("$name must be a JSON layout array")
            check(
                rows.isNotEmpty() && rows.all { row ->
                    row is List<*> && row.isNotEmpty() && row.all { it is Map<*, *> }
                },
            ) {
                "$name must contain nonempty key rows"
            }
            return rows
        }

        private fun jsonObject(text: String, name: String): Map<*, *> = try {
            JsonSlurper().parseText(text) as? Map<*, *> ?: error("$name must be a JSON object")
        } catch (cause: Exception) {
            throw IllegalStateException("$name contains malformed JSON", cause)
        }
    }
}

@CacheableTask
abstract class GenerateEmojiLocaleAssets : GeneratedAssetsTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val sourceDirectory: DirectoryProperty

    @TaskAction
    fun generate() = render(sourceDirectory.get().asFile, outputDirectory.get().asFile)

    companion object {
        private const val ASSET_PATH = "ime/media/emoji"
        private const val REGIONAL_FLAGS_FILE = "regional-flags.tsv"
        private const val REGIONAL_INDICATOR_A = 0x1F1E6
        private const val INHERIT_HEADER = "@inheritEnglishStructure"
        private const val NAMED_VARIANTS = "\t@namedToneVariants"
        private const val ORDERED_NAMED_VARIANTS = "\t@namedToneVariantsInOrder"
        private const val KEYWORD_ORDER_NAMED_VARIANTS = "\t@namedToneVariantsByKeywordOrder"
        private const val NAMED_TONE_ROLES = "@namedToneRoles"
        private const val TONE_ROLE = "@role"
        private const val TONE_NAME_SLOT = "{tones}"
        private const val TONE_SLOT = "{tone}"
        private const val ENGLISH_TONES = "+tones"
        private const val EMOJI_PRESENTATION = "\uFE0F"
        private val toneRange = 0x1F3FB..0x1F3FF
        private val keywordToneSlots = listOf("{light}", "{medium-light}", "{medium}", "{medium-dark}", "{dark}")
        private val glyphJson = JsonGenerator.Options().disableUnicodeEscaping().build()
        private val TONE_HEADER = Regex("""^@toneKeywords\((\[.*\])\)$""")
        private val VARIANTS_HEADER = Regex("""^\t@toneVariants\((\[.*\])\)$""")
        private val annotationTable = Regex("[a-z_]+\\.tsv")
        private val annotationEntity = Regex("&(?:amp|quot);")
        private val REGION_ID = Regex("[A-Z]{2}")
        private val FLAG_TERMS = mapOf(
            "de" to "Flagge",
            "en" to "flag",
            "es" to "Bandera",
            "fr" to "drapeau",
            "it" to "bandiera",
            "pt" to "bandeira",
        )

        private fun isPlainToken(value: Any?): Boolean =
            value is String && value.isNotBlank() && value == value.trim() &&
                value.none { it == ';' || it == '|' } &&
                value.codePoints().toArray().none { Character.isISOControl(it) || it in 0xD800..0xDFFF }

        fun render(sources: File, output: File) {
            val target = GeneratedAssetSafety.clearTarget(output, ASSET_PATH, "emoji locale")
            check(Files.isDirectory(sources.toPath(), LinkOption.NOFOLLOW_LINKS)) {
                "Emoji locale source directory is missing or linked"
            }
            val (tableFiles, files) = sources.listFiles()
                ?.filterNot { it.name == REGIONAL_FLAGS_FILE }
                ?.sortedBy(File::getName)
                ?.partition { annotationTable.matches(it.name) } ?: error("Cannot list emoji locale sources")
            check(files.map(File::getName).toSet() == FLAG_TERMS.keys.map { "$it.txt.in" }.toSet()) {
                "Emoji locale sources must contain exactly the six bundled locales"
            }
            val tables = tableFiles.associate { "@annotations(${it.nameWithoutExtension})" to readAnnotations(it) } +
                ("@regionalFlags" to readRegionalFlags(sources.resolve(REGIONAL_FLAGS_FILE)))
            val texts = files.associate { file ->
                val locale = file.name.removeSuffix(".txt.in")
                locale to expandTables(readSource(file), locale, tables)
            }
            val englishSource = expandEnglishToneRows(texts.getValue("en"))
            check(!englishSource.removeSuffix("\n").substringAfterLast('\n').isBlank()) {
                "English emoji source must not end with a blank row"
            }
            // Keep the historical root stream, including its final blank row.
            val english = expand(englishSource, emptyMap(), isEnglish = true) + "\n"
            val structure = englishStructure(english)
            val rendered = texts.mapValues { (locale, text) ->
                if (locale == "en") {
                    english
                } else {
                    val separator = annotationSeparator(locale)
                    expand(
                        inheritEnglishStructure(text, englishSource, structure, separator),
                        structure,
                        namedToneSeparator = separator,
                    )
                }
            }
            GeneratedAssetSafety.writeWithCleanup(target) {
                check(target.mkdirs()) { "Unable to create generated emoji locale directory" }
                for ((locale, text) in rendered) target.resolve("$locale.txt").writeText(text, Charsets.UTF_8)
            }
        }

        private fun expandTables(template: String, locale: String, tables: Map<String, Map<String, String>>): String {
            val remaining = tables.toMutableMap()
            var category = ""
            val text = template.lineSequence().joinToString("\n") { line ->
                if (line.startsWith('[')) category = line
                if (!line.startsWith("@annotations") && !line.startsWith("@regionalFlags")) return@joinToString line
                check(line in tables) { "$locale.txt.in references an unknown emoji table" }
                val rows = checkNotNull(remaining.remove(line)) { "$locale.txt.in needs exactly one $line marker" }
                val expected = if (line == "@regionalFlags") "flags" else line.removeSurrounding("@annotations(", ")")
                check(locale != "en" || category == "[$expected]") { "English $line marker belongs in [$expected]" }
                rows.getValue(locale)
            }
            check(remaining.isEmpty()) { "$locale.txt.in needs exactly one ${remaining.keys.first()} marker" }
            return text
        }

        private fun readAnnotations(file: File): Map<String, String> {
            val columns = listOf("glyph") + FLAG_TERMS.keys.flatMap { listOf("$it.name", "$it.keywords") }
            val lines = readSource(file, "Emoji annotations").removeSuffix("\n").split('\n')
            check(lines.first() == columns.joinToString("\t")) { "${file.name} needs ordered name and keyword columns" }
            check(lines.size > 1) { "${file.name} needs at least one emoji" }
            val rows = lines.drop(1).mapIndexed { index, line ->
                val cells = line.split('\t')
                val glyph = cells.first()
                check(cells.size == columns.size) { "${file.name}:${index + 2} needs all six name and keyword pairs" }
                check(
                    isPlainToken(glyph) && glyph.none(Char::isWhitespace) && glyph.first() !in "@[" &&
                        ENGLISH_TONES !in glyph,
                ) { "${file.name}:${index + 2} needs a plain glyph" }
                // Empty fields and encoded punctuation are part of the original annotation stream.
                check(
                    cells.drop(1).all { cell ->
                        cell == cell.trim() && cell.none(Char::isISOControl) &&
                            ';' !in cell.replace(annotationEntity, "")
                    },
                ) { "${file.name}:${index + 2} has an invalid annotation field" }
                cells
            }
            return FLAG_TERMS.keys.mapIndexed { index, locale ->
                val name = 1 + index * 2
                locale to rows.joinToString("\n") { "${it.first()};${it[name]};${it[name + 1]}" }
            }.toMap()
        }

        private fun readRegionalFlags(file: File): Map<String, String> {
            val rows = readSource(file, "Emoji regional flags").removeSuffix("\n").split('\n')
            check(rows.first() == (listOf("region") + FLAG_TERMS.keys).joinToString("\t")) {
                "Regional flag table needs the region column and the six locale columns in order"
            }
            check(rows.size > 1) { "Regional flag table needs at least one row" }
            val seen = mutableSetOf<String>()
            val flags = rows.drop(1).map { row ->
                val fields = row.split('\t')
                check(fields.size == FLAG_TERMS.size + 1) { "Regional flag row needs a region and all six names" }
                val region = fields.first()
                check(region.matches(REGION_ID)) { "Regional flag ID must be two uppercase letters" }
                check(seen.add(region)) { "Duplicate regional flag ID: $region" }
                val names = fields.drop(1)
                check(names.all { it.isNotBlank() && it == it.trim() && it.none(Char::isISOControl) }) {
                    "Regional flag $region needs nonblank names without extra whitespace or control characters"
                }
                check(names.none { ';' in it.replace("&amp;", "") }) {
                    "Regional flag $region names cannot add an annotation delimiter"
                }
                val glyph = buildString {
                    for (letter in region) appendCodePoint(REGIONAL_INDICATOR_A + (letter - 'A'))
                }
                glyph to names
            }
            return FLAG_TERMS.entries.mapIndexed { column, (locale, term) ->
                val prefix = term + annotationSeparator(locale)
                locale to flags.joinToString("\n") { (glyph, names) -> "$glyph;$prefix${names[column]};$term" }
            }.toMap()
        }

        private fun annotationSeparator(locale: String) = if (locale == "fr") "\u202f: " else ": "

        private fun readSource(file: File, label: String = "Emoji locale"): String {
            val text = GeneratedAssetSafety.readSource(file, label)
            check(text.endsWith('\n') && '\r' !in text) { "$label source must use LF-terminated lines" }
            return text
        }

        private fun expandEnglishToneRows(text: String): String = buildString {
            for (row in text.removeSuffix("\n").lineSequence()) {
                val key = row.substringBefore(';')
                if (ENGLISH_TONES !in key || row.startsWith('@') || row.startsWith('#') || row.startsWith('[')) {
                    appendLine(row)
                    continue
                }
                val glyph = key.removeSuffix(ENGLISH_TONES)
                val validMarker = key != glyph && ENGLISH_TONES !in glyph
                check(validMarker && isPlainToken(glyph) && glyph.none(Char::isWhitespace)) {
                    "English +tones must follow one base glyph"
                }
                val variants = singleToneGlyphs(glyph, ENGLISH_TONES)
                appendLine(glyph + row.substring(key.length))
                appendLine("\t@toneVariants(${glyphJson.toJson(variants)})")
            }
        }

        private fun isUntonedScalar(glyph: String): Boolean {
            val code = BundledGlyphKey.scalarCode(glyph) ?: return false
            return code > 0x7f && code !in 0xFE0E..0xFE0F && code !in toneRange &&
                !Character.isISOControl(code) && glyph.none(Char::isWhitespace)
        }

        private fun singleToneGlyphs(glyph: String, marker: String): List<String> {
            check(glyph.split('\u200D').all { isUntonedScalar(it.removeSuffix(EMOJI_PRESENTATION)) }) {
                "English $marker needs one untoned glyph sequence"
            }
            val split = Character.charCount(glyph.codePointAt(0))
            val prefix = glyph.take(split)
            // The base keeps its text; a tone replaces only an immediately following VS16.
            val suffix = glyph.drop(split).removePrefix(EMOJI_PRESENTATION)
            return toneRange.map { prefix + String(Character.toChars(it)) + suffix }
        }

        private fun englishRoleGlyphs(roles: List<String>, base: String): List<String> =
            roles.flatMapIndexed { index, row ->
                val stem = row.split(';', limit = 3).getOrNull(1).orEmpty()
                if (index == 0) {
                    check(stem == base) { "First English tone role must match its base glyph" }
                    singleToneGlyphs(stem, "first tone role")
                } else {
                    val parts = stem.split('\u200D')
                    check(parts.size == 3 && parts.all(::isUntonedScalar)) {
                        "English paired tone role needs two untoned glyphs joined through one connector glyph"
                    }
                    val (left, connector, right) = parts
                    toneRange.flatMap { first ->
                        toneRange.filter { it != first }.map { second ->
                            "$left${String(Character.toChars(first))}\u200D$connector\u200D" +
                                "$right${String(Character.toChars(second))}"
                        }
                    }
                }
            }

        private fun englishStructure(text: String): Map<String, List<String>> {
            val groups = linkedMapOf<String, Pair<String?, List<String>>>()
            var category: String? = null
            var current: MutableList<String>? = null
            for (line in text.lineSequence()) {
                if (line.startsWith('[')) {
                    category = line
                    current = null
                    continue
                }
                val comment = line.startsWith('#')
                if (line.isBlank() || (comment && ';' !in line)) continue
                // Only the glyph column is shared; annotations can contain semicolons.
                val glyph = line.substringBefore(';').trim()
                check(glyph.isNotEmpty() && ';' in line && (comment || category != null)) {
                    "English emoji glyph row is malformed"
                }
                if (line.startsWith('\t')) {
                    checkNotNull(current) { "English emoji variation has no base" }.add(glyph)
                    continue
                }
                // Comment-like glyph rows are locale-owned bytes, not new variation groups.
                val owner = category.takeUnless { comment }
                val variations = if (comment) emptyList() else mutableListOf<String>().also { current = it }
                val old = groups.put(glyph, owner to variations)
                check(old == null) {
                    val entry = if (owner != null && old?.first == owner) "group" else "key"
                    "English emoji $entry is duplicated"
                }
            }
            return groups.mapValues { (_, group) -> group.second }
        }

        private fun inheritEnglishStructure(
            text: String,
            english: String,
            structure: Map<String, List<String>>,
            separator: String,
        ): String {
            val rows = text.removeSuffix("\n").split('\n')
            check(rows.first().startsWith("@toneKeywords")) { "Emoji locale source needs a tone keyword header" }
            check(rows.getOrNull(1) == INHERIT_HEADER) { "Localized emoji source needs the English structure header" }
            val groups = linkedMapOf<String, MutableList<String>>()
            var current: MutableList<String>? = null
            for (line in rows.drop(2)) {
                check(line.isNotBlank() && !line.startsWith("[") && !(line.startsWith("#") && ';' !in line)) {
                    "Localized emoji sources inherit the English scaffold"
                }
                check(line != INHERIT_HEADER) { "English structure header is misplaced or duplicated" }
                check("@tone" !in line) { "Compact locale source cannot declare tone markers" }
                if (line.startsWith("\t")) {
                    checkNotNull(current) { "Literal emoji variation has no base" }.add(line)
                } else {
                    val key = line.substringBefore(';').trim()
                    check(';' in line && key.isNotEmpty()) { "Localized emoji record is malformed" }
                    check(key in structure) { "Localized emoji record has no English key" }
                    current = mutableListOf(line)
                    check(groups.put(key, current) == null) { "Localized emoji key is duplicated" }
                }
            }
            check(groups.keys == structure.keys) { "Localized emoji source must provide every English key" }
            val toneKeywords by lazy { parseToneKeywords(rows.first()) }
            for ((key, records) in groups) {
                if (records.getOrNull(1)?.startsWith("\t$NAMED_TONE_ROLES") == true) {
                    check(records.first().count { it == ';' } == 2) { "Named tone roles need a three-field base row" }
                    val markerRows = records.subList(1, records.size)
                    val variants = expandToneRoles(markerRows, structure.getValue(key), toneKeywords, separator)
                    markerRows.clear()
                    records.addAll(variants)
                }
                if (records.any { it.startsWith(NAMED_VARIANTS) }) {
                    check(records.size == 2) { "Named tone variants must replace the whole group" }
                    continue
                }
                check(
                    records.size == 1 ||
                        records.drop(1).map { it.substringBefore(';').trim() } == structure.getValue(key),
                ) {
                    "Literal emoji variations must preserve ordered English glyphs"
                }
            }
            return buildList {
                for (line in english.removeSuffix("\n").split('\n')) {
                    when {
                        line.startsWith("@toneKeywords") -> add(rows.first())

                        line.startsWith("\t") -> Unit

                        line.isBlank() || line.startsWith("[") || (line.startsWith("#") && ';' !in line) -> add(line)

                        else -> {
                            val key = line.substringBefore(';').trim()
                            val local = groups.getValue(key)
                            addAll(local)
                            if (local.size == 1 && structure.getValue(key).isNotEmpty()) add("\t@toneVariants")
                        }
                    }
                }
            }.joinToString("\n", postfix = "\n")
        }

        private fun toneCodes(glyph: String) = glyph.codePoints().toArray().filter { it in toneRange }

        private fun toneStem(glyph: String) = buildString {
            glyph.codePoints().toArray().forEach { if (it !in toneRange) appendCodePoint(it) }
        }

        private fun parseToneKeywords(line: String): List<String> {
            val header = TONE_HEADER.matchEntire(line) ?: error("Malformed tone keyword header")
            val values = JsonSlurper().parseText(header.groupValues[1]) as? List<*>
                ?: error("Tone keywords must be an array")
            check(values.size == 5 && values.all(::isPlainToken) && values.toSet().size == 5) {
                "Tone keywords must be five distinct plain tokens"
            }
            return values.map { it as String }
        }

        private fun checkKeywordToneSlots(words: List<String>, tones: List<String>) {
            val slots = words.filter { it.startsWith('{') && it.endsWith('}') }.toSet()
            check(slots == keywordToneSlots.toSet() && tones.none(words::contains)) {
                "Keyword-order variants need all five tone slots instead of literal tones"
            }
        }

        private fun checkNamedKeywords(words: List<String>) {
            check(words.all(::isPlainToken) && words.distinct().size == words.size) {
                "Named tone variant keywords must be distinct plain tokens"
            }
        }

        private fun keywordToneWords(keywords: List<String>, tones: List<String>, active: List<String>) =
            keywords.mapNotNull { word ->
                val slot = keywordToneSlots.indexOf(word)
                if (slot < 0) word else tones[slot].takeIf(active::contains)
            }

        private fun expandToneRoles(
            rows: List<String>,
            glyphs: List<String>,
            tones: List<String>,
            namedToneSeparator: String,
        ): List<String> {
            val prefix = "\t$NAMED_TONE_ROLES;"
            val connector = rows.first().removePrefix(prefix)
            check(rows.first().startsWith(prefix) && isPlainToken(connector)) {
                "Named tone roles need a pair connector"
            }
            check(glyphs.size == 25 || glyphs.size == 65) {
                "Named tone roles need five singles and one or three runs of 20 pairs"
            }
            val pairSeparator = if (connector == ",") ", " else " $connector "
            val runs = listOf(glyphs.take(5)) + glyphs.drop(5).chunked(20)
            check(rows.size == runs.size + 1) { "Named tone roles need one role per glyph run" }
            val stems = mutableSetOf<String>()
            return rows.drop(1).zip(runs).flatMapIndexed { index, (row, run) ->
                val fields = row.split(';')
                check(
                    fields.size == 4 && fields[0] == "\t$TONE_ROLE" &&
                        isPlainToken(fields[1]) && isPlainToken(fields[2]),
                ) { "A tone role needs a stem, name, and keywords" }
                val (_, stem, name, vocabulary) = fields
                val nameStart = name.removeSuffix(TONE_NAME_SLOT)
                check(TONE_NAME_SLOT !in nameStart && nameStart.isNotBlank() && (nameStart == name || index > 0)) {
                    "A paired tone role may end its name with one {tones} slot"
                }
                val localizedPrefix = if (nameStart == name) name + namedToneSeparator else nameStart
                check(stems.add(stem) && run.all { toneStem(it) == stem }) {
                    "Tone roles must follow the English glyph stem order"
                }
                val codes = run.map(::toneCodes)
                if (index == 0) {
                    check(codes == toneRange.map { listOf(it) }) { "First tone role needs five ordered single tones" }
                } else {
                    check(codes.all { it.size == 2 && it.first() != it.last() } && codes.toSet().size == 20) {
                        "Each paired tone role needs all 20 distinct unequal tone pairs"
                    }
                }
                val keywords = vocabulary.split('|')
                checkKeywordToneSlots(keywords, tones)
                checkNamedKeywords(keywords)
                run.zip(codes).map { (glyph, points) ->
                    val active = points.map { tones[it - toneRange.first] }
                    val toneName = active.joinToString(pairSeparator)
                    val words = keywordToneWords(keywords, tones, active).joinToString("|")
                    "\t$glyph;$localizedPrefix$toneName;$words"
                }
            }
        }

        private fun checkKeywordToneGroup(variations: List<String>) {
            val codes = variations.map(::toneCodes)
            val singles = codes == toneRange.map { listOf(it) }
            val pairs = codes.size == 25 && codes.all { it.size in 1..2 } &&
                codes.map { it.first() to it.last() }.toSet().size == 25
            check(singles || pairs) { "Keyword-order variants need five ordered single tones or all 25 tone pairs" }
        }

        private fun orderedToneTitle(
            baseName: String,
            separator: String,
            connector: String,
            title: String,
        ): (List<String>) -> String {
            val parts = title.split('|')
            check(
                isPlainToken(connector) && parts.count { it == TONE_NAME_SLOT } == 1 &&
                    parts.all { it == TONE_NAME_SLOT || (isPlainToken(it) && '{' !in it && '}' !in it) },
            ) { "Ordered tone title needs a connector and exactly one {tones} slot" }
            val conjunction = if (connector == ",") ", " else " $connector "
            fun join(words: List<String>): String {
                if (words.size == 1) return words.single()
                return words.dropLast(1).joinToString(", ") + conjunction + words.last()
            }

            val qualifiers = parts.filterNot { it == TONE_NAME_SLOT }
            val suffix = if (qualifiers.isEmpty()) "" else separator + join(qualifiers)
            val lead = baseName.removeSuffix(suffix)
            check(baseName.endsWith(suffix) && lead.isNotBlank()) { "Ordered tone title must match the base name" }
            return { tones ->
                val words = parts.flatMap { if (it == TONE_NAME_SLOT) tones else listOf(it) }
                lead + separator + join(words)
            }
        }

        private fun expand(
            text: String,
            glyphs: Map<String, List<String>>,
            isEnglish: Boolean = false,
            namedToneSeparator: String = ": ",
        ): String {
            var tones: List<String>? = null
            var category: String? = null
            var base: List<String>? = null
            var hasVariation = false
            var expanded = false
            val source = text.removeSuffix("\n").split('\n')
            val lines = buildList {
                var nextLine = 0
                while (nextLine < source.size) {
                    val line = source[nextLine++]
                    when {
                        line.startsWith("@toneKeywords") -> {
                            check(tones == null && category == null && base == null) { "Misplaced tone keyword header" }
                            tones = parseToneKeywords(line)
                        }

                        line == "\t@toneVariants" || line.startsWith("\t@toneVariants(") ||
                            line.startsWith(NAMED_VARIANTS) -> {
                            val tokens = checkNotNull(tones) { "Tone variants need a keyword header" }
                            val fields = checkNotNull(base) { "Tone variants need a valid base row" }
                            check(fields.size == 3 && category != null && !hasVariation) {
                                "Tone variants must replace a whole valid group"
                            }
                            val named = line.startsWith(NAMED_VARIANTS)
                            val inOrder = line.startsWith(ORDERED_NAMED_VARIANTS)
                            val byKeywordOrder = line.startsWith(KEYWORD_ORDER_NAMED_VARIANTS)
                            val namedFields = if (named) {
                                val marker = when {
                                    byKeywordOrder -> KEYWORD_ORDER_NAMED_VARIANTS
                                    inOrder -> ORDERED_NAMED_VARIANTS
                                    else -> NAMED_VARIANTS
                                }
                                check((!isEnglish || byKeywordOrder) && line.startsWith("$marker;")) {
                                    "Malformed localized named tone variant marker"
                                }
                                val payload = line.removePrefix("$marker;")
                                val columns = if (byKeywordOrder) payload.split(';') else listOf(payload)
                                columns.also {
                                    check(it.size == 1 || it.size == 3) {
                                        "Malformed localized named tone variant marker"
                                    }
                                }
                            } else {
                                emptyList()
                            }
                            val keywords = if (named) {
                                namedFields.first().split('|').also { words ->
                                    if (inOrder) {
                                        check(words.count { it == TONE_SLOT } == 1) {
                                            "Ordered named tone variants need exactly one {tone} slot"
                                        }
                                        check(tokens.none(words::contains)) {
                                            "Ordered named tone variants must use {tone} for tone keywords"
                                        }
                                    }
                                    if (byKeywordOrder) checkKeywordToneSlots(words, tokens)
                                    checkNamedKeywords(words)
                                }
                            } else {
                                fields[2].split('|').map { it.trim() }
                            }
                            val customTitle = if (namedFields.size == 3) {
                                orderedToneTitle(fields[1], namedToneSeparator, namedFields[1], namedFields[2])
                            } else {
                                null
                            }
                            val variations = if (isEnglish && byKeywordOrder) {
                                singleToneGlyphs(fields[0].trim(), marker = "named tone variants")
                            } else if (isEnglish) {
                                val marker = VARIANTS_HEADER.matchEntire(line)
                                    ?: error("English tone variants need an explicit glyph list")
                                val values = try {
                                    JsonSlurper().parseText(marker.groupValues[1]) as? List<*>
                                } catch (cause: Exception) {
                                    throw IllegalStateException("Explicit emoji glyph list is malformed JSON", cause)
                                } ?: error("Explicit emoji glyph list must be an array")
                                check(
                                    values.isNotEmpty() && values.all(::isPlainToken),
                                ) { "Explicit emoji glyph list needs non-empty scalar strings" }
                                values.map { it as String }
                            } else {
                                check(named || line == "\t@toneVariants") {
                                    "Only English may declare explicit emoji glyphs"
                                }
                                glyphs[fields[0].trim()]
                            }
                            check(!variations.isNullOrEmpty()) { "Tone variants have no English glyph group" }
                            if (byKeywordOrder) {
                                checkKeywordToneGroup(variations)
                            } else if (named) {
                                check(variations.size == tokens.size) {
                                    "Named tone variants need five ordered single tones"
                                }
                            }
                            for ((index, glyph) in variations.withIndex()) {
                                val indices = toneCodes(glyph)
                                check(indices.isNotEmpty()) { "Generated variation has no skin tone" }
                                val toneWords = indices.map { tokens[it - toneRange.first] }
                                val name = when {
                                    byKeywordOrder -> {
                                        val uniqueTones = toneWords.distinct()
                                        customTitle?.invoke(uniqueTones)
                                            ?: fields[1] + namedToneSeparator + uniqueTones.joinToString(", ")
                                    }

                                    named -> {
                                        check(indices.singleOrNull() == toneRange.first + index) {
                                            "Named tone variants need five ordered single tones"
                                        }
                                        "${fields[1]}$namedToneSeparator${toneWords.single()}"
                                    }

                                    else -> ""
                                }
                                val words = when {
                                    byKeywordOrder -> keywordToneWords(keywords, tokens, toneWords)
                                    inOrder -> keywords.map { if (it == TONE_SLOT) toneWords.single() else it }
                                    else -> (keywords + toneWords).distinct().sortedBy { it.lowercase(Locale.ROOT) }
                                }
                                add("\t$glyph;$name;${words.joinToString("|")}")
                            }
                            hasVariation = true
                            expanded = true
                        }

                        "@tone" in line -> error("Malformed tone variant marker")

                        isEnglish && line.startsWith("\t$NAMED_TONE_ROLES;") -> {
                            val roles = source.subList(nextLine, source.size)
                                .takeWhile { it.startsWith("\t$TONE_ROLE;") }
                            check(roles.size == 2 || roles.size == 4) {
                                "Misplaced named tone role marker: expected two or four roles"
                            }
                            check(roles.none { "@tone" in it }) { "Malformed tone variant marker" }
                            val fields = checkNotNull(base) { "English tone roles need a valid base row" }
                            check(fields.size == 3 && category != null && !hasVariation) {
                                "English tone roles must replace a whole valid group"
                            }
                            val tokens = checkNotNull(tones) { "Tone variants need a keyword header" }
                            val variants = englishRoleGlyphs(roles, fields[0].trim())
                            addAll(expandToneRoles(listOf(line) + roles, variants, tokens, namedToneSeparator))
                            nextLine += roles.size
                            hasVariation = true
                            expanded = true
                        }

                        line.substringBefore(';').trim().let { it == NAMED_TONE_ROLES || it == TONE_ROLE } ->
                            error("Misplaced named tone role marker")

                        line.startsWith("#") || line.isBlank() -> add(line)

                        line.startsWith("[") -> {
                            category = line
                            base = null
                            hasVariation = false
                            expanded = false
                            add(line)
                        }

                        else -> {
                            if (line.startsWith("\t")) {
                                check(!expanded) { "Literal variation follows an expanded group" }
                                hasVariation = true
                            } else {
                                base = line.split(';')
                                hasVariation = false
                                expanded = false
                            }
                            add(line)
                        }
                    }
                }
            }
            check(tones != null) { "Emoji locale source needs a tone keyword header" }
            return lines.joinToString("\n", postfix = "\n")
        }
    }
}

val projectTargetSdk: String by project
val projectVersionCode: String by project
val projectVersionName: String by project
val projectVersionNameSuffix = projectVersionName.substringAfter("-", "").let { suffix ->
    if (suffix.isNotEmpty()) {
        "-$suffix"
    } else {
        suffix
    }
}

kotlin {
    compilerOptions {
        freeCompilerArgs.set(
            listOf(
                "-opt-in=kotlin.contracts.ExperimentalContracts",
                "-Xexplicit-backing-fields",
                "-Xcontext-parameters",
            ),
        )
    }
}

configure<ApplicationExtension> {
    namespace = "dev.patrickgold.florisboard"
    buildToolsVersion = tools.versions.buildTools.get()

    defaultConfig {
        applicationId = "dev.patrickgold.florisboard"
        targetSdk = projectTargetSdk.toInt()
        versionCode = projectVersionCode.toInt()
        versionName = projectVersionName.substringBefore("-")

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        buildConfigField("String", "BUILD_COMMIT_HASH", "\"${getGitCommitHash().get()}\"")
        buildConfigField("String", "FLADDONS_API_VERSION", "\"v~draft2\"")
        buildConfigField("String", "FLADDONS_STORE_URL", "\"beta.addons.florisboard.org\"")

        sourceSets {
            maybeCreate("androidTest").apply {
                assets.directories += "$projectDir/schemas"
                assets.directories += "$projectDir/../test-fixtures/fonts"
            }
        }
    }

    bundle {
        language {
            // We disable language split because FlorisBoard does not use
            // runtime Google Play Service APIs and thus cannot dynamically
            // request to download the language resources for a specific locale.
            enableSplit = false
        }
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    buildTypes {
        named("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug+${getGitCommitHash(short = true).get()}"

            isDebuggable = true
        }

        create("beta") {
            applicationIdSuffix = ".beta"
            versionNameSuffix = projectVersionNameSuffix

            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            isMinifyEnabled = true
            isShrinkResources = true
        }

        named("release") {
            versionNameSuffix = projectVersionNameSuffix

            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            isMinifyEnabled = true
            isShrinkResources = true
        }

        create("benchmark") {
            initWith(getByName("release"))

            applicationIdSuffix = ".bench"
            versionNameSuffix = "-bench+${getGitCommitHash(short = true).get()}"

            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }

        // Capture profile rules from readable, unoptimized code. The shipped
        // release and measured benchmark variants remain minified.
        create("profile") {
            initWith(getByName("release"))

            applicationIdSuffix = ".profile"
            versionNameSuffix = "-profile+${getGitCommitHash(short = true).get()}"

            isMinifyEnabled = false
            isShrinkResources = false
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    lint {
        /*
         * lint.xml configures detectors. lint-baseline.xml records findings
         * present when the gate was introduced, so new warnings and errors
         * fail the gate.
         */
        lintConfig = file("lint.xml")
        baseline = file("lint-baseline.xml")
        abortOnError = true
        checkDependencies = true
        warningsAsErrors = true
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
        unitTests.all {
            it.useJUnitPlatform()
        }
    }
}

private class AssetGeneratorFixture(private val directory: File) {
    private var caseNumber = 0

    fun nextCase(prefix: String = "case") = reset("$prefix-${caseNumber++}")

    fun reset(name: String) = directory.resolve(name).also {
        GeneratedAssetSafety.removeTreeNoFollow(it.toPath())
    }

    fun verify(failure: String?, absent: List<File> = emptyList(), generate: () -> Unit) {
        if (failure == null) {
            generate()
            return
        }
        val error = runCatching(generate).exceptionOrNull()
        check(error?.message?.contains(failure) == true) { "Expected generator failure '$failure', got $error" }
        absent.forEach { file -> check(!file.exists()) { "Invalid generator source produced ${file.name}" } }
    }
}

private fun File.writeFixture(path: String, text: String) = resolve(path).apply {
    parentFile.mkdirs()
    writeText(text)
}

private fun File.linkFixture(path: String, target: File) {
    val link = resolve(path)
    link.parentFile.mkdirs()
    Files.createSymbolicLink(link.toPath(), target.toPath())
}

val testLocalizationAssetGenerator by tasks.registering {
    group = "verification"
    description = "Exercises bundled manifest and popup generation with synthetic sources."

    doLast {
        val marker = "@@COMMON_RIGHT_POPUP@@"
        val fragment = "    \"~right\": {\n      \"main\": {\"code\": 44}\n    }"
        val assetPath = "ime/keyboard/org.florisboard.localization/popupMappings"
        val firstPreset = "    @preset({\"tag\": \"en-US\", \"currency\": \"dollar\", \"characters\": \"qwerty\"})"
        val secondPreset = "    @preset({\"tag\": \"en-US\", \"currency\": \"euro\", " +
            "\"popup\": \"en\", \"characters\": \"qwertz\", \"symbols\": \"western\"})"
        val extraPresets = (2 until 71).joinToString(",\n") { index ->
            "    @preset({\"tag\": \"case-$index\", \"currency\": \"dollar\", \"characters\": \"qwerty\"})"
        }
        val literalPreset = "{\"languageTag\":\"fr\",\"composer\":\"org.florisboard.composers:appender\"," +
            "\"currencySet\":\"org.florisboard.currencysets:euro\",\"preferred\":{" +
            "\"characters\":\"org.florisboard.layouts:azerty\"}}"
        val secondLiteral = "{\"languageTag\":\"de\",\"composer\":\"org.florisboard.composers:appender\"," +
            "\"currencySet\":\"org.florisboard.currencysets:euro\",\"preferred\":{" +
            "\"characters\":\"org.florisboard.layouts:qwertz\"}}"
        val fixture = AssetGeneratorFixture(temporaryDir)

        fun exercise(
            ids: List<String>,
            files: Map<String, String>,
            shared: String = fragment,
            failure: String? = null,
            expectOutputAbsent: Boolean = true,
            outputPath: String = "output",
            root: File = fixture.nextCase(),
            prepare: (File) -> Unit = {},
        ): File {
            val sources = root.resolve("sources").apply { mkdirs() }
            for ((name, text) in files) sources.resolve(name).writeText(text)
            val sharedFile = root.resolve("right.inc").apply { writeText("$shared\n") }
            val extension = root.resolve("extension.json").apply {
                val entries = ids.joinToString { "{\"id\":\"$it\"}" }
                writeText(
                    "{\"meta\":{\"id\":\"org.florisboard.localization\"},\"popupMappings\":[$entries]," +
                        "\"subtypePresets\":[\n" +
                        "$firstPreset,\n$secondPreset,\n$extraPresets,\n" +
                        "    $literalPreset,\n    $secondLiteral\n]}\n",
                )
            }
            val output = root.resolve(outputPath)
            val popups = output.resolve(assetPath)
            val manifest = popups.parentFile.resolve("extension.json")
            prepare(root)
            fixture.verify(failure, listOf(popups, manifest).takeIf { expectOutputAbsent }.orEmpty()) {
                GenerateLocalizationAssets.render(sources, sharedFile, extension, output)
            }
            return popups
        }

        val generatedRoot = fixture.nextCase()
        val generated = exercise(
            listOf("en", "fr", "ar"),
            mapOf(
                "en.json.in" to """
                    |{
                    |  "uri": [".example-9", ".gov.uk", ".net"],
                    |  "all": {
                    |    @autoRelevant(
                    |      "a": ["à", "á"],
                    |      "b": ["ɓ"]
                    |    ),
                    |    "literal": {"main":{"code":44}},
                    |    @textRelevant(
                    |      "c": ["𛅐"],
                    |      "d": ["ð"]
                    |    ),
                    |$marker
                    |  }
                    |}
                """.trimMargin() + "\n",
                "fr.json.in" to "{\"all\":{\n$marker\n},\"uri\":{}}\n",
                "ar.json" to "{\"all\":{\"a\":{}}}\n",
            ),
            root = generatedRoot,
        ) { root ->
            root.writeFixture("output/stale.json", "stale")
            val sentinel = root.writeFixture("outside/keep.json", "safe")
            root.linkFixture("output/stale-link", sentinel.parentFile)
        }
        check(generatedRoot.resolve("output").listFiles().orEmpty().map(File::getName) == listOf("ime"))
        check(generatedRoot.resolve("outside/keep.json").readText() == "safe")
        check(
            generated.listFiles().orEmpty().map(File::getName).sorted() ==
                listOf("ar.json", "en.json", "fr.json"),
        )
        check(generated.resolve("ar.json").readText() == "{\"all\":{\"a\":{}}}\n")
        check(
            generated.resolve("en.json").readText() == """
                |{
                |  "uri": {
                |    "~right": {
                |      "main": { "code": -255, "label": ".example-9" },
                |      "relevant": [
                |        { "code": -255, "label": ".gov.uk" },
                |        { "code": -255, "label": ".net" }
                |      ]
                |    }
                |  },
                |  "all": {
                |    "a": {
                |      "relevant": [
                |        { "$": "auto_text_key", "code": 224, "label": "à" },
                |        { "$": "auto_text_key", "code": 225, "label": "á" }
                |      ]
                |    },
                |    "b": {
                |      "relevant": [
                |        { "$": "auto_text_key", "code": 595, "label": "ɓ" }
                |      ]
                |    },
                |    "literal": {"main":{"code":44}},
                |    "c": {
                |      "relevant": [
                |        { "code": 110928, "label": "𛅐" }
                |      ]
                |    },
                |    "d": {
                |      "relevant": [
                |        { "code": 240, "label": "ð" }
                |      ]
                |    },
                |$fragment
                |  }
                |}
            """.trimMargin() + "\n",
        )
        check(generated.resolve("fr.json").readText() == "{\"all\":{\n$fragment\n},\"uri\":{}}\n")
        val generatedManifest = generated.parentFile.resolve("extension.json").readText()
        check(
            generatedManifest.startsWith(
                "{\"meta\":{\"id\":\"org.florisboard.localization\"},\"popupMappings\":[" +
                    "{\"id\":\"en\"}, {\"id\":\"fr\"}, {\"id\":\"ar\"}],\"subtypePresets\":[\n" +
                    "    {\n      \"languageTag\": \"en-US\",\n" +
                    "      \"composer\": \"org.florisboard.composers:appender\",\n" +
                    "      \"currencySet\": \"org.florisboard.currencysets:dollar\",\n" +
                    "      \"preferred\": {\n        \"characters\": \"org.florisboard.layouts:qwerty\"\n" +
                    "      }\n    },\n" +
                    "    {\n      \"languageTag\": \"en-US\",\n" +
                    "      \"composer\": \"org.florisboard.composers:appender\",\n" +
                    "      \"currencySet\": \"org.florisboard.currencysets:euro\",\n" +
                    "      \"popupMapping\": \"org.florisboard.localization:en\",\n" +
                    "      \"preferred\": {\n        \"characters\": \"org.florisboard.layouts:qwertz\",\n" +
                    "        \"symbols\": \"org.florisboard.layouts:western\"\n      }\n    },\n",
            ),
        )
        check(generatedManifest.endsWith("    $literalPreset,\n    $secondLiteral\n]}\n"))
        val generatedPresets = (JsonSlurper().parseText(generatedManifest) as Map<*, *>)["subtypePresets"] as List<*>
        check(generatedPresets.size == 73)
        check(
            generatedPresets.map { (it as Map<*, *>)["languageTag"] } ==
                listOf("en-US", "en-US") + (2 until 71).map { "case-$it" } + listOf("fr", "de"),
        )

        for (invalidSuffixes in listOf("[]", "[\".valid\", 7]", "[\"\"]")) {
            exercise(
                listOf("en"),
                mapOf("en.json" to "{\n  \"uri\": $invalidSuffixes\n}\n"),
                failure = "nonempty URI suffix strings",
            )
        }
        exercise(
            listOf("en"),
            mapOf("en.json" to "{\n  \"uri\": [\n    \".valid\"\n  ]\n}\n"),
            failure = "on its own line",
        )
        for ((glyphs, failure) in listOf(
            """{ "auto": [] }""" to "nonempty glyph popup list",
            """{ "text": ["a", "bc"] }""" to "single Unicode scalars",
            """{ "text": [7] }""" to "single Unicode scalars",
            """{ "auto": ["\ud800"] }""" to "single Unicode scalars",
            """{ "other": ["a"] }""" to "glyph popup type",
            """{ "auto": ["a"], "text": ["b"] }""" to "one glyph popup key type",
            """{ "auto": ["a"], "auto": ["b"] }""" to "on its own line",
        )) {
            val popup = "{\n  \"all\": {\n    \"x\": {\n      \"relevant\": $glyphs\n    }\n  }\n}\n"
            exercise(listOf("en"), mapOf("en.json" to popup), failure = failure)
        }
        for ((body, failure) in listOf(
            "      \"a\": [\"a\"]\n      \"b\": [\"b\"]\n    )\n" to "malformed popup relevance row",
            "      \"a\": [\"a\"],\n      \"\\u0061\": [\"b\"]\n    )\n" to "repeated popup relevance key",
            "      \"a\": [\"a\"],\n      \"b\": [\"b\"]\n" to "malformed popup relevance group",
        )) {
            val popup = "{\n  \"all\": {\n    @autoRelevant(\n$body  }\n}\n"
            exercise(listOf("en"), mapOf("en.json" to popup), failure = failure)
        }

        val wholePopups = exercise(
            listOf("en"),
            mapOf(
                "en.json" to """
                    {"all":{
                        "a": { "auto": ["à", "á", "ä"] },
                        "b": { "text": ["𛅐"] }
                    }}
                """.trimIndent() + "\n",
            ),
        )
        val expectedWholePopups = """
            {"all":{
                "a":{"main":{"$":"auto_text_key","code":224,"label":"à"},"relevant":[
                    {"$":"auto_text_key","code":225,"label":"á"},{"$":"auto_text_key","code":228,"label":"ä"}
                ]},
                "b":{"main":{"code":110928,"label":"𛅐"}}
            }}
        """.trimIndent()
        check(
            JsonSlurper().parseText(wholePopups.resolve("en.json").readText()) ==
                JsonSlurper().parseText(expectedWholePopups),
        )
        for ((popup, failure) in listOf(
            """{"all":{"x":{"auto":["a"],"relevant":[]}}}""" to "one glyph popup key type",
            """{"all":{"x":{"main":{"text":["a"]}}}}""" to "must be inside a popup set",
            """{"all":{"x":{"text":["a"]}}}""" to "on its own line",
            "{\n  \"all\": {\n    \"x\": { \"auto\": [\"a\"] },\n" +
                "    \"x\": { \"auto\": [\"b\"] }\n  }\n}\n" to "on its own line",
        )) {
            exercise(listOf("en"), mapOf("en.json" to popup), failure = failure)
        }

        fun rejectChangedManifest(failure: String, change: (String) -> String) {
            exercise(listOf("en"), mapOf("en.json" to "{}"), failure = failure) { root ->
                val manifest = root.resolve("extension.json")
                manifest.writeText(change(manifest.readText()))
            }
        }

        rejectChangedManifest("Expected 71 @preset markers, found 0") { it.replace("@preset", "@preseT") }
        rejectChangedManifest("Expected 71 @preset markers, found 70") { it.replaceFirst("$firstPreset,\n", "") }
        rejectChangedManifest("Expected 71 @preset markers, found 72") {
            it.replaceFirst("$firstPreset,\n", "$firstPreset,\n$firstPreset,\n")
        }
        rejectChangedManifest("Expected 73 subtype presets, found 72") { it.replace("    $literalPreset,\n", "") }
        rejectChangedManifest("Duplicate subtype preset record") { it.replaceFirst(secondPreset, firstPreset) }
        rejectChangedManifest("Malformed @preset marker") { it.replace("@preset(", "@preset!(") }
        rejectChangedManifest("Duplicate @preset field") {
            it.replaceFirst("\"tag\": \"en-US\"", "\"tag\": \"en-US\", \"tag\": \"hy\"")
        }
        rejectChangedManifest("Unknown @preset field") {
            it.replaceFirst("\"currency\": \"dollar\"", "\"currency\": \"dollar\", \"extra\": \"x\"")
        }
        rejectChangedManifest("@preset needs characters") { it.replaceFirst(", \"characters\": \"qwerty\"", "") }
        rejectChangedManifest("malformed JSON") { it.replace("]}\n", "]\n") }
        exercise(listOf("en"), mapOf("en.json" to "{}"), failure = "malformed UTF-8") { root ->
            Files.write(root.resolve("extension.json").toPath(), byteArrayOf(0xc3.toByte(), 0x28))
        }
        exercise(listOf("en"), mapOf("en.json" to "{}"), failure = "missing or linked") { root ->
            val template = root.resolve("extension.json")
            val outside = root.resolve("outside.json")
            Files.move(template.toPath(), outside.toPath())
            Files.createSymbolicLink(template.toPath(), outside.toPath())
        }

        exercise(listOf("en"), emptyMap(), failure = "missing=[en.json]")
        exercise(listOf("en"), mapOf("en.json" to "{}", "extra.json" to "{}"), failure = "extra=[extra.json]")
        exercise(
            listOf("en"),
            mapOf(
                "en.json" to "{}",
                "en.json.in" to "{\"all\":{\n$marker\n}}",
            ),
            failure = "Duplicate popup mapping file",
        )
        exercise(
            listOf("en"),
            mapOf(
                "en.json.in" to "{\"all\":{\n$marker,\n$marker\n}}",
            ),
            failure = "one shared popup marker",
        )
        exercise(listOf("en"), mapOf("en.json.in" to "{\"all\":{}}"), failure = "one shared popup marker")
        exercise(listOf("en"), mapOf("en.json" to marker), failure = "no shared popup marker")
        exercise(listOf("en"), mapOf("en.json.in" to "{\"all\":{\n$marker\n"), failure = "malformed JSON")
        exercise(listOf("en"), mapOf("en.json" to "{broken}"), failure = "malformed JSON")
        exercise(listOf("en"), mapOf("en.json" to "{}"), failure = "malformed UTF-8") { root ->
            Files.write(root.resolve("sources/en.json").toPath(), byteArrayOf(0xc3.toByte(), 0x28))
        }
        exercise(listOf("en"), mapOf("en.json" to "{}"), failure = "malformed UTF-8") { root ->
            Files.write(root.resolve("right.inc").toPath(), byteArrayOf(0xc3.toByte(), 0x28))
        }
        exercise(listOf("en"), emptyMap(), failure = "missing or linked") { root ->
            val outside = root.resolve("outside.json").apply { writeText("{}") }
            Files.createSymbolicLink(root.resolve("sources/en.json").toPath(), outside.toPath())
        }
        exercise(listOf("en"), mapOf("en.json" to "{}"), failure = "missing or linked") { root ->
            val linked = root.resolve("right.inc")
            val outside = root.resolve("outside.inc")
            Files.move(linked.toPath(), outside.toPath())
            Files.createSymbolicLink(linked.toPath(), outside.toPath())
        }
        exercise(listOf("en"), mapOf("en.json.in" to "{\"uri\":{\n$marker\n}}"), failure = "all.~right")
        val sharedPopup = mapOf("en.json.in" to "{\"all\":{\n$marker\n}}")
        for ((shared, failure) in listOf(
            "    \"~right\": {\n      broken\n    }" to "malformed JSON",
            "    \"~right\": {},\n    \"extra\": {\n    }" to "only one ~right entry",
            "    \"~right\": {},\n    \"~right\": {\n    }" to "only one ~right entry",
        )) {
            exercise(listOf("en"), sharedPopup, shared = shared, failure = failure)
        }
        val malformedPopup = mapOf("en.json" to "{broken}")
        exercise(listOf("en"), malformedPopup, failure = "malformed JSON") { root ->
            root.writeFixture("output/$assetPath/stale.json", "{}")
        }
        val nested = fixture.nextCase()
        exercise(listOf("en"), malformedPopup, failure = "malformed JSON", root = nested) { root ->
            val sentinel = root.writeFixture("outside/keep.json", "safe")
            root.linkFixture("output/$assetPath/nested", sentinel.parentFile)
        }
        check(nested.resolve("outside/keep.json").readText() == "safe")

        val emptyPopup = mapOf("en.json" to "{}")
        val imeLink = fixture.nextCase()
        val stale = "outside/keyboard/org.florisboard.localization/popupMappings/stale.json"
        exercise(listOf("en"), emptyPopup, root = imeLink) { root ->
            root.writeFixture(stale, "safe")
            root.linkFixture("output/ime", root.resolve("outside"))
        }
        check(imeLink.resolve(stale).readText() == "safe")

        for ((output, link) in listOf("output" to "output", "linked/debug" to "linked")) {
            val linkedRoot = fixture.nextCase()
            exercise(
                listOf("en"),
                emptyPopup,
                failure = "output path is linked",
                expectOutputAbsent = false,
                outputPath = output,
                root = linkedRoot,
            ) { root ->
                val sentinel = root.writeFixture("outside/keep.json", "safe")
                root.linkFixture(link, sentinel.parentFile)
            }
            check(linkedRoot.resolve("outside/keep.json").readText() == "safe")
        }
        exercise(listOf("en", "en"), mapOf("en.json" to "{}"), failure = "Duplicate popup mapping ID")
        exercise(listOf("../other"), emptyMap(), failure = "Invalid popup mapping ID")
    }
}

val testCharacterLayoutAssetGenerator by tasks.registering {
    group = "verification"
    description = "Exercises keyboard layout expansion and invalid-source rejection."

    doLast {
        val assetPath = "ime/keyboard/org.florisboard.layouts/layouts/characters"
        val staticLayout = "[[{\"code\":0}]]\n"
        val ascii = "[\n  [\n    @autoKeys(\"abc\")\n  ]\n]\n"
        val warang = "[\n  [\n    @autoKeys(\"𑣀𑣂𑣃\", width=7),\n    {\"code\":0}\n  ]\n]\n"
        val plain = "[\n  [\n    @autoKeys(\"aBc\", width=6, caseAware=false),\n    {\"code\":0}\n  ]\n]\n"
        val fixture = AssetGeneratorFixture(temporaryDir)

        fun exercise(
            ids: List<String>,
            templates: Map<String, String>,
            static: Map<String, String> = emptyMap(),
            failure: String? = null,
            expectOutputAbsent: Boolean = true,
            prepare: (File) -> Unit = {},
        ): File {
            val root = fixture.nextCase()
            val sources = root.resolve("sources").apply { mkdirs() }
            val staticFiles = root.resolve("static").apply { mkdirs() }
            templates.forEach { (name, text) -> sources.resolve(name).writeText(text, Charsets.UTF_8) }
            static.forEach { (name, text) -> staticFiles.resolve(name).writeText(text, Charsets.UTF_8) }
            val extension = root.resolve("extension.json").apply {
                val components = ids.joinToString(",") { "{\"id\":\"$it\"}" }
                writeText("{\"layouts\":{\"characters\":[$components]}}", Charsets.UTF_8)
            }
            val output = root.resolve("output")
            val generated = output.resolve(assetPath)
            prepare(root)
            fixture.verify(failure, listOf(generated).takeIf { expectOutputAbsent }.orEmpty()) {
                GenerateCharacterLayoutAssets.render(sources, staticFiles, extension, output)
            }
            return generated
        }

        val generated = exercise(
            listOf("ascii", "plain", "warang", "other"),
            mapOf("ascii.json.in" to ascii, "plain.json.in" to plain, "warang.json.in" to warang),
            static = mapOf("other.json" to staticLayout),
        )
        check(
            generated.listFiles().orEmpty().map(File::getName).sorted() ==
                listOf("ascii.json", "plain.json", "warang.json"),
        )
        check(
            generated.resolve("ascii.json").readText() ==
                "[\n  [\n" +
                "    { \"$\": \"auto_text_key\", \"code\":   97, \"label\": \"a\" },\n" +
                "    { \"$\": \"auto_text_key\", \"code\":   98, \"label\": \"b\" },\n" +
                "    { \"$\": \"auto_text_key\", \"code\":   99, \"label\": \"c\" }\n" +
                "  ]\n]\n",
        )
        check(
            generated.resolve("warang.json").readText() ==
                "[\n  [\n" +
                "    { \"$\": \"auto_text_key\", \"code\":  71872, \"label\": \"𑣀\" },\n" +
                "    { \"$\": \"auto_text_key\", \"code\":  71874, \"label\": \"𑣂\" },\n" +
                "    { \"$\": \"auto_text_key\", \"code\":  71875, \"label\": \"𑣃\" },\n" +
                "    {\"code\":0}\n  ]\n]\n",
        )
        check(
            generated.resolve("plain.json").readText() ==
                "[\n  [\n" +
                "    { \"code\":    97, \"label\": \"a\" },\n" +
                "    { \"code\":    66, \"label\": \"B\" },\n" +
                "    { \"code\":    99, \"label\": \"c\" },\n" +
                "    {\"code\":0}\n  ]\n]\n",
        ) { "Plain key run changed emitted key bytes" }

        val paired = "[\n  [\n    @caseKeys(\"a\\\"𑣀\", \"B\\\\𑣂\", width=7),\n" +
            "    {\"code\":0}\n  ],\n  [\n    @caseKeys(\"abc\", \"XYZ\")\n  ],\n" +
            "  [\n    @kanaKeys(\"abc\", \"XYZ\", \"𑣀𑣂𑣃\", width=7),\n    {\"code\":0}\n  ],\n" +
            "  [\n    @kanaKeys(\"abc\", \"XYZ\", \"DEF\")\n  ]\n]\n"
        val pairedOutput = exercise(listOf("paired"), mapOf("paired.json.in" to paired))
        check(
            pairedOutput.resolve("paired.json").readText() ==
                """
                [
                  [
                    { "${'$'}": "case_selector",
                      "lower": { "code":     97, "label": "a" },
                      "upper": { "code":     66, "label": "B" }
                    },
                    { "${'$'}": "case_selector",
                      "lower": { "code":     34, "label": "\"" },
                      "upper": { "code":     92, "label": "\\" }
                    },
                    { "${'$'}": "case_selector",
                      "lower": { "code":  71872, "label": "𑣀" },
                      "upper": { "code":  71874, "label": "𑣂" }
                    },
                    {"code":0}
                  ],
                  [
                    { "${'$'}": "case_selector",
                      "lower": { "code":   97, "label": "a" },
                      "upper": { "code":   88, "label": "X" }
                    },
                    { "${'$'}": "case_selector",
                      "lower": { "code":   98, "label": "b" },
                      "upper": { "code":   89, "label": "Y" }
                    },
                    { "${'$'}": "case_selector",
                      "lower": { "code":   99, "label": "c" },
                      "upper": { "code":   90, "label": "Z" }
                    }
                  ],
                  [
                    { "${'$'}": "kana_selector",
                      "hira": { "code":     97, "label": "a" },
                      "kata": { "${'$'}": "char_width_selector",
                        "full": { "code":     88, "label": "X" },
                        "half": { "code":  71872, "label": "𑣀" }
                      }
                    },
                    { "${'$'}": "kana_selector",
                      "hira": { "code":     98, "label": "b" },
                      "kata": { "${'$'}": "char_width_selector",
                        "full": { "code":     89, "label": "Y" },
                        "half": { "code":  71874, "label": "𑣂" }
                      }
                    },
                    { "${'$'}": "kana_selector",
                      "hira": { "code":     99, "label": "c" },
                      "kata": { "${'$'}": "char_width_selector",
                        "full": { "code":     90, "label": "Z" },
                        "half": { "code":  71875, "label": "𑣃" }
                      }
                    },
                    {"code":0}
                  ],
                  [
                    { "${'$'}": "kana_selector",
                      "hira": { "code":   97, "label": "a" },
                      "kata": { "${'$'}": "char_width_selector",
                        "full": { "code":   88, "label": "X" },
                        "half": { "code":   68, "label": "D" }
                      }
                    },
                    { "${'$'}": "kana_selector",
                      "hira": { "code":   98, "label": "b" },
                      "kata": { "${'$'}": "char_width_selector",
                        "full": { "code":   89, "label": "Y" },
                        "half": { "code":   69, "label": "E" }
                      }
                    },
                    { "${'$'}": "kana_selector",
                      "hira": { "code":   99, "label": "c" },
                      "kata": { "${'$'}": "char_width_selector",
                        "full": { "code":   90, "label": "Z" },
                        "half": { "code":   70, "label": "F" }
                      }
                    }
                  ]
                ]
                """.trimIndent() + "\n",
        )
        for ((row, failure) in listOf(
            "\"ab\", \"XY\"" to "invalid @caseKeys characters",
            "\"abc\", \"XY\"" to "invalid @caseKeys characters",
            "\"abc\", \"X\u0085Z\"" to "invalid @caseKeys characters",
            "\"abc\", \"X\\nZ\"" to "malformed @caseKeys marker",
            "\"abc\", \"XYZ\", width=8" to "malformed @caseKeys marker",
            "\"a𑣀c\", \"XYZ\", width=4" to "code wider than",
        )) {
            exercise(
                listOf("paired"),
                mapOf("paired.json.in" to "[\n  [\n    @caseKeys($row)\n  ]\n]\n"),
                failure = failure,
            )
        }

        for ((row, failure) in listOf(
            "\"abc\", \"XYZ\", \"DE\"" to "invalid @kanaKeys characters",
            "\"abc\", \"XYZ\", \"D\u0085F\"" to "invalid @kanaKeys characters",
            "\"abc\", \"XYZ\"" to "malformed @kanaKeys marker",
            "\"abc\", \"XYZ\", \"D\\nF\"" to "malformed @kanaKeys marker",
            "\"abc\", \"XYZ\", \"DEF\", width=8" to "malformed @kanaKeys marker",
            "\"abc\", \"XYZ\", \"D𑣀F\", width=4" to "code wider than",
        )) {
            exercise(
                listOf("kana"),
                mapOf("kana.json.in" to "[\n  [\n    @kanaKeys($row)\n  ]\n]\n"),
                failure = failure,
            )
        }
        val caseGlyphs = """{"${'$'}":"case_selector","lower":{"glyph":"a"},"upper":{"glyph":"B"}}"""
        for ((key, failure) in listOf(
            """{"glyph":"◌̩"}""" to "needs one Unicode scalar",
            """{"glyph":{"dotted":"x̩"}}""" to "needs the display circle",
            """{"glyph":"a","relevant":[]}""" to "nonempty glyph alternative list",
            """{"glyph":"a","autoGlyph":"b"}""" to "needs one glyph key type",
            """{"glyph":"a","glyph":"b"}""" to "as a complete key",
            """{"popup":{"main":{"glyph":"a"}}}""" to "as a complete key",
            """{"widthPair":{"full":"＃","half":"#"},"popup":{"main":{"otherWidth":true}}}""" to
                "only use width pairs in symbol layouts",
            caseGlyphs.replace("\"upper\"", "\"default\"") to "needs its two ordered branches",
            caseGlyphs.replace("\"glyph\":\"B\"", "\"code\":66,\"label\":\"B\"") to "needs a glyph key in each branch",
            caseGlyphs.replace("\"glyph\":\"B\"", "\"glyph\":\"Q\",\"glyph\":\"B\"") to "as a complete key",
            """{"${'$'}":"char_width_selector","full":{"glyph":"＃"},"half":{"glyph":"#"}}""" to "as a complete key",
        )) {
            exercise(listOf("glyph"), mapOf("glyph.json.in" to "[[$key]]\n"), failure = failure)
        }

        exercise(listOf("ascii"), emptyMap(), failure = "missing=[ascii.json]")
        exercise(
            listOf("ascii"),
            mapOf("ascii.json.in" to ascii, "extra.json.in" to ascii),
            failure = "extra=[extra.json]",
        )
        exercise(
            listOf("ascii"),
            mapOf("ascii.json.in" to ascii),
            static = mapOf("ascii.json" to staticLayout),
            failure = "collide",
        )
        exercise(listOf("ascii", "ascii"), mapOf("ascii.json.in" to ascii), failure = "Duplicate character layout ID")
        exercise(
            listOf("ascii"),
            mapOf("ascii.json.in" to ascii),
            failure = "Unexpected character layout path",
        ) { root ->
            root.resolve("extension.json").writeText(
                "{\"layouts\":{\"characters\":[{\"id\":\"ascii\",\"arrangementFile\":\"../outside\"}]}}",
            )
        }
        val malformed = "[\n  [\n    @autoKeys(\"abc\")\n"
        for ((source, failure) in listOf(
            ascii.replace("abc", "ab") to "invalid @autoKeys characters",
            ascii.replace("abc", "a:c") to "invalid @autoKeys characters",
            ascii.replace("@autoKeys", "@autoKey") to "contains no key markers",
            ascii.replace("@autoKeys(\"abc\")", "@autoKeys(\"abc\", width=8)") to "malformed @autoKeys marker",
            ascii.replace("@autoKeys(\"abc\")", "@autoKeys(\"abc\", caseAware=true)") to "malformed @autoKeys marker",
            malformed to "malformed JSON",
        )) {
            exercise(listOf("ascii"), mapOf("ascii.json.in" to source), failure = failure)
        }
        exercise(listOf("ascii"), mapOf("ascii.json.in" to ascii), failure = "malformed UTF-8") { root ->
            Files.write(root.resolve("sources/ascii.json.in").toPath(), byteArrayOf(0xc3.toByte(), 0x28))
        }
        exercise(listOf("ascii"), emptyMap(), failure = "missing or linked") { root ->
            val outside = root.resolve("outside.json.in").apply { writeText(ascii) }
            Files.createSymbolicLink(root.resolve("sources/ascii.json.in").toPath(), outside.toPath())
        }
        exercise(listOf("ascii"), mapOf("ascii.json.in" to ascii), failure = "missing or linked") { root ->
            val outside = root.resolve("outside.json").apply { writeText(staticLayout) }
            Files.createSymbolicLink(root.resolve("static/other.json").toPath(), outside.toPath())
        }
        val malformedLayout = mapOf("ascii.json.in" to malformed)
        exercise(listOf("ascii"), malformedLayout, failure = "malformed JSON") { root ->
            root.writeFixture("output/$assetPath/stale.json", "stale")
        }
        val sentinel = temporaryDir.writeFixture("outside-nested/keep.json", "safe")
        exercise(listOf("ascii"), malformedLayout, failure = "malformed JSON") { root ->
            root.linkFixture("output/$assetPath/nested", sentinel.parentFile)
        }
        check(sentinel.readText() == "safe")
        exercise(
            listOf("ascii"),
            mapOf("ascii.json.in" to ascii),
            failure = "output path is linked",
            expectOutputAbsent = false,
        ) { root ->
            val parent = root.resolve("elsewhere").apply { mkdirs() }
            root.linkFixture("output", parent)
        }

        val symbolRoot = fixture.reset("shared-symbol-keys")
        val symbolSources = symbolRoot.resolve("sources")
        val symbolStatic = symbolRoot.resolve("static").apply { mkdirs() }
        val symbolOutput = symbolRoot.resolve("output")
        val template = "[\n  [\n    @key(\"probe\"),\n    {\"code\":2},\n    @key(\"probe\")\n  ]\n]\n"
        val types = listOf("symbols", "symbols2", "symbolsMod", "symbols2Mod")
        for (type in types) {
            symbolSources.resolve(type).mkdirs()
            symbolSources.resolve("$type/demo.json.in").writeText(template)
        }
        val fragment = symbolSources.resolve("fragments/probe.json").apply {
            parentFile.mkdirs()
            writeText("    {\"code\":1}\n")
        }
        val extension = symbolRoot.resolve("extension.json").apply {
            val layouts = types.joinToString(",") { "\"$it\":[{\"id\":\"demo\"}]" }
            writeText("{\"layouts\":{$layouts}}")
        }
        fun renderSymbols() =
            GenerateCharacterLayoutAssets.renderSymbols(symbolSources, symbolStatic, extension, symbolOutput)

        renderSymbols()
        val expected = "[\n  [\n    {\"code\":1},\n    {\"code\":2},\n    {\"code\":1}\n  ]\n]\n"
        for (type in types) {
            val path = "ime/keyboard/org.florisboard.layouts/layouts/$type/demo.json"
            check(symbolOutput.resolve(path).readText() == expected)
        }
        val secondarySymbolTemplate = symbolSources.resolve("symbols2Mod/demo.json.in")
        val generatedSymbols = types.map { symbolOutput.resolve("ime/keyboard/org.florisboard.layouts/layouts/$it") }
        fun verifySymbolFailure(reason: String) = fixture.verify(reason, generatedSymbols, ::renderSymbols)
        check(secondarySymbolTemplate.delete())
        verifySymbolFailure("missing=[demo.json]")
        secondarySymbolTemplate.writeText(template)

        val invalidStatic = symbolStatic.resolve("symbols").toPath()
        val invalidStaticReason = "Keyboard layout directory is missing or linked: symbols"
        for (target in listOf(symbolSources.resolve("symbols"), symbolRoot.resolve("unwritten"))) {
            Files.createSymbolicLink(invalidStatic, target.toPath())
            verifySymbolFailure(invalidStaticReason)
            Files.delete(invalidStatic)
        }
        Files.writeString(invalidStatic, "not a directory")
        verifySymbolFailure(invalidStaticReason)
        Files.delete(invalidStatic)

        for ((badTemplate, reason) in listOf(
            template.replace("probe", "missing") to "unknown @key fragment",
            template.replace("@key(", "@key (") to "malformed @key marker",
            "[[{\"nested\":\n    @key(\"probe\")\n}]]\n" to "complete keys in layout rows",
            """[[{"widthPair":{"full":"＃"},"popup":{"main":{"otherWidth":true}}}]]""" + "\n" to
                "needs full and half glyphs",
            """[[{"widthPair":{"full":"＃","half":"#"},"popup":{"main":{"otherWidth":false}}}]]""" + "\n" to
                "width pair glyph needs one Unicode scalar",
        )) {
            secondarySymbolTemplate.writeText(badTemplate)
            verifySymbolFailure(reason)
        }
        secondarySymbolTemplate.writeText(template)
        renderSymbols()
        fragment.writeText("    {\"code\":1},\n    {\"code\":2}\n")
        verifySymbolFailure("must contain one key object")

        for ((path, taskName) in listOf(
            "ime/theme" to "builtInThemeAssets",
            "ime/keyboard/org.florisboard.layouts/layouts/numericRow" to "numericRowAssets",
        )) {
            val buildOutput = "build/generated/$taskName/debug"
            for ((output, link, sentinelPath) in listOf(
                Triple("output", "output/$path", "outside/keep.json"),
                Triple("output", "output/ime", "outside/keep.json"),
                Triple(buildOutput, "build", "$buildOutput/$path/stale.json"),
            )) {
                val root = fixture.nextCase(if (output == "output") "output-link" else "output-parent-link")
                val outside = root.resolve("outside").apply { mkdirs() }
                root.linkFixture(link, outside)
                val marker = root.writeFixture(sentinelPath, "safe")
                fixture.verify("output path is linked") {
                    GeneratedAssetSafety.clearTarget(root.resolve(output), path, "test")
                }
                check(marker.readText() == "safe")
            }
        }
    }
}

val testEmojiLocaleAssetGenerator by tasks.registering {
    group = "verification"
    description = "Exercises keyed locale reconstruction, tone-keyword expansion, and invalid-source rejection."

    doLast {
        val englishVariants = "\t@toneVariants([\"🫱🏻‍🫲🏿\",\"🫱🏻‍🫲🏻\"])"
        val handVariants = "\t@toneVariants([\"✋🏻\",\"✋🏼\",\"✋🏽\",\"✋🏾\",\"✋🏿\"])"
        val namedVariants = "\t@namedToneVariants;Zulu|alpha"
        val flagTable = "region\tde\ten\tes\tfr\tit\tpt\n" +
            "US\tVereinigte Staaten\tUnited States\tEstados Unidos\tÉtats-Unis\tStati Uniti\tEstados Unidos\n" +
            "AG\tAntigua und Barbuda\tAntigua &amp; Barbuda\tAntigua y Barbuda\tAntigua-et-Barbuda\t" +
            "Antigua e Barbuda\tAntígua e Barbuda\n"
        val flagPath = "sources/regional-flags.tsv"
        val objectsPath = "sources/objects.tsv"
        val columns = "glyph\tde.name\tde.keywords\ten.name\ten.keywords\tes.name\tes.keywords\t" +
            "fr.name\tfr.keywords\tit.name\tit.keywords\tpt.name\tpt.keywords\n"
        val objects = columns +
            "🔑\tSchlüssel\tTür\tKey\tlock|door\tLlave\tpuerta\tClé\tporte\tChiave\tporta\tChave\ttranca\n" +
            "🖋️\t\t\tInk &amp; pen\t\tPluma\t\tStylo\t\tPenna\t\tCaneta\t\n"
        val english = "@toneKeywords([\"Light\",\"Medium-light\",\"Medium\",\"Medium-dark\",\"Dark\"])\n" +
            "# fixture\n[objects]\n@annotations(objects)\n[flags]\n@regionalFlags\n" +
            "[people_body]\n👐;Unused;unused\n" +
            "\t👐🏻;Unused;unused;annotation\n\t👐🏿;Unused;unused\n" +
            "🤝;Unused;unused\n$englishVariants\n🌡️;Unused;unused\n" +
            "\t🌡️;Unused;unused;annotation\n\t🧊;Unused;unused\n" +
            "✋;Unused;unused\n$handVariants\n" +
            "#;English ignored;opaque\n"
        val template = "@toneKeywords([\"Light\",\"Medium-light\",\"Medium\",\"Medium-dark\",\"Dark\"])\n" +
            "@inheritEnglishStructure\n@regionalFlags\n@annotations(objects)\n#;Localized ignored;opaque;exception\n" +
            "🌡️;Literal;warm|temperature\n\t🌡️;literal;warm;broken\n\t🧊;Literal choice;Warm|cold\n" +
            "🤝;Handshake;pair|alpha\n👐;Hands;Zulu|alpha\n✋;Hand;base\n$namedVariants\n"
        val names = listOf("de", "en", "es", "fr", "it", "pt")
        val fixture = AssetGeneratorFixture(temporaryDir)
        fun exercise(failure: String? = null, prepare: (File) -> Unit = {}): File {
            val root = fixture.nextCase()
            val sources = root.resolve("sources").apply { mkdirs() }
            names.forEach { sources.resolve("$it.txt.in").writeText(template, Charsets.UTF_8) }
            sources.resolve("en.txt.in").writeText(english, Charsets.UTF_8)
            root.writeFixture(flagPath, flagTable)
            root.writeFixture(objectsPath, objects)
            val output = root.resolve("output")
            val generated = output.resolve("ime/media/emoji")
            prepare(root)
            fixture.verify(failure, listOf(generated)) {
                GenerateEmojiLocaleAssets.render(sources, output)
            }
            return generated
        }

        fun rejectSource(locale: String, failure: String, text: () -> String) {
            exercise(failure) { root ->
                root.resolve("sources/$locale.txt.in").writeText(text(), Charsets.UTF_8)
            }
        }

        val generated = exercise()
        check(generated.listFiles().orEmpty().map(File::getName).sorted() == names.map { "$it.txt" })
        check(
            generated.resolve("en.txt").readText() ==
                "# fixture\n[objects]\n🔑;Key;lock|door\n🖋️;Ink &amp; pen;\n" +
                "[flags]\n🇺🇸;flag: United States;flag\n🇦🇬;flag: Antigua &amp; Barbuda;flag\n" +
                "[people_body]\n👐;Unused;unused\n" +
                "\t👐🏻;Unused;unused;annotation\n\t👐🏿;Unused;unused\n" +
                "🤝;Unused;unused\n\t🫱🏻‍🫲🏿;;Dark|Light|unused\n\t🫱🏻‍🫲🏻;;Light|unused\n" +
                "🌡️;Unused;unused\n\t🌡️;Unused;unused;annotation\n\t🧊;Unused;unused\n" +
                "✋;Unused;unused\n\t✋🏻;;Light|unused\n\t✋🏼;;Medium-light|unused\n" +
                "\t✋🏽;;Medium|unused\n\t✋🏾;;Medium-dark|unused\n\t✋🏿;;Dark|unused\n" +
                "#;English ignored;opaque\n\n",
        )
        check(
            generated.resolve("de.txt").readText() ==
                "# fixture\n[objects]\n🔑;Schlüssel;Tür\n🖋️;;\n" +
                "[flags]\n🇺🇸;Flagge: Vereinigte Staaten;Flagge\n" +
                "🇦🇬;Flagge: Antigua und Barbuda;Flagge\n[people_body]\n👐;Hands;Zulu|alpha\n" +
                "\t👐🏻;;alpha|Light|Zulu\n\t👐🏿;;alpha|Dark|Zulu\n" +
                "🤝;Handshake;pair|alpha\n\t🫱🏻‍🫲🏿;;alpha|Dark|Light|pair\n" +
                "\t🫱🏻‍🫲🏻;;alpha|Light|pair\n" +
                "🌡️;Literal;warm|temperature\n\t🌡️;literal;warm;broken\n\t🧊;Literal choice;Warm|cold\n" +
                "✋;Hand;base\n\t✋🏻;Hand: Light;alpha|Light|Zulu\n\t✋🏼;Hand: Medium-light;alpha|Medium-light|Zulu\n" +
                "\t✋🏽;Hand: Medium;alpha|Medium|Zulu\n\t✋🏾;Hand: Medium-dark;alpha|Medium-dark|Zulu\n" +
                "\t✋🏿;Hand: Dark;alpha|Dark|Zulu\n" +
                "#;Localized ignored;opaque;exception\n",
        )
        for ((locale, expected) in mapOf(
            "es" to "🔑;Llave;puerta\n🖋️;Pluma;\n[flags]\n" +
                "🇺🇸;Bandera: Estados Unidos;Bandera\n🇦🇬;Bandera: Antigua y Barbuda;Bandera",
            "fr" to "🔑;Clé;porte\n🖋️;Stylo;\n[flags]\n" +
                "🇺🇸;drapeau\u202f: États-Unis;drapeau\n🇦🇬;drapeau\u202f: Antigua-et-Barbuda;drapeau",
            "it" to "🔑;Chiave;porta\n🖋️;Penna;\n[flags]\n" +
                "🇺🇸;bandiera: Stati Uniti;bandiera\n🇦🇬;bandiera: Antigua e Barbuda;bandiera",
            "pt" to "🔑;Chave;tranca\n🖋️;Caneta;\n[flags]\n" +
                "🇺🇸;bandeira: Estados Unidos;bandeira\n🇦🇬;bandeira: Antígua e Barbuda;bandeira",
        )) {
            val rows = generated.resolve("$locale.txt").readText().substringAfter("[objects]\n")
                .substringBefore("[people_body]\n")
            check(rows == "$expected\n") { "$locale tables changed names, keywords, order or punctuation" }
        }
        for ((table, reason) in listOf(
            flagTable.replaceFirst("region\tde\ten", "region\ten\tde") to "six locale columns in order",
            flagTable.substringBefore('\n') + "\n" to "needs at least one row",
            flagTable.replaceFirst("US\t", "Us\t") to "two uppercase letters",
            flagTable.replaceFirst("AG\t", "US\t") to "Duplicate regional flag ID",
            flagTable.replaceFirst("\tAntígua e Barbuda", "") to "region and all six names",
            flagTable.replaceFirst("Antigua y Barbuda", " ") to "needs nonblank names",
            flagTable.replaceFirst("Antigua y Barbuda", "Antigua\u0001y Barbuda") to "or control characters",
            flagTable.replaceFirst("Antigua y Barbuda", "Antigua; Barbuda") to "cannot add an annotation delimiter",
        )) {
            exercise(reason) { root -> root.writeFixture(flagPath, table) }
        }
        exercise("Emoji regional flags source is missing or linked") { root ->
            val outside = root.writeFixture("outside.tsv", flagTable)
            Files.delete(root.resolve(flagPath).toPath())
            root.linkFixture(flagPath, outside)
        }
        rejectSource("en", "exactly one @regionalFlags marker") { english.replace("@regionalFlags\n", "") }
        rejectSource("fr", "exactly one @regionalFlags marker") {
            template.replace("@regionalFlags", "@regionalFlags\n@regionalFlags")
        }
        rejectSource("en", "marker belongs in [flags]") { english.replace("[flags]", "[symbols]") }

        for ((table, reason) in listOf(
            columns to "needs at least one emoji",
            objects.replace("de.name", "en.name") to "ordered name and keyword columns",
            objects.replace("\ttranca", "") to "all six name and keyword pairs",
            objects.replace("🖋️", "🔑") to "English emoji group is duplicated",
            objects.replace("🔑", "[objects]") to "needs a plain glyph",
            objects.replace("&amp;", ";") to "invalid annotation field",
        )) {
            exercise(reason) { root -> root.writeFixture(objectsPath, table) }
        }
        exercise("unknown emoji table") { root -> Files.delete(root.resolve(objectsPath).toPath()) }
        exercise("Emoji annotations source is missing or linked") { root ->
            val outside = root.writeFixture("outside.tsv", objects)
            Files.delete(root.resolve(objectsPath).toPath())
            root.linkFixture(objectsPath, outside)
        }
        rejectSource("en", "marker belongs in [objects]") { english.replace("[objects]", "[symbols]") }
        rejectSource("fr", "exactly one @annotations(objects)") { template.replace("@annotations(objects)\n", "") }
        rejectSource("fr", "exactly one @annotations(objects)") { template + "@annotations(objects)\n" }

        for ((replacement, failure) in listOf(
            "\t@namedToneVariants" to "Malformed localized named tone variant marker",
            "\t@namedToneVariants;Zulu||alpha" to "keywords must be distinct plain tokens",
            "$namedVariants\n$namedVariants" to "must replace the whole group",
        )) {
            rejectSource("de", failure) { template.replace(namedVariants, replacement) }
        }
        val orderedVariants = "\t@namedToneVariantsInOrder;Zulu|{tone}|alpha"
        val ordered = exercise { root ->
            val orderedTemplate = template.replace(namedVariants, orderedVariants)
            root.writeFixture("sources/de.txt.in", orderedTemplate)
            root.writeFixture("sources/fr.txt.in", orderedTemplate)
        }
        check(
            ordered.resolve("de.txt").readText().endsWith(
                "🌡️;Literal;warm|temperature\n\t🌡️;literal;warm;broken\n\t🧊;Literal choice;Warm|cold\n" +
                    "✋;Hand;base\n\t✋🏻;Hand: Light;Zulu|Light|alpha\n" +
                    "\t✋🏼;Hand: Medium-light;Zulu|Medium-light|alpha\n\t✋🏽;Hand: Medium;Zulu|Medium|alpha\n" +
                    "\t✋🏾;Hand: Medium-dark;Zulu|Medium-dark|alpha\n\t✋🏿;Hand: Dark;Zulu|Dark|alpha\n" +
                    "#;Localized ignored;opaque;exception\n",
            ),
        )
        check(
            ordered.resolve("fr.txt").readText().contains(
                "✋;Hand;base\n\t✋🏻;Hand\u202f: Light;Zulu|Light|alpha\n" +
                    "\t✋🏼;Hand\u202f: Medium-light;Zulu|Medium-light|alpha\n" +
                    "\t✋🏽;Hand\u202f: Medium;Zulu|Medium|alpha\n" +
                    "\t✋🏾;Hand\u202f: Medium-dark;Zulu|Medium-dark|alpha\n\t✋🏿;Hand\u202f: Dark;Zulu|Dark|alpha\n",
            ),
        ) { "French ordered tone names must keep the narrow nonbreaking space" }
        for ((replacement, failure) in listOf(
            orderedVariants.replace(";Zulu", "Zulu") to "Malformed localized named tone variant marker",
            orderedVariants.replace("|{tone}", "") to "exactly one {tone} slot",
            "$orderedVariants|{tone}" to "exactly one {tone} slot",
            orderedVariants.replace("Zulu", "Light") to "use {tone} for tone keywords",
            orderedVariants.replace("Zulu", "Zulu;extra") to "keywords must be distinct plain tokens",
            orderedVariants.replace("|alpha", "||alpha") to "keywords must be distinct plain tokens",
            "$orderedVariants\n\t✋🏻;Hand: Light;Zulu|Light|alpha" to "must replace the whole group",
        )) {
            rejectSource("de", failure) { template.replace(namedVariants, replacement) }
        }
        rejectSource("en", "five ordered single tones") { english.replace("✋🏻", "✋🏻🏿") }

        val byKeywordOrder = "\t@namedToneVariantsByKeywordOrder;{dark}|Zulu|{light}|{medium-dark}|" +
            "alpha|{medium}|{medium-light}"
        val pairTones = listOf("🏻", "🏼", "🏽", "🏾", "🏿")
        val pairs = pairTones.flatMap { first -> pairTones.map { second -> "🫱${first}\u200d🫲$second" } }
        fun exercisePairOrder(
            glyphs: List<String>,
            failure: String? = null,
            locale: String = "de",
            title: String = "Handshake",
            marker: String = byKeywordOrder,
        ) = exercise(failure) { root ->
            val englishPairs = glyphs.joinToString("\",\"", "\t@toneVariants([\"", "\"])")
            val base = "🤝;Handshake;pair|alpha\n"
            root.writeFixture("sources/en.txt.in", english.replace(englishVariants, englishPairs))
            root.writeFixture("sources/$locale.txt.in", template.replace(base, "🤝;$title;pair|alpha\n$marker\n"))
        }
        val pairOutput = exercisePairOrder(pairs).resolve("de.txt").readLines()
        check(
            pairOutput.filter { it.startsWith("\t🫱🏻‍🫲🏿;") || it.startsWith("\t🫱🏿‍🫲🏿;") } == listOf(
                "\t🫱🏻‍🫲🏿;Handshake: Light, Dark;Dark|Zulu|Light|alpha",
                "\t🫱🏿‍🫲🏿;Handshake: Dark;Dark|Zulu|alpha",
            ),
        ) { "Pair names follow glyph order while keywords follow the listed slots" }
        exercisePairOrder(pairs.dropLast(1) + pairs.first(), "all 25 tone pairs")
        val toneTitle = "$byKeywordOrder;et;{tones}|adulte|adulte"
        val titledPairs = exercisePairOrder(
            pairs,
            locale = "fr",
            title = "Handshake\u202f: adulte et adulte",
            marker = toneTitle,
        ).resolve("fr.txt").readLines()
        check(
            "\t🫱🏻‍🫲🏿;Handshake\u202f: Light, Dark, adulte et adulte;Dark|Zulu|Light|alpha" in titledPairs,
        )
        check("\t🫱🏿‍🫲🏿;Handshake\u202f: Dark, adulte et adulte;Dark|Zulu|alpha" in titledPairs)
        exercisePairOrder(pairs, "Ordered tone title must match the base name", locale = "fr", marker = toneTitle)

        val distinctPairs = pairs.filterIndexed { index, _ -> index / 5 != index % 5 }
        val roleGlyphs = pairTones.map { "✋$it" } + distinctPairs +
            distinctPairs.map { "$it\u200d♂️" } + distinctPairs.map { "$it\u200d♀️" }
        val roleKeywords = "{dark}|sample|{light}|{medium-light}|{medium}|{medium-dark}"
        val roleMarker = "\t@namedToneRoles;and"
        val roleRows = listOf("✋", "🫱‍🫲", "🫱‍🫲‍♂️", "🫱‍🫲‍♀️")
            .mapIndexed { index, stem -> "\t@role;$stem;Role $index;$roleKeywords" }
        val roleBase = "🤝;Handshake;pair|alpha"
        fun exerciseRoles(
            base: String,
            rows: List<String>,
            failure: String? = null,
            marker: String = roleMarker,
            glyphs: List<String> = roleGlyphs,
        ) = exercise(failure) { root ->
            val variants = glyphs.joinToString("\",\"", "\t@toneVariants([\"", "\"])")
            root.writeFixture("sources/en.txt.in", english.replace(englishVariants, variants))
            val roles = (listOf(marker) + rows).joinToString("\n", postfix = "\n")
            root.writeFixture("sources/de.txt.in", template.replace("$roleBase\n", "$base\n$roles"))
            root.writeFixture("output/ime/media/emoji/stale.txt", "stale")
        }
        val commaOutput = exerciseRoles(roleBase, roleRows, marker = "\t@namedToneRoles;,")
        check("\t🫱🏻‍🫲🏿;Role 1: Light, Dark;Dark|sample|Light" in commaOutput.resolve("de.txt").readLines()) {
            "Comma joins paired tone names without a leading space"
        }
        val coupleGlyphs = roleGlyphs.take(25)
        val coupleRows = listOf(roleRows[0], roleRows[1].replace("Role 1", "Pair, {tones}"))
        val coupleOutput = exerciseRoles(roleBase, coupleRows, glyphs = coupleGlyphs).resolve("de.txt").readLines()
        check("\t✋🏻;Role 0: Light;sample|Light" in coupleOutput)
        check("\t🫱🏻‍🫲🏿;Pair, Light and Dark;Dark|sample|Light" in coupleOutput)
        exerciseRoles(roleBase, coupleRows, "one role per glyph run")
        for (name in listOf("{tones}", "{tones} Pair", "Pair {tones} {tones}")) {
            val badRows = listOf(roleRows[0], roleRows[1].replace("Role 1", name))
            exerciseRoles(roleBase, badRows, "one {tones} slot", glyphs = coupleGlyphs)
        }
        for ((base, rows, failure) in listOf(
            Triple("🤝;Handshake", roleRows, "need a three-field base row"),
            Triple(roleBase, listOf(roleRows[0], roleRows[2], roleRows[1], roleRows[3]), "English glyph stem order"),
        )) {
            exerciseRoles(base, rows, failure)
        }
        for (marker in listOf(roleMarker, roleRows.first().trimStart())) {
            rejectSource("en", "Misplaced named tone role marker") { english.replace(englishVariants, marker) }
        }

        val englishRoles = "$roleMarker\n\t@role;🤝;Single;$roleKeywords\n\t@role;🫱‍🤝‍🫲;Pair;$roleKeywords"
        val authoredEnglish = english.replace(englishVariants, englishRoles).replace(handVariants, byKeywordOrder)
        val authoredOutput = exercise { root -> root.writeFixture("sources/en.txt.in", authoredEnglish) }
            .resolve("en.txt").readLines()
        val derivedPairs = authoredOutput.dropWhile { !it.startsWith("🤝;") }.drop(1).takeWhile { it.startsWith('\t') }
        check(
            derivedPairs.size == 25 &&
                derivedPairs.first() == "\t🤝🏻;Single: Light;sample|Light" &&
                derivedPairs[5] == "\t🫱🏻‍🤝‍🫲🏼;Pair: Light and Medium-light;sample|Light|Medium-light" &&
                derivedPairs.last() == "\t🫱🏿‍🤝‍🫲🏾;Pair: Dark and Medium-dark;Dark|sample|Medium-dark",
        ) { "English roles must keep singles before the 20 unequal pairs in tone order" }
        check("\t✋🏿;Unused: Dark;Dark|Zulu|alpha" in authoredOutput)
        for ((invalid, failure) in listOf(
            englishRoles.replace("@role;🤝;", "@role;✋;") to "must match its base glyph",
            englishRoles.replace("🫱‍🤝‍🫲", "🫱🏻‍🤝‍🫲") to "needs two untoned glyphs",
            "$englishVariants\n$englishRoles" to "must replace a whole valid group",
        )) {
            rejectSource("en", failure) { authoredEnglish.replace(englishRoles, invalid) }
        }
        rejectSource("en", "Malformed localized named tone variant marker") {
            english.replace(handVariants, namedVariants)
        }

        val compactBase = "🕵️‍♀️"
        val compact = exercise { root ->
            root.writeFixture(
                "sources/en.txt.in",
                english.replace("#;English ignored;", "$compactBase+tones;Unused;unused\n#;English ignored;"),
            )
            names.filter { it != "en" }.forEach { locale ->
                root.writeFixture("sources/$locale.txt.in", "$template$compactBase;Unused;unused\n")
            }
        }.resolve("en.txt").readText()
        check(
            compact.endsWith(
                "$compactBase;Unused;unused\n" +
                    "\t🕵🏻‍♀️;;Light|unused\n\t🕵🏼‍♀️;;Medium-light|unused\n\t🕵🏽‍♀️;;Medium|unused\n" +
                    "\t🕵🏾‍♀️;;Medium-dark|unused\n\t🕵🏿‍♀️;;Dark|unused\n#;English ignored;opaque\n\n",
            ),
        )
        for (key in listOf("\t✋+tones", "✋ a+tones", "✋+tones+tones", "✋+tonesSuffix")) {
            rejectSource("en", "must follow one base glyph") { english.replace("✋;", "$key;") }
        }
        for (key in listOf("✋🏻", "✋x", "✋\u200D")) {
            rejectSource("en", "one untoned glyph sequence") { english.replace("✋;", "$key+tones;") }
        }
        rejectSource("en", "whole valid group") { english.replace("✋;", "✋+tones;") }
        rejectSource("en", "whole valid group") {
            english.replace("✋;Unused;unused\n$handVariants", "✋+tones")
        }
        rejectSource("de", "no English key") { template.replace("✋;", "✋+tones;") }

        for ((replacement, failure) in listOf(
            "@toneKeywords([\"Light\",\"Medium\",\"Dark\"])" to "five distinct plain tokens",
            "@toneKeywords([\"Light\",\"Light\",\"Medium\",\"Medium-dark\",\"Dark\"])" to "five distinct plain tokens",
            "@toneKeywords([\"Light;extra\",\"Medium-light\",\"Medium\",\"Medium-dark\",\"Dark\"])" to
                "five distinct plain tokens",
            "@toneKeywords([\"Light|extra\",\"Medium-light\",\"Medium\",\"Medium-dark\",\"Dark\"])" to
                "five distinct plain tokens",
            "@toneKeywords([\" Light\",\"Medium-light\",\"Medium\",\"Medium-dark\",\"Dark\"])" to
                "five distinct plain tokens",
            "@toneKeywords([]" to "Malformed tone keyword header",
        )) {
            rejectSource("de", failure) { replacement + "\n" + template.substringAfter('\n') }
        }
        for ((replacement, failure) in listOf(
            "\t@toneVariant" to "Malformed tone variant marker",
            "$englishVariants\n$englishVariants" to "whole valid group",
            "\t🫱🏻‍🫲🏿;Literal;alpha\n$englishVariants" to "whole valid group",
            "$englishVariants\n\t🫱🏻‍🫲🏿;Literal;alpha" to "Literal variation follows",
        )) {
            rejectSource("en", failure) { english.replace(englishVariants, replacement) }
        }
        for ((replacement, failure) in listOf(
            "" to "English structure header",
            "@inheritEnglishStructure()\n" to "English structure header",
            "@inheritEnglishStructure\n@inheritEnglishStructure\n" to "structure header is misplaced or duplicated",
            "@inheritEnglishStructure\n[people_body]\n" to "inherit the English scaffold",
            "@inheritEnglishStructure\n# fixture\n" to "inherit the English scaffold",
            "@inheritEnglishStructure\n\n" to "inherit the English scaffold",
            "@inheritEnglishStructure\n\t@toneVariants\n" to "cannot declare tone markers",
            "@inheritEnglishStructure\n$englishVariants\n" to "cannot declare tone markers",
            "@inheritEnglishStructure\n\t🌡️;literal;warm;broken\n" to "variation has no base",
        )) {
            rejectSource("de", failure) { template.replace("@inheritEnglishStructure\n", replacement) }
        }
        for (variations in listOf(
            "\t👐🏻;Literal;alpha\n",
            "\t👐🏿;Literal;alpha\n\t👐🏻;Literal;alpha\n",
            "\t👐🏻;Literal;alpha\n\t👍🏿;Literal;alpha\n",
        )) {
            rejectSource("de", "ordered English glyphs") {
                template.replace("👐;Hands;Zulu|alpha\n", "👐;Hands;Zulu|alpha\n$variations")
            }
        }
        for ((replacement, failure) in listOf(
            "\t@toneVariants" to "explicit glyph list",
            "\t@toneVariants([)" to "explicit glyph list",
            "\t@toneVariants([\"one\" \"two\"])" to "malformed JSON",
            "\t@toneVariants([])" to "non-empty scalar strings",
            "\t@toneVariants([1])" to "non-empty scalar strings",
            "\t@toneVariants([\"bad;row🏻\"])" to "non-empty scalar strings",
            "\t@toneVariants([\"\\uD800\"])" to "non-empty scalar strings",
            "\t@toneVariants([\"plain\"])" to "no skin tone",
        )) {
            rejectSource("en", failure) { english.replace(englishVariants, replacement) }
        }
        exercise("must not end with a blank row") { root ->
            root.resolve("sources/en.txt.in").appendText("\n", Charsets.UTF_8)
        }
        rejectSource("de", "tone keyword header") { template.substringAfter('\n') }
        rejectSource("de", "every English key") { template.replace("👐;Hands;Zulu|alpha\n", "") }
        rejectSource("en", "valid base row") {
            english.replace("[people_body]\n", "[people_body]\n$englishVariants\n")
        }
        rejectSource("de", "whole valid group") {
            template.replace("👐;Hands;Zulu|alpha", "👐;Hands;Zulu;alpha")
        }
        rejectSource("de", "no English key") { template.replace("👐;Hands", "👍;Hands") }
        exercise("Localized emoji key is duplicated") { root ->
            root.resolve("sources/de.txt.in").appendText("👐;Duplicate;duplicate\n", Charsets.UTF_8)
        }
        exercise("English emoji group is duplicated") { root ->
            root.resolve("sources/en.txt.in").appendText("👐;Duplicate;duplicate\n", Charsets.UTF_8)
        }
        exercise("English emoji key is duplicated") { root ->
            root.resolve("sources/en.txt.in").appendText("[symbols]\n👐;Duplicate;duplicate\n", Charsets.UTF_8)
        }
        rejectSource("en", "no skin tone") { english.replace("👐🏻", "👐") }
        exercise("exactly the six bundled locales") { root -> root.resolve("sources/fr.txt.in").delete() }
        exercise("exactly the six bundled locales") { root ->
            root.resolve("sources/unknown.txt.in").writeText(template, Charsets.UTF_8)
        }
        exercise("malformed UTF-8") { root ->
            Files.write(root.resolve("sources/de.txt.in").toPath(), byteArrayOf(0xc3.toByte(), 0x28))
        }
        for ((source, target) in listOf("de" to "en", "en" to "de")) {
            exercise("missing or linked") { root ->
                val sourceFile = "sources/$source.txt.in"
                root.resolve(sourceFile).delete()
                root.linkFixture(sourceFile, root.resolve("sources/$target.txt.in"))
            }
        }
        exercise("every English key") { root ->
            root.writeFixture("sources/de.txt.in", template.replace("👐;Hands;Zulu|alpha\n", ""))
            root.writeFixture("output/ime/media/emoji/stale.txt", "stale")
        }
    }
}

val generateBaselineProfile by tasks.registering(GenerateBaselineProfile::class) {
    sourceFile.set(layout.projectDirectory.file("baseline-prof.txt.in"))
    outputDirectory.set(layout.buildDirectory.dir("generated/baselineProfile/shared"))
}

val generateProjectLicenseAsset by tasks.registering(GenerateProjectLicenseAsset::class) {
    licenseFile.set(rootProject.layout.projectDirectory.file("LICENSE"))
    outputDirectory.set(layout.buildDirectory.dir("generated/projectLicenseAssets/shared"))
}
val generateBuiltInThemeAssets by tasks.registering(GenerateBuiltInThemeAssets::class) {
    baseStylesheet.set(
        layout.projectDirectory.file(
            "src/main/assets/ime/theme/org.florisboard.themes/stylesheets/floris_day.json",
        ),
    )
    overlaysDirectory.set(layout.projectDirectory.dir("theme-overlays"))
    outputDirectory.set(layout.buildDirectory.dir("generated/builtInThemeAssets/shared"))
}
val generateBundledComposerAssets by tasks.registering(GenerateBundledComposerAssets::class) {
    templateFile.set(layout.projectDirectory.file("composer-extension.json.in"))
    outputDirectory.set(layout.buildDirectory.dir("generated/bundledComposerAssets/shared"))
}
val generateBundledCurrencySetsAsset by tasks.registering(GenerateBundledCurrencySetsAsset::class) {
    templateFile.set(layout.projectDirectory.file("currency-set-manifest.json.in"))
    outputDirectory.set(layout.buildDirectory.dir("generated/bundledCurrencySetsAsset/shared"))
}
val generateNumericRowAssets by tasks.registering(GenerateNumericRowAssets::class) {
    popupGlyphsFile.set(layout.projectDirectory.file("numeric-row-popups.json"))
    zeroDigitsFile.set(layout.projectDirectory.file("numeric-row-zero-digits.json"))
    westernShiftedKeysFile.set(layout.projectDirectory.file("numeric-row-western-shifted.json"))
    explicitRowsFile.set(layout.projectDirectory.file("numeric-row-explicit.json"))
    outputDirectory.set(layout.buildDirectory.dir("generated/numericRowAssets/shared"))
}
val generateLocalizationAssets by tasks.registering(GenerateLocalizationAssets::class) {
    sourceDirectory.set(layout.projectDirectory.dir("popup-mapping-sources"))
    fragmentFile.set(layout.projectDirectory.file("popup-mapping-right-punctuation.inc"))
    manifestTemplateFile.set(layout.projectDirectory.file("subtype-preset-manifest.json.in"))
    outputDirectory.set(layout.buildDirectory.dir("generated/localizationAssets/shared"))
}
val generateCharacterLayoutAssets by tasks.registering(GenerateCharacterLayoutAssets::class) {
    sourceDirectory.set(layout.projectDirectory.dir("character-layout-sources"))
    symbolSources.set(layout.projectDirectory.dir("symbol-layout-sources"))
    staticDirectory.set(
        layout.projectDirectory.dir(
            "src/main/assets/ime/keyboard/org.florisboard.layouts/layouts",
        ),
    )
    extensionFile.set(
        layout.projectDirectory.file(
            "src/main/assets/ime/keyboard/org.florisboard.layouts/extension.json",
        ),
    )
    outputDirectory.set(layout.buildDirectory.dir("generated/characterLayoutAssets/shared"))
}

val generateEmojiLocaleAssets by tasks.registering(GenerateEmojiLocaleAssets::class) {
    sourceDirectory.set(layout.projectDirectory.dir("emoji-locale-sources"))
    outputDirectory.set(layout.buildDirectory.dir("generated/emojiLocaleAssets/shared"))
}

androidComponents {
    onVariants(selector().all()) { variant ->
        val variantName = variant.name.replaceFirstChar { it.titlecase() }
        checkNotNull(variant.sources.baselineProfiles).addGeneratedSourceDirectory(
            generateBaselineProfile,
            GenerateBaselineProfile::outputDirectory,
        )
        for (generator in listOf(
            generateProjectLicenseAsset,
            generateBuiltInThemeAssets,
            generateBundledComposerAssets,
            generateBundledCurrencySetsAsset,
            generateNumericRowAssets,
            generateLocalizationAssets,
            generateCharacterLayoutAssets,
            generateEmojiLocaleAssets,
        )) {
            checkNotNull(variant.sources.assets).addGeneratedSourceDirectory(
                generator,
                GeneratedAssetsTask::outputDirectory,
            )
        }
        tasks.withType<Test>().matching { it.name == "test${variantName}UnitTest" }.configureEach {
            dependsOn(
                generateBundledComposerAssets,
                generateBundledCurrencySetsAsset,
                generateNumericRowAssets,
                generateLocalizationAssets,
                generateCharacterLayoutAssets,
                testLocalizationAssetGenerator,
                testCharacterLayoutAssetGenerator,
                generateEmojiLocaleAssets,
                testEmojiLocaleAssetGenerator,
            )
            val composerManifest = generateBundledComposerAssets.flatMap {
                it.outputDirectory.file("${BundledTelexRules.ASSET_PATH}/extension.json")
            }
            inputs.file(composerManifest)
            systemProperty("florisboard.bundledComposerManifest", composerManifest.get().asFile.absolutePath)
            val currencyManifest = generateBundledCurrencySetsAsset.flatMap {
                it.outputDirectory.file("${BundledCurrencySets.ASSET_PATH}/extension.json")
            }
            inputs.file(currencyManifest)
            systemProperty("florisboard.bundledCurrencyManifest", currencyManifest.get().asFile.absolutePath)
            val numericRowAssets = generateNumericRowAssets.flatMap {
                it.outputDirectory.dir(BundledNumericRows.ASSET_PATH)
            }
            inputs.dir(numericRowAssets)
            systemProperty("florisboard.numericRowAssetRoot", numericRowAssets.get().asFile.absolutePath)
            inputs.dir(generateLocalizationAssets.flatMap { it.outputDirectory })
            inputs.dir(generateCharacterLayoutAssets.flatMap { it.outputDirectory })
            inputs.dir(generateEmojiLocaleAssets.flatMap { it.outputDirectory })
            systemProperty(
                "florisboard.localizationAssetRoot",
                generateLocalizationAssets.get().outputDirectory.get()
                    .dir("ime/keyboard/org.florisboard.localization").asFile.absolutePath,
            )
            systemProperty(
                "florisboard.characterLayoutAssetRoot",
                generateCharacterLayoutAssets.get().outputDirectory.get()
                    .dir("ime/keyboard/org.florisboard.layouts").asFile.absolutePath,
            )
            systemProperty(
                "florisboard.emojiLocaleAssetRoot",
                generateEmojiLocaleAssets.get().outputDirectory.get().dir("ime/media/emoji").asFile.absolutePath,
            )
        }
    }
}

aboutLibraries {
    collect {
        configPath = file("src/main/config")
    }
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
    arg("room.incremental", "true")
    arg("room.expandProjection", "true")
}

tasks.withType<Test> {
    testLogging {
        events = setOf(TestLogEvent.FAILED, TestLogEvent.PASSED, TestLogEvent.SKIPPED)
    }
}

dependencies {
    implementation(projects.lib.autocorrectHostCore)
    val composeBom = platform(libs.androidx.compose.bom)
    implementation(composeBom)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.activity.ktx)
    implementation(libs.androidx.autofill)
    implementation(libs.androidx.collection.ktx)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui)
    debugImplementation(libs.androidx.compose.ui.tooling)
    debugImplementation(libs.androidx.compose.ui.test.manifest)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.emoji2)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.profileinstaller)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.window.core)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.cache4k)
    implementation(libs.commons.compress)
    implementation(libs.kotlinx.coroutines)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.mikepenz.aboutlibraries.core)
    implementation(libs.mikepenz.aboutlibraries.compose)
    implementation(libs.patrickgold.compose.tooltip)
    implementation(libs.patrickgold.jetpref.datastore.model)
    ksp(libs.patrickgold.jetpref.datastore.model.processor)
    implementation(libs.patrickgold.jetpref.datastore.ui)
    implementation(libs.patrickgold.jetpref.material.ui)

    implementation(projects.lib.android)
    implementation(projects.lib.autocorrectApi)
    implementation(projects.lib.color)
    implementation(projects.lib.compose)
    implementation(projects.lib.kotlin)
    implementation(projects.lib.snygg)

    testImplementation(libs.kotest.assertions.core)
    testImplementation(libs.kotest.property)
    testImplementation(libs.kotest.runner.junit5)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.compose.ui.test.junit4)
    testImplementation(libs.turbine)
    testRuntimeOnly(libs.junit.vintage.engine)
    androidTestImplementation(libs.androidx.test.ext)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.compose.ui.test.junit4)
    androidTestImplementation(libs.androidx.emoji2.bundled)
    androidTestImplementation(libs.androidx.room.testing)
}

fun getGitCommitHash(short: Boolean = false): Provider<String> {
    if (!File(".git").exists()) {
        return providers.provider { "null" }
    }

    val execProvider = providers.exec {
        if (short) {
            commandLine("git", "rev-parse", "--short", "HEAD")
        } else {
            commandLine("git", "rev-parse", "HEAD")
        }
    }
    return execProvider.standardOutput.asText.map { it.trim() }
}
