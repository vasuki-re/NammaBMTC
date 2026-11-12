package vasuki.nammabmtc.data.api

/**
 * The server answered HTTP 200 but reported a failure in the response envelope
 * (`Issuccess == false` or `responsecode != 200`).
 */
class BmtcApiException(message: String) : Exception(message)

/** Uses the server-provided message when the failure is a real API error, else a local fallback. */
fun Throwable.apiMessageOr(fallback: String): String =
    (this as? BmtcApiException)?.message?.takeIf { it.isNotBlank() } ?: fallback
