package vasuki.nammabmtc

import android.app.Application
import vasuki.nammabmtc.data.api.ApiClient
import vasuki.nammabmtc.data.cache.VehicleFleetCache

class NammaBmtcApplication : Application() {

    override fun onCreate() {
        super.onCreate()
        ApiClient.init(this)
        VehicleFleetCache.init(this)
    }
}
