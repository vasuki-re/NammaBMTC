package vasuki.nammabmtc.data.model

import com.google.gson.annotations.SerializedName

data class RouteWayPointResponse(
    @SerializedName("data")
    val data: List<RouteWayPointItem>? = null,
    @SerializedName("responsecode")
    val responseCode: Int? = null,
)

data class RouteWayPointItem(
    @SerializedName("latitude")
    val latitude: String? = null,
    @SerializedName("longitude")
    val longitude: String? = null,
)
