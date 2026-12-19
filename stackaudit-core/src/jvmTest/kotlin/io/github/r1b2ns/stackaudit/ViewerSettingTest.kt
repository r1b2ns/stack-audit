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
import kotlin.test.assertNull

class ViewerSettingTest {
    @AfterTest
    fun tearDown() = runBlocking { StackAudit.stop() }

    @Test
    fun viewerSettingsAreSavedAndKeptApartFromEngineSettings() {
        assertNull(StackAudit.viewerSetting("star.enabled"))
        StackAudit.saveViewerSetting("star.enabled", "false")
        assertNull(StackAudit.viewerSetting("star.enabled"))

        val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties(), StackAuditDatabase.Schema)
        StackAudit.start(StackAuditConfig.build {}, driver, PlainCipher, Dispatchers.IO) { 1_700_000_000_000L }
        assertNull(StackAudit.viewerSetting("star.enabled"))
        StackAudit.saveViewerSetting("star.enabled", "false")
        StackAudit.saveViewerSetting("storage_limit", "1")
        assertEquals("false", StackAudit.viewerSetting("star.enabled"))
        assertEquals("1", StackAudit.viewerSetting("storage_limit"))
        assertEquals(StackAuditConfig.build {}.maxStorage, runBlocking { StackAudit.storageLimit.first() })
    }
}
