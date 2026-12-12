/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.app

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import dev.patrickgold.florisboard.ime.window.ImeFormFactor
import dev.patrickgold.florisboard.ime.window.ImeInsets
import dev.patrickgold.florisboard.ime.window.ImeWindowConfig
import dev.patrickgold.florisboard.ime.window.ImeWindowConfigByType
import dev.patrickgold.florisboard.ime.window.ImeWindowConstraints
import dev.patrickgold.florisboard.ime.window.ImeWindowMode
import dev.patrickgold.florisboard.ime.window.ImeWindowProps

/**
 * Reconstructs preferences which used several JetPref entries before they became one compound value.
 *
 * The original payload is returned byte-for-byte when no conversion applies. A current target key always
 * wins, even when its value is malformed, so stale legacy entries can never replace newer state.
 */
internal object LegacyPreferencePayloadPreprocessor {
    private const val WINDOW_CONFIG_KEY = "keyboard__window_config"
    private const val HEIGHT_PORTRAIT_KEY = "keyboard__height_factor_portrait"
    private const val HEIGHT_LANDSCAPE_KEY = "keyboard__height_factor_landscape"
    private const val OFFSET_PORTRAIT_KEY = "keyboard__bottom_offset_portrait"
    private const val OFFSET_LANDSCAPE_KEY = "keyboard__bottom_offset_landscape"
    private const val ONE_HAND_MODE_KEY = "keyboard__one_handed_mode"
    private const val ONE_HAND_ENABLED_KEY = "keyboard__one_handed_mode_enabled"
    private const val ONE_HAND_SCALE_KEY = "keyboard__one_handed_mode_scale_factor"
    private const val VERSION_LAST_USE_KEY = "internal__version_last_use"
    private const val VERSION_ON_INSTALL_KEY = "internal__version_on_install"

    private const val LAST_COMBINED_ONE_HAND_VERSION_CODE = 104
    private const val LAST_SPLIT_ONE_HAND_VERSION_CODE = 117
    private const val SPLIT_ONE_HAND_MINOR_VERSION = 5
    private const val CURRENT_WINDOW_CONFIG_MINOR_VERSION = 6
    private const val DEFAULT_BOTTOM_OFFSET = 0
    private const val DEFAULT_ONE_HAND_SCALE_PERCENT = 87
    private const val FULL_PERCENT = 100f

    fun process(
        payload: String,
        baseWindowConfig: ImeWindowConfigByType? = null,
        baseSmartbar: LegacySmartbarMigrationBase? = null,
        sourceVersionCode: Int? = null,
        sourceVersionName: String? = null,
    ): String {
        val wire = LegacyPreferencePayload.parse(payload)
        val source = LegacyPreferenceSource(
            versionCode = sourceVersionCode,
            versionName = sourceVersionName,
            versionLastUse = wire.lastString(VERSION_LAST_USE_KEY),
            versionOnInstall = wire.lastString(VERSION_ON_INSTALL_KEY),
        )
        val additions = buildList {
            migrateWindowEntry(wire, baseWindowConfig, source)?.let(::add)
            addAll(LegacySmartbarPreferenceMigration.createEntries(wire, baseSmartbar, source))
        }
        return wire.append(additions)
    }

    private fun migrateWindowEntry(
        wire: LegacyPreferencePayload,
        baseWindowConfig: ImeWindowConfigByType?,
        source: LegacyPreferenceSource,
    ): String? {
        if (wire.hasKey(WINDOW_CONFIG_KEY)) return null

        val enabled = wire.lastBoolean(ONE_HAND_ENABLED_KEY)
        val sourceSchema = resolveSourceSchema(
            sourceVersionCode = source.versionCode,
            sourceVersionName = source.versionName,
            versionLastUse = source.versionLastUse,
            versionOnInstall = source.versionOnInstall,
            hasSplitSchemaMarker = enabled != null,
        )
        if (sourceSchema == SourceSchema.CURRENT) return null

        val migration = WindowMigration(wire, baseWindowConfig, enabled, sourceSchema, source.versionOnInstall)
        val migrated = migration.applyToWindows() ?: return null
        val serialized = ImeWindowConfig.ByTypeSerializer.serialize(migrated)
        return LegacyPreferencePayload.stringEntry(WINDOW_CONFIG_KEY, serialized)
    }

    private class WindowMigration(
        wire: LegacyPreferencePayload,
        private val base: ImeWindowConfigByType?,
        enabled: Boolean?,
        schema: SourceSchema,
        installVersion: String?,
    ) {
        private val isMerge = base != null
        private val heightPortrait = wire.lastInt(HEIGHT_PORTRAIT_KEY)?.coerceIn(50, 150)
        private val heightLandscape = wire.lastInt(HEIGHT_LANDSCAPE_KEY)?.coerceIn(50, 150)
        private val offsetPortrait = wire.lastInt(OFFSET_PORTRAIT_KEY)?.coerceIn(0, 60)
        private val offsetLandscape = wire.lastInt(OFFSET_LANDSCAPE_KEY)?.coerceIn(0, 60)
        private val mode = wire.lastString(ONE_HAND_MODE_KEY)?.toLegacyOneHandMode()
        private val scalePercent = wire.lastInt(ONE_HAND_SCALE_KEY)?.coerceIn(70, 90)
        private val side = mode?.takeUnless { it == LegacyOneHandMode.OFF }
        private val controlsCompactGeometry = scalePercent != null || enabled == true || side != null
        private val hasOneHand = mode != null || enabled != null || scalePercent != null
        private val hasPortrait = heightPortrait != null || offsetPortrait != null || hasOneHand
        private val hasLandscape = heightLandscape != null || offsetLandscape != null

        // Null preserves the current mode on Merge. Split stores can still carry a combined-era side.
        private val active: Boolean? = when {
            mode == LegacyOneHandMode.OFF -> false

            schema == SourceSchema.COMBINED -> if (mode != null) true else false.takeUnless { isMerge }

            schema == SourceSchema.SPLIT -> when {
                enabled != null -> enabled
                mode != null && installVersion?.toSourceSchema() == SourceSchema.COMBINED -> true
                isMerge -> null
                else -> false
            }

            else -> enabled
        }

        fun applyToWindows(): ImeWindowConfigByType? {
            if (!hasPortrait && !hasLandscape) return null
            val configs = base.orEmpty().toMutableMap()
            for (type in legacyWindowTypes) {
                val portrait = type in portraitTypes
                val hasChanges = if (portrait) hasPortrait else hasLandscape
                if (!hasChanges) continue
                configs[type] = migrateFixed(configs[type] ?: ImeWindowConfig.Default, type, portrait)
            }
            return configs
        }

        private fun migrateFixed(
            config: ImeWindowConfig,
            type: ImeFormFactor.Type,
            portrait: Boolean,
        ): ImeWindowConfig {
            val rootInsets = baselineRootInsets(type)
            val constraints = ImeWindowConstraints.of(rootInsets, ImeWindowMode.Fixed.NORMAL)
            val previous = config.fixedProps[ImeWindowMode.Fixed.NORMAL] ?: constraints.defaultProps
            val heightPercent = if (portrait) heightPortrait else heightLandscape
            val bottomOffset = if (portrait) offsetPortrait else offsetLandscape
            val normal = previous.copy(
                keyboardHeight = heightPercent?.let { constraints.defKeyboardHeight * (it / FULL_PERCENT) }
                    ?: previous.keyboardHeight,
                paddingBottom = bottomOffset?.dp ?: previous.paddingBottom,
            ).constrained(constraints)
            val fixedProps = config.fixedProps + (ImeWindowMode.Fixed.NORMAL to normal)
            if (!portrait) return config.copy(fixedProps = fixedProps)

            val currentCompact = config.fixedProps[ImeWindowMode.Fixed.COMPACT]
            // A missing Compact uses the default Normal as its ratio base.
            val ratioBase = if (currentCompact == null) constraints.defaultProps else previous
            val compact = migrateCompact(
                constraints = ImeWindowConstraints.of(rootInsets, ImeWindowMode.Fixed.COMPACT),
                current = currentCompact,
                previousNormalHeight = ratioBase.keyboardHeight,
                normalHeight = normal.keyboardHeight,
            )
            return config.copy(
                fixedMode = resolveFixedMode(config.fixedMode),
                fixedProps = fixedProps + (ImeWindowMode.Fixed.COMPACT to compact),
            )
        }

        private fun resolveFixedMode(current: ImeWindowMode.Fixed) = when {
            active == true -> ImeWindowMode.Fixed.COMPACT
            active == false && (!isMerge || current == ImeWindowMode.Fixed.COMPACT) -> ImeWindowMode.Fixed.NORMAL
            else -> current
        }

        private fun migrateCompact(
            constraints: ImeWindowConstraints.Fixed,
            current: ImeWindowProps.Fixed?,
            previousNormalHeight: Dp,
            normalHeight: Dp,
        ): ImeWindowProps.Fixed {
            val reset = !isMerge || (current == null && controlsCompactGeometry)
            val previous = current ?: constraints.defaultProps
            val scale = (scalePercent ?: DEFAULT_ONE_HAND_SCALE_PERCENT.takeIf { reset })?.div(FULL_PERCENT)
            val totalPadding = scale?.let { constraints.rootBounds.width * (1f - it) }
                ?: (previous.paddingLeft + previous.paddingRight)
            val resolvedSide = side ?: if (reset) LegacyOneHandMode.END else previous.side()
            return ImeWindowProps.Fixed(
                keyboardHeight = compactHeight(normalHeight, scale, previousNormalHeight, previous.keyboardHeight),
                paddingLeft = if (resolvedSide == LegacyOneHandMode.END) totalPadding else 0.dp,
                paddingRight = if (resolvedSide == LegacyOneHandMode.START) totalPadding else 0.dp,
                paddingBottom = offsetPortrait?.dp ?: if (reset) DEFAULT_BOTTOM_OFFSET.dp else previous.paddingBottom,
            ).constrained(constraints)
        }

        private fun compactHeight(normal: Dp, scale: Float?, previousNormal: Dp, previousCompact: Dp) = when {
            scale != null -> normal * scale

            heightPortrait != null && previousNormal.value > 0f ->
                normal * (previousCompact.value / previousNormal.value)

            else -> previousCompact
        }
    }

    private fun baselineRootInsets(type: ImeFormFactor.Type): ImeInsets.Root {
        val size = ImeWindowConstraints.BaselineScreens.getValue(type)
        val bounds = DpRect(0.dp, 0.dp, size.width, size.height)
        val measuredFormFactor = ImeFormFactor.of(bounds)
        return ImeInsets.Root(
            boundsDp = bounds,
            boundsPx = IntRect.Zero,
            formFactor = measuredFormFactor.copy(typeGuess = type),
        )
    }

    private fun resolveSourceSchema(
        sourceVersionCode: Int?,
        sourceVersionName: String?,
        versionLastUse: String?,
        versionOnInstall: String?,
        hasSplitSchemaMarker: Boolean,
    ): SourceSchema {
        val versionSchema = sourceVersionName?.toSourceSchema()
            ?: sourceVersionCode?.toSourceSchema()
            ?: versionLastUse?.toSourceSchema()
        val installedSchema = versionOnInstall
            ?.toSourceSchema()
            ?.takeUnless { it == SourceSchema.COMBINED }
        return versionSchema
            ?: installedSchema
            ?: if (hasSplitSchemaMarker) SourceSchema.SPLIT else SourceSchema.UNKNOWN
    }

    private fun Int.toSourceSchema(): SourceSchema = when {
        this <= LAST_COMBINED_ONE_HAND_VERSION_CODE -> SourceSchema.COMBINED
        this <= LAST_SPLIT_ONE_HAND_VERSION_CODE -> SourceSchema.SPLIT
        else -> SourceSchema.CURRENT
    }

    private fun String.toSourceSchema(): SourceSchema? {
        val match = versionPrefix.matchAt(this, 0) ?: return null
        val major = match.groupValues[1].toIntOrNull() ?: return null
        val minor = match.groupValues[2].toIntOrNull() ?: return null
        return when {
            major > 0 || minor >= CURRENT_WINDOW_CONFIG_MINOR_VERSION -> SourceSchema.CURRENT
            minor == SPLIT_ONE_HAND_MINOR_VERSION -> SourceSchema.SPLIT
            else -> SourceSchema.COMBINED
        }
    }

    private fun String.toLegacyOneHandMode(): LegacyOneHandMode? = when (uppercase()) {
        "OFF" -> LegacyOneHandMode.OFF
        "START" -> LegacyOneHandMode.START
        "END" -> LegacyOneHandMode.END
        else -> null
    }

    private fun ImeWindowProps.Fixed.side(): LegacyOneHandMode =
        if (paddingLeft >= paddingRight) LegacyOneHandMode.END else LegacyOneHandMode.START

    private enum class LegacyOneHandMode {
        OFF,
        START,
        END,
    }

    private enum class SourceSchema {
        COMBINED,
        SPLIT,
        CURRENT,
        UNKNOWN,
    }

    private val portraitTypes = listOf(
        ImeFormFactor.Type.PHONE_PORTRAIT,
        ImeFormFactor.Type.TABLET_PORTRAIT,
    )
    private val landscapeTypes = listOf(
        ImeFormFactor.Type.PHONE_LANDSCAPE,
        ImeFormFactor.Type.TABLET_LANDSCAPE,
        ImeFormFactor.Type.LARGE_TABLET,
    )
    private val legacyWindowTypes = portraitTypes + landscapeTypes
    private val versionPrefix = Regex("""(\d+)\.(\d+)""")
}
