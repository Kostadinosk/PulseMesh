// Copyright (c) 2026 Konstantinos Kourtis
// SPDX-License-Identifier: GPL-3.0-only

plugins {
  alias(libs.plugins.kotlin.multiplatform)
  alias(libs.plugins.android.kmp.library)
}

// Platform-neutral PulseMesh logic shared by Android today and other platforms later.
// Rules for this module: no android.*, no java.* in commonMain. iOS targets are added when an
// iOS app exists.
kotlin {
  androidLibrary {
    namespace = "com.kostadinosk.pulsemesh.shared"
    compileSdk = 36
    minSdk = 24
  }
  jvm()

  sourceSets {
    commonMain.dependencies {
      implementation(libs.kotlinx.coroutines.core)
    }
    commonTest.dependencies {
      implementation(kotlin("test"))
    }
  }
}
