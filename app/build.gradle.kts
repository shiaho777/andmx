plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.hilt)
}

val appAbi = providers.gradleProperty("testAbi").getOrElse("arm64-v8a")
require(appAbi in setOf("arm64-v8a", "x86_64"))
val runtimeSource = rootProject.layout.projectDirectory.dir("linux-runtime")
val githubRelease = providers.gradleProperty("andmxGithubRelease").orNull == "true"
val versionsFile = rootProject.layout.projectDirectory.file("release/versions.properties")
val versionEntry = providers.fileContents(versionsFile).asText.get().trim().lineSequence().last()
val appVersionName = versionEntry.substringBefore('=')
val appVersionCode = versionEntry.substringAfter('=').toInt()
val requestedName = providers.gradleProperty("andmxVersionName").orNull
val requestedCode = providers.gradleProperty("andmxVersionCode").orNull
require(appVersionCode > 1 && Regex("""[0-9]+\.[0-9]+\.[0-9]+(?:-preview\.[0-9]+)?""").matches(appVersionName))
require(requestedName == null && requestedCode == null ||
    requestedName == appVersionName && requestedCode == appVersionCode.toString()) {
    "Version arguments must match release/versions.properties ($appVersionName, $appVersionCode)"
}
require(!githubRelease || appAbi == "arm64-v8a") { "GitHub releases require arm64-v8a" }

ksp { arg("room.schemaLocation", "$projectDir/schemas") }

kotlin { compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }

android {
    namespace = "com.andmx"
    compileSdk = 36
    ndkVersion = "27.0.12077973"

    defaultConfig {
        applicationId = "com.andmx"
        minSdk = 26
        targetSdk = 34
        versionCode = appVersionCode
        versionName = appVersionName
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("boolean", "GITHUB_RELEASE", githubRelease.toString())
        buildConfigField("boolean", "GITHUB_PREVIEW", (githubRelease && "-preview." in appVersionName).toString())
        vectorDrawables { useSupportLibrary = true }
        ndk {
            abiFilters += appAbi
        }
        externalNativeBuild {
            cmake {
                arguments += listOf("-DANDROID_STL=c++_static", "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON")
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    sourceSets.named("test") { resources.srcDir("schemas") }
    sourceSets.named("main") {
        java.srcDir(runtimeSource.dir("src"))
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    // 单元测试中 android.util.Log 等 Android 框架调用返回默认值而非抛异常。
    // AgentEngine.streamWithRetry 等生产代码使用 Log.i/e，本地 JVM 测试需要此配置。
    testOptions {
        unitTests {
            isReturnDefaultValues = true
            isIncludeAndroidResources = true
        }
    }

    compileOptions {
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
            excludes += "/META-INF/versions/*/OSGI-INF/MANIFEST.MF"
        }
        jniLibs {
            useLegacyPackaging = true
        }
    }
}

abstract class PrepareLinuxRuntime : Exec() {
    @get:OutputDirectory
    abstract val runtimeAssets: DirectoryProperty

    @get:OutputDirectory
    abstract val runtimeLibraries: DirectoryProperty
}

if (appAbi == "arm64-v8a") {
    val prepareLinuxRuntime = tasks.register<PrepareLinuxRuntime>("prepareLinuxRuntime") {
        inputs.dir(runtimeSource.dir("tools"))
        inputs.dir(runtimeSource.dir("native"))
        workingDir(rootProject.projectDir)
        val localPython = rootProject.file(".venv/bin/python")
        val python = providers.gradleProperty("andmxRuntimePython")
            .orElse(providers.environmentVariable("ANDMX_RUNTIME_PYTHON"))
            .getOrElse(if (localPython.canExecute()) localPython.absolutePath else "python3")
        val script = runtimeSource.file("tools/prepare.py").asFile
        doFirst {
            commandLine(python, script, "--assets", runtimeAssets.get().asFile, "--jni", runtimeLibraries.get().asFile)
        }
    }
    androidComponents.onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(prepareLinuxRuntime, PrepareLinuxRuntime::runtimeAssets)
        variant.sources.jniLibs?.addGeneratedSourceDirectory(prepareLinuxRuntime, PrepareLinuxRuntime::runtimeLibraries)
    }
}

dependencies {
    implementation(project(":core:model"))
    implementation(project(":core:llm"))
    implementation(project(":core:diff"))
    implementation(project(":core:agent"))

    implementation("org.tomlj:tomlj:1.1.1")
    implementation("com.github.mwiede:jsch:2.28.9")
    implementation("org.bouncycastle:bcprov-jdk18on:1.86")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.startup.runtime)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.splashscreen)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.ui.tooling.preview)
    implementation(libs.androidx.material3)
    implementation(libs.mochi.compose)
    implementation(libs.mochi.m3)
    implementation(libs.mochi.material3)
    implementation(libs.kotlinx.collections.immutable)
    implementation(libs.androidx.material.icons.extended)
    debugImplementation(libs.androidx.ui.tooling)

    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.kotlinx.coroutines.android)

    implementation(libs.hilt.android)
    implementation(libs.hilt.navigation.compose)
    ksp(libs.hilt.compiler)

    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    testImplementation(libs.junit)
    testImplementation(libs.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.androidx.test.junit)
    testImplementation(libs.room.testing)

    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.mockwebserver)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(platform(libs.androidx.compose.bom))
    androidTestImplementation(libs.androidx.ui.test.junit4)
    debugImplementation(libs.androidx.ui.test.manifest)
}

val robolectricSdks = listOf("14-robolectric-10818077-i7", "15-robolectric-12650502-i7").map { version ->
    configurations.detachedConfiguration(
        dependencies.create("org.robolectric:android-all-instrumented:$version")
    ).apply { isTransitive = false }
}
val robolectricDir = layout.buildDirectory.dir("robolectric")
val prepareRobolectricSdks by tasks.registering(Sync::class) {
    from(robolectricSdks)
    into(robolectricDir)
}

tasks.withType<Test>().configureEach {
    javaLauncher.set(javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) })
    inputs.files(prepareRobolectricSdks).withPathSensitivity(PathSensitivity.RELATIVE)
    systemProperty("robolectric.dependency.dir", robolectricDir.get().asFile.absolutePath)
}

val checkRuntimeDependencies by tasks.registering {
    val sources = fileTree("src/main/java/com/andmx") {
        include("agent/**/*.kt", "data/**/*.kt", "exec/**/*.kt", "llm/**/*.kt", "workspace/**/*.kt", "mcp/**/*.kt",
            "automation/**/*.kt", "collaboration/AgentBoard.kt", "AndmxApp.kt")
    }
    inputs.files(sources)
    doLast {
        val uiReference = Regex("""\bcom\.andmx\.ui2?\.""")
        val violations = sources.files.flatMap { file ->
            file.readLines().mapIndexedNotNull { index, line ->
                if (uiReference.containsMatchIn(line.substringBefore("//"))) "${file.name}:${index + 1}" else null
            }
        }
        check(violations.isEmpty()) { "Runtime depends on UI at ${violations.sorted().joinToString()}" }
    }
}

tasks.named("preBuild") { dependsOn(checkRuntimeDependencies) }

tasks.register<JavaExec>("liveAgentEval") {
    dependsOn("compileDebugUnitTestKotlin")
    classpath(files(provider { tasks.named<Test>("testDebugUnitTest").get().classpath }))
    mainClass.set("com.andmx.agent.LiveAgentEval")
    if (providers.environmentVariable("ANDMX_EVAL_INTERACTIVE").orNull == "1") standardInput = System.`in`
    workingDir(rootProject.projectDir)
    maxHeapSize = "192m"
}
