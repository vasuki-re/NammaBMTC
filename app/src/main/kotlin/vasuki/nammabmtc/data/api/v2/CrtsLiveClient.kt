package vasuki.nammabmtc.data.api.v2

import com.google.gson.Gson
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

class CrtsLiveClient(
    private val api: ZophopApiService = ZophopApiClient.service,
    private val gson: Gson = Gson(),
) {
    private val configMutex = Mutex()

    @Volatile
    private var cachedEndpoint: CrtsEndpoint? = null

    @Volatile
    private var configFetchedAtMillis: Long = 0L

    private data class CrtsEndpoint(
        val baseUrl: String,
        val path: String,
    )

    private data class HandshakeInfo(
        val sid: String,
        val pingIntervalMs: Long,
    )

    private suspend fun resolveEndpoint(): CrtsEndpoint =
        configMutex.withLock {
            val now = System.currentTimeMillis()
            val existing = cachedEndpoint
            if (existing != null && now - configFetchedAtMillis < CONFIG_TTL_MS) {
                return existing
            }
            val fetched =
                try {
                    val config = api.getCrtsConfig(ZophopApiClient.buildMetaJson())
                    val conn = config.connection
                    val base = conn?.baseUrl?.trim()?.trimEnd('/')
                    val path = conn?.path?.trim()?.trimEnd('/')
                    if (!base.isNullOrBlank() && !path.isNullOrBlank()) {
                        CrtsEndpoint(base, path)
                    } else {
                        null
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }

            val resolved = fetched ?: existing ?: CrtsEndpoint(DEFAULT_BASE_URL, DEFAULT_PATH)
            cachedEndpoint = resolved
            configFetchedAtMillis = if (fetched != null) now else now - CONFIG_TTL_MS + CONFIG_RETRY_MS
            resolved
        }

    private fun buildPollingUrl(
        endpoint: CrtsEndpoint,
        sid: String? = null,
    ): String {
        val base = "${endpoint.baseUrl}${endpoint.path}/?EIO=3&transport=polling"
        return if (sid.isNullOrBlank()) base else "$base&sid=$sid"
    }

    private fun buildWebSocketUrl(
        endpoint: CrtsEndpoint,
        sid: String,
    ): String {
        val wsBase =
            endpoint.baseUrl
                .replaceFirst("https://", "wss://")
                .replaceFirst("http://", "ws://")
        return "$wsBase${endpoint.path}/?EIO=3&transport=websocket&sid=$sid"
    }

    suspend fun fetchRouteBusesOnce(routeId: String): Result<List<V2LiveBusPayload>> =
        fetchOnceInternal("routes:$routeId") { resObj ->
            parseLiveBuses(resObj)
        }

    suspend fun fetchStopRouteEtasOnce(
        stopId: String,
        routeId: String,
    ): Result<List<V2EtaPayload>> =
        fetchOnceInternal("etas:$stopId:$routeId") { resObj ->
            parseEtas(resObj)
        }

    private suspend fun <T> fetchOnceInternal(
        ref: String,
        parser: (JSONObject) -> List<T>,
    ): Result<List<T>> =
        withContext(Dispatchers.IO) {
            try {
                val endpoint = resolveEndpoint()
                val sessionJar = ZophopApiClient.newSessionCookieJar()
                val sessionClient =
                    ZophopApiClient.okHttpClient
                        .newBuilder()
                        .cookieJar(sessionJar)
                        .build()
                val handshake = performHandshake(endpoint, sessionClient)
                val requestId = UUID.randomUUID().toString().take(8)
                val payload =
                    JSONObject()
                        .put("requestId", requestId)
                        .put("ref", ref)
                        .toString()
                val socketMsg = "42" + JSONArray().put("once").put(payload).toString()
                val framed = "${socketMsg.length}:$socketMsg"
                val postUrl = buildPollingUrl(endpoint, handshake.sid)

                val postReq =
                    Request
                        .Builder()
                        .url(postUrl)
                        .post(framed.toRequestBody(TEXT_MEDIA_TYPE))
                        .build()

                sessionClient.newCall(postReq).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("CRTS subscribe failed: HTTP ${resp.code}")
                    }
                }

                val items = mutableListOf<T>()
                repeat(MAX_POLL_ATTEMPTS) {
                    val pollReq =
                        Request
                            .Builder()
                            .url(postUrl)
                            .get()
                            .build()
                    val raw =
                        sessionClient.newCall(pollReq).execute().use { resp ->
                            if (!resp.isSuccessful) {
                                throw IOException("CRTS poll failed: HTTP ${resp.code}")
                            }
                            resp.body?.string().orEmpty()
                        }
                    val packets = parseEngineIoPackets(raw)
                    var matched = false
                    for (packet in packets) {
                        val inner = extractMessagePayload(packet) ?: continue
                        if (inner.optString("ref") == ref) {
                            val resObj =
                                inner.optJSONObject("res")
                                    ?: return@withContext Result.failure(IOException("CRTS response missing payload"))
                            items.clear()
                            items.addAll(parser(resObj))
                            matched = true
                            break
                        }
                    }
                    if (matched) {
                        return@withContext Result.success(items)
                    }
                    delay(200L)
                }
                Result.failure(IOException("CRTS response timed out"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    fun observeRouteBuses(routeId: String): Flow<List<V2LiveBusPayload>> =
        callbackFlow {
            val ref = "routes:$routeId"
            val busState = LinkedHashMap<String, V2LiveBusPayload>()
            val closedByUs = AtomicBoolean(false)
            val webSocketRef = AtomicReference<WebSocket?>(null)

            val job =
                launch(Dispatchers.IO) {
                    while (isActive && !closedByUs.get()) {
                        val endpoint = resolveEndpoint()
                        val sessionJar = ZophopApiClient.newSessionCookieJar()
                        val sessionHttpClient =
                            ZophopApiClient.okHttpClient
                                .newBuilder()
                                .cookieJar(sessionJar)
                                .build()
                        val sessionWsClient =
                            ZophopApiClient.webSocketClient
                                .newBuilder()
                                .cookieJar(sessionJar)
                                .readTimeout(0, TimeUnit.MILLISECONDS)
                                .pingInterval(0, TimeUnit.SECONDS)
                                .build()
                        val handshake =
                            try {
                                performHandshake(endpoint, sessionHttpClient)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                null
                            }
                        if (handshake == null) {
                            delay(RECONNECT_DELAY_MS)
                            continue
                        }

                        val upgraded = AtomicBoolean(false)
                        val socketClosed = AtomicBoolean(false)
                        val requestId = UUID.randomUUID().toString().take(8)
                        val subPayload =
                            JSONObject()
                                .put("requestId", requestId)
                                .put("ref", ref)
                                .toString()
                        val subPacket = "42" + JSONArray().put("subscribe").put(subPayload).toString()

                        val wsReq = Request.Builder().url(buildWebSocketUrl(endpoint, handshake.sid)).build()
                        webSocketRef.set(
                            sessionWsClient.newWebSocket(
                                wsReq,
                                object : WebSocketListener() {
                                    override fun onOpen(
                                        webSocket: WebSocket,
                                        response: Response,
                                    ) {
                                        webSocket.send("2probe")
                                    }

                                    override fun onMessage(
                                        webSocket: WebSocket,
                                        text: String,
                                    ) {
                                        when {
                                            text == "3probe" -> {
                                                upgraded.set(true)
                                                webSocket.send("5")
                                                webSocket.send(subPacket)
                                            }

                                            text.startsWith("42") -> {
                                                val inner = extractMessagePayload(text) ?: return
                                                if (inner.optString("ref") != ref) return
                                                val resObj = inner.optJSONObject("res") ?: return
                                                synchronized(busState) {
                                                    applyBusDelta(busState, resObj)
                                                    val fresh = filterFreshBuses(busState.values)
                                                    trySend(fresh)
                                                }
                                            }
                                        }
                                    }

                                    override fun onFailure(
                                        webSocket: WebSocket,
                                        t: Throwable,
                                        response: Response?,
                                    ) {
                                        socketClosed.set(true)
                                    }

                                    override fun onClosed(
                                        webSocket: WebSocket,
                                        code: Int,
                                        reason: String,
                                    ) {
                                        socketClosed.set(true)
                                    }
                                },
                            ),
                        )

                        var elapsedMs = 0L
                        var lastPingAtMs = System.currentTimeMillis()
                        val pingInterval = handshake.pingIntervalMs.coerceIn(10_000L, 45_000L)
                        while (isActive && !closedByUs.get() && !socketClosed.get()) {
                            delay(1_000L)
                            elapsedMs += 1_000L
                            if (!upgraded.get() && elapsedMs >= 6_000L) {
                                break
                            }
                            val now = System.currentTimeMillis()
                            if (upgraded.get() && now - lastPingAtMs >= pingInterval) {
                                lastPingAtMs = now
                                webSocketRef.get()?.send("2")
                            }
                        }

                        webSocketRef.getAndSet(null)?.close(1000, "reconnect")

                        if (!upgraded.get() && isActive && !closedByUs.get()) {
                            fetchRouteBusesOnce(routeId).onSuccess { buses ->
                                trySend(buses)
                            }
                            delay(POLL_FALLBACK_INTERVAL_MS)
                        } else if (isActive && !closedByUs.get()) {
                            delay(RECONNECT_DELAY_MS)
                        }
                    }
                }

            awaitClose {
                closedByUs.set(true)
                job.cancel()
                webSocketRef.getAndSet(null)?.close(1000, "closed")
            }
        }

    private fun performHandshake(
        endpoint: CrtsEndpoint,
        client: OkHttpClient,
    ): HandshakeInfo {
        val url = buildPollingUrl(endpoint)
        val req =
            Request
                .Builder()
                .url(url)
                .get()
                .build()
        val raw =
            client.newCall(req).execute().use { resp ->
                check(resp.isSuccessful) { "CRTS handshake failed: HTTP ${resp.code}" }
                resp.body?.string().orEmpty()
            }
        val firstPacket =
            parseEngineIoPackets(raw).firstOrNull()
                ?: error("Empty CRTS handshake response")
        val jsonText = firstPacket.removePrefix("0")
        val obj = JSONObject(jsonText)
        val sid = obj.optString("sid")
        check(sid.isNotBlank()) { "Missing CRTS sid" }
        val pingInterval = obj.optLong("pingInterval", 25_000L)
        return HandshakeInfo(sid, pingInterval)
    }

    private fun parseEngineIoPackets(raw: String): List<String> {
        val packets = mutableListOf<String>()
        var idx = 0
        while (idx < raw.length) {
            val colon = raw.indexOf(':', idx)
            if (colon == -1) break
            val length = raw.substring(idx, colon).trim().toIntOrNull() ?: break
            val start = colon + 1
            val end = (start + length).coerceAtMost(raw.length)
            if (start < raw.length) {
                packets.add(raw.substring(start, end))
            }
            idx = end
        }
        return packets
    }

    private fun extractMessagePayload(packet: String): JSONObject? {
        if (!packet.startsWith("42")) return null
        return runCatching {
            val array = JSONArray(packet.substring(2))
            if (array.length() < 2 || array.optString(0) != "message") return null
            val rawInner = array.opt(1)
            when (rawInner) {
                is JSONObject -> rawInner
                is String -> JSONObject(rawInner)
                else -> null
            }
        }.getOrNull()
    }

    private fun parseLiveBuses(resObj: JSONObject): List<V2LiveBusPayload> {
        val map = LinkedHashMap<String, V2LiveBusPayload>()
        applyBusDelta(map, resObj)
        return filterFreshBuses(map.values)
    }

    private fun applyBusDelta(
        target: MutableMap<String, V2LiveBusPayload>,
        resObj: JSONObject,
    ) {
        val keys = resObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = resObj.opt(key)
            if (value == null || value == JSONObject.NULL) {
                target.remove(key)
                continue
            }
            val json =
                when (value) {
                    is String -> value
                    is JSONObject -> value.toString()
                    else -> continue
                }
            if (json.isBlank() || json == "null") {
                target.remove(key)
                continue
            }
            val parsed = runCatching { gson.fromJson(json, V2LiveBusPayload::class.java) }.getOrNull()
            if (parsed != null) {
                target[key] = parsed
            }
        }
    }

    private fun filterFreshBuses(buses: Collection<V2LiveBusPayload>): List<V2LiveBusPayload> {
        val now = System.currentTimeMillis()
        return buses
            .filter { bus ->
                val lat = bus.latitude
                val lon = bus.longitude
                val ts = bus.timestampMillis
                val validCoords = lat != null && lon != null && lat in 11.0..15.5 && lon in 75.0..80.0
                val validAge = ts != null && (now - ts) in -MAX_FUTURE_SKEW_MS..MAX_BUS_AGE_MS
                validCoords && validAge
            }.distinctBy { it.vehicleNumber?.uppercase() ?: "${it.latitude},${it.longitude}" }
    }

    private fun parseEtas(resObj: JSONObject): List<V2EtaPayload> {
        val now = System.currentTimeMillis()
        val items = mutableListOf<V2EtaPayload>()
        val keys = resObj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = resObj.opt(key) ?: continue
            val json =
                when (value) {
                    is String -> value
                    is JSONObject -> value.toString()
                    else -> continue
                }
            val parsed = runCatching { gson.fromJson(json, V2EtaPayload::class.java) }.getOrNull() ?: continue
            val ts = parsed.timestampMillis
            if (ts != null && (now - ts) in -MAX_FUTURE_SKEW_MS..MAX_BUS_AGE_MS) {
                items.add(parsed)
            }
        }
        return items.sortedBy { if ((it.etaSeconds ?: -1) >= 0) it.etaSeconds!! else Int.MAX_VALUE }
    }

    companion object {
        private const val DEFAULT_BASE_URL = "https://crtslb.chalo.com"
        private const val DEFAULT_PATH = "/products/live/partitions/0"
        private const val CONFIG_TTL_MS = 6 * 60 * 60 * 1000L
        private const val CONFIG_RETRY_MS = 60_000L
        private const val MAX_POLL_ATTEMPTS = 4
        private const val MAX_BUS_AGE_MS = 5 * 60_000L
        private const val MAX_FUTURE_SKEW_MS = 2 * 60_000L
        private const val RECONNECT_DELAY_MS = 4_000L
        private const val POLL_FALLBACK_INTERVAL_MS = 15_000L
        private val TEXT_MEDIA_TYPE = "text/plain;charset=UTF-8".toMediaType()
    }
}
