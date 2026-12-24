package vasuki.nammabmtc.data.api

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.UUID
import java.util.concurrent.TimeUnit

object ApiClient {
    private const val BASE_URL = "https://bmtcmobileapi.karnataka.gov.in/"
    private const val PREFS_NAME = "bmtc_device_identity"
    private const val KEY_DEVICE_ID = "device_id"
    private const val LEGACY_ANDROID_ID = "9774d56d682e549c"

    @Volatile
    private var deviceId: String = BmtcHeaderInterceptor.FALLBACK_DEVICE_ID

    fun init(context: Context) {
        deviceId = resolveDeviceId(context.applicationContext)
    }

    @SuppressLint("HardwareIds")
    private fun resolveDeviceId(context: Context): String {
        val androidId =
            runCatching {
                Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            }.getOrNull()
        if (!androidId.isNullOrBlank() && androidId != LEGACY_ANDROID_ID) {
            return androidId
        }

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }?.let { return it }

        val generated = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, generated).apply()
        return generated
    }

    private val sharedConnectionPool = ConnectionPool()
    private val sharedDispatcher = Dispatcher()

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient
            .Builder()
            .connectionPool(sharedConnectionPool)
            .dispatcher(sharedDispatcher)
            .addInterceptor { chain ->
                val request = chain.request()
                val isHeavyPlanning = request.url.encodedPath.contains("TripPlannerMSMD")
                val timeout = if (isHeavyPlanning) 35 else 10
                chain
                    .withConnectTimeout(8, TimeUnit.SECONDS)
                    .withReadTimeout(timeout, TimeUnit.SECONDS)
                    .withWriteTimeout(timeout, TimeUnit.SECONDS)
                    .proceed(request)
            }.addInterceptor(BmtcRetryInterceptor())
            .addInterceptor(BmtcHeaderInterceptor { deviceId })
            .addInterceptor(BmtcJsonUnquoteInterceptor())
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .build()
    }

    private val probeOkHttpClient: OkHttpClient by lazy {
        OkHttpClient
            .Builder()
            .connectionPool(sharedConnectionPool)
            .dispatcher(sharedDispatcher)
            .addInterceptor(BmtcHeaderInterceptor { deviceId })
            .addInterceptor(BmtcJsonUnquoteInterceptor())
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.SECONDS)
            .build()
    }

    private val retrofit: Retrofit by lazy {
        Retrofit
            .Builder()
            .baseUrl(BASE_URL)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    private val probeRetrofit: Retrofit by lazy {
        Retrofit
            .Builder()
            .baseUrl(BASE_URL)
            .client(probeOkHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
    }

    val service: BmtcApiService by lazy {
        retrofit.create(BmtcApiService::class.java)
    }

    val probeService: BmtcApiService by lazy {
        probeRetrofit.create(BmtcApiService::class.java)
    }
}
