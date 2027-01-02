
import app.cash.licensee.ViolationAction
import com.android.build.api.variant.impl.VariantOutputImpl
import java.util.Properties

plugins {
    alias(libs.plugins.self.application)
    alias(libs.plugins.self.compose)
    alias(libs.plugins.self.hilt)
    alias(libs.plugins.licensee)
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.parcelize)
    alias(libs.plugins.kotlin.serialization)
}

val baseAppName = "WebUI X"
val mmrlBaseApplicationId = "com.dergoogler.mmrl"
val basePackageName = "$mmrlBaseApplicationId.wx"

fun configuredValue(name: String): Provider<String> {
    return providers.environmentVariable(name)
        .orElse(
            providers.provider {
                val file = rootProject.file("local.properties")

                if (!file.isFile) {
                    null
                } else {
                    file.inputStream().use { stream ->
                        Properties()
                            .apply { load(stream) }
                            .getProperty(name)
                    }
                }
            }
        )
        .orElse(providers.gradleProperty(name))
}

android {
    namespace = basePackageName
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }


    defaultConfig {
        applicationId = namespace
        versionName = "v$commitCount"
        versionCode = commitCount
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            isShrinkResources = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            signingConfig = signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    val releaseSigning = if (project.hasReleaseKeyStore) {
        signingConfigs.create("release") {
            storeFile = project.releaseKeyStore
            storePassword = project.releaseKeyStorePassword
            keyAlias = project.releaseKeyAlias
            keyPassword = project.releaseKeyPassword
            enableV2Signing = true
            enableV3Signing = true
        }
    } else {
        signingConfigs.getByName("debug")
    }

    flavorDimensions += listOf("distribution")

    productFlavors {
        create("official") {
            dimension = "distribution"
            applicationId = basePackageName
            resValue("string", "app_name", baseAppName)
            buildConfigField("Boolean", "IS_SPOOFED_BUILD", "false")
        }

        create("spoofed") {
            dimension = "distribution"
            applicationId = generateRandomPackageName()
            resValue("string", "app_name", generateRandomName())
            buildConfigField("Boolean", "IS_SPOOFED_BUILD", "true")
        }
    }

    buildTypes {
        release {
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            resValue("string", "app_name", baseAppName)
            buildConfigField("Boolean", "IS_DEV_VERSION", "false")
            buildConfigField("Boolean", "IS_GOOGLE_PLAY_BUILD", "false")
            isDebuggable = false
            isJniDebuggable = false
            renderscriptOptimLevel = 3
            multiDexEnabled = true
            isMinifyEnabled = true
            isShrinkResources = true
            versionNameSuffix = "-release"
            manifestPlaceholders["webuiPermissionId"] = mmrlBaseApplicationId
        }

        create("playstore") {
            initWith(buildTypes.getByName("release"))
            buildConfigField("Boolean", "IS_GOOGLE_PLAY_BUILD", "true")
            matchingFallbacks += listOf("debug", "release")
            versionNameSuffix = "-playstore"
        }

        create("beta") {
            initWith(buildTypes.getByName("release"))
            matchingFallbacks += listOf("debug", "release")
            versionNameSuffix = "-beta"
        }

        debug {
            resValue("string", "app_name", "$baseAppName Debug")
            buildConfigField("Boolean", "IS_DEV_VERSION", "true")
            buildConfigField("Boolean", "IS_GOOGLE_PLAY_BUILD", "false")
            applicationIdSuffix = ".debug"
            isJniDebuggable = true
            isDebuggable = true
            renderscriptOptimLevel = 0
            isMinifyEnabled = false
            multiDexEnabled = true
            versionNameSuffix = "-debug"
            manifestPlaceholders["webuiPermissionId"] = "$mmrlBaseApplicationId.debug"
        }

        all {
            signingConfig = releaseSigning
            buildConfigField("String", "COMPILE_SDK", "\"$COMPILE_SDK\"")
            buildConfigField("String", "BUILD_TOOLS_VERSION", "\"${BUILD_TOOLS_VERSION}\"")
            buildConfigField("String", "MIN_SDK", "\"$MIN_SDK\"")
            buildConfigField("String", "LATEST_COMMIT_ID", "\"${commitId}\"")
            buildConfigField("String", "LATEST_BRANCH", "\"${branchName}\"")
            buildConfigField("String", "ORIGIN", "\"${originUrl}\"")
            buildConfigField("String", "WINDOWS_BUILD_ID", "\"${configuredValue("WINDOWS_BUILD_ID").get()}\"")
            buildConfigField("String", "WINDOWS_PUBLISHER_ID", "\"${configuredValue("WINDOWS_PUBLISHER_ID").get()}\"")

            manifestPlaceholders["__packageName__"] = basePackageName
        }
    }

    buildFeatures {
        buildConfig = true
        resValues = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }

    packaging {
        resources {
            excludes += setOf(
                "META-INF/**",
                "okhttp3/**",
                //"kotlin/**",
                "org/**",
                "**.properties",
                "**.bin",
                "**/*.proto"
            )
            pickFirsts += listOf(
                "tables/**"
            )
        }
    }

    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }
}

licensee {
    bundleAndroidAsset.set(true)
    violationAction(ViolationAction.IGNORE)
}

androidComponents {
    onVariants { variant ->
        val variantName = variant.name

        // Use maybeCreate to dynamically generate the source set if it doesn't exist
        android.sourceSets.maybeCreate(variantName).apply {
            java.srcDirs(
                "build/generated/ksp/$variantName/java",
                "build/generated/ksp/$variantName/kotlin"
            )
        }

        // Your existing APK renaming logic
        val distributionFlavor = variant.productFlavors
            .firstOrNull { it.first == "distribution" }
            ?.second

        variant.outputs.filterIsInstance<VariantOutputImpl>().forEach { output ->
            output.outputFileName.set(
                output.versionName.map { vName ->
                    "WebUI-X-$vName-$distributionFlavor.apk"
                }
            )
        }
    }
}

dependencies {
    implementation(projects.jna)
    implementation(libs.mmrl.ext)
    implementation(libs.mmrl.ui)
    implementation(libs.mmrl.platform)
    implementation(libs.mmrl.datastore)
    implementation(projects.datastore)
    implementation(libs.mmrl.compat)
    compileOnly(libs.mmrl.hiddenApi)

    implementation(libs.libsu.core)
    implementation(libs.libsu.service)
    implementation(libs.libsu.io)

    implementation(libs.androidx.lifecycle.process)
    implementation(libs.hiddenApiBypass)
    implementation(libs.kotlin.parcelize.runtime)

    implementation(libs.semver)
    implementation(libs.coil.compose)
    implementation(libs.coil.svg)

    implementation(libs.rikka.refine.runtime)
    implementation(libs.rikka.shizuku.api)
    implementation(libs.rikka.shizuku.provider)

    implementation(libs.apache.commons.compress)

    implementation(libs.androidx.runtime.android)
    implementation(libs.androidx.annotation)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.compose.ui.util)
    implementation(libs.androidx.compose.material3.windowSizeClass)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.datastore.core)
    implementation(libs.androidx.documentfile)
    implementation(libs.androidx.webkit)
    implementation(libs.androidx.hilt.navigation.compose)
    implementation(libs.androidx.lifecycle.livedata.ktx)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.service)
    implementation(libs.androidx.lifecycle.viewModel.compose)
    implementation(libs.androidx.compose.runtime)
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.foundation)
    implementation(libs.androidx.navigation.runtime.ktx)
    implementation(libs.androidx.swiperefreshlayout)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.serialization.protobuf)
    implementation(libs.kotlinx.datetime)
    implementation(libs.kotlin.reflect)
    implementation(libs.protobuf.kotlin.lite)
    implementation(libs.multiplatform.markdown.renderer.m3)
    implementation(libs.multiplatform.markdown.renderer.android)
    implementation(libs.multiplatform.markdown.renderer.coil3)
    implementation(libs.androidx.multidex)
    implementation(libs.dev.rikka.rikkax.parcelablelist)
    implementation(libs.lib.zoomable)
    implementation(libs.process.phoenix)
    // implementation(libs.androidx.adaptive)
    // implementation(libs.androidx.adaptive.android)
    // implementation(libs.androidx.adaptive.layout)
    // implementation(libs.androidx.adaptive.navigation)
    implementation(libs.kotlinx.html.jvm)

    implementation(libs.square.retrofit)
    implementation(libs.square.retrofit.moshi)
    implementation(libs.square.retrofit.kotlinxSerialization)
    implementation(libs.square.okhttp)
    implementation(libs.square.okhttp.dnsoverhttps)
    implementation(libs.square.logging.interceptor)
    implementation(libs.square.moshi)
    ksp(libs.square.moshi.kotlin)

    implementation(libs.sora.editor)
    implementation(libs.sora.editor.language.textmate)

    implementation(libs.composedestinations.core)
    ksp(libs.composedestinations.ksp)

    implementation(libs.mmrlx.ui)
    implementation(libs.mmrlx.utilities)
    implementation(libs.mmrlx.webui.core)
    implementation(libs.mmrlx.webui.overlay)
    implementation(libs.mmrlx.webui.dex)
    implementation(libs.mmrlx.bundle)
    implementation(libs.mmrlx.nio)
    implementation(libs.snp.analytics)

    implementation("com.github.MMRLApp.RootThread:thread:0.0.3")
    implementation("org.jsoup:jsoup:1.18.3")
}
