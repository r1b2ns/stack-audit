package io.github.r1b2ns.stackaudit.storage

import io.github.r1b2ns.stackaudit.StorageChange
import io.github.r1b2ns.stackaudit.StorageOperation
import io.github.r1b2ns.stackaudit.StorageRecorder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SharedPreferencesStoresTest {
    private class Recorder : StorageRecorder {
        override val isCapturingStorage: Boolean = true
        val changes = mutableListOf<StorageChange>()

        override fun record(change: StorageChange) {
            changes += change
        }
    }

    private fun fixture(): Triple<SharedPreferencesStores, FakePreferences, Recorder> {
        val fake =
            FakePreferences().apply {
                values["name"] = "Ana"
                values["launches"] = 5
                values["big"] = 10L
                values["ratio"] = 1.5f
                values["onboarded"] = false
                values["tags"] = setOf("a", "b")
            }
        val recorder = Recorder()
        val stores = SharedPreferencesStores()
        stores.add("settings", fake.audited("settings", recorder))
        return Triple(stores, fake, recorder)
    }

    @Test
    fun listsStoresAndSortedEntriesWithTypes() {
        val (stores, _, _) = fixture()
        stores.add("another", FakePreferences())
        assertEquals(listOf("another", "settings"), stores.stores())
        val entries = stores.entries("settings")
        assertEquals(listOf("big", "launches", "name", "onboarded", "ratio", "tags"), entries.map { it.key })
        assertEquals(listOf("Long", "Int", "String", "Boolean", "Float", "StringSet"), entries.map { it.valueType })
        assertEquals("[a, b]", entries.last().value)
        assertTrue(stores.entries("missing").isEmpty())
    }

    @Test
    fun writesConvertToTheStoredType() {
        val (stores, fake, _) = fixture()
        assertTrue(stores.write("settings", "launches", " 42 "))
        assertTrue(stores.write("settings", "big", "9000000000"))
        assertTrue(stores.write("settings", "ratio", "2.25"))
        assertTrue(stores.write("settings", "onboarded", "YES"))
        assertTrue(stores.write("settings", "name", " Bia "))
        assertTrue(stores.write("settings", "fresh", "new"))
        assertEquals(42, fake.values["launches"])
        assertEquals(9_000_000_000L, fake.values["big"])
        assertEquals(2.25f, fake.values["ratio"])
        assertEquals(true, fake.values["onboarded"])
        assertEquals(" Bia ", fake.values["name"])
        assertEquals("new", fake.values["fresh"])
    }

    @Test
    fun rejectsInvalidValuesAndStringSets() {
        val (stores, fake, _) = fixture()
        assertFalse(stores.write("settings", "launches", "many"))
        assertFalse(stores.write("settings", "onboarded", "maybe"))
        assertFalse(stores.write("settings", "tags", "c"))
        assertFalse(stores.write("missing", "a", "1"))
        assertEquals(5, fake.values["launches"])
        assertEquals(false, fake.values["onboarded"])
        assertFalse(stores.canEdit("settings", "tags"))
        assertFalse(stores.canEdit("missing", "name"))
        assertTrue(stores.canEdit("settings", "name"))
        assertTrue(stores.canEdit("settings", "unknown"))
    }

    @Test
    fun editsGoThroughTheAuditedPreferences() {
        val (stores, _, recorder) = fixture()
        stores.write("settings", "launches", "6")
        val change = recorder.changes.single()
        assertEquals(StorageOperation.Write, change.operation)
        assertEquals("settings", change.store)
        assertEquals("5", change.oldValue)
        assertEquals("6", change.newValue)
    }

    @Test
    fun auditedRegistersTheStoreInTheSharedRegistry() {
        FakePreferences().apply { values["k"] = "v" }.audited("registry_check")
        assertTrue("registry_check" in SharedPreferencesStores.shared.stores())
        assertEquals("v", SharedPreferencesStores.shared.entries("registry_check").single().value)
    }
}
