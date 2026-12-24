package vasuki.nammabmtc.data.model

import com.google.gson.annotations.SerializedName

data class VehicleListResponse(
    @SerializedName("data")
    val data: List<VehicleItem>? = null,
    @SerializedName("Message")
    val message: String? = null,
    @SerializedName("Issuccess")
    val isSuccess: Boolean? = null,
    @SerializedName("responsecode")
    val responseCode: Int? = null,
)

data class VehicleItem(
    @SerializedName("vehicleid")
    val vehicleId: Int? = null,
    @SerializedName("vehicleregno")
    val vehicleRegNo: String? = null,
    @SerializedName("responsecode")
    val responseCode: Int? = null,
)
