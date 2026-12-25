package pk.savte.field.data.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import java.io.File

/** The few OkHttp calls whose spelling depends on its major version, kept in one place. */
internal val JsonMedia: MediaType = "application/json".toMediaType()
internal fun String.toUrl(): HttpUrl? = toHttpUrlOrNull()
internal val Request.address: HttpUrl get() = url
internal val Response.origin: Request get() = request
internal val Response.earlier: Response? get() = priorResponse
internal fun HttpUrl.sameServer(other: HttpUrl) = scheme == other.scheme && host == other.host && port == other.port
internal fun File.asPhotoPart() = MultipartBody.Part.createFormData("photo", name, asRequestBody("image/jpeg".toMediaType()))
