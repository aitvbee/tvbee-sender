package app.tvbee.install

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Receives PackageInstaller session results and hands them back to the waiting install thread. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sid = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirm = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(Intent.EXTRA_INTENT)
            }
            if (confirm != null) {
                confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                try { context.startActivity(confirm) } catch (_: Exception) { SystemInstaller.finish(sid, false, "无法打开系统安装确认") }
            }
            return
        }
        val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        SystemInstaller.finish(sid, status == PackageInstaller.STATUS_SUCCESS, msg)
    }
}

class SystemInstallerException(message: String, val retryWithLegacy: Boolean = false) : IllegalStateException(message)

object SystemInstaller {
    private class Wait { val latch = CountDownLatch(1); var ok = false; var msg: String? = null }
    private val waits = ConcurrentHashMap<Int, Wait>()

    fun finish(sid: Int, ok: Boolean, msg: String?) {
        val w = waits[sid] ?: return
        w.ok = ok; w.msg = msg; w.latch.countDown()
    }

    /** Installs through the system's PackageInstaller. Blocks until done; throws with a readable reason on failure. */
    fun install(ctx: Context, file: File, pkg: String, onCommitted: () -> Unit) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(pkg)
        params.setSize(file.length())
        if (Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val sid = try { pi.createSession(params) } catch (e: Exception) {
            throw SystemInstallerException("系统安装会话创建失败", retryWithLegacy = true)
        }
        val wait = Wait(); waits[sid] = wait
        try {
            pi.openSession(sid).use { s ->
                s.openWrite("base.apk", 0, file.length()).use { out ->
                    file.inputStream().use { it.copyTo(out, 64 * 1024) }
                    s.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pending = PendingIntent.getBroadcast(ctx, sid, Intent(ctx, InstallResultReceiver::class.java), flags)
                s.commit(pending.intentSender)
            }
            onCommitted()
            if (!wait.latch.await(10, TimeUnit.MINUTES)) throw SystemInstallerException("等待安装确认超时", retryWithLegacy = false)
            if (!wait.ok) {
                val raw = wait.msg
                val fatal = raw != null && (
                    raw.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") ||
                    raw.contains("signatures do not match", true) ||
                    raw.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE") ||
                    raw.contains("INSTALL_FAILED_VERSION_DOWNGRADE") ||
                    raw.contains("INSTALL_FAILED_NO_MATCHING_ABIS") ||
                    raw.contains("INSTALL_FAILED_OLDER_SDK") ||
                    raw.contains("INSTALL_PARSE_FAILED") ||
                    raw.contains("aborted", true) ||
                    raw.contains("User rejected", true)
                )
                throw SystemInstallerException(readable(raw), retryWithLegacy = !fatal)
            }
        } catch (e: SystemInstallerException) {
            throw e
        } catch (e: Exception) {
            throw SystemInstallerException(e.message ?: "系统安装会话异常", retryWithLegacy = true)
        } finally { waits.remove(sid) }
    }

    fun readable(msg: String?): String {
        val m = msg ?: return "系统安装器没有完成安装"
        return when {
            m.contains("INSTALL_FAILED_UPDATE_INCOMPATIBLE") || m.contains("signatures do not match", true) -> "签名与已安装版本不一致，需要先卸载旧版"
            m.contains("INSTALL_FAILED_INSUFFICIENT_STORAGE") -> "存储空间不足"
            m.contains("INSTALL_FAILED_VERSION_DOWNGRADE") -> "已安装更新的版本，不能降级"
            m.contains("INSTALL_FAILED_NO_MATCHING_ABIS") -> "这台设备的处理器不支持这个应用"
            m.contains("INSTALL_FAILED_OLDER_SDK") -> "系统版本太低"
            m.contains("INSTALL_FAILED_DEPRECATED_SDK_VERSION") -> "安装包目标系统过旧，需开启本机 ADB 安装"
            m.contains("INSTALL_PARSE_FAILED") -> "安装包已损坏"
            m.contains("aborted", true) || m.contains("User rejected", true) -> "在系统安装确认里选择了取消"
            else -> "系统安装失败：$m"
        }
    }
}
