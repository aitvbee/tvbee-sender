package app.tvbee.install

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import app.tvbee.net.Pm
import java.io.File

/**
 * Classic ACTION_VIEW system installer: primary system installer on Android 4.4 (no PackageInstaller),
 * and ultimate fallback on Android 5.0+ TV ROMs whose PackageInstaller session implementation is broken.
 * Uses content:// via ApkFileProvider on Android 7.0+ (API 24+) to avoid FileUriExposedException.
 */
object LegacyInstaller {
    /** Set by MainActivity whenever TVBee comes back to the front. */
    @Volatile var resumedAt = 0L

    @Suppress("DEPRECATION")
    fun unknownSourcesAllowed(ctx: Context): Boolean =
        Settings.Secure.getInt(ctx.contentResolver, Settings.Secure.INSTALL_NON_MARKET_APPS, 0) == 1

    fun install(ctx: Context, file: File, pkg: String, versionCode: Long) {
        // The system installer runs in another app, so the package must sit where it can read it.
        val dir = ctx.externalCacheDir ?: throw IllegalStateException("没有可用的外部存储，无法调用系统安装器")
        val safeBase = file.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val shared = File(dir, "install-$safeBase")
        file.inputStream().use { i -> shared.outputStream().use { o -> i.copyTo(o, 64 * 1024) } }
        if (Build.VERSION.SDK_INT < 24) shared.setReadable(true, false)
        try {
            val uri = if (Build.VERSION.SDK_INT >= 24) ApkFileProvider.uriFor(ctx, shared) else Uri.fromFile(shared)
            val i = Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .apply { if (Build.VERSION.SDK_INT >= 24) addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            ctx.startActivity(i)
            val started = SystemClock.elapsedRealtime()
            val launchedAt = System.currentTimeMillis()
            while (SystemClock.elapsedRealtime() - started < 10 * 60 * 1000) {
                Thread.sleep(800)
                val p = Pm.info(pkg)
                if (p != null && Pm.versionOf(p) >= versionCode) return
                // back in TVBee for a few seconds and still not installed: the person cancelled
                if (resumedAt > launchedAt + 1500 && System.currentTimeMillis() - resumedAt > 2500) {
                    throw IllegalStateException("在系统安装确认里选择了取消")
                }
            }
            throw IllegalStateException("等待安装确认超时")
        } finally {
            shared.delete()
        }
    }
}
