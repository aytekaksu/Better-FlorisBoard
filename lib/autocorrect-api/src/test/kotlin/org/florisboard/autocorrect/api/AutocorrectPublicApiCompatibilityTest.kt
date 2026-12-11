/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package org.florisboard.autocorrect.api

import java.io.File
import java.lang.reflect.Member
import java.lang.reflect.Modifier
import java.net.JarURLConnection
import java.util.jar.JarFile
import org.junit.Test

/**
 * A compact JVM ABI snapshot for provider-facing declarations.
 *
 * Kotlin's built-in ABI validator is not exposed by AGP 9's built-in Kotlin integration, so this
 * test compares stable JVM descriptors instead. Compiler-generated coroutine/lambda/accessor
 * classes and source-level `internal` helpers are intentionally excluded.
 */
class AutocorrectPublicApiCompatibilityTest {
    @Test
    fun providerFacingJvmApiMatchesTheCheckedInSignature() {
        val actual = discoverApiClasses()
            .joinToString("\n\n", transform = ::classSignature)
            .trimEnd()
        javaClass.assertApiSnapshot(
            name = "public-api-v5.txt",
            actual = actual,
            message = "The provider-facing JVM API changed. Preserve existing descriptors or deliberately " +
                "review and update the checked signature. The generated candidate is in the " +
                "module build reports.",
        )
    }

    private fun discoverApiClasses(): List<Class<*>> {
        val packagePath = API_PACKAGE.replace('.', '/')
        val protectionDomain = requireNotNull(
            AutocorrectPluginContract::class.java.protectionDomain,
        )
        val location = requireNotNull(protectionDomain.codeSource).location
        val fileNames = when (location.protocol) {
            "file" -> {
                val locationFile = File(location.toURI())
                when {
                    locationFile.isDirectory -> File(locationFile, packagePath).listFiles()
                        .orEmpty()
                        .filter(File::isFile)
                        .map(File::getName)
                    locationFile.extension == "jar" -> JarFile(locationFile).use { it.packageFileNames(packagePath) }
                    else -> emptyList()
                }
            }
            "jar" -> (location.openConnection() as JarURLConnection).jarFile.use {
                it.packageFileNames(packagePath)
            }
            else -> error("Unsupported API code-source URL: $location")
        }
        val classNames = fileNames.asSequence()
            .filter(::isApiClassFile)
            .map { "$API_PACKAGE.${it.removeSuffix(".class")}" }
            .toCollection(linkedSetOf())
        check(classNames.isNotEmpty()) {
            "Could not discover autocorrect API classes from $location"
        }
        return classNames
            .asSequence()
            .filterNot(EXCLUDED_FILE_FACADES::contains)
            .map { Class.forName(it, false, javaClass.classLoader) }
            .filter { Modifier.isPublic(it.modifiers) }
            .sortedBy(Class<*>::getName)
            .toList()
    }

    private fun JarFile.packageFileNames(packagePath: String) = entries().asSequence()
        .filterNot { it.isDirectory }
        .map { it.name }
        .filter { it.substringBeforeLast('/', "") == packagePath }
        .map { it.substringAfterLast('/') }
        .toList()

    private fun isApiClassFile(fileName: String): Boolean {
        if (!fileName.startsWith("Autocorrect") || !fileName.endsWith(".class")) return false
        val nestedName = fileName.substringAfter('$', missingDelimiterValue = "")
            .removeSuffix(".class")
        return '$' !in fileName || nestedName == "Companion"
    }

    private fun classSignature(type: Class<*>): String = buildString {
        append(signatureModifiers(type.modifiers))
        append(' ')
        append(
            when {
                type.isAnnotation -> "@interface"
                type.isEnum -> "enum"
                type.isInterface -> "interface"
                else -> "class"
            },
        )
        append(' ')
        appendLine(type.name)
        val superclass = type.superclass
        if (superclass != null && superclass != Any::class.java && !type.isEnum) {
            appendLine("  extends ${superclass.descriptorString()}")
        }
        type.interfaces
            .map(Class<*>::descriptorString)
            .sorted()
            .forEach { appendLine("  implements $it") }
        type.declaredFields
            .asSequence()
            .filter(::isApiMember)
            .filterNot { field ->
                field.name in INTERNAL_FIELDS[type.name].orEmpty()
            }
            .sortedWith(compareBy({ it.name }, { it.type.descriptorString() }))
            .forEach { field ->
                appendLine(
                    "  ${signatureModifiers(field.modifiers, includeStatic = true)} field " +
                        "${field.name}:${field.type.descriptorString()}",
                )
            }
        type.declaredConstructors
            .asSequence()
            .filter(::isApiMember)
            .filterNot { constructor ->
                constructor.parameterTypes.any {
                    it.name == "kotlin.jvm.internal.DefaultConstructorMarker"
                }
            }
            .sortedBy { it.parameterTypes.methodArgumentsDescriptor() }
            .forEach { constructor ->
                appendLine(
                    "  ${signatureModifiers(constructor.modifiers, includeStatic = true)} constructor" +
                        constructor.parameterTypes.methodArgumentsDescriptor() +
                        "V",
                )
            }
        type.declaredMethods
            .asSequence()
            .filter(::isApiMember)
            .filterNot { '$' in it.name }
            .filterNot { method ->
                method.name == "copy" ||
                    method.name == "equals" ||
                    method.name == "hashCode" ||
                    method.name == "toString" ||
                    method.name.matches(COMPONENT_METHOD)
            }
            .filterNot { method ->
                type.isEnum && method.name in ENUM_SUPPORT_METHODS
            }
            .filterNot { method ->
                method.name in INTERNAL_TOP_LEVEL_METHODS[type.name].orEmpty()
            }
            .sortedWith(
                compareBy(
                    { it.name },
                    { it.parameterTypes.methodArgumentsDescriptor() },
                    { it.returnType.descriptorString() },
                ),
            )
            .forEach { method ->
                appendLine(
                    "  ${signatureModifiers(method.modifiers, includeStatic = true)} method ${method.name}" +
                        method.parameterTypes.methodArgumentsDescriptor() +
                        method.returnType.descriptorString(),
                )
            }
    }.trimEnd()

    private fun isApiMember(member: Member): Boolean {
        val accessible = Modifier.isPublic(member.modifiers) || Modifier.isProtected(member.modifiers)
        return accessible && !member.isSynthetic
    }

    private fun signatureModifiers(modifiers: Int, includeStatic: Boolean = false) = buildList {
        if (Modifier.isPublic(modifiers)) add("public")
        if (Modifier.isProtected(modifiers)) add("protected")
        if (includeStatic && Modifier.isStatic(modifiers)) add("static")
        if (Modifier.isAbstract(modifiers)) add("abstract")
        if (Modifier.isFinal(modifiers)) add("final")
    }.joinToString(" ")

    private fun Array<Class<*>>.methodArgumentsDescriptor() =
        joinToString(prefix = "(", postfix = ")", transform = Class<*>::descriptorString)

    companion object {
        private const val API_PACKAGE = "org.florisboard.autocorrect.api"
        private val COMPONENT_METHOD = Regex("component\\d+")
        private val ENUM_SUPPORT_METHODS = setOf("getEntries", "valueOf", "values")

        private val EXCLUDED_FILE_FACADES = setOf(
            "$API_PACKAGE.AutocorrectInputTraceKt",
            "$API_PACKAGE.AutocorrectPluginServiceKt",
        )

        private val INTERNAL_TOP_LEVEL_METHODS = mapOf(
            "$API_PACKAGE.AutocorrectPluginContractKt" to setOf(
                "cancellationRequestIdFromBundle",
                "finalRequestFromFinishSessionBundle",
                "suggestionResultToBundle",
                "takeWireChars",
            ),
            "$API_PACKAGE.AutocorrectPluginUiKt" to setOf(
                "pluginUiDocument",
                "pluginUiItemId",
                "pluginUiLanguageTags",
                "pluginUiRequestId",
                "pluginUiResultBundle",
                "pluginUiValue",
            ),
        )

        private val INTERNAL_FIELDS = mapOf(
            "$API_PACKAGE.AutocorrectEditorFlags" to setOf("ALL"),
        )
    }
}
