package io.github.r1b2ns.stackaudit

import app.cash.sqldelight.db.SqlDriver
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlin.coroutines.CoroutineContext
import kotlin.time.Clock

public object StackAudit :
    HttpRecorder,
    WebSocketRecorder,
    StorageRecorder,
    DatabaseRecorder,
    AnalyticsRecorder,
    FlagRecorder {
    private val engine = MutableStateFlow<AuditEngine?>(null)
    private var viewer: AuditViewer? = null

    public val isStarted: Boolean get() = engine.value != null

    private val clock: () -> Long = { Clock.System.now().toEpochMilliseconds() }

    public val analytics: StackAuditAnalytics = StackAuditAnalytics({ this.takeIf { isStarted } }, clock)

    public val flags: StackAuditFlags = StackAuditFlags({ this.takeIf { isStarted } }, clock)

    private val sessionState = MutableStateFlow<AuditSession?>(null)

    public val session: StateFlow<AuditSession?> = sessionState.asStateFlow()

    private var verifier: HandshakeVerifier? = null

    private var timeSource: () -> Long = clock

    private val monitor = MutableStateFlow<ResourceMonitor?>(null)
    private var monitorScope: CoroutineScope? = null
    private var monitorContext: CoroutineContext? = null
    private var monitorProbe: ResourceProbe? = null
    private var pressureWatch: Watch? = null
    private var foregroundWatch: Watch? = null

    internal var foregroundWatcher: ((Boolean) -> Unit) -> ForegroundState? = ::watchForeground

    @OptIn(ExperimentalCoroutinesApi::class)
    public val resources: Flow<List<ResourceSample>> = monitor.flatMapLatest { it?.samples ?: flowOf(emptyList()) }

    @OptIn(ExperimentalCoroutinesApi::class)
    public val disk: Flow<DiskUsage?> = monitor.flatMapLatest { it?.disk ?: flowOf(null) }

    private val frameState = MutableStateFlow<FrameStats?>(null)

    public val frames: StateFlow<FrameStats?> = frameState.asStateFlow()

    public fun recordFrames(batch: FrameStats) {
        if (!isStarted || batch.total <= 0) return
        frameState.update { (it ?: FrameStats(0, 0, 0, 0)) + batch }
    }

    public suspend fun measureDisk(): DiskUsage? {
        val current = monitor.value ?: return null
        val context = monitorContext ?: return null
        return withContext(context) { runCatching { current.measureDisk() }.getOrNull() }
    }

    public val deviceId: String? get() = engine.value?.deviceId

    override val isCapturingAnalytics: Boolean get() = engine.value?.isRecording(Category.Analytics) == true

    override val isCapturingFlags: Boolean get() = engine.value?.isRecording(Category.Flag) == true

    public val config: StackAuditConfig? get() = engine.value?.config

    override val isCapturing: Boolean get() = engine.value?.isRecording(Category.Http) == true

    override val isCapturingWebSockets: Boolean get() = engine.value?.isRecording(Category.WebSocket) == true

    override val isCapturingStorage: Boolean get() = engine.value?.isRecording(Category.Storage) == true

    override val isCapturingDatabase: Boolean get() = engine.value?.isRecording(Category.Database) == true

    override val maxBodySize: Long get() = engine.value?.config?.maxBodySize ?: 0

    public fun start(configure: StackAuditConfig.Builder.() -> Unit = {}) {
        start(StackAuditConfig.build(configure))
    }

    public fun start(config: StackAuditConfig) {
        if (isStarted) {
            platformLog("StackAudit: already started, ignoring start().")
            return
        }
        start(config, createPlatformDriver(), platformCipher(), Dispatchers.IO, platformResourceProbe()) { Clock.System.now().toEpochMilliseconds() }
    }

    internal fun start(
        config: StackAuditConfig,
        driver: SqlDriver,
        cipher: BlobCipher,
        context: CoroutineContext,
        probe: ResourceProbe? = null,
        now: () -> Long,
    ) {
        val access = config.access
        val key = (access as? Access.Handshake)?.let { HandshakeVerifier.parsePublicKey(it.publicKey) }
        val created = AuditEngine(config, driver, cipher, context, now)
        if (!engine.compareAndSet(null, created)) return
        verifier =
            if (access is Access.Handshake && key != null) {
                HandshakeVerifier(key, access.appId ?: platformAppId(), { created.deviceId }, access.sessionTtl, created.nonceStore, now)
            } else {
                null
            }
        sessionState.value = null
        timeSource = now
        if (config.secrets is Secrets.Show && !isDebuggableBuild()) {
            platformLog("StackAudit: Secrets.Show is active in a release build. Secrets are stored in clear text.")
        }
        flags.attach(created.overrideStore)
        frameState.value = null
        startMonitor(config.resources, probe, context, now)
        if (config.resources.enabled) {
            CoroutineScope(context).launch { runCatching { recordExits(created) } }
        }
        if (config.resources.enabled) pressureWatch = pressureWatcher { record(it, probe) }
        created.recordMeta(MetaKind.Started, "StackAudit started")
    }

    public suspend fun stop() {
        val current = engine.value ?: return
        if (engine.compareAndSet(current, null)) {
            flags.attach(null)
            stopMonitor()
            verifier = null
            sessionState.value = null
            current.shutdown()
        }
    }

    private fun startMonitor(
        settings: ResourceMonitoring,
        probe: ResourceProbe?,
        context: CoroutineContext,
        now: () -> Long,
    ) {
        if (!settings.enabled || probe == null) return
        val scope = CoroutineScope(SupervisorJob() + context)
        val created = ResourceMonitor(probe, settings, { from, to -> recordThermal(from, to) }, now)
        val active = MutableStateFlow(true)
        if (settings.pauseInBackground) {
            val state = foregroundWatcher { active.value = it }
            if (state != null) {
                active.value = state.foreground
                foregroundWatch = state.watch
            }
        }
        created.start(scope, active)
        monitorScope = scope
        monitorProbe = probe
        monitorContext = context
        monitor.value = created
    }

    internal var pressureWatcher: ((PressureSignal) -> Unit) -> Watch? = ::watchMemoryPressure

    internal fun record(
        signal: PressureSignal,
        probe: ResourceProbe?,
    ) {
        val current = engine.value ?: return
        val memory = monitor.value?.samples?.value?.lastOrNull()?.memoryBytes ?: runCatching { probe?.read()?.memoryBytes }.getOrNull()
        current.recordResource(ResourcePayload(ResourceEventKind.MemoryPressure, signal.level, signal.signal, memory), timeSource())
    }

    private fun recordThermal(
        from: ThermalState,
        to: ThermalState,
    ) {
        val current = engine.value ?: return
        val memory = monitor.value?.samples?.value?.lastOrNull()?.memoryBytes
        current.recordResource(
            ResourcePayload(ResourceEventKind.ThermalChanged, signal = "thermal", memoryBytes = memory, thermal = to, previousThermal = from),
            timeSource(),
        )
    }

    internal var exitSource: () -> List<ExitRecord> = ::previousExits

    private fun recordExits(target: AuditEngine) {
        val fresh = ExitReasons.unseen(exitSource(), target.lastExitSeen())
        if (fresh.isEmpty()) return
        fresh.forEach { record(it, target) }
        target.markExitSeen(fresh.last().timestamp)
    }

    public fun recordPreviousExit(record: ExitRecord) {
        val current = engine.value ?: return
        record(record, current)
    }

    private fun record(
        exit: ExitRecord,
        target: AuditEngine,
    ) {
        target.recordResource(
            ResourcePayload(ResourceEventKind.PreviousExit, signal = exit.reason, memoryBytes = exit.memoryBytes, detail = exit.description, occurredAt = exit.timestamp),
            exit.timestamp,
        )
    }

    private fun stopMonitor() {
        monitorProbe?.close()
        monitorProbe = null
        pressureWatch?.stop()
        pressureWatch = null
        foregroundWatch?.stop()
        foregroundWatch = null
        monitorScope?.cancel()
        monitorScope = null
        monitorContext = null
        monitor.value = null
    }

    public fun registerViewer(viewer: AuditViewer) {
        this.viewer = viewer
    }

    private val storageEditors = MutableStateFlow<Map<String, StorageEditor>>(emptyMap())

    public fun registerStorageEditor(
        source: String,
        editor: StorageEditor,
    ) {
        storageEditors.update { it + (source to editor) }
    }

    public fun unregisterStorageEditor(source: String) {
        storageEditors.update { it - source }
    }

    private val storageBrowsers = MutableStateFlow<Map<String, StorageBrowser>>(emptyMap())

    public fun registerStorageBrowser(
        source: String,
        browser: StorageBrowser,
    ) {
        storageBrowsers.update { it + (source to browser) }
    }

    public fun unregisterStorageBrowser(source: String) {
        storageBrowsers.update { it - source }
    }

    public fun storageSnapshots(): List<StorageSnapshot> {
        val current = engine.value ?: return emptyList()
        if (!allows(Scope.Read)) return emptyList()
        return storageBrowsers.value.entries.sortedBy { it.key }.flatMap { (source, browser) ->
            val stores = runCatching { browser.stores() }.getOrDefault(emptyList())
            stores.sorted().map { store ->
                val entries =
                    runCatching { browser.entries(store) }
                        .getOrDefault(emptyList())
                        .sortedBy { it.key }
                        .map { StorageEntry(it.key, current.maskStorage(it.key, it.value), it.valueType) }
                StorageSnapshot(source, store, entries)
            }
        }
    }

    public fun canEditStorage(
        source: String,
        store: String,
        key: String?,
    ): Boolean {
        if (key == null || !allows(Scope.EditStorage)) return false
        val editor = storageEditors.value[source] ?: return false
        return runCatching { editor.canEdit(store, key) }.getOrDefault(false)
    }

    public fun editStorage(
        source: String,
        store: String,
        key: String,
        value: String,
    ): Boolean {
        if (!canEditStorage(source, store, key)) return false
        val editor = storageEditors.value[source] ?: return false
        val written = runCatching { editor.write(store, key, value) }.getOrDefault(false)
        if (written) engine.value?.recordMeta(MetaKind.StorageEdited, "storage edited: $store $key")
        return written
    }

    public fun show(): Boolean {
        val current = engine.value
        if (current == null) {
            platformLog("StackAudit: call StackAudit.start() before show().")
            return false
        }
        return when (current.config.access) {
            Access.Hidden -> {
                platformLog("StackAudit: access is Hidden, the log is only available through export.")
                false
            }
            is Access.Handshake, Access.Open -> {
                if (!allows(Scope.Read)) {
                    platformLog("StackAudit: access requires a signed handshake token.")
                    return false
                }
                val target = viewer
                if (target == null) {
                    platformLog("StackAudit: add the stackaudit-ui dependency to show the log.")
                    false
                } else {
                    target.present()
                    true
                }
            }
        }
    }

    public fun allows(scope: Scope): Boolean {
        val config = engine.value?.config ?: return false
        return when (config.access) {
            Access.Hidden -> false
            Access.Open -> scope != Scope.ReadSecrets || config.secrets is Secrets.Show
            is Access.Handshake -> sessionState.value?.allows(scope, timeSource()) == true
        }
    }

    public fun handshake(token: String): HandshakeResult {
        val current = engine.value ?: return HandshakeResult.Rejected("StackAudit is not started")
        val check = verifier ?: return HandshakeResult.Rejected("access is not Access.Handshake")
        val result = check.verify(token)
        when (result) {
            is HandshakeResult.Accepted -> {
                sessionState.value = result.session
                current.recordMeta(MetaKind.HandshakeAccepted, "handshake accepted: " + result.session.scopes.joinToString { it.wire })
            }
            is HandshakeResult.Rejected -> current.recordMeta(MetaKind.HandshakeRejected, "handshake rejected: ${result.reason}")
        }
        return result
    }

    public fun handleLink(url: String): Boolean {
        if (!url.contains("stackaudit/open")) return false
        val token =
            UrlParts.parse(url).query
                ?.split('&')
                ?.firstOrNull { it.startsWith("token=") }
                ?.substringAfter("token=")
                ?: return false
        val result = handshake(token)
        return result is HandshakeResult.Accepted && show()
    }

    public fun endSession() {
        sessionState.value = null
    }

    override fun record(exchange: HttpExchange) {
        engine.value?.recordHttp(exchange)
    }

    override fun record(frame: WebSocketFrame) {
        engine.value?.recordWebSocket(frame)
    }

    override fun record(change: StorageChange) {
        engine.value?.recordStorage(change)
    }

    override fun record(statement: DatabaseStatement) {
        engine.value?.recordDatabase(statement)
    }

    override fun record(call: AnalyticsCall) {
        engine.value?.recordAnalytics(call)
    }

    override fun record(
        flag: FlagPayload,
        timestamp: Long,
    ) {
        engine.value?.recordFlag(flag, timestamp)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    public fun events(
        category: Category? = null,
        query: String? = null,
        limit: Long = 500,
    ): Flow<List<AuditEventSummary>> = engine.flatMapLatest { it?.summaries(category, query, limit) ?: flowOf(emptyList()) }

    public suspend fun event(
        id: String,
        revealSecrets: Boolean = false,
    ): AuditEvent? {
        val current = engine.value ?: return null
        val event = current.event(id) ?: return null
        if (!revealSecrets || current.config.secrets !is Secrets.ShowAfterHandshake || !allows(Scope.ReadSecrets)) return event
        val raw = current.rawPayload(id) ?: return event
        return event.copy(payload = raw)
    }

    public suspend fun body(ref: BodyRef): ByteArray? = engine.value?.body(ref)

    public suspend fun exportHar(includeSecrets: Boolean = false): String = engine.value?.exportHar(includeSecrets) ?: EMPTY_HAR

    public suspend fun exportJsonl(includeSecrets: Boolean = false): String = engine.value?.exportJsonl(includeSecrets).orEmpty()

    public suspend fun clear() {
        engine.value?.clear()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    public val recording: Flow<Set<Category>> = engine.flatMapLatest { it?.recording ?: flowOf(emptySet()) }

    public fun setRecording(
        category: Category,
        enabled: Boolean,
    ) {
        engine.value?.setRecording(category, enabled)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    public val storageLimit: Flow<Long> = engine.flatMapLatest { it?.storageLimit ?: flowOf(0L) }

    public fun setStorageLimit(bytes: Long) {
        engine.value?.setStorageLimit(bytes)
    }

    public fun viewerSetting(key: String): String? = engine.value?.viewerSetting(key)

    public fun saveViewerSetting(
        key: String,
        value: String,
    ) {
        engine.value?.saveViewerSetting(key, value)
    }

    public suspend fun delete(ids: Collection<String>) {
        engine.value?.delete(ids)
    }

    public suspend fun stats(): AuditStats = engine.value?.stats() ?: AuditStats(0, 0, null)

    public fun recordExport(
        description: String,
        count: Long,
    ) {
        engine.value?.recordMeta(MetaKind.Exported, description, count)
    }

    public suspend fun purge() {
        engine.value?.purgeNow()
    }

    public suspend fun verify(): ChainReport = engine.value?.verify() ?: ChainReport(true, 0, null)

    public suspend fun flush() {
        engine.value?.flush()
    }

    private const val EMPTY_HAR = """{"log":{"version":"1.2","creator":{"name":"StackAudit","version":"0.1.0"},"entries":[]}}"""
}
