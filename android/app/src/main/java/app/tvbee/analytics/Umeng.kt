package app.tvbee.analytics

import android.app.Activity
import android.app.Application
import android.os.Build
import android.os.Bundle
import app.tvbee.BuildConfig
import app.tvbee.TVBeeApp
import app.tvbee.install.InstallManager
import app.tvbee.net.Pm
import app.tvbee.net.Prefs
import com.umeng.analytics.MobclickAgent
import com.umeng.commonsdk.UMConfigure
import com.umeng.umcrash.UMCrash
import com.umeng.umcrash.UMCrashCallback

/** Isolated helper so Android 4.4 (API 19) Dalvik never loads UMCrash (minSdk 21) classes. */
private object UmengApmBridge {
    fun configure() {
        val cfg = Bundle().apply {
            putBoolean(UMCrash.KEY_ENABLE_CRASH_JAVA, true)
            putBoolean(UMCrash.KEY_ENABLE_CRASH_NATIVE, true)
            putBoolean(UMCrash.KEY_ENABLE_ANR, true)
            putBoolean(UMCrash.KEY_ENABLE_PA, true)
            putBoolean(UMCrash.KEY_ENABLE_LAUNCH, true)
            putBoolean(UMCrash.KEY_ENABLE_MEM, true)
        }
        UMCrash.initConfig(cfg)
    }

    fun registerCallback() {
        UMCrash.registerUMCrashCallback(UMCrashCallback {
            "tv=${Build.MANUFACTURER} ${Build.MODEL} | sdk=${Build.VERSION.SDK_INT} | " +
                "abi=${Pm.abis.joinToString(",")} | adb=${InstallManager.adbState.name} | " +
                "server=${Prefs.server}"
        })
    }

    fun customLog(message: String, type: String) {
        UMCrash.generateCustomLog(message, type)
    }
}

/**
 * Umeng U-App (analytics, API 19+) + U-APM (crash / ANR / launch / memory / jank, API 21+).
 * Every call is wrapped safely so analytics can never disrupt core TV installation flows.
 */
object Umeng {
    @Volatile private var initialized = false
    private var activePage: String? = null
    private var foreground = false

    fun init(app: Application) {
        if (initialized) return
        val key = BuildConfig.UMENG_APP_KEY.trim()
        if (key.isEmpty()) return
        val channel = BuildConfig.UMENG_CHANNEL.ifBlank { "official" }
        runCatching {
            if (BuildConfig.DEBUG) UMConfigure.setLogEnabled(true)
            UMConfigure.preInit(app, key, channel)
            UMConfigure.submitPolicyGrantResult(app, true)

            if (Build.VERSION.SDK_INT >= 21) {
                runCatching { UmengApmBridge.configure() }
            }

            // DEVICE_TYPE_BOX is tailored for Android TV & set-top boxes
            UMConfigure.init(app, key, channel, UMConfigure.DEVICE_TYPE_BOX, null)
            MobclickAgent.setPageCollectionMode(MobclickAgent.PageMode.MANUAL)

            if (Build.VERSION.SDK_INT >= 21) {
                runCatching { UmengApmBridge.registerCallback() }
            }
            initialized = true
        }.onFailure { e ->
            android.util.Log.w("TVBee", "Umeng init skipped: ${e.message}")
        }
    }

    fun onResume(activity: Activity, pageName: String) {
        if (!initialized) return
        runCatching {
            foreground = true
            MobclickAgent.onResume(activity)
            if (activePage != pageName) {
                activePage?.let { MobclickAgent.onPageEnd(it) }
                activePage = pageName
                MobclickAgent.onPageStart(pageName)
            }
        }
    }

    fun onPause(activity: Activity) {
        if (!initialized) return
        runCatching {
            foreground = false
            activePage?.let { MobclickAgent.onPageEnd(it) }
            activePage = null
            MobclickAgent.onPause(activity)
        }
    }

    fun onTabChanged(pageName: String) {
        if (!initialized || !foreground || activePage == pageName) return
        runCatching {
            activePage?.let { MobclickAgent.onPageEnd(it) }
            activePage = pageName
            MobclickAgent.onPageStart(pageName)
        }
    }

    fun event(eventId: String, params: Map<String, Any>? = null) {
        if (!initialized) return
        runCatching {
            val ctx = TVBeeApp.instance
            if (params.isNullOrEmpty()) {
                MobclickAgent.onEvent(ctx, eventId)
            } else {
                MobclickAgent.onEventObject(ctx, eventId, params)
            }
        }
    }

    fun reportCustomLog(message: String, type: String = "tvbee_diag") {
        if (!initialized || Build.VERSION.SDK_INT < 21) return
        runCatching { UmengApmBridge.customLog(message, type) }
    }
}
