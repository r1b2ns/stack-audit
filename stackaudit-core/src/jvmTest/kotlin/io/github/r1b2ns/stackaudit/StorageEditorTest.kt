package io.github.r1b2ns.stackaudit

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.r1b2ns.stackaudit.db.StackAuditDatabase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.util.Properties
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StorageEditorTest {
    private val now = 1_700_000_000_000L
    private val signer = TestSigner()

    private class MapEditor(
        val stores: MutableMap<String, MutableMap<String, String>>,
        val rejected: Set<String> = emptySet(),
    ) : StorageEditor {
        override fun canEdit(
            store: String,
            key: String,
        ): Boolean = store in stores && key !in rejected

        override fun write(
            store: String,
            key: String,
            value: String,
        ): Boolean {
            if (value == "invalid") return false
            stores.getValue(store)[key] = value
            return true
        }
    }

    private fun start(configure: StackAuditConfig.Builder.() -> Unit = {}) {
        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), StackAuditDatabase.Schema)
        StackAudit.start(StackAuditConfig.build(configure), driver, PlainCipher, Dispatchers.IO) { now }
    }

    @AfterTest
    fun tearDown() =
        runBlocking {
            StackAudit.unregisterStorageEditor("user_defaults")
            StackAudit.stop()
        }

    @Test
    fun editWritesThroughTheRegisteredEditorAndIsAudited() =
        runBlocking<Unit> {
            start()
            val stores = mutableMapOf("standard" to mutableMapOf("theme" to "light"))
            StackAudit.registerStorageEditor("user_defaults", MapEditor(stores))

            assertTrue(StackAudit.canEditStorage("user_defaults", "standard", "theme"))
            assertTrue(StackAudit.editStorage("user_defaults", "standard", "theme", "dark"))
            assertEquals("dark", stores.getValue("standard")["theme"])

            StackAudit.flush()
            val titles = StackAudit.events(Category.Audit).first().map { it.title }
            assertTrue("storage edited: standard theme" in titles, titles.toString())
        }

    @Test
    fun failedWriteIsNotAudited() =
        runBlocking<Unit> {
            start()
            val stores = mutableMapOf("standard" to mutableMapOf("count" to "1"))
            StackAudit.registerStorageEditor("user_defaults", MapEditor(stores))

            assertFalse(StackAudit.editStorage("user_defaults", "standard", "count", "invalid"))
            assertEquals("1", stores.getValue("standard")["count"])

            StackAudit.flush()
            val titles = StackAudit.events(Category.Audit).first().map { it.title }
            assertFalse(titles.any { it.startsWith("storage edited") }, titles.toString())
        }

    @Test
    fun unknownSourceStoreOrKeyCannotBeEdited() =
        runBlocking<Unit> {
            start()
            val stores = mutableMapOf("standard" to mutableMapOf("blob" to "x"))
            StackAudit.registerStorageEditor("user_defaults", MapEditor(stores, rejected = setOf("blob")))

            assertFalse(StackAudit.canEditStorage("shared_preferences", "standard", "theme"))
            assertFalse(StackAudit.canEditStorage("user_defaults", "other", "theme"))
            assertFalse(StackAudit.canEditStorage("user_defaults", "standard", "blob"))
            assertFalse(StackAudit.canEditStorage("user_defaults", "standard", null))
            assertFalse(StackAudit.editStorage("user_defaults", "standard", "blob", "y"))
            assertEquals("x", stores.getValue("standard")["blob"])
        }

    @Test
    fun unregisteredEditorStopsEditing() =
        runBlocking<Unit> {
            start()
            StackAudit.registerStorageEditor("user_defaults", MapEditor(mutableMapOf("standard" to mutableMapOf())))
            StackAudit.unregisterStorageEditor("user_defaults")
            assertFalse(StackAudit.canEditStorage("user_defaults", "standard", "theme"))
        }

    @Test
    fun editingNeedsTheEditStorageScopeUnderHandshake() =
        runBlocking<Unit> {
            start { access = Access.Handshake(signer.publicKey) }
            val stores = mutableMapOf("standard" to mutableMapOf("theme" to "light"))
            StackAudit.registerStorageEditor("user_defaults", MapEditor(stores))

            StackAudit.handshake(signer.token(scope = listOf("read", "flags"), iat = now, exp = now + 60_000))
            assertFalse(StackAudit.canEditStorage("user_defaults", "standard", "theme"))
            assertFalse(StackAudit.editStorage("user_defaults", "standard", "theme", "dark"))
            assertEquals("light", stores.getValue("standard")["theme"])

            StackAudit.handshake(signer.token(scope = listOf("read", "edit_storage"), iat = now, exp = now + 60_000))
            assertTrue(StackAudit.editStorage("user_defaults", "standard", "theme", "dark"))
            assertEquals("dark", stores.getValue("standard")["theme"])
        }

    @Test
    fun editingIsOffWhenAccessIsHidden() =
        runBlocking<Unit> {
            start { access = Access.Hidden }
            StackAudit.registerStorageEditor("user_defaults", MapEditor(mutableMapOf("standard" to mutableMapOf())))
            assertFalse(StackAudit.canEditStorage("user_defaults", "standard", "theme"))
        }
}
