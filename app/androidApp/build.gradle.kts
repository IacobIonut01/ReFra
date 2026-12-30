import com.android.build.api.variant.BuildConfigField
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.io.FileInputStream
import java.util.Properties

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.baselineProfilePlugin)
    alias(libs.plugins.kotlin.compose.compiler)
    alias(libs.plugins.kotlinSerialization)
    id("apk-versioning")
    id("manifest-config")
}

manifestConfig {
    if (isOffline) {
        stripPermissions.set(
            listOf(
                "android.permission.INTERNET",
                "android.permission.ACCESS_LOCAL_NETWORK",
                "android.permission.ACCESS_WIFI_STATE",
                "android.permission.ACCESS_NETWORK_STATE",
                "android.permission.CHANGE_WIFI_MULTICAST_STATE",
                "android.permission.ACCESS_COARSE_LOCATION",
                "android.permission.ACCESS_FINE_LOCATION"
            )
        )
    }
}

val abiVersionCodes = mapOf(
    "arm64-v8a" to 4,
    "armeabi-v7a" to 3,
    "x86_64" to 2,
    "x86" to 1,
    "universal" to 0
)
val pinnedNdkVersion = Properties().run {
    rootProject.file("gradle.properties").inputStream().use { load(it) }
    getProperty("refra.ndkVersion") ?: error("Missing refra.ndkVersion in gradle.properties")
}

apkVersioning {
    flavorVersionCodes.set(abiVersionCodes)
    versionCodeMultiplier.set(10)
    outputFileName.set("{appName}-{versionName}-{versionCode}{suffix}-{ml}-{abi}-{buildType}")
    variables.put("appName", "ReFra")
    val offlineSuffix = if (isOffline) "-offline" else ""
    variables.put("suffix", offlineSuffix)
}

val copySegmentModelsTask = tasks.register<Copy>("copySegmentModels") {
    from(file("../ml-models-pack/segment")) {
        include("mobile_sam_image_encoder.onnx")
        include("sam_mask_decoder_single.onnx")
    }
    into(layout.buildDirectory.dir("generated/assets/ml-models"))
}

val nativeDownloadCache = rootProject.file("build/native-downloads")
val nativeCommonScript = rootProject.file("scripts/native/native-common.sh")
val nativeStacks = listOf(
    Triple("Heif", "build-heif.sh", "heif"),
    Triple("Imgcodec", "build-imgcodec.sh", "imgcodec"),
    Triple("HeifEncode", "build-heif-encode.sh", "heifenc"),
    Triple("Libraw", "build-libraw.sh", "rawcodec"),
    Triple("Jp2", "build-jp2.sh", "jp2codec"),
    Triple("Zxing", "build-zxing.sh", "zxingcpp"),
    Triple("Jxl", "build-jxl.sh", "jxlcodec")
)
val nativeAbiTaskSuffixes = mapOf(
    "arm64-v8a" to "Arm64V8a",
    "armeabi-v7a" to "ArmeabiV7a",
    "x86_64" to "X8664",
    "x86" to "X86"
)
val nativeSourceOverrides = listOf(
    "NATIVE_SOURCES_DIR",
    "LIBDE265_SOURCE_DIR",
    "LIBHEIF_SOURCE_DIR",
    "ZLIB_SOURCE_DIR",
    "LIBPNG_SOURCE_DIR",
    "LIBJPEG_TURBO_SOURCE_DIR",
    "X265_SOURCE_DIR",
    "AOM_SOURCE_DIR",
    "LIBRAW_SOURCE_DIR",
    "LIBTIFF_SOURCE_DIR",
    "JP2FORANDROID_SOURCE_DIR",
    "ZXING_CPP_SOURCE_DIR",
    "LIBJXL_SOURCE_DIR",
    "LIBJXL_BROTLI_SOURCE_DIR",
    "LIBJXL_HIGHWAY_SOURCE_DIR",
    "LIBJXL_SKCMS_SOURCE_DIR"
)
// On Windows a bare "bash" resolves to C:\Windows\System32\bash.exe (the WSL launcher),
// which cannot open a script at a Windows path. Prefer a real POSIX shell, and let
// REFRA_BASH override the pick.
val nativeBashExecutable: String = run {
    System.getenv("REFRA_BASH")?.takeIf { it.isNotBlank() }?.let { return@run it }
    if (!System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) return@run "bash"
    listOf(
        "C:/Program Files/Git/bin/bash.exe",
        "C:/Program Files/Git/usr/bin/bash.exe",
        "C:/cygwin64/bin/bash.exe",
        "C:/cygwin/bin/bash.exe",
        "C:/msys64/usr/bin/bash.exe"
    ).firstOrNull { File(it).isFile } ?: "bash"
}
val nativeTasksByAbi = nativeAbiTaskSuffixes.mapValues { (abi, suffix) ->
    nativeStacks.map { (stack, scriptName, outputName) ->
        val script = rootProject.file("scripts/native/$scriptName")
        tasks.register<Exec>("build${stack}Native$suffix") {
            group = "build"
            workingDir(rootProject.projectDir)
            // bash parses backslashes as escapes, so a Windows absolutePath (D:\...) loses
            // its separators and bash reports the script as missing. Forward slashes work
            // in every shell and on every platform.
            commandLine(nativeBashExecutable, script.invariantSeparatorsPath, abi)
            environment("NATIVE_OFFLINE", "0")
            environment("NATIVE_SOURCE_ARCHIVES_DIR", "")
            // The scripts are POSIX shell; backslashes in these paths make GNU sha256sum
            // escape its output, so hand them over with forward slashes on every platform.
            environment("NATIVE_DOWNLOAD_CACHE", nativeDownloadCache.invariantSeparatorsPath)
            environment("NATIVE_OUTPUT_BASE", file("src/main/cpp").invariantSeparatorsPath)
            // The scripts hand mktemp paths to native Windows CMake. Without a TMPDIR the Git
            // Bash a daemon inherits may default to /tmp, which CMake cannot resolve, so give
            // it the JVM's temp dir in drive-letter form.
            if (System.getProperty("os.name").startsWith("Windows", ignoreCase = true)) {
                environment("TMPDIR", File(System.getProperty("java.io.tmpdir")).invariantSeparatorsPath)
            }
            nativeSourceOverrides.forEach { environment(it, "") }
            inputs.file(script)
            inputs.file(nativeCommonScript)
            inputs.file(rootProject.file("gradle.properties"))
            rootProject.file("scripts/native/patches/$outputName").takeIf { it.isDirectory }?.let { inputs.dir(it) }
            inputs.property("ndkVersion", pinnedNdkVersion)
            inputs.property("nativeSourceMode", "download")
            outputs.dir(file("src/main/cpp/$outputName/$abi"))
        }
    }
}

tasks.configureEach {
    nativeTasksByAbi.forEach { (abi, nativeTasks) ->
        if (name.startsWith("configureCMake") && name.endsWith("[$abi]")) {
            nativeTasks.forEach { nativeTask ->
                dependsOn(nativeTask)
                inputs.files(nativeTask.map { it.outputs.files })
            }
        }
    }
}

tasks.configureEach {
    val mergesAssets = name.contains("merge", ignoreCase = true) &&
        name.contains("Assets", ignoreCase = true)
    // The WithML flavor registers the generated ml-models dir as an asset source
    // set. Lint model/report tasks read that directory too, so they must also
    // depend on copySegmentModels to avoid Gradle implicit-dependency failures.
    val readsMlAssets = name.contains("WithML", ignoreCase = true) &&
        name.contains("Lint", ignoreCase = true)
    if (mergesAssets || readsMlAssets) {
        dependsOn(copySegmentModelsTask)
        // Reassemble any split large models (e.g. model_q4.onnx_data) into the ml-models
        // asset dir before the APK asset merge reads it.
        dependsOn(":app:ml-models-pack:assembleModels")
    }
    // Guard: fail the build if an unmanaged asset exceeds GitHub's 100 MB limit.
    if (name.startsWith("assemble") || name.startsWith("bundle")) {
        dependsOn(":app:ml-models-pack:checkModelSizes")
    }
}

// Every build type is signed with the release key when its secrets are available. The
// fallbacks below only apply on machines that do not export them, so local builds keep
// working; CI exports the secrets and never takes the fallback path.
val releaseSigningAvailable = listOf(
    "SIGNING_STORE_PASSWORD",
    "SIGNING_KEY_ALIAS",
    "SIGNING_KEY_PASSWORD"
).all { !System.getenv(it).isNullOrBlank() }

android {
    // The app shell's namespace — the bulk `com.dot.gallery` namespace (and its
    // R class) lives in :app:commonApp, which owns the app's sources and res.
    namespace = "com.dot.gallery.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    // Native HEIC tiled decoder (libheif + libde265, built via CMake/NDK). Pinned to the latest
    // stable NDK r29 line and CMake 3.31.x. CMake 4.x is intentionally avoided because it drops
    // support for `cmake_minimum_required(VERSION < 3.5)`, which breaks libde265/libheif scripts.
    ndkVersion = pinnedNdkVersion

    defaultConfig {
        applicationId = "com.dot.gallery"
        minSdk = 29
        targetSdk = 37
        versionCode = 60101
        versionName = "6.0.1"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
        val offlinePrefix = if (isOffline) "-offline" else ""
        base.archivesName.set("ReFra-${versionName}-$versionCode$offlinePrefix")
        val cartoBasemapKey = if (includeMaps) {
            providers.environmentVariable("CARTO_BASEMAP_KEY").orNull
                ?.takeIf(String::isNotBlank)
                ?: committedCartoBasemapKey
        } else {
            ""
        }
        val escapedCartoBasemapKey = cartoBasemapKey
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
        buildConfigField("String", "CARTO_BASEMAP_KEY", "\"$escapedCartoBasemapKey\"")
        buildConfigField("String", "SOURCE_COMMIT", "\"\"")

        externalNativeBuild {
            cmake {
                // Only the tiny JNI is compiled here; libheif/libde265 are linked as prebuilt
                // static libs, so this stays fast.
                cppFlags += "-std=c++17"
                arguments += "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    lint.baseline = file("lint-baseline.xml")

    signingConfigs {
        create("release") {
            storeFile = file("release_key.jks")
            storePassword = System.getenv("SIGNING_STORE_PASSWORD")
            keyAlias = System.getenv("SIGNING_KEY_ALIAS")
            keyPassword = System.getenv("SIGNING_KEY_PASSWORD")
        }
    }

    buildTypes {
        getByName("debug") {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
            manifestPlaceholders["appProvider"] = "com.dot.gallery.debug.media_provider"
            buildConfigField("Boolean", "ALLOW_ALL_FILES_ACCESS", "$allowAllFilesAccess")
            buildConfigField("Boolean", "OFFLINE_MODE", "$isOffline")
            buildConfigField("Boolean", "MAPS_ENABLED", "$includeMaps")
            buildConfigField("Boolean", "IMMICH_ENABLED", "$includeImmich")
            buildConfigField("Boolean", "OWNCLOUD_ENABLED", "$includeOwncloud")
            buildConfigField("Boolean", "NEXTCLOUD_ENABLED", "$includeNextcloud")
            buildConfigField("Boolean", "WEBDAV_ENABLED", "$includeWebdav")
            buildConfigField("Boolean", "SMB_ENABLED", "$includeSmb")
            buildConfigField("Boolean", "NFS_ENABLED", "$includeNfs")
            buildConfigField(
                "String",
                "CONTENT_AUTHORITY",
                "\"com.dot.gallery.debug.media_provider\""
            )
            buildConfigField("Boolean", "ENABLE_INDEXING", "false")
            buildConfigField("Boolean", "ALLOW_INSECURE_TLS", "true")
            if (releaseSigningAvailable) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
        getByName("release") {
            manifestPlaceholders += mapOf(
                "appProvider" to "com.dot.gallery.media_provider"
            )
            isMinifyEnabled = true
            isShrinkResources = true
            setProguardFiles(
                listOf(
                    getDefaultProguardFile("proguard-android-optimize.txt"),
                    "proguard-rules.pro"
                )
            )
            signingConfig = signingConfigs.getByName("release")
            buildConfigField("Boolean", "ALLOW_ALL_FILES_ACCESS", "$allowAllFilesAccess")
            buildConfigField("Boolean", "OFFLINE_MODE", "$isOffline")
            buildConfigField("Boolean", "MAPS_ENABLED", "$includeMaps")
            buildConfigField("Boolean", "IMMICH_ENABLED", "$includeImmich")
            buildConfigField("Boolean", "OWNCLOUD_ENABLED", "$includeOwncloud")
            buildConfigField("Boolean", "NEXTCLOUD_ENABLED", "$includeNextcloud")
            buildConfigField("Boolean", "WEBDAV_ENABLED", "$includeWebdav")
            buildConfigField("Boolean", "SMB_ENABLED", "$includeSmb")
            buildConfigField("Boolean", "NFS_ENABLED", "$includeNfs")
            buildConfigField("String", "CONTENT_AUTHORITY", "\"com.dot.gallery.media_provider\"")
            buildConfigField("Boolean", "ENABLE_INDEXING", "true")
            buildConfigField("Boolean", "ALLOW_INSECURE_TLS", "true")
        }
        create("staging") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            isMinifyEnabled = false
            isShrinkResources = false
            applicationIdSuffix = ".staging"
            versionNameSuffix = "-staging"
            manifestPlaceholders["appProvider"] = "com.dot.staging.debug.media_provider"
            buildConfigField(
                "String",
                "CONTENT_AUTHORITY",
                "\"com.dot.staging.debug.media_provider\""
            )
            buildConfigField("Boolean", "ALLOW_ALL_FILES_ACCESS", "$allowAllFilesAccess")
            buildConfigField("Boolean", "ENABLE_INDEXING", "true")
            buildConfigField("Boolean", "OFFLINE_MODE", "$isOffline")
            buildConfigField("Boolean", "MAPS_ENABLED", "$includeMaps")
            buildConfigField("Boolean", "IMMICH_ENABLED", "$includeImmich")
            buildConfigField("Boolean", "OWNCLOUD_ENABLED", "$includeOwncloud")
            buildConfigField("Boolean", "NEXTCLOUD_ENABLED", "$includeNextcloud")
            buildConfigField("Boolean", "WEBDAV_ENABLED", "$includeWebdav")
            buildConfigField("Boolean", "SMB_ENABLED", "$includeSmb")
            buildConfigField("Boolean", "NFS_ENABLED", "$includeNfs")
            buildConfigField("Boolean", "ALLOW_INSECURE_TLS", "true")
            // Staging is a local-only variant (CI builds the Release build types), so it can
            // fall back to the auto-generated debug key when the release signing secrets are
            // not exported. Release/GPlay builds stay strict.
            if (!releaseSigningAvailable) {
                signingConfig = signingConfigs.getByName("debug")
            }
        }
        create("gplay") {
            initWith(getByName("release"))
            matchingFallbacks += "release"
            applicationIdSuffix = ".gplay"
            ndk.debugSymbolLevel = "FULL"
            manifestPlaceholders["appProvider"] = "com.dot.gallery.gplay.media_provider"
            buildConfigField("Boolean", "ALLOW_ALL_FILES_ACCESS", "false")
            buildConfigField("Boolean", "OFFLINE_MODE", "$isOffline")
            buildConfigField("Boolean", "MAPS_ENABLED", "$includeMaps")
            buildConfigField("Boolean", "IMMICH_ENABLED", "$includeImmich")
            buildConfigField("Boolean", "OWNCLOUD_ENABLED", "$includeOwncloud")
            buildConfigField("Boolean", "NEXTCLOUD_ENABLED", "$includeNextcloud")
            buildConfigField("Boolean", "WEBDAV_ENABLED", "$includeWebdav")
            buildConfigField("Boolean", "SMB_ENABLED", "$includeSmb")
            buildConfigField("Boolean", "NFS_ENABLED", "$includeNfs")
            buildConfigField("String", "CONTENT_AUTHORITY", "\"com.dot.gallery.gplay.media_provider\"")
            buildConfigField("Boolean", "ENABLE_INDEXING", "true")
            buildConfigField("Boolean", "ALLOW_INSECURE_TLS", "false")
        }
    }

    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }

    assetPacks += listOf(":app:ml-models-pack")

    dependenciesInfo {
        // Disables dependency metadata when building APKs.
        includeInApk = false
    }

    sourceSets {
        // For withML APK builds, include ML model assets directly
        // (asset packs are AAB-only, so for APK builds we inline them)
        val isBundleBuild = gradle.startParameter.taskNames.any {
            it.contains("bundle", ignoreCase = true)
        }
        if (!isBundleBuild) {
            maybeCreate("WithML").apply {
                assets.srcDirs(
                    "../ml-models-pack/src/main/assets",
                    "${layout.buildDirectory.get().asFile}/generated/assets/ml-models"
                )
            }
        }
        // Offline NoML drops the ONNX runtime's native library (see the jniLibs exclusion
        // below), so it also drops the provider that loads it at startup.
        if (isOffline) {
            maybeCreate("NoML").manifest.srcFile("src/offlineNoML/AndroidManifest.xml")
        }
    }

    flavorDimensions += listOf("abi", "ml")
    productFlavors {
        abiVersionCodes.forEach { (abi, _) ->
            create(abi) {
                dimension = "abi"
                if (abi == "universal") {
                    ndk.abiFilters.addAll(listOf("x86", "x86_64", "armeabi-v7a", "arm64-v8a"))
                } else {
                    ndk.abiFilters.add(abi)
                }
            }
        }
        create("WithML") {
            dimension = "ml"
            buildConfigField("Boolean", "ML_MODELS_BUNDLED", "true")
            buildConfigField("Boolean", "ML_RUNTIME_INCLUDED", "true")
        }
        create("NoML") {
            dimension = "ml"
            buildConfigField("Boolean", "ML_MODELS_BUNDLED", "false")
            // Offline NoML can neither download nor bundle models, so it ships without
            // the ONNX runtime (see the jniLibs exclusion below).
            buildConfigField("Boolean", "ML_RUNTIME_INCLUDED", "${!isOffline}")
        }
    }

}

composeCompiler {
    includeSourceInformation = true
    stabilityConfigurationFiles = listOf(
        rootProject.layout.projectDirectory.file("stability_config.conf")
    )
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
        freeCompilerArgs.add("-Xcontext-parameters")
    }
}

dependencies {
    coreLibraryDesugaring(libs.desugar.jdk.libs)
    implementation(project(":app:commonApp"))
    // Standalone photo editor host (GalleryEditorActivity).
    implementation(project(":editor:android"))
    implementation(project(":app:ml-models"))
    "baselineProfile"(project(mapOf("path" to ":app:baselineprofile")))

    // Entry-point code (GalleryApp / MainActivity) — everything else lives in
    // :app:commonApp, which api-exposes the feature/core/libs modules.
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.kotlin.inject.runtime)
    implementation(libs.compose.activity)
    implementation(libs.compose.ui)
    implementation(libs.compose.material3)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.startup.runtime)
    implementation(libs.datastore.prefs)
    implementation(libs.haze)
    implementation(libs.haze.blur)
    implementation(libs.haze.blur.materials)
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.sketch.compose)
    implementation(libs.sketch.animated.gif)
    implementation(libs.sketch.animated.heif)
    implementation(libs.sketch.animated.webp)
    implementation(libs.sketch.svg)
    implementation(libs.sketch.extensions.compose)
    implementation(libs.okhttp)
    runtimeOnly(libs.androidx.profileinstaller)
    // Tests live in :app:commonApp — src/androidHostTest (JVM unit tests) and
    // src/androidDeviceTest (hermetic instrumented tests). The androidTest set
    // here only keeps tests that must run against the real app process
    // (uiautomator E2E, manifest-attribute checks).
    androidTestImplementation(libs.androidx.test.ext.junit)
    androidTestImplementation(libs.androidx.uiautomator)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.compose.ui.test.junit4)
    debugImplementation(libs.compose.ui.test.manifest)
    debugImplementation(libs.compose.ui.tooling)
}

val isOffline: Boolean
    get() {
        val fl = rootProject.file("app.properties")
        return try {
            val properties = Properties()
            properties.load(FileInputStream(fl))
            properties.getProperty("OFFLINE", "false").toBoolean()
        } catch (_: Exception) {
            false
        }
    }

val includeMaps: Boolean
    get() = !isOffline

// The CARTO basemap key is a public client-side token: it ships inside the APK and is
// sent in tile URL queries. Keeping a copy in the repo (app.properties) makes the
// embedded key identical in every build environment, which F-Droid's reproducible
// build verification requires; the env var still wins when set (CI, local overrides).
val committedCartoBasemapKey: String
    get() {
        val fl = rootProject.file("app.properties")
        return try {
            val properties = Properties()
            properties.load(FileInputStream(fl))
            properties.getProperty("CARTO_BASEMAP_KEY", "").trim().removeSurrounding("\"")
        } catch (_: Exception) {
            ""
        }
    }

val allowAllFilesAccess: Boolean
    get() {
        val fl = rootProject.file("app.properties")

        return try {
            val properties = Properties()
            properties.load(FileInputStream(fl))
            properties.getProperty("ALL_FILES_ACCESS", "true").toBoolean()
        } catch (_: Exception) {
            true
        }
    }

val includeImmich: Boolean
    get() {
        if (isOffline) return false
        val fl = rootProject.file("app.properties")
        return try {
            val properties = Properties()
            properties.load(FileInputStream(fl))
            properties.getProperty("INCLUDE_IMMICH", "false").toBoolean()
        } catch (_: Exception) {
            false
        }
    }

val includeOwncloud: Boolean
    get() {
        if (isOffline) return false
        val fl = rootProject.file("app.properties")
        return try {
            val properties = Properties()
            properties.load(FileInputStream(fl))
            properties.getProperty("INCLUDE_OWNCLOUD", "false").toBoolean()
        } catch (_: Exception) {
            false
        }
    }

val includeNextcloud: Boolean
    get() {
        if (isOffline) return false
        val fl = rootProject.file("app.properties")
        return try {
            val properties = Properties()
            properties.load(FileInputStream(fl))
            properties.getProperty("INCLUDE_NEXTCLOUD", "false").toBoolean()
        } catch (_: Exception) {
            false
        }
    }

val includeWebdav: Boolean
    get() {
        if (isOffline) return false
        val fl = rootProject.file("app.properties")
        return try {
            val properties = Properties()
            properties.load(FileInputStream(fl))
            properties.getProperty("INCLUDE_WEBDAV", "false").toBoolean()
        } catch (_: Exception) {
            false
        }
    }

val includeSmb: Boolean
    get() {
        if (isOffline) return false
        val fl = rootProject.file("app.properties")
        return try {
            val properties = Properties()
            properties.load(FileInputStream(fl))
            properties.getProperty("INCLUDE_SMB", "false").toBoolean()
        } catch (_: Exception) {
            false
        }
    }

val includeNfs: Boolean
    get() {
        if (isOffline) return false
        val fl = rootProject.file("app.properties")
        return try {
            val properties = Properties()
            properties.load(FileInputStream(fl))
            properties.getProperty("INCLUDE_NFS", "false").toBoolean()
        } catch (_: Exception) {
            false
        }
    }
// CMP's androidMain `Font(path, assets)` reads only through the AssetManager, and
// KMP library variants expose no assets source dir -- library composeResources ride
// the classpath, which covers strings/images but never fonts. Merge every module's
// generated composeResAssets output into this application's real assets.
abstract class MergeComposeResAssetsTask : DefaultTask() {
    @get:InputFiles
    abstract val resourceDirs: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun run() {
        val dest = output.get().asFile
        resourceDirs.files.forEach { dir ->
            if (!dir.isDirectory) return@forEach
            // only fonts need the AssetManager path; strings/images resolve via classpath
            dir.walkTopDown()
                .filter { it.isFile && "/font/" in "/${it.relativeTo(dir).invariantSeparatorsPath}" }
                .forEach { it.copyTo(File(dest, it.relativeTo(dir).path), overwrite = true) }
        }
    }
}

val composeResourceModules = rootProject.subprojects.filter {
    file("${it.projectDir}/src/commonMain/composeResources").isDirectory ||
        file("${it.projectDir}/src/androidMain/composeResources").isDirectory
}
val mergeComposeResAssets by tasks.registering(MergeComposeResAssetsTask::class) {
    composeResourceModules.forEach { m ->
        dependsOn("${m.path}:packageAndroidComposeResources")
        resourceDirs.from(m.layout.buildDirectory.dir("generated/composeResAssets"))
    }
    output.set(layout.buildDirectory.dir("generated/composeResMergedAssets"))
}
androidComponents.onVariants { variant ->
    variant.sources.assets?.addGeneratedSourceDirectory(mergeComposeResAssets) { it.output }
    // libonnxruntime.so is 23-38 MB per ABI and only runs models, which an offline NoML
    // build can never obtain. The Java API classes stay so ML code still links; the app
    // gates every path that would load the native library on ML_RUNTIME_INCLUDED.
    if (isOffline && ("ml" to "NoML") in variant.productFlavors) {
        variant.packaging.jniLibs.excludes.addAll("**/libonnxruntime.so", "**/libonnxruntime4j_jni.so")
    }
}
// Store builds (release, gplay) record the commit they are built from, so the OCR pack list link opens
// the list of the bundled catalog. It is read from git, which GitHub Actions and F-Droid both build
// from, so the APKs stay reproducible; outside a git checkout the app links to `main`.
androidComponents.onVariants { variant ->
    if (variant.buildType !in setOf("release", "gplay")) return@onVariants
    val head = providers.exec {
        commandLine("git", "rev-parse", "HEAD")
        isIgnoreExitValue = true
    }.standardOutput.asText.map { BuildConfigField("String", "\"${it.trim().filter(Char::isLetterOrDigit)}\"", null) }
    variant.buildConfigFields?.put("SOURCE_COMMIT", head)
}
