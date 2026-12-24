package vasuki.nammabmtc.data.api

import retrofit2.http.Body
import retrofit2.http.POST
import vasuki.nammabmtc.data.model.RouteDetailsResponse
import vasuki.nammabmtc.data.model.RouteSearchResponse
import vasuki.nammabmtc.data.model.RouteWayPointResponse
import vasuki.nammabmtc.data.model.StopSearchResponse
import vasuki.nammabmtc.data.model.TripPlannerResponse
import vasuki.nammabmtc.data.model.VehicleListResponse
import vasuki.nammabmtc.data.model.VehicleTripDetailsResponse

interface BmtcApiService {
    @POST("WebAPI/ListVehicles")
    suspend fun searchVehicle(
        @Body request: Map<String, String>,
    ): VehicleListResponse

    @POST("WebAPI/VehicleTripDetails_v2")
    suspend fun getVehicleTripDetails(
        @Body request: Map<String, @JvmSuppressWildcards Any>,
    ): VehicleTripDetailsResponse

    @POST("WebAPI/SearchRoute_v2")
    suspend fun searchRoute(
        @Body request: Map<String, String>,
    ): RouteSearchResponse

    @POST("WebAPI/SearchByRouteDetails_v4")
    suspend fun getRouteDetails(
        @Body request: Map<String, @JvmSuppressWildcards Any>,
    ): RouteDetailsResponse

    @POST("WebAPI/FindNearByBusStop_v2")
    suspend fun searchStops(
        @Body request: Map<String, String>,
    ): StopSearchResponse

    @POST("WebAPI/TripPlannerMSMD")
    suspend fun planTrip(
        @Body request: Map<String, @JvmSuppressWildcards Any>,
    ): TripPlannerResponse

    @POST("WebAPI/RoutePoints")
    suspend fun getRouteWaypoints(
        @Body request: Map<String, @JvmSuppressWildcards Any>,
    ): RouteWayPointResponse
}
