package vasuki.nammabmtc.data.api

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.google.gson.JsonParseException
import com.google.gson.stream.MalformedJsonException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.IOException
import java.net.SocketTimeoutException

enum class BmtcV1ApiStatus {
    UNKNOWN,
    UP,
    DOWN,
}

data class BmtcV1HealthState(
    val status: BmtcV1ApiStatus = BmtcV1ApiStatus.UNKNOWN,
    val lastCheckedAtMillis: Long? = null,
    val lastHealthyAtMillis: Long? = null,
    val consecutiveFailures: Int = 0,
    val isChecking: Boolean = false,
    val reason: String? = null,
) {
    val isDown: Boolean get() = status == BmtcV1ApiStatus.DOWN
}

class BmtcV1HealthMonitor(
    context: Context,
    private val probeService: BmtcApiService,
) {
    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val probeMutex = Mutex()
    private val _state = MutableStateFlow(BmtcV1HealthState())
    val state: StateFlow<BmtcV1HealthState> = _state.asStateFlow()

    @Volatile
    private var isForeground = false
    private var recoveryJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun isDown(): Boolean = _state.value.status == BmtcV1ApiStatus.DOWN

    fun recordSuccess() {
        val now = System.currentTimeMillis()
        _state.update {
            it.copy(
                status = BmtcV1ApiStatus.UP,
                lastCheckedAtMillis = now,
                lastHealthyAtMillis = now,
                consecutiveFailures = 0,
                isChecking = false,
                reason = null,
            )
        }
        stopRecoveryLoop()
    }

    fun recordFailure(throwable: Throwable) {
        if (!countsAsServerOutage(throwable)) return
        if (!isNetworkAvailable()) return
        val now = System.currentTimeMillis()
        val reason = formatReason(throwable)
        var transitionedToDown = false
        _state.update { current ->
            val nextFailures = current.consecutiveFailures + 1
            val nextStatus =
                if (nextFailures >= FAILURE_THRESHOLD) {
                    BmtcV1ApiStatus.DOWN
                } else {
                    current.status
                }
            if (current.status != BmtcV1ApiStatus.DOWN && nextStatus == BmtcV1ApiStatus.DOWN) {
                transitionedToDown = true
            }
            current.copy(
                status = nextStatus,
                lastCheckedAtMillis = now,
                consecutiveFailures = nextFailures,
                reason = reason,
            )
        }
        if (transitionedToDown && isForeground) {
            ensureRecoveryLoop()
        }
    }

    suspend fun confirmOutage(): Boolean {
        if (!isNetworkAvailable()) return true
        val healthy = checkNow(force = true)
        return healthy
    }

    suspend fun checkNow(force: Boolean = false): Boolean =
        probeMutex.withLock {
            val current = _state.value
            val now = System.currentTimeMillis()
            if (shouldSkipFreshCheck(current, force, now)) {
                return@withLock true
            }
            if (!isNetworkAvailable()) {
                return@withLock current.status != BmtcV1ApiStatus.DOWN
            }

            _state.update { it.copy(isChecking = true) }
            val result = performProbe()
            val finishedAt = System.currentTimeMillis()
            applyProbeResult(result, finishedAt)
        }

    private fun shouldSkipFreshCheck(
        current: BmtcV1HealthState,
        force: Boolean,
        now: Long,
    ): Boolean {
        val lastChecked = current.lastCheckedAtMillis ?: return false
        return !force && current.status == BmtcV1ApiStatus.UP && now - lastChecked < HEALTHY_CACHE_MS
    }

    private suspend fun performProbe(): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val response = probeService.searchRoute(PROBE_REQUEST)
                val valid = response.responseCode == HTTP_OK || response.isSuccess == true
                if (valid) {
                    Result.success(Unit)
                } else {
                    Result.failure(IOException("Unexpected response code ${response.responseCode ?: "unknown"}"))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Result.failure(e)
            } catch (e: HttpException) {
                Result.failure(e)
            } catch (e: JsonParseException) {
                Result.failure(e)
            } catch (e: MalformedJsonException) {
                Result.failure(e)
            }
        }

    private fun applyProbeResult(
        result: Result<Unit>,
        finishedAt: Long,
    ): Boolean {
        if (result.isSuccess) {
            _state.update {
                it.copy(
                    status = BmtcV1ApiStatus.UP,
                    lastCheckedAtMillis = finishedAt,
                    lastHealthyAtMillis = finishedAt,
                    consecutiveFailures = 0,
                    isChecking = false,
                    reason = null,
                )
            }
            stopRecoveryLoop()
            return true
        }

        val err = result.exceptionOrNull()
        val countsAsOutage = err != null && countsAsServerOutage(err) && isNetworkAvailable()
        _state.update {
            if (countsAsOutage) {
                it.copy(
                    status = BmtcV1ApiStatus.DOWN,
                    lastCheckedAtMillis = finishedAt,
                    consecutiveFailures = maxOf(it.consecutiveFailures + 1, FAILURE_THRESHOLD),
                    isChecking = false,
                    reason = formatReason(err!!),
                )
            } else {
                it.copy(isChecking = false)
            }
        }
        if (countsAsOutage && isForeground) {
            ensureRecoveryLoop()
        }
        return _state.value.status != BmtcV1ApiStatus.DOWN
    }

    fun startForegroundMonitoring() {
        isForeground = true
        registerNetworkCallback()
        if (_state.value.status == BmtcV1ApiStatus.DOWN) {
            ensureRecoveryLoop()
        }
    }

    fun stopForegroundMonitoring() {
        isForeground = false
        unregisterNetworkCallback()
        stopRecoveryLoop()
    }

    private fun ensureRecoveryLoop() {
        if (recoveryJob?.isActive == true) return
        recoveryJob =
            scope.launch {
                var attempt = 0
                var shouldContinue = true
                while (shouldContinue && isWaitingForRecovery(isActive)) {
                    val waitMs = RECOVERY_BACKOFF_MS[attempt.coerceAtMost(RECOVERY_BACKOFF_MS.lastIndex)]
                    delay(waitMs)
                    shouldContinue = isWaitingForRecovery(isActive) && (!isNetworkAvailable() || !checkNow(force = true))
                    attempt++
                }
            }
    }

    private fun isWaitingForRecovery(jobActive: Boolean): Boolean = jobActive && isForeground && _state.value.status == BmtcV1ApiStatus.DOWN

    private fun stopRecoveryLoop() {
        recoveryJob?.cancel()
        recoveryJob = null
    }

    private fun registerNetworkCallback() {
        if (networkCallback != null) return
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    if (isForeground && _state.value.status == BmtcV1ApiStatus.DOWN) {
                        scope.launch {
                            delay(NETWORK_REGAIN_DEBOUNCE_MS)
                            if (isForeground && _state.value.status == BmtcV1ApiStatus.DOWN) {
                                checkNow(force = true)
                            }
                        }
                    }
                }
            }
        val registered =
            runCatching {
                cm.registerDefaultNetworkCallback(callback)
                true
            }.getOrDefault(false)
        if (registered) {
            networkCallback = callback
        }
    }

    private fun unregisterNetworkCallback() {
        val callback = networkCallback ?: return
        networkCallback = null
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(callback) }
    }

    private fun countsAsServerOutage(throwable: Throwable): Boolean =
        when (throwable) {
            is CancellationException -> false
            is BmtcApiException -> false
            is HttpException -> throwable.code() >= HTTP_SERVER_ERROR_MIN || throwable.code() == HTTP_TOO_MANY_REQUESTS
            is IOException -> true
            is JsonParseException -> true
            is MalformedJsonException -> true
            else -> false
        }

    private fun formatReason(throwable: Throwable): String =
        when (throwable) {
            is SocketTimeoutException -> "Server timed out"
            is HttpException -> "HTTP ${throwable.code()}"
            is JsonParseException, is MalformedJsonException -> "Invalid server response"
            is IOException -> "Unable to reach server"
            else -> "Server error"
        }

    private fun isNetworkAvailable(): Boolean {
        val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.activeNetwork?.let(cm::getNetworkCapabilities)
        return cm == null || caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }

    companion object {
        private const val HTTP_OK = 200
        private const val HTTP_TOO_MANY_REQUESTS = 429
        private const val HTTP_SERVER_ERROR_MIN = 500
        private const val FAILURE_THRESHOLD = 2
        private const val HEALTHY_CACHE_MS = 60_000L
        private const val NETWORK_REGAIN_DEBOUNCE_MS = 2_000L
        private val RECOVERY_BACKOFF_MS = longArrayOf(30_000L, 60_000L, 120_000L, 300_000L)
        private val PROBE_REQUEST = mapOf("routetext" to "ZZZZZZ", "lan" to "en")
    }
}
