package vasuki.nammabmtc.data.api

import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import kotlin.random.Random

class BmtcRetryInterceptor : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val startedAt = System.currentTimeMillis()
        var attempt = 0

        while (true) {
            try {
                val response = chain.proceed(chain.request())
                if (response.isSuccessful ||
                    attempt >= MAX_RETRIES ||
                    !isRetryableStatus(response.code) ||
                    !budgetRemaining(startedAt, attempt)
                ) {
                    return response
                }
                response.body?.close()
                backoff(startedAt, attempt)
                attempt++
            } catch (e: IOException) {
                if (chain.call().isCanceled() ||
                    Thread.currentThread().isInterrupted() ||
                    attempt >= MAX_RETRIES ||
                    !budgetRemaining(startedAt, attempt)
                ) {
                    throw e
                }
                backoff(startedAt, attempt)
                attempt++
            }
        }
    }

    private fun isRetryableStatus(code: Int): Boolean = code in 500..599 || code == 429

    private fun budgetRemaining(
        startedAt: Long,
        attempt: Int,
    ): Boolean = System.currentTimeMillis() - startedAt + backoffMs(attempt) < RETRY_BUDGET_MS

    private fun backoff(
        startedAt: Long,
        attempt: Int,
    ) {
        val elapsed = System.currentTimeMillis() - startedAt
        val waitMs = minOf(backoffMs(attempt), maxOf(1L, RETRY_BUDGET_MS - elapsed))
        try {
            Thread.sleep(waitMs)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException()
        }
    }

    private fun backoffMs(attempt: Int): Long {
        val base = if (attempt == 0) BACKOFF_FIRST_MS else BACKOFF_SECOND_MS
        return (base * (JITTER_MIN + Random.nextDouble() * JITTER_SPAN)).toLong().coerceAtLeast(1L)
    }

    private companion object {
        const val MAX_RETRIES = 1
        const val RETRY_BUDGET_MS = 38000L
        const val BACKOFF_FIRST_MS = 500L
        const val BACKOFF_SECOND_MS = 1500L
        const val JITTER_MIN = 0.8
        const val JITTER_SPAN = 0.4
    }
}
