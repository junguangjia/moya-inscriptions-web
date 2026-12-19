package com.artvenn.app

import com.artvenn.app.data.TimelineDirectory
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Acceptance criterion 8 and M32 on the assembled release variant: its APK (every entry: the dex
 * class and string tables, the binary manifest, resources.arsc, compiled XML and assets) and its
 * merged manifest contain no QA class, QA data, QA media or QA label, no Development link scheme,
 * no loopback default, no loopback network-security domain and no cleartext permission.
 * app/build.gradle.kts passes the release APK and merged manifest to `testDebugUnitTest` (which
 * therefore assembles the release variant first); other test tasks skip this check.
 */
class ReleaseVariantContentTest {
    private val apkDirectory = System.getProperty(APK_PROPERTY)?.let(::File)
    private val manifest = System.getProperty(MANIFEST_PROPERTY)?.let(::File)

    @Test
    fun `the release APK carries no QA code, data, media, Development scheme or loopback`() {
        assumeTrue("The release APK is wired into testDebugUnitTest only", apkDirectory != null)
        val apks = apkDirectory!!.listFiles { file -> file.extension == "apk" }.orEmpty()
        assertEquals("one release APK in $apkDirectory", 1, apks.size)
        val findings = ReleaseContentScan.scan(apks.single())
        assertEquals(emptyList<String>(), findings)
    }

    @Test
    fun `a configured distribution contains only the public timeline projection`() {
        assumeTrue("Only the assembled release is checked", apkDirectory != null)
        val apk = apkDirectory!!.listFiles { file -> file.extension == "apk" }.orEmpty().single()
        ZipFile(apk).use { zip ->
            val path = "assets/" + TimelineDirectory.ASSET
            val entry = zip.getEntry(path)
            if (entry == null) {
                assertTrue("Missing public directory", !java.lang.Boolean.getBoolean("artvenn.releaseTimelineRequired"))
                return
            }
            val directory = checkNotNull(TimelineDirectory.read { zip.getInputStream(entry) })
            assertTrue(directory.timeline.entries.isNotEmpty())
            assertTrue(directory.timeline.entries.all { it.media == null && it.catalogId == null })
        }
    }

    @Test
    fun `the release APK contains the compiled baseline profile and metadata`() {
        assumeTrue("The release APK is wired into testDebugUnitTest only", apkDirectory != null)
        val apk = apkDirectory!!.listFiles { file -> file.extension == "apk" }.orEmpty().single()
        ZipFile(apk).use { zip ->
            for (path in listOf("assets/dexopt/baseline.prof", "assets/dexopt/baseline.profm")) {
                assertTrue("Missing or empty $path", (zip.getEntry(path)?.size ?: 0L) > 0L)
            }
        }
    }

    @Test
    fun `the release merged manifest has one launcher, opt-in exact Web links and no cleartext traffic`() {
        assumeTrue("The release manifest is wired into testDebugUnitTest only", manifest != null)
        val text = manifest!!.readText()
        assertEquals(1, Regex("android.intent.category.LAUNCHER").findAll(text).count())
        assertTrue(text.contains("android:usesCleartextTraffic=\"false\""))
        assertTrue(!text.contains("android:usesCleartextTraffic=\"true\""))
        val appLinksHost = System.getProperty(APP_LINKS_HOST_PROPERTY).orEmpty()
        if (appLinksHost.isEmpty()) {
            assertTrue(!text.contains("android:scheme="))
            assertTrue(!text.contains("android.intent.action.VIEW"))
        } else {
            val document = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
                .newDocumentBuilder().parse(manifest)
            val filters = document.documentElement.getElementsByTagName("intent-filter")
            val viewFilters = (0 until filters.length).map { filters.item(it) as Element }.filter {
                it.androidValues("action", "name") == listOf("android.intent.action.VIEW")
            }
            val filter = viewFilters.single()
            val activity = filter.parentNode as Element
            assertTrue(activity.getAttributeNS(ANDROID_NS, "name") in setOf(".MainActivity", "com.artvenn.app.MainActivity"))
            assertEquals("true", filter.getAttributeNS(ANDROID_NS, "autoVerify"))
            assertEquals(setOf("android.intent.category.DEFAULT", "android.intent.category.BROWSABLE"), filter.androidValues("category", "name").toSet())
            assertEquals(listOf("http", "https"), filter.androidValues("data", "scheme").sorted())
            assertEquals(listOf(appLinksHost), filter.androidValues("data", "host"))
            assertEquals(emptyList<String>(), filter.androidValues("data", "port"))
            assertEquals(listOf("/"), filter.androidValues("data", "path"))
            assertEquals(listOf("/catalog/"), filter.androidValues("data", "pathPrefix"))
        }
        for (forbidden in ReleaseContentScan.FORBIDDEN_TEXT) assertTrue(forbidden, !text.contains(forbidden))
    }

    @Test
    fun `the scan finds QA entries and strings in UTF-8 and UTF-16`() {
        val apk = Files.createTempFile("synthetic", ".apk").toFile()
        try {
            ZipOutputStream(apk.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("classes.dex"))
                zip.write((
                    "dex\nLcom/artvenn/app/qa/QaShellActivity;\u0000http://127.0.0.1:3001" +
                        "\u0000Lcom/artvenn/app/benchmark/SignedInSeedReceiver;"
                ).toByteArray())
                zip.putNextEntry(ZipEntry("AndroidManifest.xml"))
                zip.write((
                    "artvenn-dev\u0000com.artvenn.app.benchmark.BenchmarkActivationActivity"
                ).toByteArray(Charsets.UTF_16LE))
                zip.putNextEntry(ZipEntry("resources.arsc"))
                zip.write("由于艺 QA".toByteArray(Charsets.UTF_8))
                zip.putNextEntry(ZipEntry("assets/qa/scenarios.json"))
                zip.write("{}".toByteArray())
                zip.putNextEntry(ZipEntry("classes2.dex"))
                zip.write("okhttp3 localhost".toByteArray())
            }
            assertEquals(
                listOf(
                    "classes.dex: 127.0.0.1",
                    "classes.dex: Lcom/artvenn/app/qa/",
                    "classes.dex: Lcom/artvenn/app/benchmark/",
                    "AndroidManifest.xml: artvenn-dev",
                    "AndroidManifest.xml: com.artvenn.app.benchmark.",
                    "resources.arsc: 由于艺 QA",
                    "assets/qa/scenarios.json: QA asset",
                ),
                ReleaseContentScan.scan(apk),
            )
        } finally {
            apk.delete()
        }
    }

    private fun Element.androidValues(tag: String, attribute: String): List<String> {
        val nodes = getElementsByTagName(tag)
        return (0 until nodes.length).mapNotNull {
            (nodes.item(it) as Element).getAttributeNS(ANDROID_NS, attribute).takeIf(String::isNotEmpty)
        }
    }

    private companion object {
        const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
        const val APP_LINKS_HOST_PROPERTY = "artvenn.releaseAppLinksHost"
        const val APK_PROPERTY = "artvenn.releaseApkDirectory"
        const val MANIFEST_PROPERTY = "artvenn.releaseMergedManifest"
    }
}

/** A byte-level scan of an APK for the Development-only content of the debug build. */
internal object ReleaseContentScan {
    /**
     * Strings only Development content holds: the link scheme, the loopback defaults and the debug
     * network-security domains, the QA package (as a dex type and as a component name), the QA
     * media origin, the QA launcher label and its resource name, and the debug `domain-config`.
     */
    val FORBIDDEN_TEXT = listOf(
        "artvenn-dev",
        "127.0.0.1",
        "qa.localhost",
        "Lcom/artvenn/app/qa/",
        "com.artvenn.app.qa",
        "Lcom/artvenn/app/benchmark/",
        "com.artvenn.app.benchmark.",
        "由于艺 QA",
        "qa_launcher_label",
        "domain-config",
    )

    private val patterns: List<Pair<String, List<String>>> = FORBIDDEN_TEXT.map { text ->
        // Dex (MUTF-8), resources.arsc and compiled XML string pools use UTF-8 or UTF-16LE.
        text to listOf(Charsets.UTF_8, Charsets.UTF_16LE).map { String(text.toByteArray(it), Charsets.ISO_8859_1) }
    }

    /** Each finding as `entry: pattern`, in entry order then pattern order. */
    fun scan(apk: File): List<String> {
        val findings = mutableListOf<String>()
        ZipFile(apk).use { zip ->
            for (entry in zip.entries()) {
                if (entry.isDirectory) continue
                if (entry.name.startsWith("assets/qa/")) {
                    findings += "${entry.name}: QA asset"
                    continue
                }
                // ISO-8859-1 maps each byte to one char, so String.indexOf searches the raw bytes.
                val bytes = String(zip.getInputStream(entry).use { it.readBytes() }, Charsets.ISO_8859_1)
                for ((text, encodings) in patterns) {
                    if (encodings.any { bytes.contains(it) }) findings += "${entry.name}: $text"
                }
            }
        }
        return findings
    }
}
