package vasuki.nammabmtc.data.model

import com.google.android.gms.maps.model.LatLng

data class CachedLatLng(
    val latitude: Double,
    val longitude: Double,
) {
    fun toLatLng(): LatLng = LatLng(latitude, longitude)

    companion object {
        fun from(latLng: LatLng): CachedLatLng = CachedLatLng(latLng.latitude, latLng.longitude)
    }
}

data class CachedVehicleSnapshot(
    val regNo: String,
    val vehicleId: Int,
    val tripDetails: VehicleTripDetailsResponse,
    val waypoints: List<CachedLatLng> = emptyList(),
)

data class CachedRouteSnapshot(
    val routeNo: String,
    val routeParentId: Int? = null,
    val routeDetails: RouteDetailsResponse,
    val waypoints: List<CachedLatLng> = emptyList(),
    val downWaypoints: List<CachedLatLng> = emptyList(),
    val v2RouteId: String? = null,
    val v2ReverseRouteId: String? = null,
)

data class PresetSnapshot(
    val presetId: String,
    val capturedAtMillis: Long,
    val vehicles: List<CachedVehicleSnapshot> = emptyList(),
    val routes: List<CachedRouteSnapshot> = emptyList(),
)
