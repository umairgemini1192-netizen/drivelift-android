package com.drivelift.app.feature.jarvis.records

import android.content.Context
import android.content.pm.ApplicationInfo
import androidx.test.core.app.ApplicationProvider
import com.drivelift.app.R
import com.drivelift.app.feature.jarvis.harness.NetworkCallTripwireRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ActionRecordBackupExclusionTest {

    @get:Rule
    val tripwire = NetworkCallTripwireRule()

    @Test
    fun backupRulesXmlAndManifestExcludeJarvisActionRecords() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // App-wide allowBackup is disabled.
        assertEquals(0, context.applicationInfo.flags and ApplicationInfo.FLAG_ALLOW_BACKUP)

        // Default storage directory lives under Android's noBackupFilesDir.
        val defaultDir = ActionRecordStore.defaultDir(context)
        assertTrue(
            "ActionRecordStore dir must be inside noBackupFilesDir: ${defaultDir.absolutePath}",
            defaultDir.canonicalPath.startsWith(context.noBackupFilesDir.canonicalPath),
        )

        // backup_rules.xml excludes jarvis action records.
        val backupExcludes = readExcludes(context, R.xml.backup_rules)
        assertTrue(
            "backup_rules.xml must exclude jarvis/: $backupExcludes",
            backupExcludes.any { it.second.contains("jarvis/") },
        )

        // data_extraction_rules.xml excludes jarvis action records for cloud backup and device transfer.
        val extractionExcludes = readExcludes(context, R.xml.data_extraction_rules)
        assertTrue(
            "data_extraction_rules.xml must exclude jarvis/: $extractionExcludes",
            extractionExcludes.any { it.second.contains("jarvis/") },
        )
    }

    private fun readExcludes(context: Context, xmlResId: Int): List<Pair<String, String>> {
        val excludes = mutableListOf<Pair<String, String>>()
        context.resources.getXml(xmlResId).use { parser ->
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG && parser.name == "exclude") {
                    val domain = parser.getAttributeValue(null, "domain").orEmpty()
                    val path = parser.getAttributeValue(null, "path").orEmpty()
                    excludes.add(domain to path)
                }
                event = parser.next()
            }
        }
        return excludes
    }
}
