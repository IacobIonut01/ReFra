import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.kotlin.compose.compiler)
    alias(libs.plugins.kotlinSerialization)
}

kotlin {
    android {
        namespace = "com.dot.gallery.feature.vault"
        compileSdk {
            version = release(37) { minorApiLevel = 2 }
        }
        minSdk = 29
        compilerOptions {
            jvmTarget.set(JvmTarget.JVM_17)
        }
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
    }

    sourceSets {
        commonMain.dependencies {
            implementation(project(":app:core:ui"))
            implementation(project(":app:core:domain"))
            implementation(project(":app:core:data"))
            implementation(libs.cmp.runtime)
            implementation(libs.cmp.foundation)
            implementation(libs.cmp.material3)
            implementation(libs.cmp.ui)
            implementation(libs.cmp.components.resources)
            implementation(libs.cmp.material.icons.extended)
            implementation(libs.cmp.ui.backhandler)
            implementation(libs.compose.lifecycle.runtime)
            // NavBackStackEntry supertypes (ViewModelStoreOwner) — the CMP nav
            // fork references androidx.lifecycle, which ships wasmJs natively.
            implementation(libs.androidx.lifecycle.viewmodel)
            implementation(libs.javax.inject)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.haze)
            implementation(libs.haze.blur)
            // CMP navigation fork: androidx.navigation ships no wasmJs variant.
            // Its own transitive org.jetbrains.androidx.lifecycle/savedstate forks
            // would duplicate androidx.lifecycle/savedstate wasmJs klibs on the
            // classpath, so they are excluded — androidx publishes those natively.
            (implementation(
                "org.jetbrains.androidx.navigation:navigation-compose:${libs.versions.cmpNavigation.get()}"
            ) as org.gradle.api.artifacts.ExternalModuleDependency).apply {
                exclude(group = "org.jetbrains.androidx.lifecycle")
                exclude(group = "org.jetbrains.androidx.savedstate")
            }
        }
        androidMain.dependencies {
            implementation(libs.androidx.biometric)
            implementation(libs.androidx.core.ktx)
            implementation(libs.datastore.prefs)
        }
    }
}

compose.resources {
    packageOfResClass = "com.dot.gallery.feature.vault.generated.resources"
}

// `variant.sources.assets` is null under com.android.kotlin.multiplatform.library, so CMP
// registers copyAndroidMainComposeResourcesToAndroidAssets without an output dir and
// composeResources never reach the APK. Package them onto the androidMain classpath
// ourselves -- the resource reader falls back to classLoader.getResourceAsStream for
// anything not in assets.
val packageAndroidComposeResources by tasks.registering(Copy::class) {
    dependsOn(
        "prepareComposeResourcesTaskForCommonMain",
        "prepareComposeResourcesTaskForAndroidMain"
    )
    from(layout.buildDirectory.dir("generated/compose/resourceGenerator/preparedResources/commonMain/composeResources"))
    from(layout.buildDirectory.dir("generated/compose/resourceGenerator/preparedResources/androidMain/composeResources"))
    into(layout.buildDirectory.dir("generated/composeResAssets/composeResources/com.dot.gallery.feature.vault.generated.resources"))
}
kotlin.sourceSets.getByName("androidMain").resources.srcDir(
    // srcDir at the composeResAssets root (parent of the Copy destination) so resource
    // paths keep their composeResources/<package> prefix; the provider carries the dep
    packageAndroidComposeResources.map { it.destinationDir.parentFile.parentFile }
)
