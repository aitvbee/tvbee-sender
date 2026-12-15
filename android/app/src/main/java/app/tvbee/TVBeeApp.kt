package app.tvbee

import android.app.Application
import app.tvbee.analytics.Umeng

class TVBeeApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        Umeng.init(this)
    }

    companion object {
        lateinit var instance: TVBeeApp
            private set
    }
}
