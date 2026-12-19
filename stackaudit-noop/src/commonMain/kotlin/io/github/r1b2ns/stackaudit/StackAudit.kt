package io.github.r1b2ns.stackaudit

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

public object StackAudit :
    HttpRecorder,
    WebSocketRecorder,
    StorageRecorder,
    DatabaseRecorder,
    AnalyticsRecorder,
    FlagRecorder {
    public val isStarted: Boolean get() = false

    public val analytics: StackAuditAnalytics = StackAuditAnalytics()

    public val flags: StackAuditFlags = StackAuditFlags()

    override val isCapturingAnalytics: Boolean get() = false

    override val isCapturingFlags: Boolean get() = false

    public val config: StackAuditConfig? get() = null

    override val isCapturing: Boolean get() = false

    override val isCapturingWebSockets: Boolean get() = false

    override val isCapturingStorage: Boolean get() = false

    override val isCapturingDatabase: Boolean get() = false

    override val maxBodySize: Long get() = 0

    public fun start(configure: StackAuditConfig.Builder.() -> Unit = {}) {
        StackAuditConfig.build(configure)
    }

    public fun start(config: StackAuditConfig) {
        config.hashCode()
    }

    public suspend fun stop() {}

    public fun registerViewer(viewer: AuditViewer) {
        viewer.hashCode()
    }

    public fun show(): Boolean = false

    public fun registerStorageEditor(
        source: String,
        editor: StorageEditor,
    ) {
        source.hashCode()
        editor.hashCode()
    }

    public fun unregisterStorageEditor(source: String) {
        source.hashCode()
    }

    public fun registerStorageBrowser(
        source: String,
        browser: StorageBrowser,
    ) {
        source.hashCode()
        browser.hashCode()
    }

    public fun unregisterStorageBrowser(source: String) {
        source.hashCode()
    }

    public fun storageSnapshots(): List<StorageSnapshot> = emptyList()

    public fun canEditStorage(
        source: String,
        store: String,
        key: String?,
    ): Boolean = false.also { listOf(source, store, key).hashCode() }

    public fun editStorage(
        source: String,
        store: String,
        key: String,
        value: String,
    ): Boolean = false.also { listOf(source, store, key, value).hashCode() }

    override fun record(exchange: HttpExchange) {}

    override fun record(frame: WebSocketFrame) {}

    override fun record(change: StorageChange) {}

    override fun record(statement: DatabaseStatement) {}

    override fun record(call: AnalyticsCall) {}

    override fun record(
        flag: FlagPayload,
        timestamp: Long,
    ) {}

    public fun events(
        category: Category? = null,
        query: String? = null,
        limit: Long = 500,
    ): Flow<List<AuditEventSummary>> = flowOf(emptyList())

    public val session: StateFlow<AuditSession?> = MutableStateFlow(null)

    public val deviceId: String? get() = null

    public fun allows(scope: Scope): Boolean = false.also { scope.hashCode() }

    public fun handshake(token: String): HandshakeResult = HandshakeResult.Rejected("StackAudit is disabled").also { token.hashCode() }

    public fun handleLink(url: String): Boolean = false.also { url.hashCode() }

    public fun endSession() {}

    public suspend fun event(
        id: String,
        revealSecrets: Boolean = false,
    ): AuditEvent? = null.also { id.hashCode() + revealSecrets.hashCode() }

    public suspend fun body(ref: BodyRef): ByteArray? = null

    public suspend fun exportHar(includeSecrets: Boolean = false): String =
        """{"log":{"version":"1.2","creator":{"name":"StackAudit","version":"0.1.0"},"entries":[]}}"""

    public suspend fun exportJsonl(includeSecrets: Boolean = false): String = ""

    public suspend fun clear() {}

    public val recording: Flow<Set<Category>> = flowOf(emptySet())

    public val resources: Flow<List<ResourceSample>> = flowOf(emptyList())

    public val disk: Flow<DiskUsage?> = flowOf(null)

    public suspend fun measureDisk(): DiskUsage? = null

    public val frames: StateFlow<FrameStats?> = MutableStateFlow(null)

    public fun recordPreviousExit(record: ExitRecord) {
        record.hashCode()
    }

    public fun recordFrames(batch: FrameStats) {
        batch.hashCode()
    }

    public fun setRecording(
        category: Category,
        enabled: Boolean,
    ) {
        category.hashCode()
        enabled.hashCode()
    }

    public val storageLimit: Flow<Long> = flowOf(0L)

    public fun setStorageLimit(bytes: Long) {
        bytes.hashCode()
    }

    public fun viewerSetting(key: String): String? = key.let { null }

    public fun saveViewerSetting(
        key: String,
        value: String,
    ) {
        key.hashCode()
        value.hashCode()
    }

    public suspend fun delete(ids: Collection<String>) {
        ids.hashCode()
    }

    public suspend fun stats(): AuditStats = AuditStats(0, 0, null)

    public fun recordExport(
        description: String,
        count: Long,
    ) {
        description.hashCode() + count.hashCode()
    }

    public suspend fun purge() {}

    public suspend fun verify(): ChainReport = ChainReport(true, 0, null)

    public suspend fun flush() {}
}
