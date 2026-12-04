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

  // iPhone targets are opt-in (needs Xcode and the Kotlin/Native toolchain, which is a large download):
  //   ./gradlew :shared:linkDebugFrameworkIosSimulatorArm64 -Ppulsemesh.ios=true
  if (providers.gradleProperty("pulsemesh.ios").orNull == "true") {
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
      target.binaries.framework {
        baseName = "PulseMeshShared"
        isStatic = true
      }
    }
  }

  sourceSets {
    commonMain.dependencies {
      implementation(libs.kotlinx.coroutines.core)
    }
    commonTest.dependencies {
      implementation(kotlin("test"))
    }
  }
}
