package vasuki.nammabmtc.data.model

import com.google.gson.annotations.SerializedName

data class RouteSearchResponse(
    @SerializedName("data")
    val data: List<RouteSearchItem>? = null,
    @SerializedName("Message")
    val message: String? = null,
    @SerializedName("Issuccess")
    val isSuccess: Boolean? = null,
    @SerializedName("responsecode")
    val responseCode: Int? = null,
)

data class RouteSearchItem(
    @SerializedName("routeno")
    val routeNo: String? = null,
    @SerializedName("routeparentid")
    val routeParentId: Int? = null,
    val v2RouteId: String? = null,
    val v2ReverseRouteId: String? = null,
)

data class RouteDetailsResponse(
    @SerializedName("up")
    val up: RouteDirectionData? = null,
    @SerializedName("down")
    val down: RouteDirectionData? = null,
    @SerializedName("message")
    val message: String? = null,
    @SerializedName("issuccess")
    val isSuccess: Boolean? = null,
    @SerializedName("responsecode")
    val responseCode: Int? = null,
)

data class RouteDirectionData(
    @SerializedName("data")
    val stops: List<RouteStopDetail>? = null,
    @SerializedName("mapData")
    val activeBuses: List<ActiveBusItem>? = null,
)

data class RouteStopDetail(
    @SerializedName("routeid")
    val routeId: Int? = null,
    @SerializedName("stationid")
    val stationId: Int? = null,
    @SerializedName("stationname")
    val stationName: String? = null,
    @SerializedName("from")
    val from: String? = null,
    @SerializedName("to")
    val to: String? = null,
    @SerializedName("routeno")
    val routeNo: String? = null,
    @SerializedName("centerlat")
    val centerLat: Double? = null,
    @SerializedName("centerlong")
    val centerLong: Double? = null,
    val v2StopId: String? = null,
)

data class ActiveBusItem(
    @SerializedName("vehicleid")
    val vehicleId: Int? = null,
    @SerializedName("vehiclenumber")
    val vehicleNumber: String? = null,
    @SerializedName("servicetype")
    val serviceType: String? = null,
    @SerializedName("centerlat")
    val centerLat: Double? = null,
    @SerializedName("centerlong")
    val centerLong: Double? = null,
    @SerializedName("heading")
    val heading: Float? = null,
    @SerializedName("eta")
    val eta: String? = null,
    @SerializedName("lastrefreshon")
    val lastRefreshOn: String? = null,
    @SerializedName("lastreceiveddatetimeflag")
    val lastReceivedDateTimeFlag: Int? = null,
)
