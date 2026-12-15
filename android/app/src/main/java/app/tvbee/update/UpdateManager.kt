package app.tvbee.update

import android.content.pm.PackageManager
import android.os.Build
import android.os.StatFs
import app.tvbee.BuildConfig
import app.tvbee.MainActivity
import app.tvbee.TVBeeApp
import app.tvbee.install.AdbClient
import app.tvbee.install.InstallManager
import app.tvbee.install.LegacyInstaller
import app.tvbee.install.SystemInstaller
import app.tvbee.install.SystemInstallerException
import app.tvbee.net.Api
import app.tvbee.net.ApiError
import app.tvbee.net.Async
import app.tvbee.net.Pm
import app.tvbee.net.Prefs
import app.tvbee.net.strings
import org.json.JSONObject
import java.io.File
import java.net.URLEncoder

/**
 * 4-tier self-update reminder intensity:
 * 1. WEAK:       Red dot only on Settings / Version Update entries; user opens UpdateOverlay manually.
 * 2. STANDARD:   Auto-pops UpdateOverlay on startup; closable; can check "Skip this version" to prevent future popups.
 * 3. SEMI_FORCE: Auto-pops UpdateOverlay on startup; closable; cannot skip; pops on every startup until updated.
 * 4. FORCE:      Auto-pops UpdateOverlay on startup; must update or exit the app.
 */
enum class UpdateLevel(val code: Int, val label: String) {
    WEAK(1, "弱更新"),
    STANDARD(2, "标准更新"),
    SEMI_FORCE(3, "半强制更新"),
    FORCE(4, "强制更新");

    companion object {
        fun from(code: Int, name: String? = null): UpdateLevel {
            values().firstOrNull { it.code == code }?.let { return it }
            return when (name?.trim()?.lowercase()) {
                "weak" -> WEAK
                "standard", "normal" -> STANDARD
                "semi", "semi_force", "semiforce" -> SEMI_FORCE
                "force", "forced" -> FORCE
                else -> STANDARD
            }
        }
    }
}

data class UpdateInfo(
    val versionCode: Long,
    val versionName: String,
    val level: UpdateLevel,
    val title: String,
    val notes: String,
    val size: Long,
    val sha256: String,
    val signer: String,
    val pkg: String,
    val minSdk: Int,
    val abis: List<String>,
    val download: String,
    val updatedAt: Long,
) {
    companion object {
        fun from(j: JSONObject): UpdateInfo = UpdateInfo(
            versionCode = j.optLong("versionCode", 0L),
            versionName = j.optString("versionName", ""),
            level = UpdateLevel.from(j.optInt("level", 2), j.optString("levelName", "")),
            title = j.optString("title", ""),
            notes = j.optString("notes", ""),
            size = j.optLong("size", 0L),
            sha256 = j.optString("sha256", ""),
            signer = j.optString("signer", "").takeIf { !j.isNull("signer") } ?: "",
            pkg = j.optString("pkg", ""),
            minSdk = j.optInt("minSdk", 19),
            abis = j.optJSONArray("abis").strings(),
            download = j.optString("download", ""),
            updatedAt = j.optLong("updatedAt", 0L),
        )
    }
}

enum class UpdateStage {
    IDLE, DOWNLOADING, VERIFYING, INSTALLING_ADB, INSTALLING_SYSTEM, DONE, FAILED, CANCELLED
}

data class UpdateProgress(
    val stage: UpdateStage,
    val progress: Float = 0f,
    val doneBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBps: Double = 0.0,
    val message: String = "",
    val errorCode: String? = null,
)

/** Cancellable self-update runner: downloads, verifies signature/hash/package/version, then installs. */
class SelfUpdateSession(
    private val info: UpdateInfo,
    private val onState: (UpdateProgress) -> Unit,
) {
    @Volatile var cancelled = false
        private set

    fun cancel() {
        cancelled = true
    }

    fun start() {
        Thread({ runCatching { execute() }.onFailure { e ->
            if (cancelled) emit(UpdateProgress(UpdateStage.CANCELLED, message = "已取消下载"))
            else emit(UpdateProgress(UpdateStage.FAILED, message = e.message ?: "更新失败", errorCode = "E-UPDATE"))
        } }, "tvbee-self-update").apply { isDaemon = true; start() }
    }

    private fun emit(p: UpdateProgress) = Async.ui { onState(p) }

    private fun execute() {
        val ctx = TVBeeApp.instance
        if (cancelled) { emit(UpdateProgress(UpdateStage.CANCELLED, message = "已取消")); return }

        // 1. Storage space & install permission pre-check
        val free = StatFs(ctx.filesDir.path).availableBytes
        val need = maxOf(info.size * 2, 4L * 1024 * 1024) + 16L * 1024 * 1024
        if (free < need) {
            emit(UpdateProgress(UpdateStage.FAILED, message = "存储空间不足，请先清理电视空间后重试", errorCode = "E-SPACE"))
            return
        }
        val adbReady = InstallManager.adbState == InstallManager.AdbState.READY && AdbClient.reachable()
        if (!adbReady && !InstallManager.systemInstallerAllowed()) {
            val msg = if (Build.VERSION.SDK_INT >= 26)
                "请先允许 TVBee助手 安装未知应用，开启后按返回键将自动继续更新"
            else
                "请先在系统安全设置中打开「未知来源」，开启后按返回键将自动继续更新"
            emit(UpdateProgress(UpdateStage.FAILED, message = msg, errorCode = "E-UNKNOWN-SOURCES"))
            return
        }

        // 2. Resumable download
        emit(UpdateProgress(UpdateStage.DOWNLOADING, 0f, 0L, info.size, 0.0, "正在连接下载服务器…"))
        val dir = File(ctx.filesDir, "self-update").apply { mkdirs() }
        val tag = if (info.sha256.isNotEmpty()) info.sha256.take(16) else "v${info.versionCode}"
        val dest = File(dir, "tvbee-$tag.apk")
        var lastT = System.currentTimeMillis()
        var lastB = 0L
        var speed = 0.0
        val file = try {
            Api.download(info.download, dest, info.size, { cancelled }) { done, total ->
                val now = System.currentTimeMillis()
                if (now - lastT >= 450) {
                    speed = (done - lastB) * 1000.0 / (now - lastT)
                    lastT = now
                    lastB = done
                }
                val pct = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
                emit(UpdateProgress(UpdateStage.DOWNLOADING, pct, done, total, speed, "下载中 ${(pct * 100).toInt()}%"))
            }
        } catch (e: ApiError) {
            if (cancelled) emit(UpdateProgress(UpdateStage.CANCELLED, message = "已取消下载"))
            else emit(UpdateProgress(UpdateStage.FAILED, message = e.message ?: "下载失败，请重试", errorCode = "E-NET"))
            return
        }
        if (cancelled) { emit(UpdateProgress(UpdateStage.CANCELLED, message = "已取消下载")); return }

        // 3. Verify integrity, package name, version & signing certificate
        emit(UpdateProgress(UpdateStage.VERIFYING, 0.92f, file.length(), file.length(), 0.0, "正在校验安装包完整性与签名…"))
        if (info.sha256.isNotEmpty() && !InstallManager.sha256(file).equals(info.sha256, ignoreCase = true)) {
            file.delete()
            emit(UpdateProgress(UpdateStage.FAILED, message = "更新包校验失败，可能下载不完整，请重试", errorCode = "E-HASH"))
            return
        }
        val archiveFlags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val archive = ctx.packageManager.getPackageArchiveInfo(file.path, archiveFlags)
        if (archive == null) {
            file.delete()
            emit(UpdateProgress(UpdateStage.FAILED, message = "下载到的不是有效的安卓安装包，请重试", errorCode = "E-PARSE"))
            return
        }
        if (archive.packageName != ctx.packageName) {
            file.delete()
            emit(UpdateProgress(UpdateStage.FAILED, message = "更新包包名（${archive.packageName}）与当前应用不符，已拦截", errorCode = "E-PKG"))
            return
        }
        val archiveVer = Pm.versionOf(archive)
        if (archiveVer <= UpdateManager.currentVersionCode()) {
            file.delete()
            emit(UpdateProgress(UpdateStage.FAILED, message = "安装包版本未高于当前版本，无需覆盖", errorCode = "E-DOWNGRADE"))
            return
        }
        val archiveSigners = InstallManager.extractSignerDigests(archive)
        if (info.signer.isNotEmpty() && archiveSigners.isNotEmpty() && archiveSigners.none { it.equals(info.signer, ignoreCase = true) }) {
            file.delete()
            emit(UpdateProgress(UpdateStage.FAILED, message = "更新包签名与服务端登记不一致，已拦截", errorCode = "E-SIGNER"))
            return
        }
        if (!InstallManager.sameSigner(ctx.packageName, archiveSigners)) {
            file.delete()
            emit(UpdateProgress(UpdateStage.FAILED, message = "更新包签名与当前已安装版本不一致，无法覆盖更新", errorCode = "E-SIGN"))
            return
        }

        // 4. Install: if ADB is already authorized, push safely while alive then run detached self-upgrade;
        //    otherwise (or if detached ADB doesn't replace within timeout), fall back to system installer.
        if (InstallManager.adbState == InstallManager.AdbState.READY && AdbClient.reachable()) {
            emit(UpdateProgress(UpdateStage.INSTALLING_ADB, 0.96f, file.length(), file.length(), 0.0, "正在通过本机 ADB 静默更新，完成后将自动重启…"))
            val launched = runCatching {
                val remote = "/data/local/tmp/tvbee-self-update.apk"
                val comp = "${ctx.packageName}/${MainActivity::class.java.name}"
                AdbClient.connect(approvalWaitMs = 4000).use { adb ->
                    adb.push(file, remote)
                    // Close ADB cleanly before pm install stops this process (avoids Android 4.4 adbd hang).
                    adb.run("sh -c '(sleep 1; pm install -r $remote && am start -n $comp; rm -f $remote) </dev/null >/dev/null 2>&1 &'")
                }
                true
            }.getOrDefault(false)
            if (launched) {
                // Usually Android kills this process within 2–8s during package replacement.
                // Wait up to 16s; if still alive and version didn't bump, fall back to SystemInstaller.
                val start = System.currentTimeMillis()
                while (System.currentTimeMillis() - start < 16_000L) {
                    if (cancelled) return
                    try { Thread.sleep(800) } catch (_: InterruptedException) { return }
                    if (UpdateManager.currentVersionCode() >= archiveVer) {
                        emit(UpdateProgress(UpdateStage.DONE, 1f, file.length(), file.length(), 0.0, "更新完成"))
                        return
                    }
                }
            }
        }

        // 5. System installer (PackageInstaller on API 21+, ACTION_VIEW on API 19–20)
        if (!InstallManager.systemInstallerAllowed()) {
            val msg = if (Build.VERSION.SDK_INT >= 26)
                "请先允许 TVBee助手 安装未知应用，开启后按返回键将自动继续更新"
            else
                "请先在系统安全设置中打开「未知来源」，开启后按返回键将自动继续更新"
            emit(UpdateProgress(UpdateStage.FAILED, message = msg, errorCode = "E-UNKNOWN-SOURCES"))
            return
        }
        emit(UpdateProgress(UpdateStage.INSTALLING_SYSTEM, 0.96f, file.length(), file.length(), 0.0, "请在弹出的系统安装界面确认更新…"))
        try {
            if (Build.VERSION.SDK_INT >= 21) {
                try {
                    SystemInstaller.install(ctx, file, archive.packageName) {}
                } catch (e: SystemInstallerException) {
                    if (e.retryWithLegacy) {
                        LegacyInstaller.install(ctx, file, archive.packageName, archiveVer)
                    } else throw e
                }
            } else {
                LegacyInstaller.install(ctx, file, archive.packageName, archiveVer)
            }
            emit(UpdateProgress(UpdateStage.DONE, 1f, file.length(), file.length(), 0.0, "更新完成"))
        } catch (e: Exception) {
            val m = e.message ?: "安装更新失败"
            emit(UpdateProgress(UpdateStage.FAILED, message = m, errorCode = if (m.contains("签名")) "E-SIGN" else "E-SYSTEM"))
        }
    }
}

object UpdateManager {
    @Volatile var latest: UpdateInfo? = null
        private set
    @Volatile var checking: Boolean = false
        private set
    @Volatile var checkedOnce: Boolean = false
        private set
    @Volatile var lastError: String? = null
        private set

    private val listeners = mutableSetOf<() -> Unit>()

    fun listen(l: () -> Unit) { listeners += l }
    fun unlisten(l: () -> Unit) { listeners -= l }
    private fun notifyChanged() = Async.ui { listeners.toList().forEach { it() } }

    fun currentVersionCode(): Long =
        Pm.info(TVBeeApp.instance.packageName)?.let { Pm.versionOf(it) } ?: BuildConfig.VERSION_CODE.toLong()

    fun hasUpdate(): Boolean = latest?.let { it.versionCode > currentVersionCode() } == true

    /** Whether the user skipped auto-prompt for this exact version under Standard (level 2) update. */
    fun isSkipped(info: UpdateInfo): Boolean =
        info.level == UpdateLevel.STANDARD && Prefs.skippedUpdateVersionCode == info.versionCode

    /**
     * Red dot indicator on Settings tab, About category, and Version Update entry.
     * Shown whenever a newer compatible release exists and hasn't been explicitly skipped by the user.
     */
    fun shouldShowBadge(): Boolean {
        val info = latest ?: return false
        if (info.versionCode <= currentVersionCode()) return false
        if (isSkipped(info)) return false
        return true
    }

    /** Whether startup check should automatically pop UpdateOverlay according to the 4 reminder tiers. */
    fun shouldAutoPrompt(info: UpdateInfo): Boolean {
        if (info.versionCode <= currentVersionCode()) return false
        return when (info.level) {
            UpdateLevel.WEAK -> false
            UpdateLevel.STANDARD -> Prefs.skippedUpdateVersionCode != info.versionCode
            UpdateLevel.SEMI_FORCE -> true
            UpdateLevel.FORCE -> true
        }
    }

    fun skipVersion(versionCode: Long) {
        Prefs.skippedUpdateVersionCode = versionCode
        notifyChanged()
    }

    fun clearSkippedVersion() {
        if (Prefs.skippedUpdateVersionCode != 0L) {
            Prefs.skippedUpdateVersionCode = 0L
            notifyChanged()
        }
    }

    /** Removes leftover self-update APK files after an upgrade succeeds (or from prior runs). */
    fun cleanupOldApks() {
        Async.run({
            val ctx = TVBeeApp.instance
            File(ctx.filesDir, "self-update").listFiles()?.forEach { f ->
                if (f.isFile) runCatching { f.delete() }
            }
            ctx.externalCacheDir?.listFiles()?.forEach { f ->
                if (f.isFile && f.name.startsWith("install-tvbee-")) runCatching { f.delete() }
            }
        }) {}
    }

    fun check(done: (Result<UpdateInfo?>) -> Unit = {}) {
        checking = true
        notifyChanged()
        val ctx = TVBeeApp.instance
        val curVer = currentVersionCode()
        val qs = buildString {
            append("/api/client/update?versionCode=").append(curVer)
            append("&versionName=").append(URLEncoder.encode(BuildConfig.VERSION_NAME, "UTF-8"))
            append("&sdk=").append(Build.VERSION.SDK_INT)
            append("&abi=").append(URLEncoder.encode(Pm.abis.joinToString(","), "UTF-8"))
            append("&pkg=").append(URLEncoder.encode(ctx.packageName, "UTF-8"))
        }
        Async.run({
            val j = Api.get(qs, timeout = 8000)
            if (!j.optBoolean("hasUpdate", false)) return@run null
            val info = UpdateInfo.from(j)
            if (info.versionCode <= curVer || info.download.isBlank()) return@run null
            if (info.pkg.isNotEmpty() && info.pkg != ctx.packageName) return@run null
            if (info.minSdk > Build.VERSION.SDK_INT) return@run null
            if (info.abis.isNotEmpty() && info.abis.none { it in Pm.abis }) return@run null
            info
        }) { r ->
            checking = false
            checkedOnce = true
            r.onSuccess { info ->
                latest = info
                lastError = null
                // If user already upgraded past or server published a newer version than the skipped one, keep Prefs clean
                if (info == null && Prefs.skippedUpdateVersionCode in 1..curVer) {
                    Prefs.skippedUpdateVersionCode = 0L
                }
            }.onFailure { e ->
                lastError = e.message ?: "检查更新失败"
            }
            notifyChanged()
            done(r)
        }
    }
}
