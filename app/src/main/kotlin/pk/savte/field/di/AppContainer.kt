package pk.savte.field.di

import android.content.Context
import android.os.Build
import coil.ImageLoader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.serialization.decodeFromString
import okhttp3.OkHttpClient
import pk.savte.field.data.db.SavteDatabase
import pk.savte.field.data.net.MapDto
import pk.savte.field.data.net.WireJson
import pk.savte.field.data.repo.FieldRepository
import pk.savte.field.data.session.KeystoreSecretStore
import pk.savte.field.data.session.PinManager
import pk.savte.field.data.session.SessionManager
import pk.savte.field.data.session.SettingsStore
import pk.savte.field.data.sync.GatewayClock
import pk.savte.field.data.sync.RoomSyncStore
import pk.savte.field.data.sync.SyncEngine
import pk.savte.field.domain.repo.AuditRepository
import pk.savte.field.domain.repo.Clock
import pk.savte.field.domain.repo.MapRepository
import pk.savte.field.domain.repo.SessionRepository
import pk.savte.field.domain.repo.SightingRepository
import pk.savte.field.domain.repo.SyncRepository
import pk.savte.field.domain.repo.TargetRepository
import pk.savte.field.platform.LocationReader
import pk.savte.field.platform.OutboxWorker
import java.util.concurrent.TimeUnit

/**
 * Builds every long-lived object once and hands screens only the interfaces they need.
 * Plain constructors keep the graph readable; swapping in Hilt later would touch this file alone.
 */
class AppContainer(context: Context) {
    private val app = context.applicationContext
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val secrets = KeystoreSecretStore(app)
    val pin = PinManager(secrets)
    val settings = SettingsStore(app)
    val location = LocationReader(app)

    private val http = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .pingInterval(12, TimeUnit.SECONDS) // Notices a dead Wi-Fi link within seconds.
        .build()
    private val sessionManager = SessionManager(secrets, http, "${Build.MANUFACTURER} ${Build.MODEL}")

    private val database = SavteDatabase.open(app)
    private val syncStore = RoomSyncStore(database)
    private val gatewayClock = GatewayClock()
    val clock: Clock = gatewayClock
    private val repository = FieldRepository(
        database, syncStore, SyncEngine(syncStore, gatewayClock), sessionManager, scope,
        demoMap = { app.assets.open("map_pack.json").bufferedReader().use { WireJson.decodeFromString<MapDto>(it.readText()) } },
        onQueued = { OutboxWorker.schedule(app) },
    )

    val session: SessionRepository = repository
    val sightings: SightingRepository = repository
    val targets: TargetRepository = repository
    val map: MapRepository = repository
    val audit: AuditRepository = repository
    val sync: SyncRepository = repository

    /** True when nothing is left to send. */
    suspend fun flushOutbox() = repository.flush()

    /** Images need the same tokens as everything else. */
    val images: ImageLoader = ImageLoader.Builder(app).okHttpClient(sessionManager.client).crossfade(180).build()

    fun imageAddress(path: String): Any = when {
        path.startsWith("/api/") -> sessionManager.session.value?.server?.trimEnd('/') + path
        else -> java.io.File(path)
    }
}
