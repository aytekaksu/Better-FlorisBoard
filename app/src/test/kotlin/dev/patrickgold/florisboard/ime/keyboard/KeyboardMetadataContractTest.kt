/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.keyboard

import dev.patrickgold.florisboard.ime.popup.PopupMapping
import dev.patrickgold.florisboard.ime.text.key.KeyCode
import dev.patrickgold.florisboard.ime.text.key.KeyType
import dev.patrickgold.florisboard.ime.text.keyboard.TextKey
import dev.patrickgold.florisboard.ime.text.keyboard.TextKeyData
import dev.patrickgold.florisboard.lib.ext.ExtensionJsonConfig
import dev.patrickgold.florisboard.lib.ext.validateForImport
import dev.patrickgold.florisboard.lib.io.DefaultJsonConfig
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import kotlinx.serialization.PolymorphicSerializer
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.security.MessageDigest
import java.util.IdentityHashMap

class KeyboardMetadataContractTest :
    FunSpec({
        test("layout type IDs preserve compatibility") {
            LayoutType.entries.forEach { LayoutType.fromId(it.id) shouldBe it }
            LayoutType.fromId("future-layout") shouldBe null
            LayoutTypeId.EXTENSION shouldBe "extension"
            LayoutType.fromId(LayoutTypeId.EXTENSION) shouldBe LayoutType.EXTENSION
        }

        test("retired keyboard mode IDs fall back without renumbering live modes") {
            KeyboardMode.entries.map(KeyboardMode::toInt) shouldBe listOf(-1, 0, 2, 3, 4, 5, 6, 7, 10)
            KeyboardMode.entries.forEach { KeyboardMode.fromInt(it.toInt()) shouldBe it }
            listOf(1, 8, 9).forEach { retiredId ->
                KeyboardMode.fromInt(retiredId) shouldBe KeyboardMode.CHARACTERS
                KeyboardState.new(retiredId.toULong()).keyboardMode shouldBe KeyboardMode.CHARACTERS
            }
        }

        test("selectors keep their JSON tags and have no text of their own") {
            val key = """{"${'$'}":"text_key","code":65,"label":"A"}"""
            val selectorJson = listOf(
                CaseSelector::class to """{"${'$'}":"case_selector","lower":$key,"upper":$key}""",
                ShiftStateSelector::class to """{"${'$'}":"shift_state_selector"}""",
                VariationSelector::class to """{"${'$'}":"variation_selector"}""",
                LayoutDirectionSelector::class to """{"${'$'}":"layout_direction_selector","ltr":$key,"rtl":$key}""",
                CharWidthSelector::class to """{"${'$'}":"char_width_selector","full":$key,"half":$key}""",
                KanaSelector::class to """{"${'$'}":"kana_selector","hira":$key,"kata":$key}""",
            )
            selectorJson.forEach { (expectedClass, json) ->
                val selector = DefaultJsonConfig.decodeFromString(
                    PolymorphicSerializer(AbstractKeyData::class),
                    json,
                )
                selector::class shouldBe expectedClass
                selector.asString(isForDisplay = true) shouldBe ""
                selector.asString(isForDisplay = false) shouldBe ""
            }
            TextKeyData(code = 65, label = "A").asString(isForDisplay = false) shouldBe "A"
        }

        test("loading keyboard keeps its layout and distinct key slots") {
            val keyboard = PlaceholderLoadingKeyboard
            keyboard.mode shouldBe KeyboardMode.CHARACTERS
            keyboard.arrangement.map { it.size } shouldBe listOf(10, 9, 9, 6)
            val specialKeys = mapOf(
                (2 to 0) to Triple(KeyCode.SHIFT, KeyType.MODIFIER, "shift"),
                (2 to 8) to Triple(KeyCode.DELETE, KeyType.ENTER_EDITING, "delete"),
                (3 to 0) to Triple(KeyCode.VIEW_SYMBOLS, KeyType.SYSTEM_GUI, "view_symbols"),
                (3 to 3) to Triple(KeyCode.SPACE, KeyType.CHARACTER, "space"),
                (3 to 5) to Triple(KeyCode.ENTER, KeyType.ENTER_EDITING, "enter"),
            )
            val identities = IdentityHashMap<TextKey, Boolean>()
            keyboard.arrangement.forEachIndexed { rowIndex, row ->
                row.forEachIndexed { keyIndex, key ->
                    identities.put(key, true) shouldBe null
                    val data = key.data as TextKeyData
                    val expected = specialKeys[rowIndex to keyIndex] ?: Triple(0, KeyType.CHARACTER, "")
                    Triple(data.code, data.type, data.label) shouldBe expected
                }
            }
            identities.size shouldBe 34
        }

        test("bundled currency keys commit the symbols they display") {
            val manifest = File(checkNotNull(System.getProperty("florisboard.bundledCurrencyManifest"))).readText()
            // Pin all original set IDs, labels and ordered slots without pinning JSON formatting.
            (DefaultJsonConfig.parseToJsonElement(manifest).toString() + "\n").encodeToByteArray().sha256() shouldBe
                "8b0afa0d8f39b5c543028d87f0e908abf2fffe426692e313e915e9f9a733bf02"
            val extension = ExtensionJsonConfig.decodeFromString(KeyboardExtension.serializer(), manifest)
            extension.validateForImport().isValid shouldBe true
            extension.currencySets.size shouldBe 26
            extension.currencySets.forEach { currencySet ->
                currencySet.slotsForValidation.size shouldBe 6
                currencySet.slotsForValidation.forEach { slot ->
                    slot.asString(isForDisplay = false) shouldBe slot.label
                }
            }
            val tenge = extension.currencySets.single { it.id == "kazakhstani_tenge" }
                .slotsForValidation.first()
            tenge.label shouldBe "₸"
            tenge.asString(isForDisplay = false) shouldBe "₸"
        }

        test("bundled layout metadata points to packaged arrangements") {
            val assetRoot = sequenceOf("src/main/assets", "app/src/main/assets")
                .map { File(it, "ime/keyboard/org.florisboard.layouts") }.first { it.isDirectory }
            val generatedRoots = listOf("characterLayout", "numericRow").map { kind ->
                val path = requireNotNull(System.getProperty("florisboard.${kind}AssetRoot")) {
                    "Bundled layout unit tests need the generated $kind asset root"
                }
                File(path).also { it.isDirectory shouldBe true }
            }
            val extension = ExtensionJsonConfig.decodeFromString(
                KeyboardExtension.serializer(),
                assetRoot.resolve("extension.json").readText(),
            )
            extension.validateForImport().isValid shouldBe true
            extension.layouts.mapValues { (_, components) -> components.size } shouldBe mapOf(
                "characters" to 76,
                "charactersMod" to 15,
                "numeric" to 2,
                "numericAdvanced" to 3,
                "numericRow" to 17,
                "phone" to 1,
                "phone2" to 1,
                "symbols" to 9,
                "symbolsMod" to 4,
                "symbols2" to 6,
                "symbols2Mod" to 2,
            )
            listOf(
                Triple("characters", "swiss_italian", "layouts/characters/swiss_german.json"),
                Triple("characters", "persian3", "layouts/characters/persian.json"),
                Triple("characters", "udmurt_compact", "layouts/characters/jcuken_russian.json"),
                Triple("charactersMod", "persian3", "layouts/charactersMod/arabic.json"),
                Triple("symbols2", "persian", "layouts/symbols2/eastern.json"),
                Triple("symbols2", "western", "layouts/symbols2/eastern.json"),
            ).forEach { (typeId, id, path) ->
                extension.layouts.getValue(typeId).single { it.id == id }
                    .arrangementFile(requireNotNull(LayoutType.fromId(typeId))) shouldBe path
            }
            val declaredFiles = extension.layouts.flatMap { (typeId, components) ->
                val type = requireNotNull(LayoutType.fromId(typeId))
                components.map { it.arrangementFile(type) }
            }
            val arrangementFiles = (listOf(assetRoot) + generatedRoots).flatMap { root ->
                root.walkTopDown()
                    .filter(File::isFile)
                    .filterNot { it == assetRoot.resolve("extension.json") }
                    .map { it.relativeTo(root).invariantSeparatorsPath to it }
                    .toList()
            }
            val paths = arrangementFiles.map { (path, _) -> path }
            paths.size shouldBe paths.toSet().size
            paths.toSet() shouldBe declaredFiles.toSet()
            arrangementFiles.forEach { (_, file) ->
                DefaultJsonConfig.decodeFromString<LayoutArrangement>(file.readText())
            }
            val filesByPath = arrangementFiles.toMap()
            fun orderedLayoutDigest(id: String, vararg types: String): String {
                val layouts = JsonObject(
                    types.associateWith { type ->
                        val text = filesByPath.getValue("layouts/$type/$id.json").readText()
                        DefaultJsonConfig.parseToJsonElement(text)
                    },
                )
                return (layouts.toString() + "\n").encodeToByteArray().sha256()
            }
            // Ordered logical JSON of the original arrangements, including popup choices.
            orderedLayoutDigest("ipa", "characters", "symbols", "symbols2") shouldBe
                "46f9bfffeab70af5e4307667f0e1c52ff4df447622675eae3d6110ad7320f686"
            orderedLayoutDigest("cjk", "symbols", "symbols2") shouldBe
                "39f3416e02a9ab893e621bb957218f67a15994830a917b588808c9bc20eac548"
        }

        test("bundled localization metadata exposes its presets and mappings") {
            val sourceRoot = sequenceOf("src/main/assets", "app/src/main/assets")
                .map(::File).first { it.isDirectory }
                .resolve("ime/keyboard/org.florisboard.localization")
            val generatedRoot = File(
                requireNotNull(System.getProperty("florisboard.localizationAssetRoot")) {
                    "Localization unit tests need the generated asset root"
                },
            )
            generatedRoot.isDirectory shouldBe true
            val manifestBytes = generatedRoot.resolve("extension.json").readBytes()
            // Pin the inherited preset order and the exact packaged manifest bytes.
            manifestBytes.sha256() shouldBe "3d8e4e54849e30b5da865d6ca5ed541d110e1664dd93bf027637873659ac855b"
            val extension = ExtensionJsonConfig.decodeFromString(
                KeyboardExtension.serializer(),
                manifestBytes.toString(Charsets.UTF_8),
            )
            extension.validateForImport().isValid shouldBe true
            extension.subtypePresets.size shouldBe 73
            extension.subtypePresets.count { it.locale.languageTag() == "fa-FA" } shouldBe 3
            extension.subtypePresets.count { it.locale.languageTag() == "hy" } shouldBe 3
            extension.subtypePresets.first { it.locale.languageTag() == "hy" }
                .popupMapping.componentId shouldBe "hy-am"

            val declaredFiles = extension.popupMappings.map { it.mappingFile() }
            sourceRoot.resolve("extension.json").exists() shouldBe false
            sourceRoot.resolve("popupMappings").exists() shouldBe false
            val packagedFiles = generatedRoot.resolve("popupMappings").walkTopDown()
                .filter(File::isFile)
                .map { it.relativeTo(generatedRoot).invariantSeparatorsPath }
                .sorted()
                .toList()
            packagedFiles shouldBe declaredFiles.sorted()
            val orderedPopups = packagedFiles.associate { path ->
                val text = generatedRoot.resolve(path).readText()
                DefaultJsonConfig.decodeFromString<PopupMapping>(text)
                path.substringAfterLast('/') to DefaultJsonConfig.parseToJsonElement(text)
            }
            // Ordered logical JSON of the original bundled mappings, including all key variants.
            (JsonObject(orderedPopups).toString() + "\n").encodeToByteArray().sha256() shouldBe
                "95199879c909538227ace84083d060cae7b8282bf2142c671d3cb1634c0b8a0f"

            val declaredIds = extension.popupMappings.mapTo(mutableSetOf()) { it.id }
            extension.subtypePresets.filter {
                it.popupMapping.extensionId == extension.meta.id
            }.mapNotNull {
                it.popupMapping.componentId.takeUnless(declaredIds::contains)
            } shouldBe emptyList()
        }
    })

private fun ByteArray.sha256() = MessageDigest.getInstance("SHA-256").digest(this)
    .joinToString("") { "%02x".format(it.toInt() and 0xff) }
