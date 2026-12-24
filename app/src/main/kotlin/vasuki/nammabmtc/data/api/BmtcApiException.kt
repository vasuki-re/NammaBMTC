package vasuki.nammabmtc.data.api

class BmtcApiException(
    message: String,
) : Exception(message)

fun Throwable.apiMessageOr(fallback: String): String = (this as? BmtcApiException)?.message?.takeIf { it.isNotBlank() } ?: fallback
