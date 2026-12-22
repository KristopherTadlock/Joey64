package com.joeysretro.joey64.linux

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Item 14: the parity checklist stays in step with the plan's parity map. */
class ParityChecklistTest {
    private fun repoFile(path: String): File {
        var dir = File(".").canonicalFile
        while (true) {
            val f = File(dir, path)
            if (f.isFile) return f
            dir = dir.parentFile ?: error("cannot find $path from ${File(".").canonicalPath}")
        }
    }
    private fun norm(s: String) = s.replace("`", "").replace(Regex("\\s+"), " ").trim().lowercase()

    @Test fun everyPlanRowIsInTheChecklistWithStatusAndEvidence() {
        val plan = repoFile("docs/linux/design/00-plan.md").readLines()
        val features = mutableListOf<String>()
        var inMap = false
        for (line in plan) {
            if (line.startsWith("## Parity map")) { inMap = true; continue }
            if (inMap && line.startsWith("## ")) break
            if (inMap && line.startsWith("|") && !line.contains("---") &&
                !line.contains("Feature (port design")) {
                features += line.trim('|').split('|')[0].trim()
            }
        }
        assertTrue("plan parity map parsed", features.size >= 30)
        val checklist = repoFile("docs/linux/parity-checklist.md").readLines()
            .filter { it.startsWith("|") && !it.contains("---") && !it.contains("| Feature |") }
            .map { line -> line.trim('|').split('|').map { it.trim() } }
        val byFeature = checklist.associateBy { norm(it[0]) }
        for (feature in features) {
            val row = byFeature[norm(feature)]
            assertTrue("checklist row for: $feature", row != null)
            row!!
            assertTrue("owning item for $feature", row[1].isNotEmpty())
            assertTrue("status form for $feature: ${row[2]}",
                row[2] == "same" || row[2].startsWith("Linux way: ") ||
                    row[2].startsWith("decided exception: "))
            assertTrue("evidence for $feature", row[3].isNotEmpty())
            assertTrue("devices for $feature", row[4].isNotEmpty())
        }
    }
}
