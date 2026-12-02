package com.artvenn.app

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Acceptance criterion 8: no Production host anywhere in `apps/android/`. A deny-list of the
 * Production domains cannot be kept without writing them into a tracked file, so every `http://` or
 * `https://` literal in the Android sources, resources, assets, build files and Markdown must name
 * a loopback host (127.0.0.1, [::1], localhost, `*.localhost`), a reserved test host (`*.test`,
 * `*.invalid`, `*.example`), an XML namespace (schemas.android.com, www.w3.org) or one of the
 * official documentation and license hosts below. Untracked local configuration
 * (`local.properties`, which supplies the release origins) and build output are not scanned.
 */
class HostLiteralTest {
    // The test runs in the app module (apps/android/ArtVenn/app).
    private val android = File("../..").canonicalFile

    @Test
    fun `every URL literal under apps-android names a loopback, test, namespace or documentation host`() {
        assertTrue("apps/android not found from ${File(".").canonicalPath}", File(android, "ArtVenn/settings.gradle.kts").isFile)
        val files = scannedFiles(android)
        assertTrue(files.size > 100)
        val violations = files.flatMap { file ->
            val relative = file.relativeTo(android).path
            URL.findAll(file.readText()).mapNotNull { match ->
                val host = host(match.groupValues[1])
                if (allowed(host)) null else "$relative: ${match.value}"
            }.toList()
        }
        assertEquals(emptyList<String>(), violations)
    }

    @Test
    fun `the host rule refuses a non-test host and accepts the allowed ones`() {
        val hosts = listOf(
            "http://127.0.0.1:3001/v1", "http://[::1]:8080", "https://qa.localhost/docs", "http://localhost:3000",
            "https://media.example.test/a.webp?sig=synthetic", "https://backend.example.invalid", "https://user@media.example.test",
            "http://schemas.android.com/apk/res/android", "http://www.w3.org/2000/svg", "https://developer.android.com/x", "https://",
        ).map { host(URL.find(it)!!.groupValues[1]) }
        assertTrue(hosts.all(::allowed))
        // Built by concatenation so that this file itself holds no such literal.
        val scheme = "https:"
        for (refused in listOf("$scheme//www.example.com/", "$scheme//media.example.test.cdn.net/x", "$scheme//localhost.evil.net", "$scheme//\$origin/x")) {
            assertTrue(refused, !allowed(host(URL.find(refused)!!.groupValues[1])))
        }
    }

    private companion object {
        val URL = Regex("""https?://([^\s"'<>()`\\]*)""")

        val TEXT = setOf("kt", "kts", "java", "xml", "json", "toml", "properties", "pro", "md", "txt", "svg", "bat", "gradle", "mjs")
        val SKIPPED_DIRECTORIES = setOf("build", ".gradle", ".kotlin", ".idea", ".cxx", "captures")
        val SKIPPED_FILES = setOf("local.properties")

        val NAMESPACES = setOf("schemas.android.com", "www.w3.org")
        val DOCUMENTATION = setOf(
            "developer.android.com", "docs.gradle.org", "kotlinlang.org", "ktor.io", "github.com", "www.apache.org",
            "robolectric.org", "square.github.io", "coil-kt.github.io",
        )

        fun scannedFiles(root: File): List<File> = root.walkTopDown()
            .onEnter { it.name !in SKIPPED_DIRECTORIES }
            .filter { it.isFile && it.name !in SKIPPED_FILES && (it.extension in TEXT || it.name == "gradlew") }
            .toList()

        /** The host of a URL's remainder after the scheme: no user info, port, path, query or fragment. */
        fun host(rest: String): String {
            val authority = rest.substringBefore('/').substringBefore('?').substringBefore('#').substringAfterLast('@')
            return if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')
        }

        fun allowed(host: String): Boolean = host.isEmpty() ||
            host == "127.0.0.1" || host == "[::1]" || host == "localhost" || host.endsWith(".localhost") ||
            host.endsWith(".test") || host.endsWith(".invalid") || host.endsWith(".example") ||
            host in NAMESPACES || host in DOCUMENTATION
    }
}
