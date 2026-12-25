package pk.savte.field.data.net

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.SerializationException
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.HttpUrl
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import pk.savte.field.data.gateway.Change
import pk.savte.field.data.gateway.Gateway
import pk.savte.field.data.gateway.GatewayError
import pk.savte.field.data.gateway.GatewayMessage
import pk.savte.field.data.gateway.Position
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import java.io.File
import java.io.IOException

interface SavteApi {
    @POST("api/v1/auth/login")
    suspend fun login(@Body body: LoginRequest): SessionDto

    @POST("api/v1/auth/refresh")
    suspend fun refresh(@Body body: RefreshRequest): SessionDto

    @POST("api/v1/auth/logout")
    suspend fun logout(@Body body: RefreshRequest)

    @GET("api/v1/snapshot")
    suspend fun snapshot(): SnapshotDto

    @POST("api/v1/decisions")
    suspend fun decide(@Body body: DecisionDto): SightingDto

    @PUT("api/v1/targets/{id}")
    suspend fun saveTarget(@Path("id") id: String, @Body body: TargetRequest): TargetDto

    @PUT("api/v1/targets/{id}/status")
    suspend fun setStatus(@Path("id") id: String, @Body body: StatusRequest): TargetDto

    @Multipart
    @POST("api/v1/targets/{id}/photo")
    suspend fun uploadPhoto(@Path("id") id: String, @Part photo: MultipartBody.Part): TargetDto
}

fun savteApi(server: HttpUrl, client: OkHttpClient): SavteApi =
    Retrofit.Builder().baseUrl(server).client(client).addConverterFactory(WireJson.asConverterFactory(JsonMedia)).build().create(SavteApi::class.java)

/** Turns transport failures into the four outcomes the rest of the app understands. */
suspend fun <T> gatewayCall(block: suspend () -> T): T = try {
    block()
} catch (e: CancellationException) {
    throw e
} catch (e: HttpException) {
    val error = runCatching { WireJson.decodeFromString<ErrorDto>(e.response()?.errorBody()?.string().orEmpty()) }.getOrNull()
    val text = error?.message ?: (error?.detail as? JsonPrimitive)?.content
    throw when (e.code()) {
        401 -> GatewayError.SignedOut()
        409 -> GatewayError.Conflict(text ?: "Someone else changed this first.", error?.current)
        408, 429 -> GatewayError.Unreachable(text ?: "The gateway is busy.")
        in 500..599 -> GatewayError.Unreachable("The gateway had a problem (${e.code()}).")
        else -> GatewayError.Refused(text ?: "The gateway refused this change (${e.code()}).")
    }
} catch (e: SerializationException) {
    throw GatewayError.Refused("The gateway answered in a form this app does not understand. Update the app or the gateway.")
} catch (e: IOException) {
    throw GatewayError.Unreachable("Can't reach the gateway.")
}

class RemoteGateway(private val server: HttpUrl, private val client: OkHttpClient, private val renewToken: suspend () -> Unit) : Gateway {
    private val api = savteApi(server, client)

    override fun connect(from: Position?): Flow<GatewayMessage> = flow {
        var position = from?.takeIf { it.epoch.isNotEmpty() }
        while (true) {
            val start = position ?: gatewayCall { api.snapshot() }.let {
                emit(GatewayMessage.Snapshot(it))
                Position(it.epoch, it.cursor)
            }
            try {
                emitAll(stream(start))
                throw GatewayError.Unreachable("The connection closed.")
            } catch (_: ResyncNeeded) {
                position = null // The gateway's data moved on without us: start over from a snapshot.
            } catch (_: TokenExpired) {
                renewToken()
                throw GatewayError.Unreachable("Renewing the session.") // Reconnects from the position saved so far.
            }
        }
    }

    private class ResyncNeeded : Exception()

    /** The stream outlived its access token. A refresh fixes it, so this is not a sign-out. */
    private class TokenExpired : Exception()

    private fun stream(from: Position): Flow<GatewayMessage> = callbackFlow {
        val url = "${server}api/v1/stream?cursor=${from.cursor}&epoch=${from.epoch}"
        val socket = client.newWebSocket(
            Request.Builder().url(url).build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val message = try {
                        WireJson.decodeFromString<StreamDto>(text)
                    } catch (_: SerializationException) {
                        return
                    }
                    when {
                        message.type == "resync" -> close(ResyncNeeded())
                        message.seq == null -> message.serverTime?.let { trySend(GatewayMessage.Alive(it, message.source)) }
                        else -> trySend(GatewayMessage.Changed(message.seq, message.toChange()))
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(NORMAL, null)
                    when (code) {
                        TOKEN_EXPIRED -> close(TokenExpired())
                        RESYNC -> close(ResyncNeeded())
                        else -> close(GatewayError.Unreachable("The gateway closed the connection."))
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    close(GatewayError.Unreachable("Can't reach the gateway."))
                }
            },
        )
        awaitClose { socket.cancel() }
    }.buffer(Channel.UNLIMITED) // The gateway keeps at most 5000 events, so a replay is bounded.

    override suspend fun decide(decision: DecisionDto) = gatewayCall { api.decide(decision) }
    override suspend fun saveTarget(id: String, target: TargetRequest) = gatewayCall { api.saveTarget(id, target) }
    override suspend fun setTargetStatus(targetId: String, status: String) = gatewayCall { api.setStatus(targetId, StatusRequest(status)) }

    override suspend fun uploadPhoto(targetId: String, path: String): TargetDto {
        val file = File(path)
        if (!file.exists()) throw GatewayError.Refused("The photo is no longer on this phone.")
        return gatewayCall { api.uploadPhoto(targetId, file.asPhotoPart()) }
    }

    private companion object {
        const val NORMAL = 1000
        const val TOKEN_EXPIRED = 4401
        const val RESYNC = 4409
    }
}

private fun StreamDto.toChange(): Change {
    val json = data ?: return Change.Unknown
    return try {
        when (type) {
            "sighting" -> Change.SightingChanged(WireJson.decodeFromJsonElement(json))
            "target" -> Change.TargetChanged(WireJson.decodeFromJsonElement(json))
            "window" -> Change.WindowChanged(WireJson.decodeFromJsonElement(json))
            "audit" -> Change.AuditAdded(WireJson.decodeFromJsonElement(json))
            else -> Change.Unknown
        }
    } catch (_: SerializationException) {
        Change.Unknown
    }
}
