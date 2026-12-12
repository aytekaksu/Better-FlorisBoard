/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.ime.nlp.plugin

import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import dev.patrickgold.florisboard.lib.util.launchPluginHttpsUrl
import dev.patrickgold.florisboard.lib.util.safePluginHttpsUrlOrNull
import dev.patrickgold.jetpref.material.ui.JetPrefListItem
import org.florisboard.autocorrect.api.AutocorrectPluginUiIcon
import org.florisboard.autocorrect.api.AutocorrectPluginUiItem
import org.florisboard.autocorrect.api.AutocorrectPluginUiItemKind

@Composable
internal fun rememberSliderValue(item: AutocorrectPluginUiItem) = remember(item.id, item.value) {
    val initial = item.value?.toFloatOrNull()?.takeIf(Float::isFinite)
    mutableFloatStateOf(initial?.let(item::normalizedSliderValue) ?: item.minimum.toFloat())
}

@Composable
internal fun CommonPluginUiItem(item: AutocorrectPluginUiItem, inSettings: Boolean, actions: PluginUiActions) {
    when (item.kind) {
        AutocorrectPluginUiItemKind.NAVIGATION -> PluginListItem(
            item,
            inSettings,
            trailing = { PluginItemArrow() },
            onClick = { item.target?.let(actions.navigate) },
        )

        AutocorrectPluginUiItemKind.SWITCH -> PluginListItem(
            item,
            inSettings,
            trailing = {
                Switch(
                    checked = item.value.toBoolean(),
                    enabled = item.enabled,
                    onCheckedChange = null,
                )
            },
            onToggle = { actions.setValue(item.id, it.toString()) },
        )

        AutocorrectPluginUiItemKind.ACTION -> PluginListItem(item, inSettings, onClick = { actions.invokeAction(item) })

        AutocorrectPluginUiItemKind.INFO -> PluginListItem(item, inSettings)

        AutocorrectPluginUiItemKind.EXTERNAL_LINK -> {
            val context = LocalContext.current
            val target = item.target?.safePluginHttpsUrlOrNull()
            PluginListItem(
                item,
                inSettings,
                trailing = if (target != null) {
                    { PluginItemArrow() }
                } else {
                    null
                },
                onClick = target?.let { { context.launchPluginHttpsUrl(it) } },
            )
        }

        AutocorrectPluginUiItemKind.SLIDER,
        AutocorrectPluginUiItemKind.CHOICE,
        AutocorrectPluginUiItemKind.TEXT,
        AutocorrectPluginUiItemKind.DOCUMENT_IMPORT,
        AutocorrectPluginUiItemKind.DOCUMENT_EXPORT,
        AutocorrectPluginUiItemKind.PROGRESS,
        -> Unit // The app and keyboard render these controls differently.
    }
}

@Composable
internal fun PluginItemArrow() {
    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
}

@Composable
internal fun PluginItemProgress(item: AutocorrectPluginUiItem, modifier: Modifier) {
    val progress = item.value?.toFloatOrNull()?.takeIf(Float::isFinite)?.coerceIn(0f, 1f)
    if (progress == null) {
        LinearProgressIndicator(modifier = modifier)
    } else {
        LinearProgressIndicator(progress = { progress }, modifier = modifier)
    }
}

@Composable
internal fun PluginListItem(
    item: AutocorrectPluginUiItem,
    inSettings: Boolean,
    secondaryText: String? = item.summary,
    trailing: @Composable (() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    onToggle: ((Boolean) -> Unit)? = null,
) {
    val modifier = Modifier.pluginUiItemModifier(item, onClick, onToggle)
    val iconContent: (@Composable () -> Unit)? = item.icon.imageVector()?.let { icon ->
        { Icon(icon, contentDescription = null) }
    }
    if (inSettings) {
        JetPrefListItem(
            text = item.title,
            secondaryText = secondaryText,
            icon = iconContent,
            trailing = trailing,
            modifier = modifier,
        )
    } else {
        ListItem(
            headlineContent = { Text(item.title) },
            supportingContent = secondaryText?.let { text -> { Text(text) } },
            leadingContent = iconContent,
            trailingContent = trailing,
            modifier = modifier,
        )
    }
}

private fun Modifier.pluginUiItemModifier(
    item: AutocorrectPluginUiItem,
    onClick: (() -> Unit)?,
    onToggle: ((Boolean) -> Unit)?,
): Modifier = when {
    onToggle != null -> toggleable(
        value = item.value.toBoolean(),
        enabled = item.enabled,
        role = Role.Switch,
        onValueChange = onToggle,
    )

    onClick != null -> clickable(enabled = item.enabled, onClick = onClick)

    else -> this
}

internal fun AutocorrectPluginUiIcon.imageVector(): ImageVector? = when (this) {
    AutocorrectPluginUiIcon.NONE -> null
    AutocorrectPluginUiIcon.SETTINGS -> Icons.Default.Settings
    AutocorrectPluginUiIcon.MODEL -> Icons.Default.Memory
    AutocorrectPluginUiIcon.DICTIONARY -> Icons.AutoMirrored.Filled.MenuBook
    AutocorrectPluginUiIcon.TUNE -> Icons.Default.Tune
    AutocorrectPluginUiIcon.DOWNLOAD -> Icons.Default.Download
    AutocorrectPluginUiIcon.UPLOAD -> Icons.Default.Upload
    AutocorrectPluginUiIcon.DELETE -> Icons.Default.Delete
    AutocorrectPluginUiIcon.REFRESH -> Icons.Default.Refresh
    AutocorrectPluginUiIcon.INFO -> Icons.Default.Info
    AutocorrectPluginUiIcon.ADD -> Icons.Default.Add
}
