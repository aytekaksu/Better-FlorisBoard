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

        val sourceSchema = resolveSourceSchema(
            sourceVersionCode = source.versionCode,
            sourceVersionName = source.versionName,
            versionLastUse = source.versionLastUse,
            versionOnInstall = source.versionOnInstall,
            hasSplitSchemaMarker = wire.lastBoolean(ONE_HAND_ENABLED_KEY) != null,
        )
        if (sourceSchema == SourceSchema.CURRENT) return null

        val legacy = LegacyWindowValues(
            heightPortrait = wire.lastInt(HEIGHT_PORTRAIT_KEY)?.coerceIn(50, 150),
            heightLandscape = wire.lastInt(HEIGHT_LANDSCAPE_KEY)?.coerceIn(50, 150),
            offsetPortrait = wire.lastInt(OFFSET_PORTRAIT_KEY)?.coerceIn(0, 60),
            offsetLandscape = wire.lastInt(OFFSET_LANDSCAPE_KEY)?.coerceIn(0, 60),
            oneHandMode = wire.lastString(ONE_HAND_MODE_KEY)?.toLegacyOneHandMode(),
            oneHandEnabled = wire.lastBoolean(ONE_HAND_ENABLED_KEY),
            oneHandScale = wire.lastInt(ONE_HAND_SCALE_KEY)?.coerceIn(70, 90),
        )
        if (!legacy.hasAnyValue) return null

        val migrated = migrateWindowConfig(
            base = baseWindowConfig,
            sourceSchema = sourceSchema,
            recoverCombinedOneHandIntent = sourceSchema == SourceSchema.SPLIT &&
                source.versionOnInstall?.toSourceSchema() == SourceSchema.COMBINED,
            legacy = legacy,
        )
        val serialized = ImeWindowConfig.ByTypeSerializer.serialize(migrated)
        return LegacyPreferencePayload.stringEntry(WINDOW_CONFIG_KEY, serialized)
    }

    private fun migrateWindowConfig(
        base: ImeWindowConfigByType?,
        sourceSchema: SourceSchema,
        recoverCombinedOneHandIntent: Boolean,
        legacy: LegacyWindowValues,
    ): ImeWindowConfigByType {
        val configs = base.orEmpty().toMutableMap()
        val isMerge = base != null
        val oneHand = resolveOneHand(
            sourceSchema = sourceSchema,
            legacy = legacy,
            isMerge = isMerge,
            recoverCombinedIntent = recoverCombinedOneHandIntent,
        )

        for (type in legacyWindowTypes) {
            val isPortrait = type in portraitTypes
            val hasChanges = if (isPortrait) legacy.hasPortraitValue else legacy.hasLandscapeValue
            if (!hasChanges) continue
            configs[type] = migrateFixedConfig(
                config = configs[type] ?: ImeWindowConfig.Default,
                type = type,
                isPortrait = isPortrait,
                isMerge = isMerge,
                legacy = legacy,
                oneHand = oneHand,
            )
        }
        return configs
    }

    private fun migrateFixedConfig(
        config: ImeWindowConfig,
        type: ImeFormFactor.Type,
        isPortrait: Boolean,
        isMerge: Boolean,
        legacy: LegacyWindowValues,
        oneHand: OneHandState,
    ): ImeWindowConfig {
        val rootInsets = baselineRootInsets(type)
        val normalConstraints = ImeWindowConstraints.of(rootInsets, ImeWindowMode.Fixed.NORMAL)
        val currentNormal = config.fixedProps[ImeWindowMode.Fixed.NORMAL] ?: normalConstraints.defaultProps
        val normal = migrateNormalProps(
            constraints = normalConstraints,
            current = currentNormal,
            isMerge = isMerge,
            heightPercent = if (isPortrait) legacy.heightPortrait else legacy.heightLandscape,
            bottomOffset = if (isPortrait) legacy.offsetPortrait else legacy.offsetLandscape,
        )
        if (!isPortrait) {
            return config.copy(fixedProps = config.fixedProps + (ImeWindowMode.Fixed.NORMAL to normal))
        }

        val currentCompact = config.fixedProps[ImeWindowMode.Fixed.COMPACT]
        val compact = migrateCompactProps(
            constraints = ImeWindowConstraints.of(rootInsets, ImeWindowMode.Fixed.COMPACT),
            // A missing Compact uses the default Normal as its ratio base.
            previousNormal = if (currentCompact == null) normalConstraints.defaultProps else currentNormal,
            currentCompact = currentCompact,
            migratedNormal = normal,
            isMerge = isMerge,
            legacy = legacy,
            side = oneHand.side,
        )
        return config.copy(
            fixedMode = resolveFixedMode(config.fixedMode, oneHand.active, isMerge),
            fixedProps = config.fixedProps.toMutableMap().apply {
                this[ImeWindowMode.Fixed.NORMAL] = normal
                this[ImeWindowMode.Fixed.COMPACT] = compact
            },
        )
    }

    private fun migrateNormalProps(
        constraints: ImeWindowConstraints.Fixed,
        current: ImeWindowProps.Fixed,
        isMerge: Boolean,
        heightPercent: Int?,
        bottomOffset: Int?,
    ): ImeWindowProps.Fixed = ImeWindowProps.Fixed(
        keyboardHeight = heightPercent?.let { constraints.defKeyboardHeight * (it / FULL_PERCENT) }
            ?: if (isMerge) current.keyboardHeight else constraints.defKeyboardHeight,
        paddingLeft = if (isMerge) current.paddingLeft else 0.dp,
        paddingRight = if (isMerge) current.paddingRight else 0.dp,
        paddingBottom = bottomOffset?.dp ?: if (isMerge) current.paddingBottom else DEFAULT_BOTTOM_OFFSET.dp,
    ).constrained(constraints)

    private fun migrateCompactProps(
        constraints: ImeWindowConstraints.Fixed,
        previousNormal: ImeWindowProps.Fixed,
        currentCompact: ImeWindowProps.Fixed?,
        migratedNormal: ImeWindowProps.Fixed,
        isMerge: Boolean,
        legacy: LegacyWindowValues,
        side: LegacyOneHandMode?,
    ): ImeWindowProps.Fixed {
        val reset = !isMerge || (currentCompact == null && legacy.controlsCompactGeometry)
        val previousCompact = currentCompact ?: constraints.defaultProps
        val scale = (legacy.oneHandScale ?: DEFAULT_ONE_HAND_SCALE_PERCENT.takeIf { reset })?.div(FULL_PERCENT)
        val totalPadding = scale
            ?.let { constraints.rootBounds.width * (1f - it) }
            ?: (previousCompact.paddingLeft + previousCompact.paddingRight)
        val resolvedSide = side ?: if (reset) LegacyOneHandMode.END else previousCompact.side()
        return ImeWindowProps.Fixed(
            keyboardHeight = migrateCompactHeight(
                previousNormal = previousNormal.keyboardHeight,
                previousCompact = previousCompact.keyboardHeight,
                normal = migratedNormal.keyboardHeight,
                hasLegacyHeight = legacy.heightPortrait != null,
                scale = scale,
            ),
            paddingLeft = if (resolvedSide == LegacyOneHandMode.END) totalPadding else 0.dp,
            paddingRight = if (resolvedSide == LegacyOneHandMode.START) totalPadding else 0.dp,
            paddingBottom = legacy.offsetPortrait?.dp
                ?: if (reset) DEFAULT_BOTTOM_OFFSET.dp else previousCompact.paddingBottom,
        ).constrained(constraints)
    }

    private fun migrateCompactHeight(
        previousNormal: Dp,
        previousCompact: Dp,
        normal: Dp,
        hasLegacyHeight: Boolean,
        scale: Float?,
    ): Dp = when {
        scale != null -> normal * scale
        hasLegacyHeight && previousNormal.value > 0f -> normal * (previousCompact.value / previousNormal.value)
        else -> previousCompact
    }

    private fun resolveFixedMode(
        current: ImeWindowMode.Fixed,
        active: Boolean?,
        isMerge: Boolean,
    ): ImeWindowMode.Fixed = when {
        active == true -> ImeWindowMode.Fixed.COMPACT

        active == false && (!isMerge || current == ImeWindowMode.Fixed.COMPACT) ->
            ImeWindowMode.Fixed.NORMAL

        else -> current
    }

    private fun resolveOneHand(
        sourceSchema: SourceSchema,
        legacy: LegacyWindowValues,
        isMerge: Boolean,
        recoverCombinedIntent: Boolean,
    ): OneHandState = OneHandState(
        active = resolveOneHandActive(
            sourceSchema = sourceSchema,
            mode = legacy.oneHandMode,
            enabled = legacy.oneHandEnabled,
            isMerge = isMerge,
            recoverCombinedIntent = recoverCombinedIntent,
        ),
        side = resolveOneHandSide(legacy.oneHandMode, isMerge),
    )

    private fun resolveOneHandActive(
        sourceSchema: SourceSchema,
        mode: LegacyOneHandMode?,
        enabled: Boolean?,
        isMerge: Boolean,
        recoverCombinedIntent: Boolean,
    ): Boolean? = when {
        mode == LegacyOneHandMode.OFF -> false

        sourceSchema == SourceSchema.COMBINED -> when (mode) {
            LegacyOneHandMode.START, LegacyOneHandMode.END -> true
            LegacyOneHandMode.OFF -> false
            null -> if (isMerge) null else false
        }

        sourceSchema == SourceSchema.SPLIT -> when {
            enabled != null -> enabled
            recoverCombinedIntent && mode != null -> true
            isMerge -> null
            else -> false
        }

        enabled != null -> enabled

        else -> null
    }

    private fun resolveOneHandSide(mode: LegacyOneHandMode?, isMerge: Boolean): LegacyOneHandMode? = when (mode) {
        LegacyOneHandMode.START, LegacyOneHandMode.END -> mode
        LegacyOneHandMode.OFF, null -> if (isMerge) null else LegacyOneHandMode.END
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

    private data class LegacyWindowValues(
        val heightPortrait: Int?,
        val heightLandscape: Int?,
        val offsetPortrait: Int?,
        val offsetLandscape: Int?,
        val oneHandMode: LegacyOneHandMode?,
        val oneHandEnabled: Boolean?,
        val oneHandScale: Int?,
    ) {
        val hasPortraitValue = heightPortrait != null ||
            offsetPortrait != null ||
            oneHandMode != null ||
            oneHandEnabled != null ||
            oneHandScale != null
        val hasLandscapeValue = heightLandscape != null || offsetLandscape != null
        val hasAnyValue = hasPortraitValue || hasLandscapeValue
        val controlsCompactGeometry = oneHandScale != null ||
            oneHandEnabled == true ||
            oneHandMode == LegacyOneHandMode.START ||
            oneHandMode == LegacyOneHandMode.END
    }

    private data class OneHandState(val active: Boolean?, val side: LegacyOneHandMode?)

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
