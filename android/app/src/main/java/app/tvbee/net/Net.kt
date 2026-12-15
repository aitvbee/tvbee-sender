package app.tvbee.net

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import app.tvbee.BuildConfig
import app.tvbee.TVBeeApp
import app.tvbee.ui.Monogram
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.Executors

object Async {
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newFixedThreadPool(4)
    fun ui(block: () -> Unit) { if (Looper.myLooper() == Looper.getMainLooper()) block() else main.post(block) }
    fun later(ms: Long, block: () -> Unit): Runnable { val r = Runnable(block); main.postDelayed(r, ms); return r }
    fun cancel(r: Runnable?) { r?.let { main.removeCallbacks(it) } }
    fun <T> run(work: () -> T, done: (Result<T>) -> Unit) {
        pool.execute {
            val r = runCatching(work)
            main.post { done(r) }
        }
    }
}

object Prefs {
    private val sp by lazy { TVBeeApp.instance.getSharedPreferences("tvbee", Context.MODE_PRIVATE) }
    var server: String
        get() = sp.getString("server", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.DEFAULT_SERVER
        set(v) = sp.edit().putString("server", v.trim().trimEnd('/')).apply()
    fun resetServer() { sp.edit().remove("server").remove("backupServers").apply() }
    var backupServers: List<String>
        get() = (sp.getString("backupServers", "") ?: "")
            .split(",")
            .map { it.trim().trimEnd('/') }
            .filter { it.startsWith("http://") || it.startsWith("https://") }
        set(v) = sp.edit().putString(
            "backupServers",
            v.map { it.trim().trimEnd('/') }.filter { it.startsWith("http://") || it.startsWith("https://") }.distinct().joinToString(",")
        ).apply()
    fun builtInBackups(): List<String> = BuildConfig.BACKUP_SERVERS
        .split(",")
        .map { it.trim().trimEnd('/') }
        .filter { it.startsWith("http://") || it.startsWith("https://") }
    /** Ordered API endpoint pool: active server first, then dynamic backups, then built-in default & backups. */
    fun apiCandidates(): List<String> {
        val list = LinkedHashSet<String>()
        list.add(server.trimEnd('/'))
        backupServers.forEach { list.add(it) }
        list.add(BuildConfig.DEFAULT_SERVER.trimEnd('/'))
        builtInBackups().forEach { list.add(it) }
        return list.filter { it.startsWith("http://") || it.startsWith("https://") }
    }
    /** Applies server-pushed API endpoint migration & backup list without breaking custom local/private deployments. */
    fun applyRemoteApiConfig(apiBase: String?, backups: List<String>) {
        val cleanBackups = backups.map { it.trim().trimEnd('/') }.filter { it.startsWith("http://") || it.startsWith("https://") }.distinct()
        if (cleanBackups.isNotEmpty()) backupServers = cleanBackups
        val nextApi = apiBase?.trim()?.trimEnd('/') ?: ""
        if ((nextApi.startsWith("http://") || nextApi.startsWith("https://")) && nextApi != server.trimEnd('/')) {
            // Only auto-migrate when the server explicitly advertises a different valid apiBase
            val cur = server.trimEnd('/')
            if (cur == BuildConfig.DEFAULT_SERVER.trimEnd('/') || cur in builtInBackups() || cur in cleanBackups) {
                server = nextApi
            }
        }
    }
    val tvId: String
        get() = sp.getString("tvId", null) ?: UUID.randomUUID().toString().replace("-", "").take(16).also { sp.edit().putString("tvId", it).apply() }
    var autoDelete: Boolean
        get() = sp.getBoolean("autoDelete", true)
        set(v) = sp.edit().putBoolean("autoDelete", v).apply()
    var soundEnabled: Boolean
        get() = sp.getBoolean("sound", true)
        set(v) = sp.edit().putBoolean("sound", v).apply()
    var overscan: Int
        get() = sp.getInt("overscan", 0).coerceIn(0, 5)
        set(v) = sp.edit().putInt("overscan", v.coerceIn(0, 5)).apply()
    /** 0 = follow the clock (night 19:00–07:00), 1 = always day, 2 = always night. */
    var theme: Int
        get() = sp.getInt("theme", 0).coerceIn(0, 2)
        set(v) = sp.edit().putInt("theme", v.coerceIn(0, 2)).apply()
    fun nightNow(): Boolean = when (theme) {
        1 -> false; 2 -> true
        else -> java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY).let { it >= 19 || it < 7 }
    }
    var pushEnabled: Boolean
        get() = sp.getBoolean("pushEnabled", true)
        set(v) = sp.edit().putBoolean("pushEnabled", v).apply()
    var tvName: String
        get() = sp.getString("tvName", null) ?: "客厅电视"
        set(v) = sp.edit().putString("tvName", v).apply()
    /** Standard update (level 2): versionCode the user explicitly chose to skip auto-popup for. */
    var skippedUpdateVersionCode: Long
        get() = sp.getLong("skippedUpdateVer", 0L)
        set(v) = sp.edit().putLong("skippedUpdateVer", v).apply()
    var recentQueries: List<String>
        get() = (sp.getString("recentQ", "") ?: "").split(",").filter { it.isNotBlank() }
        set(v) = sp.edit().putString("recentQ", v.take(5).joinToString(",")).apply()
    var recentCodes: List<Pair<String, String>>
        get() = (sp.getString("recentC", "") ?: "").split("|").mapNotNull {
            val parts = it.split(":", limit = 2)
            if (parts.size == 2 && parts[0].length == 4) parts[0] to parts[1] else null
        }
        set(v) = sp.edit().putString("recentC", v.take(3).joinToString("|") { "${it.first}:${it.second.replace("|", "").replace(":", "")}" }).apply()
    /** A code that no longer exists leaves the "recent" list. */
    fun forgetCode(code: String) { recentCodes = recentCodes.filter { it.first != code } }
    fun noteCode(code: String, name: String) {
        if (code.length != 4 || name.isBlank()) return
        recentCodes = listOf(code to name) + recentCodes.filter { it.first != code }
    }
}

class ApiError(message: String, val status: Int = 0) : IOException(message)

data class AppInfo(
    val id: String, val pkg: String, val name: String, val versionName: String, val versionCode: Long,
    val size: Long, val sha256: String, val minSdk: Int, val abis: List<String>, val category: String,
    val desc: String, val code: String?, val reviewed: Boolean, val temp: Boolean, val icon: String?, val download: String,
    val tokens: List<String> = emptyList(), val matched: Int = 0, val perms: List<String> = emptyList(),
    /** "official": downloaded straight from the developer's own site; "library": from the TVBee server. */
    val source: String = "library", val vendor: String = "", val signer: String = "", val color: Int? = null,
    val installs: Int = 0, val mark: String = "",
) {
    val official get() = source == "official"
    /** Who the package comes from, in a few words, e.g. "腾讯官方渠道". */
    val origin get() = if (official) "${vendor.ifEmpty { "开发者" }}官方渠道" else "TVBee 应用库"

    companion object {
        fun from(o: JSONObject) = AppInfo(
            o.optString("id"), o.optString("pkg"), o.optString("name"), o.optString("versionName"), o.optLong("versionCode"),
            o.optLong("size"), o.optString("sha256"), o.optInt("minSdk", 1), o.optJSONArray("abis").strings(),
            o.optString("category"), o.optString("desc"), o.optString("code").ifEmpty { null }.takeIf { !o.isNull("code") },
            o.optBoolean("reviewed"), o.optBoolean("temp"), o.optString("icon").takeIf { !o.isNull("icon") && it.isNotEmpty() },
            o.optString("download"), o.optJSONArray("tokens").strings(), o.optInt("matched"), o.optJSONArray("perms").strings(),
            o.optString("source").ifEmpty { "library" }, o.optString("vendor"), o.optString("signer").takeIf { !o.isNull("signer") } ?: "",
            o.optString("color").takeIf { it.startsWith("#") }?.let { runCatching { android.graphics.Color.parseColor(it) }.getOrNull() },
            o.optInt("installs"), o.optString("mark").takeIf { !o.isNull("mark") } ?: "",
        )
    }
}

fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else List(length()) { optString(it) }
fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else List(length()) { getJSONObject(it) }
fun JSONArray?.apps(): List<AppInfo> = objects().map { AppInfo.from(it) }

enum class Installed { NONE, SAME, OLDER, NEWER }

object Pm {
    private val pm: PackageManager get() = TVBeeApp.instance.packageManager
    /** CPU ABIs this device runs, newest API first; Android 4.4 only has CPU_ABI / CPU_ABI2. */
    @Suppress("DEPRECATION")
    val abis: List<String> by lazy {
        if (Build.VERSION.SDK_INT >= 21) Build.SUPPORTED_ABIS.toList()
        else listOf(Build.CPU_ABI, Build.CPU_ABI2).filter { !it.isNullOrBlank() && it != "unknown" }.distinct()
    }
    fun info(pkg: String): PackageInfo? = try { pm.getPackageInfo(pkg, 0) } catch (_: Exception) { null }
    @Suppress("DEPRECATION")
    fun versionOf(p: PackageInfo) = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()
    fun state(app: AppInfo): Installed {
        if (app.pkg.isEmpty()) return Installed.NONE
        val p = info(app.pkg) ?: return Installed.NONE
        val v = versionOf(p)
        return when { v == app.versionCode -> Installed.SAME; v < app.versionCode -> Installed.OLDER; else -> Installed.NEWER }
    }
    fun compatible(app: AppInfo): String? {
        if (app.minSdk > Build.VERSION.SDK_INT) return "需要 Android ${sdkName(app.minSdk)} 或更高版本"
        if (app.abis.isNotEmpty() && app.abis.none { it in Pm.abis }) return "这台设备的处理器（${Pm.abis.firstOrNull()}）不支持"
        return null
    }
    fun appSize(ai: ApplicationInfo): Long {
        var total = runCatching { File(ai.sourceDir).length() }.getOrDefault(0L)
        if (Build.VERSION.SDK_INT >= 21) {
            ai.splitSourceDirs?.forEach { p -> total += runCatching { File(p).length() }.getOrDefault(0L) }
        }
        return total
    }
    /** Concise human-readable privacy summary from declared Android permissions. */
    fun permSummary(perms: List<String>): Pair<String, Boolean> {
        if (perms.isEmpty()) return "零权限申请 · 极为纯净" to true
        val notable = mutableListOf<String>()
        if (perms.any { it.contains("ACCESS_FINE_LOCATION") || it.contains("ACCESS_COARSE_LOCATION") }) notable += "位置"
        if (perms.any { it.contains("RECORD_AUDIO") }) notable += "麦克风"
        if (perms.any { it.contains("CAMERA") }) notable += "摄像头"
        if (perms.any { it.contains("RECEIVE_BOOT_COMPLETED") }) notable += "开机自启"
        if (perms.any { it.contains("SYSTEM_ALERT_WINDOW") }) notable += "悬浮窗"
        if (perms.any { it.contains("READ_PHONE_STATE") }) notable += "设备识别"
        return if (notable.isEmpty()) "仅申请基础运行权限 · 无隐私敏感权限" to true
        else "申请敏感权限：${notable.joinToString("、")}" to false
    }
    fun sdkName(sdk: Int) = mapOf(21 to "5.0", 22 to "5.1", 23 to "6", 24 to "7", 25 to "7.1", 26 to "8", 27 to "8.1", 28 to "9", 29 to "10", 30 to "11", 31 to "12", 32 to "12L", 33 to "13", 34 to "14", 35 to "15")[sdk] ?: "API $sdk"
}

object Api {
    val base get() = Prefs.server.trimEnd('/')

    fun abs(path: String) = if (path.startsWith("http://") || path.startsWith("https://")) path else base + path

    private fun absWith(baseUrl: String, path: String) =
        if (path.startsWith("http://") || path.startsWith("https://")) path else baseUrl.trimEnd('/') + path

    private fun openUrl(fullUrl: String, method: String = "GET", timeout: Int = 8000): HttpURLConnection {
        return (URL(fullUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = method; connectTimeout = 6000; readTimeout = timeout; useCaches = false
            setRequestProperty("User-Agent", "TVBee/${BuildConfig.VERSION_NAME} Android/${Build.VERSION.RELEASE}")
            if (this is javax.net.ssl.HttpsURLConnection) Tls.apply(this)
        }
    }

    private fun open(path: String, method: String = "GET", timeout: Int = 8000): HttpURLConnection =
        openUrl(abs(path), method, timeout)

    private fun shouldFailover(e: Exception): Boolean = when (e) {
        is ApiError -> e.status == 0 || e.status == 502 || e.status == 503 || e.status == 504
        is IOException -> true
        else -> false
    }

    /** Executes an API request with automatic fallback across backup API endpoints on network/gateway failures. */
    private fun <T> withFailover(path: String, block: (String) -> T): T {
        if (path.startsWith("http://") || path.startsWith("https://")) return block(path)
        val pool = Prefs.apiCandidates()
        var lastErr: Exception? = null
        for ((idx, candidate) in pool.withIndex()) {
            try {
                val res = block(absWith(candidate, path))
                if (idx > 0 && candidate != Prefs.server.trimEnd('/')) {
                    Prefs.server = candidate
                }
                return res
            } catch (e: Exception) {
                lastErr = e
                if (!shouldFailover(e) || idx == pool.lastIndex) throw e
            }
        }
        throw lastErr ?: ApiError("连不上 TVBee 服务器，请检查网络")
    }

    /** Opens a GET and follows redirects by hand, including https -> http hops some CDNs make (max 6). */
    private fun openFollowing(path: String, timeout: Int, range: Long): HttpURLConnection {
        var url = abs(path)
        repeat(6) {
            val c = open(url, timeout = timeout).apply { instanceFollowRedirects = false }
            if (range > 0) c.setRequestProperty("Range", "bytes=$range-")
            val code = c.responseCode
            if (code in 300..399) {
                val loc = c.getHeaderField("Location") ?: throw ApiError("下载地址跳转异常")
                c.disconnect()
                url = URL(URL(url), loc).toString()
            } else return c
        }
        throw ApiError("下载地址跳转次数过多")
    }

    private fun read(c: HttpURLConnection): JSONObject {
        val code = try { c.responseCode } catch (e: IOException) { throw ApiError("连不上 TVBee 服务器，请检查网络") }
        val stream = if (code >= 400) c.errorStream else c.inputStream
        val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
        val obj = try { JSONObject(text.ifEmpty { "{}" }) } catch (_: Exception) { JSONObject() }
        if (code >= 400) throw ApiError(obj.optString("error", "服务器返回 $code"), code)
        return obj
    }

    fun get(path: String, timeout: Int = 8000): JSONObject = withFailover(path) { fullUrl ->
        val c = openUrl(fullUrl, "GET", timeout)
        try { read(c) } catch (e: ApiError) { throw e } catch (e: IOException) { throw ApiError("网络不稳定，请重试") } finally { c.disconnect() }
    }

    fun post(path: String, body: JSONObject = JSONObject(), timeout: Int = 8000): JSONObject = withFailover(path) { fullUrl ->
        val c = openUrl(fullUrl, "POST", timeout)
        try {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(body.toString().toByteArray()) }
            read(c)
        } catch (e: ApiError) { throw e } catch (e: IOException) { throw ApiError("网络不稳定，请重试") } finally { c.disconnect() }
    }

    fun postQuietly(path: String, body: JSONObject) { Async.run({ runCatching { post(path, body) } }) {} }

    /**
     * Downloads with resume. [onProgress] gets (bytesDone, total) about 10 times a second.
     * Returns the finished file.
     */
    fun download(path: String, dest: File, expected: Long, cancelled: () -> Boolean, onProgress: (Long, Long) -> Unit): File {
        dest.parentFile?.mkdirs()
        val part = File(dest.path + ".part")
        if (dest.exists() && dest.length() == expected) return dest
        var have = if (part.exists()) part.length() else 0L
        if (expected <= 0 || have > expected) { part.delete(); have = 0 }
        val c = try { openFollowing(path, 20000, have) } catch (e: ApiError) { throw e } catch (e: IOException) { throw ApiError("连不上下载服务器，请检查网络") }
        try {
            val code = c.responseCode
            if (code >= 400) throw ApiError("下载失败（$code）")
            if (code == 200) have = 0
            val len = c.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L
            val total = if (code == 206) have + len else len.takeIf { it > 0 } ?: expected
            c.inputStream.use { input: InputStream ->
                FileOutputStream(part, have > 0).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = have
                    var last = 0L
                    while (true) {
                        if (cancelled()) throw ApiError("已取消")
                        val n = input.read(buf); if (n < 0) break
                        out.write(buf, 0, n); done += n
                        val now = System.currentTimeMillis()
                        if (now - last > 100) { last = now; onProgress(done, total) }
                    }
                    onProgress(done, total)
                }
            }
        } catch (e: ApiError) { throw e } catch (e: IOException) { throw ApiError("下载中断，网络恢复后会从断点继续") } finally { c.disconnect() }
        if (!part.renameTo(dest)) throw ApiError("保存安装包失败")
        return dest
    }
}

/** Icons: installed apps use the system icon; library apps use memory + disk cached server PNG; otherwise a monogram. */
object Icons {
    private val cache = LruCache<String, Drawable>(128)
    private val inflight = java.util.concurrent.ConcurrentHashMap<String, MutableList<(Drawable) -> Unit>>()
    private val diskDir by lazy { File(TVBeeApp.instance.cacheDir, "icons").apply { mkdirs() } }

    private fun diskFile(key: String): File {
        val hex = java.security.MessageDigest.getInstance("SHA-1")
            .digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)
        return File(diskDir, "$hex.png")
    }

    private fun decodeBounded(bytes: ByteArray, maxDim: Int = 256): android.graphics.Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while (opts.outWidth / sample > maxDim * 2 || opts.outHeight / sample > maxDim * 2) sample *= 2
        val dec = BitmapFactory.Options().apply { inSampleSize = sample }
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, dec)
    }

    fun invalidatePackage(pkg: String) {
        if (pkg.isEmpty()) return
        cache.snapshot().keys.filter { it.startsWith("sys:$pkg:") || it == "pkg:$pkg" }.forEach { cache.remove(it) }
    }

    fun load(app: AppInfo, into: (Drawable) -> Unit) {
        // 1. Installed on this TV: always prefer the real system launcher icon.
        val installed = if (app.pkg.isNotEmpty()) Pm.info(app.pkg) else null
        if (installed != null) {
            val sysKey = "sys:${app.pkg}:${Pm.versionOf(installed)}"
            cache.get(sysKey)?.let { into(it); return }
            val d = installed.applicationInfo?.loadIcon(TVBeeApp.instance.packageManager)
            if (d != null) { cache.put(sysKey, d); into(d); return }
        }

        // 2. Network / server-hosted real icon (keyed uniquely by app.id + icon URL so pkg-less apps never collide).
        val icon = app.icon
        val netKey = "net:${app.id}:${icon ?: ""}"
        cache.get(netKey)?.let { into(it); return }

        // Show brand monogram immediately while disk/network loads asynchronously.
        into(if (app.color != null) Monogram(app.mark.ifEmpty { app.name }, app.color, 0xFFFFFFFF.toInt(), chars = 3) else Monogram(app.name))
        if (icon.isNullOrEmpty()) return

        // Deduplicate concurrent requests for the same icon across shelves/ranks/collections.
        var shouldStart = false
        synchronized(inflight) {
            val list = inflight[netKey]
            if (list != null) {
                list += into
            } else {
                inflight[netKey] = mutableListOf(into)
                shouldStart = true
            }
        }
        if (!shouldStart) return

        Async.run({
            val df = diskFile(netKey)
            val bytes = if (df.exists() && df.length() > 0) {
                runCatching { df.readBytes() }.getOrNull()
            } else null

            val fromDisk = bytes?.let { decodeBounded(it) }
            if (fromDisk != null) return@run fromDisk

            val c = URL(Api.abs(icon)).openConnection() as HttpURLConnection
            c.connectTimeout = 5000; c.readTimeout = 10000
            if (c is javax.net.ssl.HttpsURLConnection) Tls.apply(c)
            try {
                if (c.responseCode >= 400) return@run null
                val raw = c.inputStream.use { it.readBytes() }
                val bmp = decodeBounded(raw) ?: return@run null
                runCatching {
                    val tmp = File(df.path + ".tmp")
                    tmp.writeBytes(raw)
                    tmp.renameTo(df)
                }
                bmp
            } finally { c.disconnect() }
        }) { r ->
            val callbacks = synchronized(inflight) { inflight.remove(netKey) } ?: return@run
            val bmp = r.getOrNull() ?: return@run
            val d = BitmapDrawable(TVBeeApp.instance.resources, bmp)
            cache.put(netKey, d)
            callbacks.forEach { it(d) }
        }
    }

    fun loadLocalApk(file: File, label: String, into: (Drawable) -> Unit) {
        val key = "apk:${file.absolutePath}:${file.lastModified()}"
        cache.get(key)?.let { into(it); return }
        into(Monogram(label))
        Async.run({ ofApkFile(file, label) }) { r ->
            r.getOrNull()?.let { into(it) }
        }
    }

    fun ofPackage(pkg: String, label: String): Drawable = cache.get("pkg:$pkg") ?: run {
        val d = try { TVBeeApp.instance.packageManager.getApplicationIcon(pkg) } catch (_: Exception) { Monogram(label) }
        cache.put("pkg:$pkg", d); d
    }

    /** Safe to call from a background worker thread (e.g. USB scan). */
    fun ofApkFile(file: File, label: String): Drawable {
        val key = "apk:${file.absolutePath}:${file.lastModified()}"
        cache.get(key)?.let { return it }
        val pm = TVBeeApp.instance.packageManager
        val d = runCatching {
            val info = pm.getPackageArchiveInfo(file.path, 0)!!
            info.applicationInfo!!.sourceDir = file.path
            info.applicationInfo!!.publicSourceDir = file.path
            info.applicationInfo!!.loadIcon(pm)
        }.getOrNull() ?: Monogram(label)
        cache.put(key, d)
        return d
    }
}

/**
 * Ensures HTTPS works cleanly across Android 4.4–14+:
 * 1. Bundles modern public root CAs (ISRG Root X1/X2, GTS Root R1/R4, DigiCert Global Root G2)
 *    alongside the system trust store so Android 4.4–8.1 boxes trust Cloudflare / Let's Encrypt certs.
 * 2. On Android 4.4 (API 19), wraps SSLSocketFactory so every socket offers TLS 1.2 & 1.1.
 */
object Tls {
    private val factory: javax.net.ssl.SSLSocketFactory? by lazy {
        runCatching {
            val tm = buildCompositeTrustManager()
            val ctx = javax.net.ssl.SSLContext.getInstance(if (Build.VERSION.SDK_INT < 21) "TLSv1.2" else "TLS")
            ctx.init(null, if (tm != null) arrayOf<javax.net.ssl.TrustManager>(tm) else null, null)
            if (Build.VERSION.SDK_INT < 21) Tls12Factory(ctx.socketFactory) else ctx.socketFactory
        }.getOrNull()
    }

    fun apply(c: javax.net.ssl.HttpsURLConnection) { factory?.let { c.sslSocketFactory = it } }

    private fun buildCompositeTrustManager(): javax.net.ssl.X509TrustManager? {
        val sysTm = runCatching {
            val tmf = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as java.security.KeyStore?)
            tmf.trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().firstOrNull()
        }.getOrNull() ?: return null

        val extraTm = runCatching {
            val cf = java.security.cert.CertificateFactory.getInstance("X.509")
            val ks = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType()).apply { load(null, null) }
            var idx = 0
            TVBeeApp.instance.resources.openRawResource(app.tvbee.R.raw.extra_roots).use { input ->
                for (cert in cf.generateCertificates(input)) {
                    ks.setCertificateEntry("extra_root_${idx++}", cert)
                }
            }
            if (idx == 0) return@runCatching null
            val tmf = javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(ks)
            tmf.trustManagers.filterIsInstance<javax.net.ssl.X509TrustManager>().firstOrNull()
        }.getOrNull() ?: return sysTm

        return CompositeTrustManager(listOf(sysTm, extraTm))
    }

    private class CompositeTrustManager(private val delegates: List<javax.net.ssl.X509TrustManager>) : javax.net.ssl.X509TrustManager {
        override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {
            var last: java.security.cert.CertificateException? = null
            for (tm in delegates) {
                try { tm.checkClientTrusted(chain, authType); return } catch (e: java.security.cert.CertificateException) { last = e }
            }
            throw last ?: java.security.cert.CertificateException("Client certificate not trusted")
        }
        override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {
            var last: java.security.cert.CertificateException? = null
            for (tm in delegates) {
                try { tm.checkServerTrusted(chain, authType); return } catch (e: java.security.cert.CertificateException) { last = e }
            }
            throw last ?: java.security.cert.CertificateException("Server certificate not trusted")
        }
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> =
            delegates.flatMap { it.acceptedIssuers.toList() }.toTypedArray()
    }

    private class Tls12Factory(private val d: javax.net.ssl.SSLSocketFactory) : javax.net.ssl.SSLSocketFactory() {
        private fun on(s: java.net.Socket): java.net.Socket {
            if (s is javax.net.ssl.SSLSocket) {
                s.enabledProtocols = s.supportedProtocols.filter { it.startsWith("TLSv1") }.toTypedArray()
            }
            return s
        }
        override fun getDefaultCipherSuites(): Array<String> = d.defaultCipherSuites
        override fun getSupportedCipherSuites(): Array<String> = d.supportedCipherSuites
        override fun createSocket(s: java.net.Socket, host: String, port: Int, autoClose: Boolean) = on(d.createSocket(s, host, port, autoClose))
        override fun createSocket(host: String, port: Int) = on(d.createSocket(host, port))
        override fun createSocket(host: String, port: Int, lh: java.net.InetAddress, lp: Int) = on(d.createSocket(host, port, lh, lp))
        override fun createSocket(host: java.net.InetAddress, port: Int) = on(d.createSocket(host, port))
        override fun createSocket(a: java.net.InetAddress, port: Int, la: java.net.InetAddress, lp: Int) = on(d.createSocket(a, port, la, lp))
    }
}
