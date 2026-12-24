package vasuki.nammabmtc.data.api

import okhttp3.Interceptor
import okhttp3.Response

class BmtcHeaderInterceptor(
    private val deviceIdProvider: () -> String = { FALLBACK_DEVICE_ID },
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val request =
            original
                .newBuilder()
                .header("User-Agent", "okhttp/4.9.2")
                .header("Content-Type", "application/json; charset=UTF-8")
                .header("Accept", "application/json")
                .header("lan", "en")
                .header("deviceId", deviceIdProvider())
                .header("deviceType", "android")
                .header("authToken", "N/A")
                .build()
        return chain.proceed(request)
    }

    companion object {
        const val FALLBACK_DEVICE_ID = "d41d8cd98f00b204e9800998ecf8427e"
    }
}
