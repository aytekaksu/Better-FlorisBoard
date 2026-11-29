/*
 * Copyright (C) 2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package org.florisboard.lib.snygg

import org.florisboard.lib.snygg.value.SnyggValueEncoder

enum class InheritBehavior {
    IMPLICITLY_OR_EXPLICITLY,
    EXPLICITLY_ONLY,
}

open class SnyggSpecDecl internal constructor(declaration: Declaration) {
    internal val annotationSpecs = declaration.annotationSpecs
    internal val elementsSpec = declaration.elementsSpec
    internal val meta = declaration.meta
    internal val allEncoders = declaration.allEncoders

    fun propertySetSpecOf(rule: SnyggRule): PropertySet? = when (rule) {
        is SnyggAnnotationRule -> annotationSpecs[rule.decl()]
        is SnyggElementRule -> elementsSpec
    }

    fun propertiesOf(rule: SnyggRule): Set<String> = propertySetSpecOf(rule)?.properties?.keys.orEmpty()

    fun encodersOf(rule: SnyggRule, property: String): Set<SnyggValueEncoder>? {
        val propertySetSpec = propertySetSpecOf(rule) ?: return null
        val encoders = propertySetSpec.properties[property]?.encoders
        if (encoders != null) {
            return encoders
        }
        for ((regex, patternPropertySetSpec) in propertySetSpec.patternProperties) {
            if (regex.matchEntire(property) != null) {
                return patternPropertySetSpec.encoders
            }
        }
        return null
    }

    interface RuleDecl {
        val name: String
        val pattern: Regex
    }

    internal class Declaration(
        val annotationSpecs: Map<RuleDecl, PropertySet>,
        val elementsSpec: PropertySet,
        val meta: JsonSchemaMeta,
        val allEncoders: Set<SnyggValueEncoder>,
    )

    data class PropertySet(
        val type: Type,
        val patternProperties: Map<Regex, Property>,
        val properties: Map<String, Property>,
        val meta: JsonSchemaMeta,
    ) {
        enum class Type {
            SINGLE_SET,
            MULTIPLE_SETS;
        }
    }

    data class Property(
        val encoders: Set<SnyggValueEncoder>,
        val inheritBehavior: InheritBehavior,
        val required: Boolean,
        val meta: JsonSchemaMeta,
    ) {
        fun inheritsImplicitly(): Boolean {
            return inheritBehavior == InheritBehavior.IMPLICITLY_OR_EXPLICITLY
        }
    }
}

data class JsonSchemaMeta(
    val title: String,
    val description: String,
)
