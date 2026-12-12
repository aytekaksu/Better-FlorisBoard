/*
 * Copyright (C) 2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package org.florisboard.lib.snygg

class SnyggStylesheetEditor(
    private val schema: String,
    initRules: Map<SnyggRule, SnyggPropertySet>? = null,
    comparator: Comparator<SnyggRule>? = null,
) {
    val rules = sortedMapOf<SnyggRule, SnyggPropertySetEditor>(comparator ?: naturalOrder<SnyggRule>())

    init {
        initRules?.mapValuesTo(rules) { (_, propertySet) -> propertySet.edit() }
    }

    fun defines(propertySetBlock: SnyggSinglePropertySetEditor.() -> Unit) {
        rules[SnyggAnnotationRule.Defines] = SnyggSinglePropertySetEditor().apply(propertySetBlock)
    }

    fun font(fontName: String, propertySetBlock: SnyggMultiplePropertySetsEditor.() -> Unit) {
        rules[SnyggAnnotationRule.Font(fontName)] = SnyggMultiplePropertySetsEditor().apply(propertySetBlock)
    }

    operator fun String.invoke(
        vararg attributes: Pair<String, List<Any>>,
        selector: SnyggSelector = SnyggSelector.NONE,
        propertySetBlock: SnyggSinglePropertySetEditor.() -> Unit,
    ) {
        val editor = SnyggSinglePropertySetEditor().apply(propertySetBlock)
        rules[SnyggElementRule(this, SnyggAttributes.of(*attributes), selector)] = editor
    }

    fun build() = SnyggStylesheet(schema, rules.mapValues { (_, editor) -> editor.build() })
}
