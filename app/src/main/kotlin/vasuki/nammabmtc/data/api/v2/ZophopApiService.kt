package vasuki.nammabmtc.data.api.v2

import okhttp3.ResponseBody
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query

interface ZophopApiService {

    @GET("scheduler_v4/v4/bengaluru/autocomplete/route")
    suspend fun getRoutes(
        @Query("day") day: String
    ): List<V2RouteSearchItem>

    @GET("scheduler_v4/v4/bengaluru/stops/id")
    suspend fun getStops(): List<V2StopItem>

    @GET("scheduler_v4/v4/bengaluru/nearby/stops")
    suspend fun getNearbyStops(
        @Query("lat") lat: Double,
        @Query("lon") lon: Double,
        @Query("transitMode") transitMode: String = "bus"
    ): List<V2StopItem>

    @GET("scheduler_v4/v4/bengaluru/routedetails")
    suspend fun getRouteDetails(
        @Query("route_id") routeId: String,
        @Query("day") day: String,
        @Query("meta") meta: String
    ): V2RouteDetailsOldResponse

    @POST("scheduler_v4/v5/bengaluru/routedetails")
    suspend fun getBulkRouteDetails(
        @Query("isBackgroundSync") isBackgroundSync: Boolean = false,
        @Body request: V2BulkRouteDetailsRequest
    ): V2BulkRouteDetailsResponse

    @GET("scheduler_v4/v5/bengaluru/search")
    suspend fun search(
        @Header("searchSourceFlow") searchSourceFlow: String = "HOME_SEARCH",
        @Query("searchSource") searchSource: String = "HOME_SEARCH",
        @Query("str") query: String,
        @Query("day") day: String,
        @Query("location") location: String,
        @Query("meta") meta: String
    ): V2PlaceSearchResponse

    @POST("scheduler_v4/v6/bengaluru/tripplanner/bus-wise")
    suspend fun planTrip(
        @Body request: V2TripPlannerRequest
    ): V2TripPlannerResponse

    @GET("scheduler_v4/v5/BENGALURU/tripplanner")
    suspend fun planTripTransfer(
        @Query("from_lat") fromLat: Double,
        @Query("from_lon") fromLon: Double,
        @Query("to_lat") toLat: Double,
        @Query("to_lon") toLon: Double,
        @Query("mode") mode: String = "transit",
        @Query("start_time") startTime: Long,
        @Query("day") day: String,
        @Query("startTimeMillis") startTimeMillis: Long,
        @Query("meta") meta: String
    ): V2TripPlannerResponse

    @GET("vasudha/location/bengaluru/bmtc/bus/{busNo}")
    suspend fun getVehicleLocation(
        @Path("busNo") busNo: String
    ): ResponseBody

    @GET("configuration/crts/live/v2/cities/bengaluru")
    suspend fun getCrtsConfig(
        @Query("meta") meta: String
    ): V2CrtsConfigResponse
}
