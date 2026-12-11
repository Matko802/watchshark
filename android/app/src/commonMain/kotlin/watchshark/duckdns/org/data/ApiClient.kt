package watchshark.duckdns.org.data

import io.ktor.client.HttpClient
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.io.IOException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import watchshark.duckdns.org.ui.Context
import watchshark.duckdns.org.ui.Uikit

object ApiClient {
    private const val ACTIVE_BASE_KEY = "api_active_base"

    private var activeBaseOverride: String? = null

    val primaryBaseUrl: String
        get() = Uikit.baseUrl.trimEnd('/')

    val fallbackBaseUrl: String
        get() = Uikit.fallbackBaseUrl.trimEnd('/')

    val BASE_URL: String
        get() = activeBase

    private val activeBase: String
        get() {
            activeBaseOverride?.let { return it }
            val saved = Uikit.prefGet(ACTIVE_BASE_KEY)?.trimEnd('/')
            val chosen = if (saved != null && saved in listOf(primaryBaseUrl, fallbackBaseUrl)) {
                saved
            } else {
                primaryBaseUrl
            }
            activeBaseOverride = chosen
            return chosen
        }

    private fun setActiveBase(base: String) {
        val normalized = base.trimEnd('/')
        activeBaseOverride = normalized
        Uikit.prefSet(ACTIVE_BASE_KEY, normalized)
    }

    private fun isConnectivityError(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            when (current) {
                is HttpRequestTimeoutException,
                is ConnectTimeoutException,
                is SocketTimeoutException,
                is IOException,
                -> return true
            }
            val next = current.cause
            current = if (next === current) null else next
        }
        return false
    }

    suspend fun <T> withServerFallback(block: suspend (base: String) -> T): T {
        val first = activeBase
        val second = if (first == fallbackBaseUrl) primaryBaseUrl else fallbackBaseUrl
        try {
            return block(first)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (second == first || !isConnectivityError(e)) throw e
        }
        try {
            val result = block(second)
            setActiveBase(second)
            return result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (isConnectivityError(e)) setActiveBase(primaryBaseUrl)
            throw e
        }
    }

    val json: Json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        coerceInputValues = true
        encodeDefaults = false
    }

    internal val client: HttpClient = HttpClient {
        install(ContentNegotiation) {
            json(ApiClient.json)
        }
        HttpResponseValidator {
            validateResponse { response ->
                val status = response.status
                if (!status.isSuccess()) {
                    val text = try {
                        response.bodyAsText()
                    } catch (_: Exception) {
                        ""
                    }
                    val serverMsg = runCatching {
                        Json.parseToJsonElement(text).jsonObject["error"]
                            ?.jsonPrimitive?.content
                    }.getOrNull()
                    throw ApiException(
                        status.value,
                        text,
                        serverMsg ?: "HTTP ${status.value}",
                    )
                }
            }
        }
    }

    lateinit var api: ApiService
        private set

    fun init(ctx: Context) {
        if (!this::api.isInitialized) {
            api = ApiService()
        }
    }

    fun sessionToken(): String? = Uikit.getSessionToken()

    fun clearSession() {
        Uikit.setSessionToken(null)
    }

    fun fullUrl(path: String?): String? {
        if (path.isNullOrBlank()) return null
        if (path.startsWith("http://") || path.startsWith("https://")) return path
        return BASE_URL.trimEnd('/') + "/" + path.trimStart('/')
    }

    fun authCookie(): String? {
        val token = sessionToken() ?: return null
        return "ws_token=$token"
    }
}

internal fun bodyObj(m: Map<String, *>): JsonObject {
    val out = kotlinx.serialization.json.buildJsonObject {
        m.forEach { (k, v) ->
            put(k, when (v) {
                null -> JsonNull
                is String -> JsonPrimitive(v)
                is Number -> JsonPrimitive(v)
                is Boolean -> JsonPrimitive(v)
                is JsonElement -> v
                else -> JsonPrimitive(v.toString())
            })
        }
    }
    return out
}
