package vasuki.nammabmtc.data.model

import com.google.gson.annotations.SerializedName

data class StopSearchResponse(
    @SerializedName("data")
    val data: List<StopSearchItem>? = null,
    @SerializedName("Message")
    val message: String? = null,
    @SerializedName("Issuccess")
    val isSuccess: Boolean? = null,
    @SerializedName("responsecode")
    val responseCode: Int? = null,
)

data class StopSearchItem(
    @SerializedName("routeid")
    val routeId: Int? = null,
    @SerializedName("routename")
    val routeName: String? = null,
    @SerializedName("center_lat")
    val centerLat: Double? = null,
    @SerializedName("center_lon")
    val centerLon: Double? = null,
    @SerializedName("routetypeid")
    val routeTypeId: String? = null,
    @SerializedName("routeno")
    val routeNo: String? = null,
    val v2StopId: String? = null,
)

data class TripPlannerResponse(
    @SerializedName("data")
    val data: TripPlannerData? = null,
    @SerializedName("Message")
    val message: String? = null,
    @SerializedName("Issuccess")
    val isSuccess: Boolean? = null,
    @SerializedName("responsecode")
    val responseCode: Int? = null,
)

data class TripPlannerData(
    @SerializedName("transferRoutes")
    val transferRoutes: List<List<RouteLegItem>>? = null,
)

data class RouteLegItem(
    @SerializedName("approx_fare")
    val approxFare: Double? = null,
    @SerializedName("busNo")
    val busNo: String? = null,
    @SerializedName("distance")
    val distance: Double? = null,
    @SerializedName("duration")
    val duration: String? = null,
    @SerializedName("etaFromStation")
    val etaFromStation: String? = null,
    @SerializedName("etaToStation")
    val etaToStation: String? = null,
    @SerializedName("fromLatitude")
    val fromLatitude: Double? = null,
    @SerializedName("fromLongitude")
    val fromLongitude: Double? = null,
    @SerializedName("fromStationId")
    val fromStationId: Int? = null,
    @SerializedName("fromStationName")
    val fromStationName: String? = null,
    @SerializedName("toLatitude")
    val toLatitude: Double? = null,
    @SerializedName("toLongitude")
    val toLongitude: Double? = null,
    @SerializedName("toStationId")
    val toStationId: Int? = null,
    @SerializedName("toStationName")
    val toStationName: String? = null,
    @SerializedName("routeid")
    val routeId: Int? = null,
    @SerializedName("routeno")
    val routeNo: String? = null,
    @SerializedName("routeParentId")
    val routeParentId: Int? = null,
    @SerializedName("totalDuration")
    val totalDuration: String? = null,
    @SerializedName("tripId")
    val tripId: Int? = null,
    @SerializedName("vehicleId")
    val vehicleId: Int? = null,
    val v2RouteId: String? = null,
    val frequencyMinutes: Int? = null,
    val v2TotalFare: Double? = null,
    val v2LegFare: Double? = null,
    val isV2FareIncomplete: Boolean = false,
)
