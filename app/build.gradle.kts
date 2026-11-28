import groovy.json.JsonSlurper

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

@Suppress("UNCHECKED_CAST")
val versionJson = JsonSlurper().parse(rootProject.file("version.json")) as Map<String, Any>
val appVersionCode = (versionJson["version_code"] as Number).toInt()
val appVersionName = versionJson["version_name"] as String
val t3codeCommit = versionJson["t3code_commit"] as String

android {
    namespace = "com.t3code"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.t3code"
        minSdk = 24
        // targetSdk 28 is required for execve() of relocated Termux ELF binaries inside files/usr/bin without proot.
        @Suppress("ExpiredTargetSdkVersion")
        targetSdk = 28
        versionCode = appVersionCode
        versionName = appVersionName

        ndk {
            abiFilters += "arm64-v8a"
        }

        buildConfigField("String", "T3CODE_COMMIT", "\"$t3codeCommit\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        debug {
            isMinifyEnabled = false
        }
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        buildConfig = true
        compose = true
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        unitTests.isReturnDefaultValues = true
    }

    packaging {
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

androidComponents {
    onVariants { variant ->
        val pkg = if (variant.buildType == "debug") "dev.t3code" else "com.t3code"
        require(pkg.length == 10) {
            "Invalid applicationId '$pkg' (${pkg.length} bytes): must be 10 bytes matching 'com.termux'."
        }
        variant.applicationId.set(pkg)
    }
}

val verifyPackageLength by tasks.registering {
    doLast {
        val ids = listOf(
            "release" to "com.t3code",
            "debug" to "dev.t3code",
        )
        for ((variant, pkg) in ids) {
            if (pkg.length != 10) {
                throw GradleException(
                    "Invalid applicationId '$pkg' (${pkg.length} bytes) for variant '$variant'. " +
                        "Termux byte-for-byte ELF relocation requires an exact 10-byte package ID matching 'com.termux'."
                )
            }
        }
    }
}

val stageAndroidAssets by tasks.registering(Sync::class) {
    into(layout.projectDirectory.dir("src/main/assets"))
    from(rootProject.layout.projectDirectory.dir("build/app_server")) {
        into("app_server")
    }
    from(rootProject.layout.projectDirectory.dir("build/assets")) {
        include("glibc-min-arm64.tar.xz")
    }
    from(rootProject.layout.projectDirectory.dir("overlay/web-mobile")) {
        include("mobile.css", "android_bridge.js")
        into("overlay/web-mobile")
    }
    // Preserve static assets committed directly in src/main/assets (e.g., cli_catalog.json).
    preserve {
        include("cli_catalog.json")
    }
}

tasks.named("preBuild") {
    dependsOn(verifyPackageLength)
    dependsOn(stageAndroidAssets)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.security.crypto)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.commons.compress)
    implementation(libs.tukaani.xz)
    implementation(libs.okhttp)

    testImplementation(libs.junit)
    testImplementation(libs.mockk)
    testImplementation(libs.robolectric)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
