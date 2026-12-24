package vasuki.nammabmtc.data.api

import com.google.gson.Gson
import com.google.gson.JsonSyntaxException
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody

class BmtcJsonUnquoteInterceptor : Interceptor {
    private val gson = Gson()

    override fun intercept(chain: Interceptor.Chain): Response {
        val response = chain.proceed(chain.request())
        val body = response.body ?: return response
        val raw = body.string()
        val trimmed = raw.trim()

        val unwrappedJson =
            if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
                try {
                    gson.fromJson(trimmed, String::class.java) ?: trimmed
                } catch (_: JsonSyntaxException) {
                    trimmed
                }
            } else {
                raw
            }

        val mediaType = "application/json; charset=UTF-8".toMediaTypeOrNull()
        val newBody = unwrappedJson.toResponseBody(mediaType)
        return response.newBuilder().body(newBody).build()
    }
}
