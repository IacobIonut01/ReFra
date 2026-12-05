package com.dot.gallery.core.presentation.components

import java.io.File
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * navigation-compose 2.10 added separate predictive-back transitions on `NavHost`,
 * defaulting to fadeIn + scaleOut(targetScale = 0.7f). Without explicit
 * `predictivePopEnterTransition` / `predictivePopExitTransition` arguments every
 * predictive back gesture shrinks the outgoing screen into the centre instead of
 * running our fades, so this scan requires both on every `NavHost` call.
 */
class NavHostPredictiveBackTransitionsTest {

    private val navHostCall = Regex("""\bNavHost\s*\(""")

    @Test
    fun `every NavHost passes explicit predictive pop transitions`() {
        val root = repoRoot() ?: error("Could not locate repo root from ${System.getProperty("user.dir")}")
        val appDir = File(root, "app")
        assertTrue("app/ directory not found under $root", appDir.isDirectory)

        val callSites = mutableListOf<Pair<File, Int>>()
        val offenders = mutableListOf<String>()

        appDir.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { isProductionSourceSet(it) }
            .forEach { file ->
                val lines = file.readLines()
                lines.forEachIndexed { index, line ->
                    val trimmed = line.trim()
                    if (!navHostCall.containsMatchIn(line)) return@forEachIndexed
                    if (trimmed.startsWith("import")) return@forEachIndexed
                    if (trimmed.contains("fun NavHost")) return@forEachIndexed
                    callSites += file to index + 1
                    val args = balancedArguments(lines, index)
                    if (!args.contains("predictivePopEnterTransition") ||
                        !args.contains("predictivePopExitTransition")
                    ) {
                        offenders += "${file.relativeTo(root)}:${index + 1}"
                    }
                }
            }

        assertTrue(
            "Expected at least 3 NavHost call sites under app/, found ${callSites.size}",
            callSites.size >= 3
        )
        assertTrue(
            "navigation-compose 2.10 defaults predictive back to fadeIn + scaleOut(0.7f), " +
                "which shrinks the outgoing screen into the centre. Every NavHost must pass " +
                "predictivePopEnterTransition and predictivePopExitTransition. Offenders:\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty()
        )
    }

    private fun repoRoot(): File? {
        var dir = File(System.getProperty("user.dir") ?: ".").absoluteFile
        repeat(10) {
            if (File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile ?: return null
        }
        return null
    }

    private fun isProductionSourceSet(file: File): Boolean {
        val path = file.invariantSeparatorsPath
        if (path.contains("/build/")) return false
        val match = Regex("""/src/([^/]+)/""").find(path) ?: return false
        val sourceSet = match.groupValues[1]
        if (!sourceSet.endsWith("Main") && sourceSet != "main") return false
        return sourceSet !in setOf(
            "androidHostTest", "androidDeviceTest", "androidTest", "test", "commonTest"
        )
    }

    private fun balancedArguments(lines: List<String>, startIndex: Int): String {
        val sb = StringBuilder()
        var depth = 0
        var started = false
        for (i in startIndex until lines.size) {
            for (c in lines[i]) {
                if (c == '(') {
                    depth++
                    started = true
                } else if (c == ')') {
                    depth--
                }
                if (started) sb.append(c)
                if (started && depth == 0) return sb.toString()
            }
            if (started) sb.append('\n')
        }
        return sb.toString()
    }
}
