import java.util.Properties
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
// :linuxApp -- the Linux handheld shell (docs/linux/design/01-shell-proof.md).
// Depends on :shared's JVM target; :shared never depends back (port design
// section 4.4: handheld actuals are injected from here).
plugins {
    kotlin("jvm") // version from the catalog plugins already on the classpath (:shared)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.compose.multiplatform)
}

kotlin {
    // Bytecode 17, as :shared compiles; the shipped runtime is a trimmed
    // JDK 21 jlink image (design section 7).
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(project(":shared"))
    implementation(libs.org.json) // next.json (RunContract); :shared keeps it implementation-only
    // sqlite-jdbc's module-info requires org.slf4j (optional in its POM, so
    // Gradle doesn't bring it): without it jdeps in runtimeModules fails
    // and the JDBC driver logs through a missing API. NOP binding is fine.
    runtimeOnly(libs.slf4j.api)
    // Skiko native runtimes for both Linux arches: the host build/smoke run
    // on x86_64, the handheld dist is aarch64. proofDist keeps only the
    // target arch's native library (design section 1).
    implementation(compose.desktop.linux_x64)
    implementation(compose.desktop.linux_arm64)
    testImplementation(libs.junit)
    testImplementation(kotlin("test-junit"))
    // SettingsStore.set… return its Preferences: the menu tests set Joey64 up before they open it.
    testImplementation(libs.datastore.preferences.core)
}

configurations.all {
    // Swing must never provide Dispatchers.Main (design section 4): the
    // shell registers its own MainDispatcherFactory. Excluding the
    // artifact also keeps a Swing Main from winning the ServiceLoader race.
    exclude(group = "org.jetbrains.kotlinx", module = "kotlinx-coroutines-swing")
    resolutionStrategy {
        // The coroutines :shared and :app pin (see shared/build.gradle.kts).
        force("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.0")
        force("org.jetbrains.kotlinx:kotlinx-coroutines-core-jvm:1.8.0")
    }
}

// Material 2: only Compose Desktop's own window theme asks for it, which this shell never opens.
configurations.runtimeClasspath {
    exclude(group = "org.jetbrains.compose.material", module = "material")
}

// The Linux build's own version (gradle.properties): never upstream's bare number.
val linuxVersionName = providers.gradleProperty("joey64.versionName").get() +
    "-linux" + providers.gradleProperty("joey64.linuxRevision").get()

// ---- native parts (libjoey64shell.so + bin/joey64 supervisor) ----
// Host build by default. Cross-build: -Pjoey64.cmakeToolchain=<file> with a
// sysroot holding SDL2/libdrm/EGL headers+libs (linuxApp/README.md), and
// SDL2_PREFIX pointing at that sysroot (or a host SDL2 dev prefix).
val nativeBuildDir = layout.buildDirectory.dir("native-build")
val nativeOutDir = layout.buildDirectory.dir("native")
val cmakeToolchain = providers.gradleProperty("joey64.cmakeToolchain").orNull
    ?: System.getenv("JOEY64_CMAKE_TOOLCHAIN")

val buildNative by tasks.registering(Exec::class) {
    description = "Build libjoey64shell.so and the joey64 supervisor with CMake"
    inputs.dir(layout.projectDirectory.dir("src/main/cpp"))
    inputs.dir(layout.projectDirectory.dir("src/test/cpp"))
    inputs.file(rootProject.file("app/src/main/cpp/drm_abi.h"))
    outputs.dir(nativeOutDir)
    val javaHome = System.getenv("JAVA_HOME") ?: System.getProperty("java.home")
    val sdlPrefix = System.getenv("SDL2_PREFIX") ?: ""
    doFirst {
        nativeBuildDir.get().asFile.mkdirs()
        nativeOutDir.get().asFile.mkdirs()
    }
    val configure = mutableListOf(
        "cmake", "-S", layout.projectDirectory.dir("src/main/cpp").asFile.absolutePath,
        "-B", nativeBuildDir.get().asFile.absolutePath,
        "-DCMAKE_BUILD_TYPE=Release",
        "-DJAVA_HOME=$javaHome",
        "-DJOEY64_NATIVE_OUT=${nativeOutDir.get().asFile.absolutePath}",
    )
    if (sdlPrefix.isNotEmpty()) configure += "-DSDL2_PREFIX=$sdlPrefix"
    if (!cmakeToolchain.isNullOrEmpty()) configure += "-DCMAKE_TOOLCHAIN_FILE=$cmakeToolchain"
    // One Exec, two commands via sh so configure+build stay one task.
    commandLine("sh", "-c",
        (configure + listOf("&&", "cmake", "--build", nativeBuildDir.get().asFile.absolutePath, "-j4"))
            .joinToString(" ") { if (it.contains(' ')) "'$it'" else it })
}

// ---- runtime module allowlist (design section 7) ----
val runtimeModules by tasks.registering {
    description = "jdeps over the runtime classpath, checked against runtime-modules.txt"
    dependsOn(tasks.jar)
    val allowFile = layout.projectDirectory.file("runtime-modules.txt")
    inputs.file(allowFile)
    doLast {
        val jars = (listOf(tasks.jar.get().archiveFile.get().asFile) +
            configurations.runtimeClasspath.get().files.filter { it.name.endsWith(".jar") })
        val javaHome = System.getenv("JAVA_HOME") ?: System.getProperty("java.home")
        val jdeps = File(javaHome, "bin/jdeps")
        val proc = ProcessBuilder(
            // sqlite-jdbc's module-info requires org.slf4j, which only
            // resolves on the module path (the Compose jars can't go
            // there: split packages), so that one jar rides it.
            listOf(jdeps.absolutePath, "--print-module-deps", "--ignore-missing-deps",
                "--multi-release", "17", "--module-path",
                jars.filter { it.name.startsWith("slf4j") }
                    .joinToString(File.pathSeparator) { it.absolutePath }) +
                jars.map { it.absolutePath },
        ).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText().trim()
        check(proc.waitFor() == 0) { "jdeps failed: $out" }
        val needed = out.lines().last { it.isNotBlank() }.split(',').map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val allowed = allowFile.asFile.readLines()
            .map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }.toSet()
        val extra = needed - allowed
        println("runtime modules needed: ${needed.sorted().joinToString(",")}")
        check(extra.isEmpty()) {
            "modules outside linuxApp/runtime-modules.txt allowlist: ${extra.sorted()} " +
            "(add with a reason, or remove the dependency)"
        }
    }
}

// ---- proofDist (design sections 1 and 7) ----
// Host-arch dist by default; -Pjoey64.targetArch=arm64 for the handheld
// (native cross-build + JOEY64_TARGET_JDK pointing at a linux-aarch64 JDK 21
// for its jmods, or -Pjoey64.skipRuntime=true to ship without runtime/).
val targetArch = providers.gradleProperty("joey64.targetArch").orNull
    ?: if (System.getProperty("os.arch") in listOf("aarch64", "arm64")) "arm64" else "x64"
val skipRuntime = providers.gradleProperty("joey64.skipRuntime").orNull == "true"

val proofDist by tasks.registering {
    description = "Assemble build/proof: bin/joey64, lib/*.jar, lib/native, lib/fonts, runtime/"
    dependsOn(tasks.jar, buildNative, runtimeModules)
    val proofDir = layout.buildDirectory.dir("proof")
    inputs.files(tasks.jar, configurations.runtimeClasspath, nativeOutDir,
        layout.projectDirectory.file("dist/joey64.jvmopts"),
        layout.projectDirectory.file("runtime-modules.txt"))
    outputs.dir(proofDir)
    doLast {
        val proof = proofDir.get().asFile
        proof.deleteRecursively()
        val bin = File(proof, "bin").apply { mkdirs() }
        val lib = File(proof, "lib").apply { mkdirs() }
        val native = File(lib, "native").apply { mkdirs() }
        val fonts = File(lib, "fonts").apply { mkdirs() }

        File(nativeOutDir.get().asFile, "joey64").copyTo(File(bin, "joey64"), overwrite = true)
        File(bin, "joey64").setExecutable(true, false)
        File(nativeOutDir.get().asFile, "libjoey64shell.so")
            .copyTo(File(native, "libjoey64shell.so"), overwrite = true)
        // Stub libGL/libX11/libfontconfig (Skiko's DT_NEEDED on a
        // GLES-only image; the supervisor uses them only when the
        // system libraries are missing).
        val stubsOut = File(native, "stubs").apply { mkdirs() }
        File(nativeOutDir.get().asFile, "stubs").walkTopDown()
            .filter { it.isFile }
            .forEach { stub ->
                val dest = File(stubsOut, stub.relativeTo(
                    File(nativeOutDir.get().asFile, "stubs")).path)
                dest.parentFile?.mkdirs()
                stub.copyTo(dest, overwrite = true)
            }

        // Jars: ours + runtime deps, minus the other arch's Skiko runtime.
        val otherArch = if (targetArch == "arm64") "linux-x64" else "linux-arm64"
        val jars = listOf(tasks.jar.get().archiveFile.get().asFile) +
            configurations.runtimeClasspath.get().files.filter { it.name.endsWith(".jar") }
        for (jar in jars) {
            if (otherArch in jar.name) continue
            jar.copyTo(File(lib, jar.name), overwrite = true)
        }
        // Skiko native library extracted: nothing is extracted at run time
        // (design section 7); skiko.library.path points at lib/native.
        val skikoJar = jars.firstOrNull { "skiko-awt-runtime-linux-$targetArch" in it.name }
            ?: error("no skiko-awt-runtime-linux-$targetArch jar on the runtime classpath")
        ZipFile(skikoJar).use { zip ->
            val entry = zip.getEntry("libskiko-linux-$targetArch.so")
                ?: error("no .so in ${skikoJar.name}")
            File(native, File(entry.name).name).outputStream().use { out ->
                zip.getInputStream(entry).copyTo(out)
            }
        }
        // Proof fonts (design section 6; item 4 replaces this with the real
        // resFontFamily actual).
        for (name in listOf("rubik_variable.ttf", "rubik_black_italic.ttf")) {
            layout.projectDirectory.file("../app/src/main/res/font/$name").asFile
                .copyTo(File(fonts, name), overwrite = true)
        }
        // Item 13 section 7: the bundled CJK fallback face, when fetched
        // (devtools/linux/fetch-cjk-font.sh; item 14's package must run it).
        val cjk = layout.projectDirectory.file("fonts/noto_sans_cjk.otf").asFile
        if (cjk.isFile) cjk.copyTo(File(fonts, "noto_sans_cjk.otf"), overwrite = true)
        else logger.warn("proofDist: no linuxApp/fonts/noto_sans_cjk.otf (run devtools/linux/fetch-cjk-font.sh); zh-CN/zh-TW will fall back to the image's fonts")
        // Item 11 sections 6-7, 9: bundled assets the video code reads --
        // stock preview pictures, gametrim.tsv, the warm-up pipeline list.
        val assets = File(proof, "share/joey64/assets").apply { mkdirs() }
        val previews = File(assets, "previews").apply { mkdirs() }
        layout.projectDirectory.file("../app/src/previews/assets/previews").asFile
            .listFiles().orEmpty().filter { it.isFile }
            .forEach { it.copyTo(File(previews, it.name), overwrite = true) }
        layout.projectDirectory.file("../app/src/main/assets/gametrim.tsv").asFile
            .copyTo(File(assets, "gametrim.tsv"), overwrite = true)
        val pipelines = File(assets, "pipelines").apply { mkdirs() }
        layout.projectDirectory.file("../app/src/main/assets/pipelines/common.bin").asFile
            .copyTo(File(pipelines, "common.bin"), overwrite = true)
        layout.projectDirectory.file("dist/joey64.jvmopts").asFile
            .copyTo(File(proof, "joey64.jvmopts"), overwrite = true)
        // Item 12 section 2: the bundled unlock sounds.
        val sounds = File(assets, "sounds").apply { mkdirs() }
        for (name in listOf("unlock_chime", "unlock_ping", "unlock_coin")) {
            layout.projectDirectory.file("../app/src/main/res/raw/$name.wav").asFile
                .copyTo(File(sounds, "$name.wav"), overwrite = true)
        }
        // Item 12 sections 2/5: the Linux core's version (item 14's core
        // build writes core-version-linux.txt at the repo root, as
        // bundle-core.sh writes core-version.txt for Android; until then
        // the asset says so rather than borrowing Android's).
        val coreLinux = rootProject.file("core-version-linux.txt")
        if (coreLinux.isFile) coreLinux.copyTo(File(assets, "core-version-linux.txt"), overwrite = true)
        else File(assets, "core-version-linux.txt").writeText("branch: unknown\ncommit: unknown\n")
        // Item 14: share/joey64/VERSION so the supervisor's --version and
        // per-version CDS names work in the proof dist as in the tarball.
        val coreCommit = if (coreLinux.isFile)
            Regex("(?m)^commit: (\\S+)").find(coreLinux.readText())?.groupValues?.get(1)
                ?: "unknown" else "unknown"
        File(proof, "share/joey64/VERSION").writeText(
            "Joey64 for Linux, built from the KristopherTadlock fork; " +
            "not an official Joey64 release\n" +
            "version: $linuxVersionName\n" +
            "commit: proof\ncore: $coreCommit\n")

        if (!skipRuntime) {
            val hostJavaHome = System.getenv("JAVA_HOME") ?: System.getProperty("java.home")
            val targetJdk = System.getenv("JOEY64_TARGET_JDK")
            val modulePath = when {
                targetJdk != null -> File(targetJdk, "jmods").absolutePath
                targetArch == "x64" || System.getProperty("os.arch") in listOf("aarch64", "arm64") ->
                    File(hostJavaHome, "jmods").absolutePath
                else -> error(
                    "proofDist for $targetArch needs JOEY64_TARGET_JDK=<linux-$targetArch JDK 21> " +
                    "for its jmods, or -Pjoey64.skipRuntime=true")
            }
            val modules = layout.projectDirectory.file("runtime-modules.txt").asFile.readLines()
                .map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
                .joinToString(",")
            val jlink = File(hostJavaHome, "bin/jlink")
            // --generate-cds-archive gives the image its base CDS archive,
            // without which -XX:+AutoCreateSharedArchive cannot create the
            // app archive (it warns and does nothing). It runs the target
            // java, so only when the target arch is the host arch; a
            // cross-built image generates it on first device run instead
            // (the supervisor could run runtime/bin/java -Xshare:dump).
            val hostArch = if (System.getProperty("os.arch") in listOf("aarch64", "arm64")) "arm64" else "x64"
            val jlinkArgs = mutableListOf(
                jlink.absolutePath,
                "--module-path", modulePath,
                "--add-modules", modules,
                "--strip-debug", "--no-header-files", "--no-man-pages",
                "--compress=zip-6",
            )
            if (hostArch == targetArch) jlinkArgs += "--generate-cds-archive"
            jlinkArgs += listOf("--output", File(proof, "runtime").absolutePath)
            val proc = ProcessBuilder(jlinkArgs).redirectErrorStream(true).start()
            val out = proc.inputStream.bufferedReader().readText()
            check(proc.waitFor() == 0) { "jlink failed: $out" }
        }
        println("proofDist ($targetArch) at $proof")
    }
}

// ---- proofSmoke (design Testing/Host) ----
// bin/joey64 under SDL's offscreen driver (EGL on Mesa llvmpipe), GL and
// raster, scripted scroll frames; each run must exit 0 and draw a non-empty
// frame (the shell reports FRAMECHECK; a blank frame exits non-zero).
val proofSmoke by tasks.registering {
    description = "Run the proof shell headlessly (SDL offscreen) in GL and raster modes"
    dependsOn(proofDist)
    doLast {
        val proof = layout.buildDirectory.dir("proof").get().asFile
        for (mode in listOf("gl", "raster")) {
            val report = File(layout.buildDirectory.get().asFile, "proof-smoke-$mode.txt")
            val pb = ProcessBuilder(File(proof, "bin/joey64").absolutePath)
                .directory(proof).redirectErrorStream(true)
            pb.environment().apply {
                put("SDL_VIDEODRIVER", "offscreen")
                put("LIBGL_ALWAYS_SOFTWARE", "1")
                put("JOEY64_ALLOW_DESKTOP", "1")
                put("JOEY64_WINDOW", "640x480")
                put("JOEY64_RENDER", mode)
                put("JOEY64_PROOF_FRAMES", "120")
                // An idle first-run screen presents few frames; the
                // timeout ends the run and FRAMECHECK still gates it.
                put("JOEY64_PROOF_TIMEOUT_MS", "90000")
                put("JOEY64_PROOF_SCROLL", "1")
                put("JOEY64_REPORT", report.absolutePath)
                put("XDG_CACHE_HOME", File(layout.buildDirectory.get().asFile, "proof-smoke-cache").absolutePath)
            }
            val proc = pb.start()
            val out = proc.inputStream.bufferedReader().readText()
            val code = proc.waitFor()
            println("proofSmoke $mode exit=$code\n$out")
            check(code == 0) { "proofSmoke $mode exited $code" }
            check(report.isFile && "FRAMECHECK nonEmpty=true" in report.readText()) {
                "proofSmoke $mode drew an empty frame (see $report)"
            }
        }
    }
}

tasks.test {
    useJUnit()
    // HostLoadTest (design 02 section 10): only with a built Linux host (build-host.sh native).
    System.getenv("JOEY64_HOST_TEST_DIR")?.let { hostDir ->
        systemProperty("java.library.path", hostDir)
        environment("SDL_AUDIODRIVER", "disk")
        environment("EGL_PLATFORM", "surfaceless")
    }
    // The scene test renders with Skia raster; point it at the extracted
    // native lib if present, else Skiko loads from its runtime jar.
    systemProperty("java.awt.headless", "true")
}

// joey64-build.properties (item 4 §9): same derived values as Android's BuildConfig.
val buildInfoProps by tasks.registering {
    val outDir = layout.buildDirectory.dir("generated/buildinfo")
    outputs.dir(outDir)
    doLast {
        fun git(vararg a: String): String = try {
            val proc = ProcessBuilder(listOf("git") + a).directory(rootProject.projectDir)
                .redirectErrorStream(true).start()
            proc.inputStream.bufferedReader().readText().trim().also { proc.waitFor() }
        } catch (e: Exception) { "" }
        val res = rootProject.file("app/src/main/res")
        val translations = res.listFiles().orEmpty().filter { d ->
            val lang = d.resolve("lang.xml")
            d.isDirectory && d.name.startsWith("values-") && lang.isFile &&
                Regex(""""lang_translated"\s*>\s*true"""").containsMatchIn(lang.readText())
        }.map { d ->
            val q = d.name.removePrefix("values-")
            if (q.startsWith("b+")) q.removePrefix("b+").replace('+', '-') else q.replace("-r", "-")
        }.sorted()
        val local = Properties().apply {
            val f = rootProject.file("local.properties")
            if (f.exists()) f.inputStream().use { load(it) }
        }
        fun scramble(v: String): String {
            val key = "Joey64-box-art-key"
            return v.toByteArray().mapIndexed { i, b -> "%02x".format((b.toInt() xor key[i % key.length].code) and 0xff) }.joinToString("")
        }
        val dir = outDir.get().asFile.apply { mkdirs() }
        File(dir, "joey64-build.properties").writeText(buildString {
            appendLine("debug=false")
            appendLine("versionName=$linuxVersionName")
            appendLine("versionCode=" + providers.gradleProperty("joey64.versionCode").get())
            appendLine("gitCommit=" + git("rev-parse", "--short=10", "HEAD").ifEmpty { "unknown" })
            appendLine("gitDirty=" + git("status", "--porcelain", "--untracked-files=no").isNotEmpty())
            appendLine("buildTime=" + (System.getenv("SOURCE_DATE_EPOCH")?.toLongOrNull()?.times(1000)
                ?: System.currentTimeMillis()))
            appendLine("translations=" + translations.joinToString(","))
            appendLine("ssDevId=" + scramble(local.getProperty("screenscraper.devId", "")))
            appendLine("ssDevPassword=" + scramble(local.getProperty("screenscraper.devPassword", "")))
            // Item 12 section 8: Linux tarballs live on the fork's releases.
            appendLine("updateFeed=https://api.github.com/repos/KristopherTadlock/joey64")
        })
    }
}
sourceSets.main { resources.srcDir(buildInfoProps) }

// ---- linuxDist / checkLinuxBundledFiles / linuxTarball (item 14 section 5) ----
// The tarball: bin/joey64 (the supervisor), jre/ (jlink-trimmed), lib/app
// jars, lib/native host libraries, lib/core, share/joey64 assets, licences,
// REQUIREMENTS, SOURCE.txt, VERSION. Inputs that are built or fetched
// separately (docs/linux/building.md) are named in the failure when absent,
// so an unchecked or incomplete tarball cannot be built.
val linuxArchSuffix = if (targetArch == "arm64") "aarch64" else "x86_64"
val linuxDistName = "joey64-$linuxVersionName-linux-$linuxArchSuffix"
val linuxDistDir = layout.buildDirectory.dir("dist/$linuxDistName")
val hostNativeDir = providers.gradleProperty("joey64.hostNativeDir").orNull
    ?.let { rootProject.file(it) }
    ?: rootProject.file("build/linux-$linuxArchSuffix/host")
val shellNativeDir = providers.gradleProperty("joey64.shellNativeDir").orNull
    ?.let { rootProject.file(it) } ?: nativeOutDir.get().asFile
val coreFileInput = providers.gradleProperty("joey64.coreFile").orNull
    ?.let { rootProject.file(it) }
    ?: rootProject.file("build/linux-$linuxArchSuffix/core/mupen64plus_next_libretro.so")

val linuxDist by tasks.registering {
    description = "Stage the Linux tarball tree in build/dist/$linuxDistName"
    dependsOn(tasks.jar, runtimeModules)
    inputs.files(tasks.jar, configurations.runtimeClasspath,
        layout.projectDirectory.file("dist/joey64.jvmopts"),
        layout.projectDirectory.file("runtime-modules.txt"),
        layout.projectDirectory.file("fonts/noto_sans_cjk.otf"),
        rootProject.file("core-version-linux.txt"),
        rootProject.file("core-version.txt"),
        coreFileInput,
        File(shellNativeDir, "joey64"), File(shellNativeDir, "libjoey64shell.so"),
        File(hostNativeDir, "libjoey64host.so"), File(hostNativeDir, "libjoey64sevenz.so"),
        File(hostNativeDir, "liblibrashader_capi.so"), File(hostNativeDir, "libvosk.so"))
    inputs.dir(rootProject.file("app/src/main/assets"))
    inputs.dir(layout.projectDirectory.dir("licenses"))
    outputs.dir(linuxDistDir)
    doLast {
        val missing = mutableListOf<String>()
        fun need(file: File, how: String): File {
            if (!file.isFile) missing += "$file ($how)"
            return file
        }
        val supervisor = need(File(shellNativeDir, "joey64"),
            "cross-build the shell: docs/linux/building.md, or -Pjoey64.shellNativeDir=")
        val shellLib = need(File(shellNativeDir, "libjoey64shell.so"), "same shell build")
        val hostLib = need(File(hostNativeDir, "libjoey64host.so"),
            "devtools/linux/build-host.sh $linuxArchSuffix, or -Pjoey64.hostNativeDir=")
        val sevenzLib = need(File(hostNativeDir, "libjoey64sevenz.so"), "same host build")
        val libraLib = need(File(hostNativeDir, "liblibrashader_capi.so"),
            "TARGET=linux-aarch64 devtools/build-librashader.sh")
        val voskLib = need(File(hostNativeDir, "libvosk.so"),
            "TARGET=linux-aarch64 devtools/fetch-vosk.sh")
        val core = need(coreFileInput,
            "devtools/linux/build-core.sh, or -Pjoey64.coreFile=")
        val cjk = need(layout.projectDirectory.file("fonts/noto_sans_cjk.otf").asFile,
            "devtools/linux/fetch-cjk-font.sh")
        val targetJdk = System.getenv("JOEY64_TARGET_JDK")
        if (targetJdk == null || !File(targetJdk, "jmods").isDirectory) {
            missing += "JOEY64_TARGET_JDK=<linux-$linuxArchSuffix JDK 21> " +
                "(pinned Temurin ${libs.versions.temurin.aarch64.get()}, sha256 " +
                "${libs.versions.temurin.sha256.get()}; docs/linux/building.md)"
        }
        if (missing.isNotEmpty()) {
            throw GradleException("linuxDist inputs missing:\n  " +
                missing.joinToString("\n  "))
        }

        val dist = linuxDistDir.get().asFile
        dist.deleteRecursively()
        val bin = File(dist, "bin").apply { mkdirs() }
        val libApp = File(dist, "lib/app").apply { mkdirs() }
        val native = File(dist, "lib/native").apply { mkdirs() }
        val fonts = File(dist, "lib/fonts").apply { mkdirs() }
        val share = File(dist, "share/joey64").apply { mkdirs() }
        val assets = File(share, "assets").apply { mkdirs() }

        supervisor.copyTo(File(bin, "joey64"), overwrite = true)
        File(bin, "joey64").setExecutable(true, false)
        for (lib in listOf(shellLib, hostLib, sevenzLib, libraLib, voskLib))
            lib.copyTo(File(native, lib.name), overwrite = true)
        // Stub libGL/libX11/libfontconfig for GLES-only images (item 1).
        File(shellNativeDir, "stubs").walkTopDown().filter { it.isFile }.forEach { stub ->
            val dest = File(File(native, "stubs"),
                stub.relativeTo(File(shellNativeDir, "stubs")).path)
            dest.parentFile?.mkdirs()
            stub.copyTo(dest, overwrite = true)
        }
        val coreDir = File(dist, "lib/core").apply { mkdirs() }
        core.copyTo(File(coreDir, "mupen64plus_next_libretro.so"), overwrite = true)

        // Jars, minus the other arch's Skiko runtime; Skiko and sqlite
        // natives unpacked beside the host libraries (nothing extracted
        // at run time, least of all to a noexec card).
        val otherArch = if (targetArch == "arm64") "linux-x64" else "linux-arm64"
        val jars = listOf(tasks.jar.get().archiveFile.get().asFile) +
            configurations.runtimeClasspath.get().files.filter { it.name.endsWith(".jar") }
        // A jar whose native library is unpacked below ships without it: the
        // loaders take lib/native's copy (skiko.library.path,
        // org.sqlite.lib.path), and sqlite's jar holds every other system's too.
        fun copyWithoutNatives(jar: File, native: (String) -> Boolean) {
            ZipFile(jar).use { zip ->
                ZipOutputStream(File(libApp, jar.name).outputStream().buffered()).use { out ->
                    for (entry in zip.entries()) {
                        if (entry.isDirectory || native(entry.name)) continue
                        out.putNextEntry(ZipEntry(entry.name).apply { time = entry.time })
                        zip.getInputStream(entry).copyTo(out)
                        out.closeEntry()
                    }
                }
            }
        }
        for (jar in jars) {
            when {
                otherArch in jar.name -> Unit
                jar.name.startsWith("skiko-awt-runtime-linux-") ->
                    copyWithoutNatives(jar) { ".so" in it }
                jar.name.startsWith("sqlite-jdbc-") ->
                    copyWithoutNatives(jar) { it.startsWith("org/sqlite/native/") }
                else -> jar.copyTo(File(libApp, jar.name), overwrite = true)
            }
        }
        fun unpackNative(jarNamePart: String, entryName: String, destName: String) {
            val jar = jars.firstOrNull { jarNamePart in it.name }
                ?: error("no $jarNamePart jar on the runtime classpath")
            ZipFile(jar).use { zip ->
                val entry = zip.entries().asSequence()
                    .firstOrNull { it.name.endsWith(entryName) }
                    ?: error("no $entryName in ${jar.name}")
                File(native, destName).outputStream().use { out ->
                    zip.getInputStream(entry).copyTo(out)
                }
            }
        }
        unpackNative("skiko-awt-runtime-linux-$targetArch",
            "libskiko-linux-$targetArch.so", "libskiko-linux-$targetArch.so")
        // The exact entry: the jar also carries Android, musl and FreeBSD
        // builds of the same file name, and the first match is Android's
        // (it needs liblog.so; checkLinuxDeps caught this).
        val sqliteArch = if (targetArch == "arm64") "aarch64" else "x86_64"
        unpackNative("sqlite-jdbc",
            "org/sqlite/native/Linux/$sqliteArch/libsqlitejdbc.so",
            "libsqlitejdbc.so")

        for (name in listOf("rubik_variable.ttf", "rubik_black_italic.ttf")) {
            layout.projectDirectory.file("../app/src/main/res/font/$name").asFile
                .copyTo(File(fonts, name), overwrite = true)
        }
        cjk.copyTo(File(fonts, "noto_sans_cjk.otf"), overwrite = true)

        // Data tables: everything in app assets except drivers/ (D6).
        val appAssets = rootProject.file("app/src/main/assets")
        appAssets.walkTopDown().filter { it.isFile }.forEach { f ->
            val rel = f.relativeTo(appAssets).path
            if (rel.startsWith("drivers" + File.separator)) return@forEach
            val dest = File(assets, rel)
            dest.parentFile?.mkdirs()
            f.copyTo(dest, overwrite = true)
        }
        // Settings previews and unlock sounds, as the proof dist carries.
        val previews = File(assets, "previews").apply { mkdirs() }
        rootProject.file("app/src/previews/assets/previews").listFiles().orEmpty()
            .filter { it.isFile }
            .forEach { it.copyTo(File(previews, it.name), overwrite = true) }
        val sounds = File(assets, "sounds").apply { mkdirs() }
        for (name in listOf("unlock_chime", "unlock_ping", "unlock_coin")) {
            rootProject.file("app/src/main/res/raw/$name.wav")
                .copyTo(File(sounds, "$name.wav"), overwrite = true)
        }
        rootProject.file("core-version-linux.txt")
            .copyTo(File(assets, "core-version-linux.txt"), overwrite = true)
        rootProject.file("core-version-linux.txt")
            .copyTo(File(share, "core-version-linux.txt"), overwrite = true)

        // Licences: the Linux components' texts (Android-only ones stay out).
        val licences = File(share, "licenses").apply { mkdirs() }
        val androidOnlyLicences = setOf("libadrenotools.txt", "malisx2.txt",
            "llvm-libcxx.txt", "sgsr.txt", "amd-fidelityfx.txt",
            "mesa.txt")
        File(appAssets, "licenses").listFiles().orEmpty()
            .filter { it.isFile && it.name !in androidOnlyLicences }
            .forEach { it.copyTo(File(licences, it.name), overwrite = true) }
        // The Linux-only texts live in linuxApp/licenses (the APK does not
        // ship them); they join both licence folders, and the assets copy
        // is what the licences screen reads through BundledAssets.
        layout.projectDirectory.dir("licenses").asFile.listFiles().orEmpty()
            .filter { it.isFile }
            .forEach {
                it.copyTo(File(licences, it.name), overwrite = true)
                it.copyTo(File(assets, "licenses/${it.name}"), overwrite = true)
            }

        // Trimmed JRE from the pinned JDK's jmods (legal/ kept by jlink).
        val hostJavaHome = System.getenv("JAVA_HOME") ?: System.getProperty("java.home")
        val modules = layout.projectDirectory.file("runtime-modules.txt").asFile.readLines()
            .map { it.substringBefore('#').trim() }.filter { it.isNotEmpty() }
            .joinToString(",")
        val jlink = File(hostJavaHome, "bin/jlink")
        check(jlink.isFile) { "no jlink in $hostJavaHome (run Gradle on JDK 21)" }
        val jlinkArgs = listOf(
            jlink.absolutePath,
            "--module-path", File(targetJdk!!, "jmods").absolutePath,
            "--add-modules", modules,
            "--strip-debug", "--no-header-files", "--no-man-pages",
            "--compress=zip-6",
            "--output", File(dist, "jre").absolutePath,
        )
        val proc = ProcessBuilder(jlinkArgs).redirectErrorStream(true).start()
        val out = proc.inputStream.bufferedReader().readText()
        check(proc.waitFor() == 0) { "jlink failed: $out" }
        // Headless trim: the X11 AWT and Java Sound natives need system
        // libraries a KMSDRM image does not have, and nothing loads them
        // (the supervisor sets java.awt.headless; audio is SDL's).
        for (name in listOf("libawt_xawt.so", "libjsound.so",
                // libjawt needs libawt_xawt, libsplashscreen needs libXext:
                // neither loads headless, and checkLinuxDeps refuses them.
                "libjawt.so", "libsplashscreen.so"))
            File(dist, "jre/lib/$name").delete()

        layout.projectDirectory.file("dist/joey64.jvmopts").asFile
            .copyTo(File(dist, "joey64.jvmopts"), overwrite = true)

        fun git(vararg a: String): String = try {
            val p = ProcessBuilder(listOf("git") + a).directory(rootProject.projectDir)
                .redirectErrorStream(true).start()
            p.inputStream.bufferedReader().readText().trim().also { p.waitFor() }
        } catch (e: Exception) { "" }
        val forkCommit = git("rev-parse", "HEAD").ifEmpty { "unknown" }
        val coreRecord = rootProject.file("core-version-linux.txt").readText()
        val coreCommit = Regex("(?m)^commit: (\\S+)").find(coreRecord)
            ?.groupValues?.get(1) ?: "unknown"
        File(share, "VERSION").writeText(
            "Joey64 for Linux, built from the KristopherTadlock fork; " +
                "not an official Joey64 release\n" +
                "version: $linuxVersionName\n" +
                "commit: $forkCommit\n" +
                "core: $coreCommit\n")
        File(share, "REQUIREMENTS").writeText(REQUIREMENTS_TEXT)
        File(share, "SOURCE.txt").writeText(sourceText(forkCommit, coreRecord))
        println("linuxDist ($targetArch) staged at $dist")
    }
}

val REQUIREMENTS_TEXT = """
Joey64 for Linux $linuxVersionName: system libraries it assumes.
Everything else is in the tarball. A missing optional library turns its
feature off with a named reason in `joey64 --probe`; a missing required
one ends the start with exit 5 and the reason.

Required:
- glibc 2.31 or newer (the tarball is built against that baseline)
- SDL 2.26 or newer with the KMSDRM video driver (SDL2 or sdl2-compat)
- Mesa with EGL, OpenGL ES 3.0 or newer, and GBM (Panfrost on RK3566)
- ALSA or PipeWire, through SDL, for audio
- libudev, through SDL, for pad hotplug
- libstdc++ and libatomic (libvosk needs them)

Optional:
- the Vulkan loader, libvulkan.so.1, with a Vulkan 1.1 device and
  VK_KHR_display: parallel-RDP. Without it, GLideN64 on GLES.

The sonames line is what devtools/check-linux-deps.py checks every
bundled ELF's DT_NEEDED against, besides the tarball's own libraries.
sonames: libc.so.6, libm.so.6, libdl.so.2, libpthread.so.0, librt.so.1, libgcc_s.so.1, libstdc++.so.6, libatomic.so.1, libz.so.1, libSDL2-2.0.so.0, libEGL.so.1, libGLESv2.so.2, libGL.so.1, libX11.so.6, libfontconfig.so.1, libvulkan.so.1, libasound.so.2, libudev.so.1, ld-linux-aarch64.so.1, ld-linux-x86-64.so.2
""".trimIndent() + "\n"

fun sourceText(forkCommit: String, coreRecord: String): String {
    val coreRepo = Regex("(?m)^repo: (.+)").find(coreRecord)?.groupValues?.get(1)
        ?: "JoeysRetroHandhelds/joey64-core"
    val coreCommit = Regex("(?m)^commit: (\\S+)").find(coreRecord)
        ?.groupValues?.get(1) ?: "unknown"
    return """
Joey64 for Linux $linuxVersionName, built from the KristopherTadlock fork;
not an official Joey64 release. Corresponding source for every GPL and
LGPL component, at its exact revision:

- Joey64 (GPL-3.0-or-later): https://github.com/KristopherTadlock/joey64
  commit $forkCommit (the fork of https://github.com/JoeysRetroHandhelds/joey64)
- The core, $coreRepo (GPL-2.0-or-later):
  https://github.com/$coreRepo commit $coreCommit
  Its source archive is attached to the same GitHub release as this
  tarball, so the offer holds even if the repository later goes private.
  The full record is core-version-linux.txt beside this file.
- OpenJDK ${libs.versions.temurin.aarch64.get()} (GPL-2.0 with the Classpath
  Exception): Eclipse Temurin linux/aarch64, sha256
  ${libs.versions.temurin.sha256.get()}, from https://adoptium.net
  (source: https://github.com/openjdk/jdk21u). Module licence files are
  in jre/legal/.
- librashader v0.12.1 (MPL-2.0): https://github.com/SnowflakePowered/librashader
- Vosk 0.3.45 linux-aarch64 (Apache-2.0): https://github.com/alphacep/vosk-api
- Skiko/Skia, Compose Multiplatform, Kotlin, kotlinx, AndroidX and its
  protobuf-lite, Okio, sqlite-jdbc, SLF4J, org.json, Commons Compress,
  XZ for Java: the versions in gradle/libs.versions.toml
  of the Joey64 commit above; notices in share/joey64/licenses/.
- SDL2 (zlib) is the system's, not bundled: https://www.libsdl.org
""".trimIndent() + "\n"
}

// The licence text of every jar in lib/app, by how its name starts. A jar
// that is new with some update of a library is not in it, and stops the build.
val JAR_LICENCES = mapOf(
    "linuxApp" to "joey64.txt",
    "shared" to "joey64.txt",
    "kotlin-" to "compose-multiplatform.txt",
    "kotlinx-" to "compose-multiplatform.txt",
    "atomicfu" to "compose-multiplatform.txt",
    "annotations-" to "compose-multiplatform.txt", // org.jetbrains:annotations
    "animation-" to "compose-multiplatform.txt",
    "desktop-jvm-" to "compose-multiplatform.txt",
    "foundation-" to "compose-multiplatform.txt",
    "library-desktop-" to "compose-multiplatform.txt", // its components-resources
    "material" to "compose-multiplatform.txt",
    "runtime-" to "compose-multiplatform.txt",
    "ui-" to "compose-multiplatform.txt",
    "skiko-" to "skiko.txt",
    "datastore-preferences-external-protobuf-" to "protobuf.txt",
    "annotation-" to "androidx.txt",
    "collection-" to "androidx.txt",
    "core-common-" to "androidx.txt",
    "datastore-" to "androidx.txt",
    "lifecycle-" to "androidx.txt",
    "savedstate-" to "androidx.txt",
    "jspecify-" to "okio.txt",
    "okio-" to "okio.txt",
    "json-" to "org-json.txt",
    "sqlite-jdbc-" to "sqlite-jdbc.txt",
    "slf4j-api-" to "slf4j.txt",
    "commons-" to "apache-commons.txt",
    "xz-" to "xz-java.txt",
)

val checkJarLicences by tasks.registering {
    description = "Every jar the tarball ships has its licence text beside it"
    dependsOn(linuxDist)
    doLast {
        val dist = linuxDistDir.get().asFile
        val wrong = File(dist, "lib/app").listFiles().orEmpty().map { it.name }.sorted().mapNotNull { jar ->
            val text = JAR_LICENCES.entries.firstOrNull { jar.startsWith(it.key) }?.value
            when {
                text == null -> "$jar: no licence known"
                !File(dist, "share/joey64/licenses/$text").isFile -> "$jar: no $text"
                else -> null
            }
        }
        check(wrong.isEmpty()) { "JAR_LICENCES (linuxApp/build.gradle.kts):\n" + wrong.joinToString("\n") }
    }
}

// The Linux release check: buildSrc's BundledFileCheck configured for the
// staged tree, plus the DT_NEEDED check. Runs before linuxTarball, so an
// unchecked tarball cannot be built.
val checkLinuxDeps by tasks.registering(Exec::class) {
    description = "Every staged ELF needs only tarball or REQUIREMENTS libraries"
    dependsOn(linuxDist)
    commandLine("python3", rootProject.file("devtools/check-linux-deps.py").absolutePath,
        linuxDistDir.get().asFile.absolutePath)
}

val checkLinuxBundledFiles by tasks.registering(BundledFileCheck::class) {
    description = "Release check for the staged Linux tarball tree"
    dependsOn(linuxDist, checkLinuxDeps, checkJarLicences)
    val dist = linuxDistDir.get().asFile
    val coreRecord = rootProject.file("core-version-linux.txt")
    val coreMd5 = if (coreRecord.isFile)
        Regex("(?m)^md5: *([0-9a-fA-F]{32})").find(coreRecord.readText())
            ?.groupValues?.get(1) else null
    val core = File(dist, "lib/core/mupen64plus_next_libretro.so")
    // A joey64-core record requires the netplay names; the stock-core
    // fallback record carries "netplay: no" instead (checked in the class).
    val isJoeyCore = coreRecord.isFile &&
        Regex("(?m)^repo: \\S+/joey64-core\\s*$").containsMatchIn(coreRecord.readText())
    md5Checks.set(buildList {
        add("${core.absolutePath}|${coreMd5 ?: "?"}|core-version-linux.txt")
        add("${File(dist, "lib/native/libvosk.so").absolutePath}" +
            "|db80b672b898f2f4db80342bc0551e1a|fetch-vosk.sh")
        for (rel in listOf("bin/joey64", "jre/bin/java", "lib/native/libjoey64host.so",
                "lib/native/libjoey64shell.so", "lib/native/libjoey64sevenz.so",
                "share/joey64/REQUIREMENTS", "share/joey64/SOURCE.txt",
                "share/joey64/VERSION", "share/joey64/core-version-linux.txt",
                "joey64.jvmopts")) {
            add("${File(dist, rel).absolutePath}||presence")
        }
    })
    // librashader's build records its sha256 beside the library; the
    // staged copy must match it (a missing record fails, like a missing md5).
    val libraShaFile = File(hostNativeDir, "liblibrashader_capi.so.sha256")
    val libraSha = if (libraShaFile.isFile)
        Regex("[0-9a-fA-F]{64}").find(libraShaFile.readText())?.value else null
    sha256Checks.set(listOf(
        "${File(dist, "lib/native/liblibrashader_capi.so").absolutePath}|${libraSha ?: "?"}|liblibrashader_capi.so.sha256"))
    coreFile.set(core)
    requireNetplay.set(isJoeyCore)
    coreVersionFile.set(File(dist, "share/joey64/core-version-linux.txt"))
    otherCoreVersionFile.set(rootProject.file("core-version.txt"))
    licenceDir.set(File(dist, "share/joey64/licenses"))
    // Every licence file LinuxLicences.kt names, spelled out here so
    // deleting a text (or an entry's file) fails the check instead of
    // shrinking it. Keep in step with LINUX_OSS_ENTRIES (plus Joey64's
    // own JOEY64_LICENCE entry).
    licenceFiles.set(listOf(
        "joey64.txt", "gpl-3.0.txt",
        "androidx.txt",
        "apache-2.0.txt",
        "apache-commons.txt",
        "ares.txt",
        "compose-multiplatform.txt",
        "cxd4.txt",
        "gliden64.txt",
        "gpl-2.0.txt",
        "gpl-3.0.txt",
        "lgpl-3.0.txt",
        "libnatpmp.txt",
        "libpng.txt",
        "librashader.txt",
        "libretro-common.txt",
        "libretro-database.txt",
        "lightning.txt",
        "lz4.txt",
        "lzma-sdk.txt",
        "miniupnpc.txt",
        "mpl-2.0.txt",
        "mupen64plus.txt",
        "noto-cjk.txt",
        "okio.txt",
        "openjdk.txt",
        "org-json.txt",
        "parallel-rdp.txt",
        "parallel-rsp.txt",
        "protobuf.txt",
        "rcheevos.txt",
        "retroarch-autoconfig.txt",
        "rmg.txt",
        "rsp-hle.txt",
        "rubik-ofl.txt",
        "sdl-gamecontrollerdb.txt",
        "sdl2.txt",
        "skiko.txt",
        "slf4j.txt",
        "sqlite-jdbc.txt",
        "tabler-icons.txt",
        "vosk.txt",
        "xxhash.txt",
        "xz-java.txt",
        "zlib.txt",
        "zstd.txt",
    ))
    forbiddenPaths.set(listOf(
        File(dist, "share/joey64/assets/drivers").absolutePath,
        File(dist, "lib/native/libc++_shared.so").absolutePath,
        File(dist, "lib/native/libadrenotools.so").absolutePath,
    ))
    successMessage.set("Release check: the Linux core and libraries are the recorded ones")
}

val linuxTarball by tasks.registering {
    description = "Build build/dist/$linuxDistName.tar.zst and .tar.gz with SHA256SUMS"
    dependsOn(checkLinuxBundledFiles)
    inputs.dir(linuxDistDir)
    val distRoot = layout.buildDirectory.dir("dist").get().asFile
    outputs.files(File(distRoot, "$linuxDistName.tar.zst"),
        File(distRoot, "$linuxDistName.tar.gz"), File(distRoot, "SHA256SUMS"))
    doLast {
        // Deterministic: sorted names, root ownership, a fixed mtime
        // (SOURCE_DATE_EPOCH, else the fork commit's time).
        val epoch = System.getenv("SOURCE_DATE_EPOCH")?.toLongOrNull() ?: try {
            val p = ProcessBuilder("git", "log", "-1", "--format=%ct")
                .directory(rootProject.projectDir).redirectErrorStream(true).start()
            p.inputStream.bufferedReader().readText().trim().toLong()
                .also { p.waitFor() }
        } catch (e: Exception) { 0L }
        fun run(vararg command: String) {
            val p = ProcessBuilder(*command).directory(distRoot)
                .redirectErrorStream(true).start()
            val out = p.inputStream.bufferedReader().readText()
            check(p.waitFor() == 0) { "${command.joinToString(" ")} failed: $out" }
        }
        val tarArgs = arrayOf("tar", "--sort=name", "--owner=0", "--group=0",
            // The same modes whatever the build's umask was: everyone reads and runs it (thimsy-os's games run as
            // a user of their own), only the owner writes.
            "--mode=u+rw,go-w,a+rX", "--numeric-owner", "--mtime=@$epoch", "-cf", "-", linuxDistName)
        run("bash", "-c", "set -o pipefail; " + tarArgs.joinToString(" ") +
            " | zstd -q -19 -f -o $linuxDistName.tar.zst")
        run("bash", "-c", "set -o pipefail; " + tarArgs.joinToString(" ") +
            " | gzip -n -9 > $linuxDistName.tar.gz")
        run("sh", "-c",
            "sha256sum $linuxDistName.tar.zst $linuxDistName.tar.gz > SHA256SUMS")
        println("linuxTarball at $distRoot/$linuxDistName.tar.zst (+ .tar.gz, SHA256SUMS)")
    }
}
