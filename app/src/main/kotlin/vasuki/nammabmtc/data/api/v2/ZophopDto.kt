package vasuki.nammabmtc.data.api.v2

import com.google.gson.annotations.SerializedName
import vasuki.nammabmtc.data.model.RouteDetailsResponse
import com.google.android.gms.maps.model.LatLng

data class V2RouteSearchItem(
    @SerializedName("route_id")
    val routeId: String? = null,
    @SerializedName("route_name")
    val routeName: String? = null,
    @SerializedName("agency_name")
    val agencyName: String? = null,
    @SerializedName("first_stop_name")
    val firstStopName: String? = null,
    @SerializedName("last_stop_name")
    val lastStopName: String? = null,
    @SerializedName("direction_stop_name")
    val directionStopName: String? = null,
    @SerializedName("transport_type")
    val transportType: String? = null,
    @SerializedName("station_type")
    val stationType: String? = null,
    @SerializedName("spf")
    val specialFeatures: List<String>? = null
)

data class V2PairedRoute(
    val routeName: String,
    val primary: V2RouteSearchItem,
    val reverse: V2RouteSearchItem? = null,
    val alternateIds: List<String> = emptyList(),
    val reverseAlternateIds: List<String> = emptyList()
)

data class V2StopItem(
    @SerializedName("stop_id")
    val stopId: String? = null,
    @SerializedName("stop_name")
    val stopName: String? = null,
    @SerializedName("stop_lat")
    val stopLat: Double? = null,
    @SerializedName("stop_lon")
    val stopLon: Double? = null,
    @SerializedName("short_id")
    val shortId: Int? = null,
    @SerializedName("station_type")
    val stationType: String? = null,
    @SerializedName("transport_type")
    val transportType: String? = null,
    @SerializedName("distance")
    val distance: Double? = null
)

data class V2RouteDetailsOldResponse(
    @SerializedName("route")
    val route: V2RouteDetailPayload? = null,
    @SerializedName("timeTable")
    val timeTable: List<V2TimeTableItem>? = null
)

data class V2RouteDetailPayload(
    @SerializedName("route_id")
    val routeId: String? = null,
    @SerializedName("route_name")
    val routeName: String? = null,
    @SerializedName("reverse_routeId")
    val reverseRouteId: String? = null,
    @SerializedName("agency_name")
    val agencyName: String? = null,
    @SerializedName("short_id")
    val shortId: Int? = null,
    @SerializedName("polyline")
    val polyline: String? = null,
    @SerializedName("isLive")
    val isLive: Boolean? = null,
    @SerializedName("stopSequenceWithDetails")
    val stopSequenceWithDetails: List<V2StopItem>? = null,
    @SerializedName("first_stop")
    val firstStop: V2StopItem? = null,
    @SerializedName("last_stop")
    val lastStop: V2StopItem? = null,
    @SerializedName("spf")
    val specialFeatures: List<String>? = null
)

data class V2TimeTableItem(
    @SerializedName("start_time")
    val startTime: Int? = null,
    @SerializedName("isFrequency")
    val isFrequency: Boolean? = null,
    @SerializedName("extrapolated")
    val extrapolated: Boolean? = null
)

data class V2BulkRouteDetailsRequest(
    @SerializedName("location")
    val location: V2BulkRouteLocation,
    @SerializedName("meta")
    val meta: V2BulkRouteDetailsMeta,
    @SerializedName("routeIdsToVersionMap")
    val routeIdsToVersionMap: Map<String, Int>
)

data class V2BulkRouteLocation(
    @SerializedName("lat")
    val lat: Double,
    @SerializedName("lng")
    val lng: Double
)

data class V2BulkRouteDetailsMeta(
    @SerializedName("androidModel")
    val androidModel: String,
    @SerializedName("androidVersionCode")
    val androidVersionCode: Int,
    @SerializedName("city")
    val city: String,
    @SerializedName("language")
    val language: String,
    @SerializedName("osVersion")
    val osVersion: Int,
    @SerializedName("userId")
    val userId: String = ""
)

data class V2BulkRouteDetailsResponse(
    @SerializedName("routes")
    val routes: List<V2BulkRouteEntry>? = null,
    @SerializedName("version")
    val version: Int? = null
)

data class V2BulkRouteEntry(
    @SerializedName("routeId")
    val routeId: String? = null,
    @SerializedName("status")
    val status: String? = null,
    @SerializedName("version")
    val version: Int? = null,
    @SerializedName("staticData")
    val staticData: V2BulkRouteStaticData? = null
)

data class V2BulkRouteStaticData(
    @SerializedName("route_name")
    val routeName: String? = null,
    @SerializedName("agency_name")
    val agencyName: String? = null,
    @SerializedName("polyline")
    val polyline: String? = null,
    @SerializedName("stopSequenceWithDetails")
    val stopSequenceWithDetails: List<V2StopItem>? = null
)

data class V2PlaceSearchResponse(
    @SerializedName("data")
    val data: V2PlaceSearchData? = null
)

data class V2PlaceSearchData(
    @SerializedName("routes")
    val routes: List<V2RouteSearchItem>? = null,
    @SerializedName("stopsAndPlaces")
    val stopsAndPlaces: List<V2SearchStopOrPlace>? = null
)

data class V2SearchStopOrPlace(
    @SerializedName("result_type")
    val resultType: String? = null,
    @SerializedName("stop_id")
    val stopId: String? = null,
    @SerializedName("stop_name")
    val stopName: String? = null,
    @SerializedName("stop_lat")
    val stopLat: Double? = null,
    @SerializedName("stop_lon")
    val stopLon: Double? = null,
    @SerializedName("station_type")
    val stationType: String? = null
)

data class V2TripPlannerRequest(
    @SerializedName("fromLat")
    val fromLat: Double,
    @SerializedName("fromLon")
    val fromLon: Double,
    @SerializedName("fromStopId")
    val fromStopId: String?,
    @SerializedName("startTimeMillis")
    val startTimeMillis: Long,
    @SerializedName("toLat")
    val toLat: Double,
    @SerializedName("toLon")
    val toLon: Double,
    @SerializedName("toStopId")
    val toStopId: String?,
    @SerializedName("transitMode")
    val transitMode: String = "bus"
)

data class V2TripPlannerResponse(
    @SerializedName("payload")
    val payload: V2TripPlannerPayload? = null,
    @SerializedName("status")
    val status: String? = null
)

data class V2TripPlannerPayload(
    @SerializedName("itineraries")
    val itineraries: List<V2Itinerary>? = null,
    @SerializedName("nearbyItineraries")
    val nearbyItineraries: List<V2Itinerary>? = null
)

data class V2Itinerary(
    @SerializedName("distance")
    val distance: Double? = null,
    @SerializedName("total_fare")
    val totalFare: Double? = null,
    @SerializedName("inCompleteFare")
    val inCompleteFare: Boolean? = null,
    @SerializedName("fares")
    val fares: List<V2FareEntry>? = null,
    @SerializedName("travel_time")
    val travelTimeSeconds: Int? = null,
    @SerializedName("legs")
    val legs: List<V2TripLeg>? = null
)

data class V2FareEntry(
    @SerializedName("default_fare")
    val defaultFare: Double? = null,
    @SerializedName("fare_tuples")
    val fareTuples: List<V2FareTuple>? = null,
    @SerializedName("leg_index")
    val legIndices: List<Int>? = null
)

data class V2FareTuple(
    @SerializedName("amount")
    val amount: Double? = null,
    @SerializedName("fare_type")
    val fareType: String? = null
)

data class V2TripLeg(
    @SerializedName("route_id")
    val routeId: String? = null,
    @SerializedName("route_name")
    val routeName: String? = null,
    @SerializedName("agency_name")
    val agencyName: String? = null,
    @SerializedName("mode")
    val mode: String? = null,
    @SerializedName("distance")
    val distance: Double? = null,
    @SerializedName("travel_time")
    val travelTimeSeconds: Int? = null,
    @SerializedName("frequency")
    val frequencyMinutes: Int? = null,
    @SerializedName("isFrequencyLeg")
    val isFrequencyLeg: Boolean? = null,
    @SerializedName("start_place_name")
    val startPlaceName: String? = null,
    @SerializedName("end_place_name")
    val endPlaceName: String? = null,
    @SerializedName("first_stop_id")
    val firstStopId: String? = null,
    @SerializedName("last_stop_id")
    val lastStopId: String? = null,
    @SerializedName("from_lat")
    val fromLat: Double? = null,
    @SerializedName("from_lon")
    val fromLon: Double? = null,
    @SerializedName("to_lat")
    val toLat: Double? = null,
    @SerializedName("to_lon")
    val toLon: Double? = null,
    @SerializedName("start_time")
    val startTimeSeconds: Int? = null,
    @SerializedName("end_time")
    val endTimeSeconds: Int? = null,
    @SerializedName("special_features")
    val specialFeatures: List<String>? = null
)

data class V2VehicleLocationResponse(
    @SerializedName("lP")
    val lastPoint: V2VehiclePoint? = null,
    @SerializedName("bearing")
    val bearing: Float? = null,
    @SerializedName("nS")
    val nextStopId: String? = null,
    @SerializedName("sp")
    val speed: Double? = null,
    @SerializedName("hS")
    val haltState: V2HaltState? = null,
    @SerializedName("ag")
    val agency: String? = null,
    @SerializedName("ct")
    val city: String? = null,
    @SerializedName("gpsSrc")
    val gpsSource: String? = null
)

data class V2VehiclePoint(
    @SerializedName("lt")
    val latitude: Double? = null,
    @SerializedName("ln")
    val longitude: Double? = null,
    @SerializedName("tS")
    val timestampMillis: Long? = null,
    @SerializedName("pSp")
    val pointSpeed: Double? = null
)

data class V2HaltState(
    @SerializedName("hS")
    val status: String? = null
)

data class V2CrtsConfigResponse(
    @SerializedName("connection")
    val connection: V2CrtsConnectionConfig? = null
)

data class V2CrtsConnectionConfig(
    @SerializedName("baseUrl")
    val baseUrl: String? = null,
    @SerializedName("path")
    val path: String? = null,
    @SerializedName("timeout")
    val timeoutMillis: Long? = null,
    @SerializedName("enableCookie")
    val enableCookie: Boolean? = null
)

data class V2LiveBusPayload(
    @SerializedName("vNo")
    val vehicleNumber: String? = null,
    @SerializedName("_latitude")
    val latitude: Double? = null,
    @SerializedName("_longitude")
    val longitude: Double? = null,
    @SerializedName("bearing")
    val bearing: Float? = null,
    @SerializedName("sId")
    val nextStopId: String? = null,
    @SerializedName("psId")
    val previousStopId: String? = null,
    @SerializedName("lSId")
    val lastStopId: String? = null,
    @SerializedName("tS")
    val timestampMillis: Long? = null,
    @SerializedName("psTime")
    val previousStopTimeMillis: Long? = null,
    @SerializedName("eta")
    val etaSeconds: Int? = null,
    @SerializedName("_isHalted")
    val isHalted: Boolean? = null
)

data class V2EtaPayload(
    @SerializedName("vNo")
    val vehicleNumber: String? = null,
    @SerializedName("eta")
    val etaSeconds: Int? = null,
    @SerializedName("dist")
    val distanceMeters: Int? = null,
    @SerializedName("tS")
    val timestampMillis: Long? = null,
    @SerializedName("isHalted")
    val isHalted: Boolean? = null,
    @SerializedName("dest")
    val destination: String? = null,
    @SerializedName("rN")
    val routeName: String? = null
)

data class V2RouteDetailsBundle(
    val routeDetails: RouteDetailsResponse,
    val upRouteId: String?,
    val downRouteId: String?,
    val upWaypoints: List<LatLng>,
    val downWaypoints: List<LatLng>,
    val upServiceType: String? = null,
    val downServiceType: String? = null,
    val upAlternateIds: List<String> = emptyList(),
    val downAlternateIds: List<String> = emptyList()
)
