package vasuki.nammabmtc.data.model

data class PresetRoute(
    val routeNo: String,
    val routeParentId: Int? = null,
)

data class PresetItem(
    val id: String,
    val name: String,
    val createdAt: Long,
    val originName: String? = null,
    val destinationName: String? = null,
    val routes: List<PresetRoute> = emptyList(),
    val vehicles: List<String> = emptyList(),
    val pinned: Boolean = false,
    val collapsed: Boolean = false,
)
