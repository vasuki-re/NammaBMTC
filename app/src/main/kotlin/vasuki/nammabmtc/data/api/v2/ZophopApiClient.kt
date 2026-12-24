package vasuki.nammabmtc.data.api.v2

import android.os.Build
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import org.json.JSONObject
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object ZophopApiClient {
    private const val BASE_URL = "https://production.zophop.com/"
    private const val CITY = "bengaluru"
    private const val ANDROID_VERSION_CODE = 1340

    private class InMemoryCookieJar : CookieJar {
        private val store = ConcurrentHashMap<String, MutableMap<String, Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val hostCookies = store.getOrPut(url.host) { ConcurrentHashMap() }
            val now = System.currentTimeMillis()
            for (cookie in cookies) {
                if (cookie.expiresAt < now) {
                    hostCookies.remove(cookie.name)
                } else {
                    hostCookies[cookie.name] = cookie
                }
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val hostCookies = store[url.host] ?: return emptyList()
            val now = System.currentTimeMillis()
            val valid = mutableListOf<Cookie>()
            val iterator = hostCookies.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                val cookie = entry.value
                if (cookie.expiresAt < now) {
                    iterator.remove()
                } else if (cookie.matches(url)) {
                    valid.add(cookie)
                }
            }
            return valid
        }
    }

    fun newSessionCookieJar(): CookieJar = InMemoryCookieJar()

    val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .cookieJar(InMemoryCookieJar())
            .addInterceptor { chain ->
                val request = chain.request().newBuilder()
                    .header("User-Agent", "okhttp/4.12.0")
                    .header("Accept", "application/json")
                    .build()
                chain.proceed(request)
            }
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    val webSocketClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .readTimeout(0, TimeUnit.MILLISECONDS)
            .pingInterval(25, TimeUnit.SECONDS)
            .build()
    }

    private val retrofit: Retrofit by lazy {
        Retrofit.Builder()
            .baseUrl(BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    val service: ZophopApiService by lazy {
        retrofit.create(ZophopApiService::class.java)
    }

    fun buildMetaJson(city: String = CITY): String {
        val model = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"
        return JSONObject()
            .put("city", city)
            .put("osVersion", Build.VERSION.SDK_INT)
            .put("language", "en")
            .put("androidModel", model)
            .put("androidVersionCode", ANDROID_VERSION_CODE)
            .toString()
    }

    fun buildBulkMeta(): V2BulkRouteDetailsMeta {
        val model = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android"
        return V2BulkRouteDetailsMeta(
            androidModel = model,
            androidVersionCode = ANDROID_VERSION_CODE,
            city = CITY,
            language = "en",
            osVersion = Build.VERSION.SDK_INT,
            userId = ""
        )
    }

    fun currentDayName(): String =
        SimpleDateFormat("EEEE", Locale.US).format(Date())
}
