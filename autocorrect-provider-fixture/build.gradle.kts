import com.android.build.api.dsl.ApplicationExtension

/*
 * Copyright (C) 2026 The FlorisBoard Contributors
 * SPDX-License-Identifier: Apache-2.0
 * Modified in Better FlorisBoard: license header standardized.
 */

plugins {
    alias(libs.plugins.agp.application)
}

val projectTargetSdk: String by project

configure<ApplicationExtension> {
    namespace = "org.florisboard.autocorrect.fixture"

    defaultConfig {
        applicationId = "org.florisboard.autocorrect.fixture"
        targetSdk = projectTargetSdk.toInt()
    }
}

dependencies {
    implementation(projects.lib.autocorrectApi)
    implementation("org.jetbrains.kotlin:kotlin-stdlib:${libs.versions.kotlin.get()}")
    implementation(libs.kotlinx.coroutines)
}
