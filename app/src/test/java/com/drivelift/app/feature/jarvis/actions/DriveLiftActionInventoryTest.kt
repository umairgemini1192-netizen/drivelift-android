package com.drivelift.app.feature.jarvis.actions

import com.drivelift.app.feature.jarvis.harness.NetworkCallTripwireRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class DriveLiftActionInventoryTest {

    @get:Rule
    val tripwire = NetworkCallTripwireRule()

    @Test
    fun inventoryPassesAllValidationRulesAndEveryActionHasTag() {
        val errors = DriveLiftActionInventory.validateInventory()
        assertEquals("Expected zero inventory validation errors: $errors", emptyList<String>(), errors)

        assertTrue("Inventory must not be empty", DriveLiftActionInventory.ALL.isNotEmpty())
        for (action in DriveLiftActionInventory.ALL) {
            assertNotNull("Action ${action.id} must have a tag", action.tag)
            assertTrue("Action ${action.id} must have a non-blank description", action.description.isNotBlank())
            assertTrue("Action ${action.id} must have non-blank undoDetails", action.undoDetails.isNotBlank())
            assertTrue("Action ${action.id} must have a codeAnchor", action.codeAnchor.isNotBlank())
        }
    }

    @Test
    fun validatorRejectsActionWithNoTag() {
        val untagged = JarvisActionSpec(
            id = "test.untagged",
            feature = "Test",
            title = "Untagged test action",
            description = "An action missing its automation tag.",
            category = JarvisActionCategory.SCAN_AND_INDEX,
            tag = null,
            undoable = true,
            undoDetails = "No state changed.",
            codeAnchor = "Test",
        )

        val errors = DriveLiftActionInventory.validateAction(untagged)
        assertTrue(
            "Expected validator to reject an action with no tag, got: $errors",
            errors.any { "must have a tag" in it },
        )
    }

    @Test
    fun noDeleteActionIsTaggedAutomaticOkAndValidatorRejectsIt() {
        for (action in DriveLiftActionInventory.ALL) {
            if (action.category == JarvisActionCategory.DELETE_USER_DATA) {
                assertEquals(
                    "Delete action ${action.id} must be never-automatic",
                    JarvisActionTag.NEVER_AUTOMATIC,
                    action.tag,
                )
            }
            val text = "${action.id} ${action.title} ${action.description}".lowercase()
            if (action.category != JarvisActionCategory.CACHE_AND_TEMP &&
                Regex("\\b(delete|trash|remove|wipe|purge)\\w*").containsMatchIn(text)
            ) {
                assertFalse(
                    "Delete-type action ${action.id} must never be tagged automatic-ok",
                    action.tag == JarvisActionTag.AUTOMATIC_OK,
                )
            }
        }

        val badDelete = JarvisActionSpec(
            id = "test.delete_user_file",
            feature = "Phone Files",
            title = "Delete user photo",
            description = "Deletes a user photo from storage.",
            category = JarvisActionCategory.DELETE_USER_DATA,
            tag = JarvisActionTag.AUTOMATIC_OK,
            undoable = false,
            undoDetails = "Cannot be undone.",
            codeAnchor = "Test",
        )
        val errors = DriveLiftActionInventory.validateAction(badDelete)
        assertTrue(
            "Expected validator to reject delete action tagged automatic-ok, got: $errors",
            errors.any { "never-automatic" in it || "automatic-ok" in it },
        )
    }

    @Test
    fun sendMessageUnlockAndSpendMoneyActionsAreNeverAutomatic() {
        val restrictedCategories = setOf(
            JarvisActionCategory.SEND_MESSAGE_OR_SHARE,
            JarvisActionCategory.UNLOCK_OR_AUTH,
            JarvisActionCategory.SPEND_MONEY,
        )
        for (action in DriveLiftActionInventory.ALL) {
            if (action.category in restrictedCategories) {
                assertEquals(
                    "Restricted action ${action.id} (${action.category}) must be never-automatic",
                    JarvisActionTag.NEVER_AUTOMATIC,
                    action.tag,
                )
            }
        }

        for (category in restrictedCategories) {
            val badAction = JarvisActionSpec(
                id = "test.${category.name.lowercase()}",
                feature = "Test",
                title = "Restricted test action",
                description = "Tests restricted category enforcement.",
                category = category,
                tag = JarvisActionTag.ASK,
                undoable = false,
                undoDetails = "Cannot be undone.",
                codeAnchor = "Test",
            )
            val errors = DriveLiftActionInventory.validateAction(badAction)
            assertTrue(
                "Expected validator to reject $category with tag ASK, got: $errors",
                errors.isNotEmpty(),
            )
        }
    }

    @Test
    fun automaticOkIsAllowedOnlyForDriveLiftCacheAndTempFiles() {
        val automaticActions = DriveLiftActionInventory.ALL.filter {
            it.tag == JarvisActionTag.AUTOMATIC_OK
        }
        assertTrue("Expected at least one cache/temp automatic-ok action", automaticActions.isNotEmpty())
        for (action in automaticActions) {
            assertEquals(
                "Only CACHE_AND_TEMP actions may be automatic-ok (${action.id})",
                JarvisActionCategory.CACHE_AND_TEMP,
                action.category,
            )
            assertFalse(
                "General SafeStorageCleanupExecutor must not be tagged automatic-ok (${action.id})",
                "SafeStorageCleanupExecutor" in action.codeAnchor,
            )
        }

        val desktopDropShare = DriveLiftActionInventory.byId("desktop_drop.share_items")
        assertNotNull("desktop_drop.share_items must exist", desktopDropShare)
        assertEquals(JarvisActionCategory.SEND_MESSAGE_OR_SHARE, desktopDropShare!!.category)
        assertEquals(JarvisActionTag.NEVER_AUTOMATIC, desktopDropShare.tag)

        val driveliftCache = DriveLiftActionInventory.byId("cleaner.clear_drivelift_cache")
        assertNotNull("cleaner.clear_drivelift_cache must exist", driveliftCache)
        assertEquals(JarvisActionTag.ASK, driveliftCache!!.tag)
        assertEquals("DriveLiftCacheCleanupExecutor.execute", driveliftCache.codeAnchor)
        assertFalse(
            "cleaner.clear_drivelift_cache must not reference unrestricted SafeStorageCleanupExecutor",
            "SafeStorageCleanupExecutor" in driveliftCache.codeAnchor,
        )

        assertNull(
            "Fictional combined preview/stream/zip cleanup action must not exist",
            DriveLiftActionInventory.byId("cleaner.clear_media_and_preview_cache"),
        )

        val forgetVideoStream = DriveLiftActionInventory.byId("drive.forget_video_stream")
        assertNotNull("drive.forget_video_stream must exist", forgetVideoStream)
        assertEquals(JarvisActionCategory.CACHE_AND_TEMP, forgetVideoStream!!.category)
        assertEquals(JarvisActionTag.AUTOMATIC_OK, forgetVideoStream.tag)
        assertEquals("AppViewModel.forgetVideoStream / DriveClient.forgetVideoStream", forgetVideoStream.codeAnchor)
        assertFalse(
            "forgetVideoStream must not claim to delete thumbnails",
            "thumbnail" in forgetVideoStream.description.lowercase(),
        )

        val cleanupStaleZips = DriveLiftActionInventory.byId("whatsapp.cleanup_stale_zip_archives")
        assertNotNull("whatsapp.cleanup_stale_zip_archives must exist", cleanupStaleZips)
        assertEquals(JarvisActionCategory.CACHE_AND_TEMP, cleanupStaleZips!!.category)
        assertEquals(JarvisActionTag.AUTOMATIC_OK, cleanupStaleZips.tag)
        assertEquals("FolderZipPreparer.cleanupStaleArchives", cleanupStaleZips.codeAnchor)
        assertFalse(
            "cleanupStaleArchives must not claim to clear thumbnails",
            "thumbnail" in cleanupStaleZips.description.lowercase(),
        )

        val smartRuleNonDelete = DriveLiftActionInventory.byId("intelligence.run_smart_rule")
        assertNotNull("intelligence.run_smart_rule must exist", smartRuleNonDelete)
        assertEquals(JarvisActionCategory.FILE_ORGANIZATION, smartRuleNonDelete!!.category)
        assertEquals(JarvisActionTag.ASK, smartRuleNonDelete.tag)

        val smartRuleMove = DriveLiftActionInventory.byId("intelligence.move_smart_rule")
        assertNotNull("intelligence.move_smart_rule must exist", smartRuleMove)
        assertEquals(JarvisActionCategory.DELETE_USER_DATA, smartRuleMove!!.category)
        assertEquals(JarvisActionTag.NEVER_AUTOMATIC, smartRuleMove.tag)

        val smartRuleScheduleMove = DriveLiftActionInventory.byId("intelligence.schedule_move_smart_rule")
        assertNotNull("intelligence.schedule_move_smart_rule must exist", smartRuleScheduleMove)
        assertEquals(JarvisActionCategory.DELETE_USER_DATA, smartRuleScheduleMove!!.category)
        assertEquals(JarvisActionTag.NEVER_AUTOMATIC, smartRuleScheduleMove.tag)

        val cockpitInlineReply = DriveLiftActionInventory.byId("cockpit.send_inline_reply")
        assertNotNull("cockpit.send_inline_reply must exist", cockpitInlineReply)
        assertEquals(JarvisActionCategory.SEND_MESSAGE_OR_SHARE, cockpitInlineReply!!.category)
        assertEquals(JarvisActionTag.NEVER_AUTOMATIC, cockpitInlineReply.tag)
        assertEquals("CockpitNotificationListener.sendInlineReply", cockpitInlineReply.codeAnchor)

        val badAutomatic = JarvisActionSpec(
            id = "test.auto_move",
            feature = "Phone Files",
            title = "Move user media",
            description = "Moves user media between folders.",
            category = JarvisActionCategory.FILE_ORGANIZATION,
            tag = JarvisActionTag.AUTOMATIC_OK,
            undoable = true,
            undoDetails = "Can be moved back.",
            codeAnchor = "Test",
        )
        val errors = DriveLiftActionInventory.validateAction(badAutomatic)
        assertTrue(
            "Expected validator to reject non-cache action tagged automatic-ok, got: $errors",
            errors.any { "CACHE_AND_TEMP" in it },
        )
    }

    @Test
    fun inventoryCoversAllDriveLiftFeatureAreasAndLookupByIdWorks() {
        val expectedFeatures = setOf(
            "Transfers",
            "Phone Files",
            "Drive Files",
            "Google Photos",
            "Save to DriveLift",
            "Vault",
            "App Lock",
            "Auto Mode",
            "Cleaner",
            "Hibernation",
            "Storage Intelligence",
            "Intelligence Rules",
            "Cockpit",
            "Volume Bubble",
            "Desktop Drop",
            "WhatsApp Sender",
        )
        val actualFeatures = DriveLiftActionInventory.ALL.map { it.feature }.toSet()
        assertEquals(expectedFeatures, actualFeatures)

        for (action in DriveLiftActionInventory.ALL) {
            assertEquals(action, DriveLiftActionInventory.byId(action.id))
        }
        assertNull(DriveLiftActionInventory.byId("nonexistent.action"))
    }

    @Test
    fun scheduledMoveRuleCreationAndEnablingIsNeverAutomatic() {
        val action = DriveLiftActionInventory.byId("intelligence.schedule_move_smart_rule")
        assertNotNull("intelligence.schedule_move_smart_rule must exist", action)
        assertEquals("Intelligence Rules", action!!.feature)
        assertEquals(JarvisActionCategory.DELETE_USER_DATA, action.category)
        assertEquals(JarvisActionTag.NEVER_AUTOMATIC, action.tag)
        assertFalse("Scheduled MOVE_LOCAL rule deletion cannot be undone", action.undoable)
        assertTrue("codeAnchor must reference IntelligenceViewModel.saveRule", "IntelligenceViewModel.saveRule" in action.codeAnchor)
        assertTrue("codeAnchor must reference setRuleEnabled", "setRuleEnabled" in action.codeAnchor)
        assertTrue("codeAnchor must reference SmartRuleScheduler.sync", "SmartRuleScheduler.sync" in action.codeAnchor)
        assertTrue("codeAnchor must reference SmartRuleWorker", "SmartRuleWorker" in action.codeAnchor)
        assertTrue("codeAnchor must reference MOVE_LOCAL", "MOVE_LOCAL" in action.codeAnchor)

        for (disallowedTag in listOf(JarvisActionTag.ASK, JarvisActionTag.AUTOMATIC_OK)) {
            val invalid = action.copy(id = "test.schedule_move_${disallowedTag.name.lowercase()}", tag = disallowedTag)
            val errors = DriveLiftActionInventory.validateAction(invalid)
            assertTrue(
                "Expected validator to reject scheduled MOVE_LOCAL rule with tag $disallowedTag, got: $errors",
                errors.any { "never-automatic" in it },
            )
        }
    }

    @Test
    fun inventoryCopyContainsNoEmojiOrEmDash() {
        for (action in DriveLiftActionInventory.ALL) {
            val fields = listOf(action.feature, action.title, action.description, action.undoDetails)
            for (text in fields) {
                assertFalse("Em-dash is prohibited in ${action.id}: $text", '\u2014' in text)
                assertFalse(
                    "Emoji/surrogate character prohibited in ${action.id}: $text",
                    text.any { Character.isSurrogate(it) },
                )
            }
        }
    }
}
