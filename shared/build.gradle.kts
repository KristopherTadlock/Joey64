import org.gradle.api.file.DirectoryProperty
import org.gradle.api.tasks.OutputDirectory
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

/**
 * The Compose-resources generator as a task with a declared output
 * directory, so `generateComposeResources.flatMap { it.outputDirectory }`
 * is a provider that carries the task dependency to every consumer.
 * (A plain Exec task's outputs, reached through flatMap over a bare
 * layout directory, carry no dependency: from a clean build the CMP
 * resource tasks ran NO-SOURCE before the generator ever ran.)
 */
abstract class GenerateComposeResources : Exec() {
    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty
}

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
val generateComposeResources by tasks.registering(GenerateComposeResources::class) {
    val resDir = layout.projectDirectory.dir("../app/src/main/res")
    val outDir = layout.buildDirectory.dir("generated/joeyComposeResources")
    outputDirectory.set(outDir)
    inputs.dir(resDir)
    inputs.file(layout.projectDirectory.file("../devtools/gen-compose-resources.py"))
    // Python 3 generates the JVM Compose resources (and only those: the
    // task wiring below keeps it out of Android builds entirely). On
    // Windows the py launcher comes first and the Microsoft Store stub
    // (WindowsApps\python3.exe, which opens the Store) is never a
    // candidate; doFirst verifies the interpreter really is Python 3.
    val windows = System.getProperty("os.name").orEmpty().startsWith("Windows")
    val candidates = if (windows) listOf("py" to listOf("-3"), "python" to emptyList())
        else listOf("python3" to emptyList(), "python" to emptyList())
    val python = candidates.firstOrNull { (name, _) ->
        System.getenv("PATH").orEmpty().split(File.pathSeparator)
            .filter { it.isNotBlank() && "WindowsApps" !in it }
            .any { dir -> File(dir.trim('"'), name).canExecute() || File(dir.trim('"'), "$name.exe").canExecute() }
    } ?: candidates.first()
    doFirst {
        outDir.get().asFile.deleteRecursively()
        val version = try {
            val p = ProcessBuilder(listOf(python.first) + python.second + "--version")
                .redirectErrorStream(true).start()
            p.inputStream.bufferedReader().readText().trim().also { p.waitFor() }
        } catch (e: Exception) { "" }
        val major = Regex("Python (\\d+)").find(version)?.groupValues?.get(1)?.toIntOrNull()
        if (major == null || major < 3) throw GradleException(
            "Generating JVM Compose resources needs Python 3 (tried '${python.first}', got '$version'). " +
            "Install Python 3 or put it on PATH; Android builds do not need it.")
    }
    commandLine(
        listOf(python.first) + python.second + listOf(
        layout.projectDirectory.file("../devtools/gen-compose-resources.py").asFile.absolutePath,
        resDir.asFile.absolutePath,
        outDir.get().asFile.absolutePath,
    ))
}

compose.resources {
    publicResClass = false
    packageOfResClass = "com.joeysretro.joey64.shared.generated.resources"
    generateResClass = always
    // The generator task's own output provider, not a bare directory:
    // every consumer CMP wires (convertXmlValueResourcesForJvmMain,
    // copyNonXmlValueResourcesForJvmMain, the accessors, processResources)
    // then depends on the generator through the provider. A bare
    // layout.buildDirectory.dir(...) carries no task dependency, and a
    // hand-maintained dependsOn list missed copyNonXmlValueResources.
    customDirectory("jvmMain", generateComposeResources.flatMap { it.outputDirectory })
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
                // CMP material3's Android runtime variant drags in
                // ui-backhandler, which nothing imports (back handling is
                // androidx.activity.compose.BackHandler): exclude it so the
                // Android dependency tree matches pre-CMP and release/play
                // resolve. The JVM target still gets it via ui-desktop.
                api(compose.material3) {
                    exclude(group = "org.jetbrains.compose.ui", module = "ui-backhandler")
                }
                // Item 6: multiplatform lifecycle/viewmodel (collectAsStateWithLifecycle,
                // ViewModel, SavedStateHandle) for the shared screens; Android resolves
                // these to the same androidx.lifecycle classes the app already ships.
                api(libs.lifecycle.runtime.compose.mp)
                api(libs.lifecycle.viewmodel.compose.mp)
                api(libs.lifecycle.viewmodel.savedstate.mp)
                implementation(libs.commons.compress)
                implementation(libs.datastore.preferences.core)
                implementation(libs.xz)
                compileOnly(libs.org.json)
            }
        }

        androidMain {
            dependsOn(jvmCommonMain)
            dependencies {
                implementation(libs.activity.compose)
                implementation(libs.core.ktx)
            }
        }

        jvmMain {
            dependsOn(jvmCommonMain)
            dependencies {
                implementation(libs.org.json)
                implementation(libs.sqlite.jdbc)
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
            implementation(compose.desktop.uiTestJUnit4)
            implementation(compose.desktop.currentOs) // skiko native for headless scenes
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

// Only the JVM target consumes the generated resources, and the
// customDirectory provider above is what makes its tasks depend on the
// generator: Android builds (assembleDebug/Release, bundlePlay) never
// run Python.

// Compile and test against the coroutines that ships (1.8.0, pinned
// strictly in :app too): CMP/lifecycle request 1.8.0, DataStore 1.7.3.
// The KMP source-set DSL has no constraints block, so this is a force --
// but scoped to compile/runtime classpaths only, not every configuration:
// tool classpaths (Kotlin compiler plugins and the like) resolve their
// own coroutines untouched.
configurations.matching {
    it.name.endsWith("CompileClasspath") || it.name.endsWith("RuntimeClasspath")
}.configureEach {
    resolutionStrategy {
        force("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.0")
        force("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.8.0")
        force("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.0")
    }
}

// As the handheld runs (linuxApp/dist/joey64.jvmopts): code that reaches for AWT's screen must
// fail in the tests on a developer's desktop too, not only on the device.
tasks.withType<Test>().matching { it.name == "jvmTest" }.configureEach {
    systemProperty("java.awt.headless", "true")
}
