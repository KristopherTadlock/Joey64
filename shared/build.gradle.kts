import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The shared module (docs/linux-port-design.md sections 4.2 and 4.7): the UI and
// feature logic both platforms run, in jvmCommonMain (both targets are JVM
// bytecode; commonMain is platform-agnostic Kotlin and stays thin: seam
// interfaces and pure models). Android is the shipped target; jvm() is
// compile-only in PR 1, so shared-code purity is checked now instead of
// surfacing as churn in the Linux port. Nothing from the JVM target ships.
//
// Compose Multiplatform is pinned to 1.8.2 because that is the line whose
// Android artifacts are Jetpack Compose 1.8.2 / Material3 1.3.2, exactly what
// the app's BOM 2025.06.00 already resolves: adding this module must not move
// the Android Compose runtime. Newer CMP lines drag a newer Jetpack Compose
// onto Android, which would be a behaviour change hiding in a refactor.
plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

// Compose resources are generated from the Android res/values* files, the one
// source of truth translators edit, into the JVM target only: Android keeps
// reading its own resources and no generated copy is packaged in the APK.
val generateComposeResources by tasks.registering(Exec::class) {
    val resDir = layout.projectDirectory.dir("../app/src/main/res")
    val outDir = layout.buildDirectory.dir("generated/joeyComposeResources")
    inputs.dir(resDir)
    inputs.file(layout.projectDirectory.file("../devtools/gen-compose-resources.py"))
    outputs.dir(outDir)
    // python3 on Linux/macOS, python/py on the maintainer's Windows setup.
    val python = listOf("python3", "python", "py").firstOrNull { name ->
        System.getenv("PATH").orEmpty().split(File.pathSeparator)
            .any { dir -> File(dir, name).canExecute() || File(dir, "$name.exe").canExecute() }
    } ?: "python3"
    doFirst { outDir.get().asFile.deleteRecursively() }
    commandLine(
        python,
        layout.projectDirectory.file("../devtools/gen-compose-resources.py").asFile.absolutePath,
        resDir.asFile.absolutePath,
        outDir.get().asFile.absolutePath,
    )
}

compose.resources {
    publicResClass = true
    packageOfResClass = "com.joeysretro.joey64.shared.generated.resources"
    generateResClass = always
    customDirectory("jvmMain", layout.buildDirectory.dir("generated/joeyComposeResources"))
}


kotlin {
    androidTarget {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }
    jvm {
        compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
    }

    // Manual dependsOn edges cancel the default hierarchy template; reapply it.
    applyDefaultHierarchyTemplate()

    sourceSets {
        commonMain.dependencies {
            // Compile-only: the generated Res class references these types,
            // but the resources runtime must not ship in the Android APK
            // (it brings a manifest ContentProvider). jvmMain adds the real
            // dependency, where the generated resources actually live.
            compileOnly(compose.components.resources)
            implementation(libs.datastore.preferences.core)
            implementation(libs.kotlinx.coroutines.core)
        }

        // The bulk of the shared code: File and org.json are JVM APIs,
        // so it cannot live in commonMain. org.json is compile-only here: on
        // Android the framework copy must stay the one that runs (a bundled
        // copy would shadow it), and the JVM target adds the real jar itself.
        val jvmCommonMain by creating {
            dependsOn(commonMain.get())
            dependencies {
                api(compose.runtime)
                api(compose.ui)
                api(compose.foundation)
                api(compose.material3)
                implementation(libs.commons.compress)
                implementation(libs.xz)
                compileOnly(libs.org.json)
            }
        }

        androidMain {
            dependsOn(jvmCommonMain)
            dependencies {
                implementation(libs.datastore.preferences)
                implementation(libs.activity.compose)
                implementation(libs.lifecycle.runtime.compose)
                implementation(libs.core.ktx)
                implementation(libs.documentfile)
            }
        }

        jvmMain {
            dependsOn(jvmCommonMain)
            dependencies {
                implementation(libs.org.json)
                // Only the JVM target carries generated Compose resources in
                // PR 1; Android reads its own res/values and must not gain
                // the resources runtime in the APK.
                implementation(compose.components.resources)
            }
        }

        commonTest.dependencies {
            implementation(kotlin("test"))
        }
        jvmTest.dependencies {
            implementation(kotlin("test-junit"))
            implementation(libs.org.json)
        }
        androidUnitTest.dependencies {
            implementation(libs.junit)
            implementation(libs.org.json)
        }
    }
}

android {
    namespace = "com.joeysretro.joey64.shared"
    compileSdk = 36

    defaultConfig {
        // Pinned so lint/NewApi catches desktop-JVM APIs absent on the oldest
        // Android Joey64 runs on; jvmTest cannot see that difference.
        minSdk = 29
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures { compose = true }
    lint { disable += "MissingTranslation" }
}

tasks.matching { it.name.contains("ResourceAccessors") || it.name.contains("XmlValueResources") || it.name == "compileKotlinJvm" || it.name == "jvmProcessResources" }
    .configureEach { dependsOn(generateComposeResources) }
