import java.util.Properties
import java.util.zip.ZipFile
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
        File(bin, "joey64").setExecutable(true)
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
            appendLine("versionName=" + providers.gradleProperty("joey64.versionName").get())
            appendLine("versionCode=" + providers.gradleProperty("joey64.versionCode").get())
            appendLine("gitCommit=" + git("rev-parse", "--short=10", "HEAD").ifEmpty { "unknown" })
            appendLine("gitDirty=" + git("status", "--porcelain", "--untracked-files=no").isNotEmpty())
            appendLine("buildTime=" + System.currentTimeMillis())
            appendLine("translations=" + translations.joinToString(","))
            appendLine("ssDevId=" + scramble(local.getProperty("screenscraper.devId", "")))
            appendLine("ssDevPassword=" + scramble(local.getProperty("screenscraper.devPassword", "")))
            // Item 12 section 8: Linux tarballs live on the fork's releases.
            appendLine("updateFeed=https://api.github.com/repos/KristopherTadlock/joey64")
        })
    }
}
sourceSets.main { resources.srcDir(buildInfoProps) }
