package vasuki.nammabmtc.data.model

import com.google.gson.annotations.SerializedName

data class VehicleTripDetailsResponse(
    @SerializedName("RouteDetails")
    val routeDetails: List<RouteStopItem>? = null,
    @SerializedName("LiveLocation")
    val liveLocation: List<LiveLocationItem>? = null,
    @SerializedName("Message")
    val message: String? = null,
    @SerializedName("Issuccess")
    val isSuccess: Boolean? = null,
    @SerializedName("responsecode")
    val responseCode: Int? = null,
)

data class LiveLocationItem(
    @SerializedName("latitude")
    val latitude: Double? = null,
    @SerializedName("longitude")
    val longitude: Double? = null,
    @SerializedName("location")
    val location: String? = null,
    @SerializedName("lastrefreshon")
    val lastRefreshOn: String? = null,
    @SerializedName("nextstop")
    val nextStop: String? = null,
    @SerializedName("previousstop")
    val previousStop: String? = null,
    @SerializedName("vehicleid")
    val vehicleId: Int? = null,
    @SerializedName("vehiclenumber")
    val vehicleNumber: String? = null,
    @SerializedName("routeno")
    val routeNo: String? = null,
    @SerializedName("servicetype")
    val serviceType: String? = null,
    @SerializedName("heading")
    val heading: Float? = null,
    @SerializedName("trip_status")
    val tripStatus: Double? = null,
    @SerializedName("lastreceiveddatetimeflag")
    val lastReceivedDateTimeFlag: Int? = null,
)

data class RouteStopItem(
    @SerializedName("rowid")
    val rowId: Int? = null,
    @SerializedName("tripid")
    val tripId: Long? = null,
    @SerializedName("routeno")
    val routeNo: String? = null,
    @SerializedName("routeid")
    val routeId: Int? = null,
    @SerializedName("routename")
    val routeName: String? = null,
    @SerializedName("busno")
    val busNo: String? = null,
    @SerializedName("tripstatus")
    val tripStatus: String? = null,
    @SerializedName("sourcestation")
    val sourceStation: String? = null,
    @SerializedName("destinationstation")
    val destinationStation: String? = null,
    @SerializedName("servicetype")
    val serviceType: String? = null,
    @SerializedName("lastupdatedat")
    val lastUpdatedAt: String? = null,
    @SerializedName("stationname")
    val stationName: String? = null,
    @SerializedName("stationid")
    val stationId: Int? = null,
    @SerializedName("actual_arrivaltime")
    val actualArrivalTime: String? = null,
    @SerializedName("etastatus")
    val etaStatus: String? = null,
    @SerializedName("latitude")
    val latitude: Double? = null,
    @SerializedName("longitude")
    val longitude: Double? = null,
    @SerializedName("currentstop")
    val currentStop: String? = null,
    @SerializedName("laststop")
    val lastStop: String? = null,
    @SerializedName("nextstop")
    val nextStop: String? = null,
    @SerializedName("stopstatus")
    val stopStatus: Int? = null,
    @SerializedName("stopstatus_distance")
    val stopStatusDistance: Double? = null,
    @SerializedName("lastetaupdated")
    val lastEtaUpdated: String? = null,
)
