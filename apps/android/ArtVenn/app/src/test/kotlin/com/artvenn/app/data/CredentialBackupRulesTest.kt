package com.artvenn.app.data

import android.app.Application
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.w3c.dom.Element

/**
 * Criterion 4 and ruling 1: app backup and device transfer exclude the credential store. The
 * manifest disables backup and names both rule files; each rule set excludes every domain and
 * includes none; the store sits in `noBackupFilesDir`, which the platform never backs up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CredentialBackupRulesTest {
    // The test runs in the app module (apps/android/ArtVenn/app).
    private val main = File("src/main")
    private val android = "http://schemas.android.com/apk/res/android"

    private fun parse(file: File): Element {
        assertTrue("${file.path} not found from ${File(".").canonicalPath}", file.isFile)
        val factory = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        return factory.newDocumentBuilder().parse(file).documentElement
    }

    private fun Element.children(name: String): List<Element> {
        val nodes = getElementsByTagName(name)
        return (0 until nodes.length).map { nodes.item(it) as Element }
    }

    @Test
    fun theManifestDisablesBackupAndNamesBothRuleFiles() {
        val application = parse(File(main, "AndroidManifest.xml")).children("application").single()
        assertEquals("false", application.getAttributeNS(android, "allowBackup"))
        assertEquals("@xml/data_extraction_rules", application.getAttributeNS(android, "dataExtractionRules"))
        assertEquals("@xml/backup_rules", application.getAttributeNS(android, "fullBackupContent"))
        val context = ApplicationProvider.getApplicationContext<Application>()
        assertEquals(0, context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)
        System.getProperty("artvenn.releaseMergedManifest")?.let(::File)?.takeIf { it.isFile }?.let { merged ->
            assertEquals("false", parse(merged).children("application").single().getAttributeNS(android, "allowBackup"))
        }
    }

    @Test
    fun cloudBackupAndDeviceTransferExcludeEveryDomain() {
        val rules = parse(File(main, "res/xml/data_extraction_rules.xml"))
        val domains = setOf(
            "root", "file", "database", "sharedpref", "external",
            "device_root", "device_file", "device_database", "device_sharedpref",
        )
        for (section in listOf("cloud-backup", "device-transfer")) {
            val element = rules.children(section).single()
            assertTrue(element.children("include").isEmpty())
            val excluded = element.children("exclude").filter { it.getAttribute("path") == "." }.map { it.getAttribute("domain") }.toSet()
            assertEquals(section, domains, excluded)
        }
    }

    @Test
    fun legacyFullBackupExcludesEveryDomain() {
        val rules = parse(File(main, "res/xml/backup_rules.xml"))
        assertTrue(rules.children("include").isEmpty())
        val excluded = rules.children("exclude").filter { it.getAttribute("path") == "." }.map { it.getAttribute("domain") }.toSet()
        assertEquals(setOf("root", "file", "database", "sharedpref", "external"), excluded)
    }

    @Test
    fun theStoreIsInTheNoBackupDirectory() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val store = CredentialFiles.store(context)
        assertEquals(context.noBackupFilesDir.canonicalFile, store.parentFile!!.parentFile!!.canonicalFile)
        assertTrue(!store.canonicalPath.startsWith(context.filesDir.canonicalPath + File.separator))
        assertTrue(!store.canonicalPath.startsWith(context.cacheDir.canonicalPath + File.separator))
    }
}
