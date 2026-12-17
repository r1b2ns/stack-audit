package io.github.r1b2ns.stackaudit.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import io.github.r1b2ns.stackaudit.AuditEventSummary
import io.github.r1b2ns.stackaudit.BodyRef
import io.github.r1b2ns.stackaudit.Category
import io.github.r1b2ns.stackaudit.FlagState
import io.github.r1b2ns.stackaudit.FlagValue
import io.github.r1b2ns.stackaudit.StorageOperation
import io.github.r1b2ns.stackaudit.StorageEntry
import io.github.r1b2ns.stackaudit.StoragePayload
import io.github.r1b2ns.stackaudit.StorageSnapshot
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PresentationTest {
    private val base = 1_700_000_000_000
    private val day = 86_400_000L

    private fun http(
        id: String,
        title: String,
        host: String = "a.test",
        method: String = "GET",
        status: Int? = 200,
        timestamp: Long = base,
        sent: Long? = 10,
        received: Long? = 100,
    ) = AuditEventSummary(id, timestamp, 12, Category.Http, "okhttp", title, method, host, status, sent, received)

    private fun other(
        id: String,
        category: Category,
        title: String,
        timestamp: Long = base,
    ) = AuditEventSummary(id, timestamp, null, category, "app", title, null, null, null)

    @Test
    fun formatsBytesInDecimalUnits() {
        assertEquals("0 bytes", Presentation.bytes(0))
        assertEquals("610 bytes", Presentation.bytes(610))
        assertEquals("2 KB", Presentation.bytes(1_536))
        assertEquals("999 KB", Presentation.bytes(999_000))
        assertEquals("1.8 MB", Presentation.bytes(1_800_000))
        assertEquals("2 MB", Presentation.bytes(2_000_000))
        assertEquals("3.25 GB", Presentation.bytes(3_250_000_000))
    }

    @Test
    fun formatsTimesInEnglish() {
        assertEquals("10:13 PM", Presentation.shortTime(base, TimeZone.UTC))
        assertEquals("12:00 AM", Presentation.shortTime(0, TimeZone.UTC))
        assertEquals("10:13:20 PM", Presentation.clockTime(base, TimeZone.UTC))
        assertEquals("12:00:00 AM", Presentation.clockTime(0, TimeZone.UTC))
        assertEquals("Nov 14, 2023", Presentation.shortDate(base, TimeZone.UTC))
        assertEquals("Nov 14, 2023 at 10:13:20.000 PM", Presentation.dateTime(base, TimeZone.UTC))
        assertEquals("Nov 14, 2023 at 10:13:20 PM", Presentation.mediumDateTime(base, TimeZone.UTC))
        assertEquals("", Presentation.duration(null))
        assertEquals("120 ms", Presentation.duration(120))
    }

    @Test
    fun titlesDaysRelativeToNow() {
        assertEquals("Today", Presentation.dayTitle(base, base, TimeZone.UTC))
        assertEquals("Yesterday", Presentation.dayTitle(base - day, base, TimeZone.UTC))
        assertEquals("Saturday, November 11", Presentation.dayTitle(base - 3 * day, base, TimeZone.UTC))
    }

    @Test
    fun groupsEventsByDayNewestFirst() {
        val events = listOf(http("1", "GET a.test/ 200"), http("2", "GET a.test/ 200", timestamp = base - day), http("3", "GET a.test/ 200"))
        val groups = Presentation.groupByDay(events, base, TimeZone.UTC)
        assertEquals(listOf("Today", "Yesterday"), groups.map { it.title })
        assertEquals(listOf("1", "3"), groups.first().events.map { it.id })
    }

    @Test
    fun splitsHttpTitleIntoHostAndPath() {
        val event = http("1", "GET a.test/v1/users?x=1 200")
        assertEquals("a.test", Presentation.headline(event))
        assertEquals("/v1/users?x=1", Presentation.path(event))
        assertEquals("/", Presentation.path(http("2", "GET a.test 200")))
        assertEquals("GET", Presentation.method(event))
        val storage = other("3", Category.Storage, "prefs: token")
        assertEquals("KV", Presentation.method(storage))
        assertEquals("prefs: token", Presentation.headline(storage))
        assertEquals("app", Presentation.path(storage))
    }

    @Test
    fun describesStatus() {
        assertEquals("200", Presentation.statusText(http("1", "t", status = 200)))
        assertEquals("404 Not Found", Presentation.statusText(http("1", "t", status = 404)))
        assertEquals("Failed", Presentation.statusText(http("1", "t", status = null)))
        assertEquals("200 OK", Presentation.statusTitle(200, null))
        assertEquals("Failed", Presentation.statusTitle(null, "timeout"))
        assertEquals("Delivered", Presentation.statusText(other("2", Category.WebSocket, "WS ↑ a.test/ws")))
        assertEquals("Failed", Presentation.statusText(other("2", Category.WebSocket, "WS failed a.test/ws")))
    }

    @Test
    fun decidesSuccessPerCategory() {
        assertTrue(Presentation.isSuccess(http("1", "t", status = 304)))
        assertFalse(Presentation.isSuccess(http("1", "t", status = 500)))
        assertFalse(Presentation.isSuccess(http("1", "t", status = null)))
        assertFalse(Presentation.isSuccess(other("2", Category.Analytics, "firebase: x (invalid)")))
        assertFalse(Presentation.isSuccess(other("2", Category.Analytics, "firebase: x (not in plan)")))
        assertTrue(Presentation.isSuccess(other("2", Category.Analytics, "firebase: x")))
        assertTrue(Presentation.isSuccess(other("3", Category.Storage, "prefs")))
    }

    @Test
    fun tonesAndDirectionsFollowCategory() {
        assertEquals(Tone.Blue, Presentation.categoryTone(Category.Http))
        assertEquals(Tone.Green, Presentation.categoryTone(Category.Database))
        assertEquals(Tone.Purple, Presentation.categoryTone(Category.Analytics))
        assertEquals(Tone.Orange, Presentation.categoryTone(Category.Flag))
        assertEquals(Tone.Gray, Presentation.categoryTone(Category.Audit))
        assertTrue(Presentation.isOutbound(Category.Http))
        assertFalse(Presentation.isOutbound(Category.Storage))
    }

    @Test
    fun requestFiltersKeepOnlyApiTraffic() {
        assertEquals(listOf("All", "Network", "WebSocket", "Analytics", "Errors"), Filter.entries.map { it.title })
        val ok = http("1", "t")
        val failed = http("2", "t", status = 503)
        val socket = other("3", Category.WebSocket, "WS failed wss://a.test")
        val event = other("4", Category.Analytics, "firebase: login")
        val invalid = other("5", Category.Analytics, "firebase: x (invalid)")
        val storage = other("6", Category.Storage, "prefs")
        val flag = other("7", Category.Flag, "flag a = true (remote)")
        val events = listOf(ok, failed, socket, event, invalid, storage, flag)
        assertEquals(listOf(ok, failed, socket, event, invalid), events.filter(Filter.All::matches))
        assertEquals(listOf(ok, failed), events.filter(Filter.Network::matches))
        assertEquals(listOf(socket), events.filter(Filter.WebSocket::matches))
        assertEquals(listOf(event, invalid), events.filter(Filter.Analytics::matches))
        assertEquals(listOf(failed, socket, invalid), events.filter(Filter.Errors::matches))
    }

    @Test
    fun storageFiltersKeepStorageAndDatabase() {
        assertEquals(listOf("All", "Storage", "Database"), StorageFilter.entries.map { it.title })
        val request = http("1", "t")
        val storage = other("2", Category.Storage, "prefs")
        val database = other("3", Category.Database, "SELECT 1")
        val flag = other("4", Category.Flag, "flag a = true (remote)")
        val events = listOf(request, storage, database, flag)
        assertEquals(listOf(storage, database), events.filter(StorageFilter.All::matches))
        assertEquals(listOf(storage), events.filter(StorageFilter.Storage::matches))
        assertEquals(listOf(database), events.filter(StorageFilter.Database::matches))
    }

    @Test
    fun recordFiltersKeepFlagsAndTheLog() {
        assertEquals(listOf("All", "Flags", "Log"), RecordFilter.entries.map { it.title })
        val storage = other("2", Category.Storage, "prefs")
        val flag = other("4", Category.Flag, "flag a = true (remote)")
        val log = other("5", Category.Audit, "StackAudit started")
        val events = listOf(http("1", "t"), storage, flag, log)
        assertEquals(listOf(flag, log), events.filter(RecordFilter.All::matches))
        assertEquals(listOf(flag), events.filter(RecordFilter.Flags::matches))
        assertEquals(listOf(log), events.filter(RecordFilter.Log::matches))
    }

    @Test
    fun storageLimitsAre200Mb500MbAnd1Gb() {
        assertEquals(listOf("200 MB", "500 MB", "1 GB"), StorageLimit.entries.map { it.title })
        assertEquals(listOf("200 MB", "500 MB", "1 GB"), StorageLimit.entries.map { Presentation.bytes(it.bytes) })
        assertEquals(StorageLimit.Medium, StorageLimit.of(500_000_000))
        assertEquals(null, StorageLimit.of(104_857_600))
    }

    @Test
    fun flagOriginListsDefaultRemoteAndOverride() {
        val plain = FlagState("banner", "firebase", FlagValue.Text("red"), null, null)
        assertEquals("Default red · Remote —", Presentation.flagOrigin(plain))
        val overridden = FlagState("limit", "firebase", FlagValue.Number(3.0), FlagValue.Number(5.0), FlagValue.Number(7.5))
        assertEquals("Default 3 · Remote 5 · Override 7.5", Presentation.flagOrigin(overridden))
        val empty = FlagState("title", "firebase", FlagValue.Text(""), FlagValue.Text(""), null)
        assertEquals("Default \"\" · Remote \"\"", Presentation.flagOrigin(empty))
    }

    @Test
    fun overridesParseByKindAndNameTheKind() {
        assertEquals(FlagValue.Number(2.5), Presentation.parseOverride(FlagValue.Number(1.0), " 2.5 "))
        assertEquals(null, Presentation.parseOverride(FlagValue.Number(1.0), "abc"))
        assertEquals(FlagValue.Text("blue"), Presentation.parseOverride(FlagValue.Text("red"), "blue"))
        assertEquals("7.5", Presentation.editableText(FlagValue.Number(7.5)))
        assertEquals("number", Presentation.kindTitle(FlagValue.Number(1.0)))
        assertEquals("text", Presentation.kindTitle(FlagValue.Text("")))
    }

    @Test
    fun tabsAreRequestsStorageFlagsMonitorAndSettings() {
        assertEquals(listOf("Requests", "Storage", "Flags", "Monitor", "Settings"), Tab.entries.map { it.title })
    }

    @Test
    fun searchesHostAndPath() {
        val event = http("1", "GET api.test/v1/users 200", host = "api.test")
        assertTrue(Presentation.matchesSearch(event, ""))
        assertTrue(Presentation.matchesSearch(event, "API"))
        assertTrue(Presentation.matchesSearch(event, "/v1/users"))
        assertFalse(Presentation.matchesSearch(event, "orders"))
    }

    @Test
    fun searchesEveryVisibleFieldOfAnEvent() {
        val failed = http("1", "POST api.test/v1/orders", host = "api.test", method = "POST", status = 404)
        assertTrue(Presentation.matchesSearch(failed, "okhttp"))
        assertTrue(Presentation.matchesSearch(failed, "network"))
        assertTrue(Presentation.matchesSearch(failed, "not found"))
        assertTrue(Presentation.matchesSearch(failed, "404"))
        assertTrue(Presentation.matchesSearch(failed, "post"))
        val stored = other("2", Category.Storage, "set auth_token")
        assertTrue(Presentation.matchesSearch(stored, "auth_token"))
        assertTrue(Presentation.matchesSearch(stored, "KV"))
        assertTrue(Presentation.matchesSearch(stored, "storage"))
        assertFalse(Presentation.matchesSearch(stored, "network"))
    }

    @Test
    fun requiresEveryTermToMatch() {
        val event = http("1", "GET api.test/v1/users 200", host = "api.test")
        assertTrue(Presentation.matchesSearch(event, "  api.test   users "))
        assertTrue(Presentation.matchesSearch(event, "GET users"))
        assertFalse(Presentation.matchesSearch(event, "GET orders"))
    }

    @Test
    fun searchesFlags() {
        val state = FlagState("new_checkout", "remote_config", FlagValue.Bool(false), remoteValue = FlagValue.Bool(true))
        assertTrue(Presentation.matchesSearch(state, ""))
        assertTrue(Presentation.matchesSearch(state, "checkout"))
        assertTrue(Presentation.matchesSearch(state, "REMOTE_CONFIG"))
        assertTrue(Presentation.matchesSearch(state, "remote true"))
        assertTrue(Presentation.matchesSearch(state, "default false"))
        assertFalse(Presentation.matchesSearch(state, "override"))
        assertFalse(Presentation.matchesSearch(state, "dark_mode"))
    }

    @Test
    fun summarisesTodayAndDestinations() {
        val events =
            listOf(
                http("1", "t", host = "a.test", sent = 100, received = 1_000),
                http("2", "t", host = "b.test", sent = 50, received = null),
                http("3", "t", host = "a.test", sent = 1, received = 2, timestamp = base - day),
                other("4", Category.Storage, "prefs"),
            )
        assertEquals(TodayStats(requests = 2, destinations = 2, sent = 150, received = 1_000), Presentation.today(events, base, TimeZone.UTC))
        val destinations = Presentation.destinations(events)
        assertEquals(listOf("a.test", "b.test"), destinations.map { it.host })
        assertEquals(Destination("a.test", 2, 101, 1_002, base), destinations.first())
    }

    @Test
    fun parsesHostAndPathFromUrl() {
        assertEquals("a.test" to "/v1?q=1", Presentation.hostAndPath("https://a.test/v1?q=1"))
        assertEquals("a.test" to "/", Presentation.hostAndPath("https://a.test"))
    }

    @Test
    fun describesBodies() {
        val json = Presentation.body(BodyRef("h", 7, "application/json", stored = true, text = true), """{"a":1}""".encodeToByteArray())
        assertTrue(json is BodyContent.Text && "\"a\": 1" in json.text)
        assertEquals(BodyContent.Note("No body."), Presentation.body(BodyRef(null, 0, null, stored = true, text = true), null))
        assertEquals(
            BodyContent.Note("Not stored: 2 KB, above maxBodySize."),
            Presentation.body(BodyRef(null, 2_048, null, stored = false, text = true), null),
        )
        assertEquals(BodyContent.Note("Binary content (10 bytes)."), Presentation.body(BodyRef("h", 10, "image/png", stored = true, text = false), ByteArray(10)))
        assertEquals(
            BodyContent.Note("Not available: the body couldn't be read on this device."),
            Presentation.body(BodyRef("h", 825, "application/json", stored = true, text = true), ByteArray(0)),
        )
        assertEquals("2 KB · JSON", Presentation.bodyMeta(BodyRef("h", 2_048, "application/json; charset=utf-8", stored = true, text = true)))
    }

    @Test
    fun parsesOverridesByType() {
        assertEquals(FlagValue.Bool(true), Presentation.parseOverride(FlagValue.Bool(false), " TRUE "))
        assertEquals(null, Presentation.parseOverride(FlagValue.Bool(false), "yes"))
        assertEquals(FlagValue.Number(2.5), Presentation.parseOverride(FlagValue.Number(1.0), "2.5"))
        assertEquals(null, Presentation.parseOverride(FlagValue.Number(1.0), "abc"))
        assertEquals(FlagValue.Text("x"), Presentation.parseOverride(FlagValue.Text(""), "x"))
    }

    @Test
    fun storageEditTextStartsFromTheLoggedValue() {
        assertEquals("dark", Presentation.storageEditText(StoragePayload("standard", "theme", StorageOperation.Write, "light", "dark")))
        assertEquals("", Presentation.storageEditText(StoragePayload("standard", "theme", StorageOperation.Write, newValue = null)))
    }

    @Test
    fun storageEditTextStaysEmptyForMaskedOrRemovedValues() {
        assertEquals("", Presentation.storageEditText(StoragePayload("standard", "token", StorageOperation.Write, newValue = "••••9999")))
        assertEquals("", Presentation.storageEditText(StoragePayload("standard", "theme", StorageOperation.Remove, oldValue = "dark")))
        assertEquals("", Presentation.storageEditText(StoragePayload("standard", null, StorageOperation.Clear)))
    }

    @Test
    fun flagGroupsPutEditedFlagsFirstAndSortEachGroup() {
        val states =
            listOf(
                FlagState("zeta", "firebase", FlagValue.Bool(false)),
                FlagState("limit", "firebase", FlagValue.Number(3.0), overrideValue = FlagValue.Number(9.0)),
                FlagState("alpha", "firebase", FlagValue.Text("a")),
                FlagState("beta", "firebase", FlagValue.Bool(false), overrideValue = FlagValue.Bool(true)),
            )
        val (edited, others) = Presentation.flagGroups(states, "")
        assertEquals(listOf("beta", "limit"), edited.map { it.key })
        assertEquals(listOf("alpha", "zeta"), others.map { it.key })
    }

    @Test
    fun flagGroupsApplyTheSearchToBothGroups() {
        val states =
            listOf(
                FlagState("checkout_new", "firebase", FlagValue.Bool(false), overrideValue = FlagValue.Bool(true)),
                FlagState("checkout_limit", "firebase", FlagValue.Number(3.0)),
                FlagState("banner", "firebase", FlagValue.Text("a"), overrideValue = FlagValue.Text("b")),
            )
        val (edited, others) = Presentation.flagGroups(states, "checkout")
        assertEquals(listOf("checkout_new"), edited.map { it.key })
        assertEquals(listOf("checkout_limit"), others.map { it.key })
        val (none, rest) = Presentation.flagGroups(states, "missing")
        assertTrue(none.isEmpty() && rest.isEmpty())
    }

    @Test
    fun currentValuesFilterKeysValuesAndTypesAndDropEmptyStores() {
        val snapshots =
            listOf(
                StorageSnapshot("user_defaults", "standard", listOf(StorageEntry("theme", "dark", "String"), StorageEntry("launches", "5", "Int"))),
                StorageSnapshot("user_defaults", "group.app", listOf(StorageEntry("token", "••••9999", "String"))),
            )
        assertEquals(snapshots, Presentation.currentValues(snapshots, " "))
        val byValue = Presentation.currentValues(snapshots, "dark")
        assertEquals(listOf("standard"), byValue.map { it.store })
        assertEquals(listOf("theme"), byValue.single().entries.map { it.key })
        assertEquals(listOf("launches"), Presentation.currentValues(snapshots, "int").single().entries.map { it.key })
        assertTrue(Presentation.currentValues(snapshots, "missing").isEmpty())
    }

    @Test
    fun storeTitlesNameTheSourceAndEditableTextSkipsMasks() {
        assertEquals("UserDefaults · standard", Presentation.storeTitle("user_defaults", "standard"))
        assertEquals("SharedPreferences · prefs", Presentation.storeTitle("shared_preferences", "prefs"))
        assertEquals("custom · x", Presentation.storeTitle("custom", "x"))
        assertEquals("dark", Presentation.editableStorageText("dark"))
        assertEquals("", Presentation.editableStorageText("••••9999"))
        assertEquals("", Presentation.editableStorageText(null))
    }

    @Test
    fun keyboardIsDismissedOnlyByAFingerDraggingTheList() {
        val gate = KeyboardDismissGate()
        assertFalse(gate.shouldDismiss(NestedScrollSource.UserInput, 24f))
        gate.down(Offset(100f, 100f))
        gate.move(Offset(102f, 104f), touchSlop = 8f)
        assertFalse(gate.shouldDismiss(NestedScrollSource.UserInput, 24f))
        gate.move(Offset(100f, 140f), touchSlop = 8f)
        assertTrue(gate.shouldDismiss(NestedScrollSource.UserInput, 24f))
        assertFalse(gate.shouldDismiss(NestedScrollSource.UserInput, 0f))
        assertFalse(gate.shouldDismiss(NestedScrollSource.SideEffect, 24f))
        gate.up()
        assertFalse(gate.shouldDismiss(NestedScrollSource.UserInput, 24f))
    }
}
