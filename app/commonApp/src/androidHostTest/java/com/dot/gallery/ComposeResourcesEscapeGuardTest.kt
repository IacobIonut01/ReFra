package com.dot.gallery

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Guard: Compose Multiplatform resources (the composeResources values XML files) are not
 * Android resources. The CMP resource generator only unescapes \n, \t, \uXXXX and
 * \\, and its argument substitution only handles %N$s / %N$d — so Android-style
 * \' and \" render with a literal backslash and %% renders literally. Crowdin's
 * Android XML export writes those escapes, so this test fails the build if they
 * creep back into any composeResources catalog.
 *
 * The XML values are also parsed to catch unsupported placeholders (for example %.1f or a
 * bare %d) and AAPT-style double quotes wrapping a whole value, which CMP renders verbatim.
 *
 * androidMain/res/values* files are real AAPT resources and MUST keep \' — they
 * are excluded, as is everything under build/.
 */
class ComposeResourcesEscapeGuardTest {

    private fun repoRoot(): File {
        var dir = File(System.getProperty("user.dir")).absoluteFile
        repeat(8) {
            if (File(dir, "crowdin.yml").isFile || File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile ?: return dir
        }
        return dir
    }

    private fun isComposeResourcesXml(file: File): Boolean {
        val path = file.invariantSeparatorsPath
        if (!path.contains("/composeResources/")) return false
        if (!Regex("/values[^/]*/[^/]+\\.xml$").containsMatchIn(path)) return false
        val segments = path.split("/")
        if ("build" in segments) return false
        // androidMain/res is AAPT territory, never composeResources — belt & braces.
        val i = segments.indexOf("composeResources")
        if (i > 0 && segments[i - 1] == "res") return false
        return true
    }

    private fun composeResourcesXmlFiles(root: File): List<File> {
        val files = mutableListOf<File>()

        fun visit(dir: File) {
            dir.listFiles()?.forEach { child ->
                when {
                    child.isDirectory -> {
                        if (child.name !in SKIPPED_DIRS) visit(child)
                    }
                    child.isFile && isComposeResourcesXml(child) -> files += child
                }
            }
        }
        visit(root)
        return files
    }

    @Test
    fun composeResourcesHaveNoAndroidStyleEscapes() {
        val root = repoRoot()
        val files = composeResourcesXmlFiles(root)
        val offenders = mutableListOf<String>()

        files.forEach { child ->
            val rel = child.relativeTo(root).invariantSeparatorsPath
            var lastName = "?"
            child.readLines().forEachIndexed { index, line ->
                NAME_REGEX.find(line)?.let { lastName = it.groupValues[1] }
                // \' or \" not itself escaped (a preceding backslash means \\
                // is an escaped literal backslash and the quote is plain text).
                QUOTE_ESCAPE_REGEX.findAll(line).forEach { m ->
                    offenders += "$rel:${index + 1}: $lastName: ${m.value}"
                }
                if (line.contains("%%")) {
                    offenders += "$rel:${index + 1}: $lastName: %%"
                }
            }
        }

        assertTrue(
            "Scanned ${files.size} composeResources XML files. Found Android-style escapes " +
                "that Compose Multiplatform renders literally (use plain ' and \", single %):\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    @Test
    fun composeResourcesUseOnlyCmpPlaceholdersAndNoAaptQuotes() {
        val root = repoRoot()
        val files = composeResourcesXmlFiles(root)
        val builder = DocumentBuilderFactory.newInstance().newDocumentBuilder()
        val offenders = mutableListOf<String>()

        files.forEach { child ->
            val rel = child.relativeTo(root).invariantSeparatorsPath
            val resources = builder.parse(child).documentElement
            resources.childElements().forEach { element ->
                when (element.tagName) {
                    "string" -> checkValue(rel, element.getAttribute("name"), element.textContent, offenders)
                    "plurals", "string-array" -> element.childElements("item").forEach { item ->
                        checkValue(rel, element.getAttribute("name"), item.textContent, offenders)
                    }
                }
            }
        }

        assertTrue(
            "Scanned ${files.size} composeResources XML files. Compose Multiplatform renders " +
                "these values incorrectly. Use %1\$s / %1\$d placeholders (pre-format numbers " +
                "in Kotlin) and drop the wrapping double quotes:\n" +
                offenders.joinToString("\n"),
            offenders.isEmpty(),
        )
    }

    private fun checkValue(rel: String, name: String, text: String, offenders: MutableList<String>) {
        PLACEHOLDER_REGEX.findAll(text)
            .filter { !CMP_PLACEHOLDER_REGEX.matches(it.value) }
            .forEach { offenders += "$rel: $name: unsupported placeholder ${it.value}" }
        val trimmed = text.trim()
        if (trimmed.length >= 2 && trimmed.startsWith('"') && trimmed.endsWith('"')) {
            offenders += "$rel: $name: value wrapped in AAPT double quotes"
        }
    }

    private fun Element.childElements(tagName: String? = null): List<Element> {
        val nodes = childNodes
        return (0 until nodes.length)
            .mapNotNull { nodes.item(it) as? Element }
            .filter { tagName == null || it.tagName == tagName }
    }

    private companion object {
        val NAME_REGEX = Regex("""name="([^"]+)"""")
        val QUOTE_ESCAPE_REGEX = Regex("""(?<!\\)\\['"]""")
        val PLACEHOLDER_REGEX = Regex("""%(\d+\$)?[-#+0,(]*\d*(\.\d+)?[a-zA-Z]""")
        val CMP_PLACEHOLDER_REGEX = Regex("""%\d+\$[ds]""")
        val SKIPPED_DIRS = setOf(".git", "build", ".gradle", "node_modules", ".idea", ".cxx")
    }
}
