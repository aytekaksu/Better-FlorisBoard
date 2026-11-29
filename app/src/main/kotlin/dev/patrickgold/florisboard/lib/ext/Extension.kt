/*
 * Copyright (C) 2021-2025 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

package dev.patrickgold.florisboard.lib.ext

import android.net.Uri
import dev.patrickgold.florisboard.BuildConfig
import dev.patrickgold.florisboard.lib.io.FlorisRef
import kotlinx.serialization.Polymorphic
import kotlinx.serialization.Serializable
import kotlinx.serialization.Transient

/** A parsed extension and, when known, its original package. */
@Polymorphic
@Serializable
abstract class Extension {
    @Transient var sourceRef: FlorisRef? = null
    @Transient internal var sourceArchiveFingerprint: InstalledExtensionArchiveFingerprint? = null

    abstract val meta: ExtensionMeta
    abstract val dependencies: List<String>?

    abstract fun serialType(): String

    abstract fun components(): List<ExtensionComponent>

    // Serialization generates Extension.serializer() here, so this companion must stay visible.
    companion object
}

/**
 * Generates an update url for [Extension] lists.
 *
 * @param version the version of the api path
 * @param host the host for the addons store
 * @return the Url
 */
internal fun List<Extension>.generateUpdateUrl(
    host: String = BuildConfig.FLADDONS_STORE_URL,
): String {
    return Uri.Builder().run {
        scheme("https")
        authority(host)
        appendPath("check-updates")
        encodedFragment(
            buildString {
                append("data={")
                append(this@generateUpdateUrl.joinToString(",") { it.meta.getUpdateJsonPair() })
                append("}")
            }
        )
    }.build().toString()
}
