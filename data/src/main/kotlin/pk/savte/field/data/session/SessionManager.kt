package pk.savte.field.data.session

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import okhttp3.Authenticator
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import pk.savte.field.data.gateway.GatewayError
import pk.savte.field.data.net.LoginRequest
import pk.savte.field.data.net.RefreshRequest
import pk.savte.field.data.net.UserDto
import pk.savte.field.data.net.WireJson
import pk.savte.field.data.net.address
import pk.savte.field.data.net.earlier
import pk.savte.field.data.net.gatewayCall
import pk.savte.field.data.net.origin
import pk.savte.field.data.net.sameServer
import pk.savte.field.data.net.savteApi
import pk.savte.field.data.net.toUrl
import pk.savte.field.domain.repo.UserError

@Serializable
data class StoredSession(
    val server: String,
    val user: UserDto,
    val accessToken: String = "",
    val refreshToken: String = "",
    val demo: Boolean = false,
    /** The gateway refused a refresh. The cache stays readable until the officer signs in again. */
    val expired: Boolean = false,
)

/** Owns the tokens. Every network client in the app goes through [client], which attaches and renews them. */
class SessionManager(private val secrets: SecretStore, baseClient: OkHttpClient, private val deviceName: String) {
    private val state = MutableStateFlow(secrets.read(KEY)?.let { runCatching { WireJson.decodeFromString<StoredSession>(it) }.getOrNull() })
    val session: StateFlow<StoredSession?> = state.asStateFlow()
    private val renewing = Mutex()
    private val plain = baseClient

    val client: OkHttpClient = baseClient.newBuilder()
        .addInterceptor(Interceptor { chain -> chain.proceed(chain.request().withToken(state.value)) })
        .authenticator(object : Authenticator {
            override fun authenticate(route: Route?, response: Response): Request? {
                if (response.earlier != null) return null // One retry with a fresh token is enough.
                val used = response.origin.header(HEADER)?.removePrefix(BEARER) ?: return null
                return runBlocking {
                    runCatching { renew(used) }.map { response.origin.withToken(state.value) }.getOrNull()
                }
            }
        })
        .build()

    /** Tokens go only to the gateway that issued them, never to any other address. */
    private fun Request.withToken(s: StoredSession?): Request {
        val home = s?.server?.toUrl() ?: return this
        if (s.accessToken.isEmpty() || !address.sameServer(home)) return this
        return newBuilder().header(HEADER, BEARER + s.accessToken).build()
    }

    /** [prepare] runs after the password is accepted and before anything starts using the new session. */
    suspend fun signIn(serverText: String, username: String, password: String, prepare: suspend (StoredSession) -> Unit = {}) {
        val server = parseServer(serverText)
        val result = try {
            gatewayCall { savteApi(server, plain).login(LoginRequest(username.trim(), password, deviceName)) }
        } catch (_: GatewayError.SignedOut) {
            throw UserError("That username and password don't match.")
        } catch (e: GatewayError.Unreachable) {
            throw UserError(if (e.message == "Can't reach the gateway.") "Can't reach $serverText. Check the address, and that this phone is on the same network as the gateway." else e.message.orEmpty())
        } catch (e: GatewayError) {
            throw UserError(e.message.orEmpty())
        }
        val next = StoredSession(server.toString(), result.user, result.accessToken, result.refreshToken)
        prepare(next)
        save(next)
    }

    fun startDemo(user: UserDto) = save(StoredSession("", user, demo = true))

    suspend fun signOut() {
        val old = state.value
        save(null)
        if (old != null && !old.demo && !old.expired) {
            // Best effort: the token also expires on its own.
            withTimeoutOrNull(3_000) {
                old.server.toUrl()?.let { runCatching { gatewayCall { savteApi(it, plain).logout(RefreshRequest(old.refreshToken)) } } }
            }
        }
    }

    suspend fun renewCurrent() = renew(state.value?.accessToken.orEmpty())

    /** Swaps the refresh token once, however many calls noticed the expiry at the same time. */
    private suspend fun renew(usedToken: String) = renewing.withLock {
        val s = state.value ?: throw GatewayError.SignedOut()
        if (s.accessToken != usedToken) return@withLock
        if (s.expired) throw GatewayError.SignedOut()
        val server = s.server.toUrl() ?: throw GatewayError.SignedOut()
        try {
            val fresh = gatewayCall { savteApi(server, plain).refresh(RefreshRequest(s.refreshToken)) }
            save(s.copy(accessToken = fresh.accessToken, refreshToken = fresh.refreshToken, user = fresh.user))
        } catch (e: GatewayError.SignedOut) {
            save(s.copy(expired = true))
            throw e
        }
    }

    private fun save(s: StoredSession?) {
        secrets.write(KEY, s?.let { WireJson.encodeToString(it) })
        state.value = s
    }

    companion object {
        private const val KEY = "session"
        private const val HEADER = "Authorization"
        private const val BEARER = "Bearer "

        /** Accepts "192.168.1.20", "192.168.1.20:8000" or a full address. */
        fun parseServer(text: String): HttpUrl {
            val t = text.trim().trimEnd('/')
            val full = when {
                "://" in t -> t
                ':' in t -> "http://$t"
                else -> "http://$t:8000"
            }
            return "$full/".toUrl()?.takeIf { t.isNotEmpty() } ?: throw UserError("That address doesn't look right. Try something like 192.168.1.20:8000.")
        }
    }
}
