package ai.uebox.rebox.core

import ai.uebox.rebox.BuildConfig
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** 官网发版时写的清单（rebox-website/scripts/release-apk.mjs） */
@Serializable
data class UpdateManifest(val version: String, val files: Map<String, UpdateFile> = emptyMap())

@Serializable
data class UpdateFile(val name: String, val size: Long = 0, val url: String, val versioned: String? = null)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data object Latest : UpdateState
    data object CheckFailed : UpdateState
    data class Available(val version: String, val file: UpdateFile) : UpdateState
    data class Downloading(val version: String, val progress: Float) : UpdateState
    data class DownloadFailed(val version: String, val file: UpdateFile) : UpdateState
    data class Ready(val version: String, val apk: File) : UpdateState
}

/** "0.10.1" 比 "0.9.3" 新。后缀（-beta 之类）不看 */
fun isNewer(remote: String, current: String): Boolean {
    fun parts(v: String) = v.trim().removePrefix("v").split('-', '+')[0].split('.').map { it.toIntOrNull() ?: 0 }
    val a = parts(remote)
    val b = parts(current)
    for (i in 0 until maxOf(a.size, b.size)) {
        val x = a.getOrElse(i) { 0 }
        val y = b.getOrElse(i) { 0 }
        if (x != y) return x > y
    }
    return false
}

/**
 * 检查和安装新版。清单在 R2 和国内镜像各一份，两边同时问，谁先答用谁，安装包也从那边下。
 * 装的时候系统会核对签名，和已装的对不上就装不了，所以这里只核对包名、版本号和体积。
 */
class Updater(
    private val context: Context,
    private val sources: List<String> = SOURCES,
    private val current: String = BuildConfig.VERSION_NAME,
    private val http: OkHttpClient = defaultHttp,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _state = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val state: StateFlow<UpdateState> = _state
    private var job: Job? = null
    private val prefs = context.getSharedPreferences("update", Context.MODE_PRIVATE)

    /** 列表上的提示被关掉的那个版本：同一版本不再提示，设置里仍能更新 */
    val dismissed = MutableStateFlow(prefs.getString(KEY_DISMISSED, null))

    fun dismiss(version: String) {
        prefs.edit().putString(KEY_DISMISSED, version).apply()
        dismissed.value = version
    }

    private var checkedAt = 0L

    /** 回到前台时调：离上次检查超过 [STALE_MS] 才再问，已经在下或下好了就不动 */
    fun checkIfStale() {
        val s = _state.value
        if (s is UpdateState.Downloading || s is UpdateState.Ready || s is UpdateState.DownloadFailed) return
        if (System.currentTimeMillis() - checkedAt < STALE_MS) return
        check()
    }

    fun check() {
        if (job?.isActive == true) return
        checkedAt = System.currentTimeMillis()
        job = scope.launch {
            _state.value = UpdateState.Checking
            _state.value = try {
                val manifest = fetchManifest()
                val file = manifest.files["android"]
                if (file != null && isNewer(manifest.version, current)) {
                    UpdateState.Available(manifest.version, file)
                } else {
                    UpdateState.Latest
                }
            } catch (e: Exception) {
                UpdateState.CheckFailed
            }
        }
    }

    fun download() {
        val (version, file) = when (val s = _state.value) {
            is UpdateState.Available -> s.version to s.file
            is UpdateState.DownloadFailed -> s.version to s.file
            else -> return
        }
        if (job?.isActive == true) return
        job = scope.launch {
            _state.value = UpdateState.Downloading(version, 0f)
            _state.value = try {
                UpdateState.Ready(version, fetchApk(version, file))
            } catch (e: Exception) {
                UpdateState.DownloadFailed(version, file)
            }
        }
    }

    private var autoLaunched: File? = null

    /** 下载完自动拉起一次安装界面；之后要用户自己点 */
    fun installOnce(activity: Context) {
        val apk = (_state.value as? UpdateState.Ready)?.apk ?: return
        if (autoLaunched == apk) return
        autoLaunched = apk
        install(activity)
    }

    /**
     * 打开系统安装界面。没给过「安装未知应用」权限就先去设置页开，回来再点一次。
     * 返回 false 表示去开权限了。
     */
    fun install(activity: Context): Boolean {
        val apk = (_state.value as? UpdateState.Ready)?.apk ?: return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !activity.packageManager.canRequestPackageInstalls()) {
            activity.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")),
            )
            return false
        }
        val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.files", apk)
        activity.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        return true
    }

    private suspend fun fetchManifest(): UpdateManifest = coroutineScope {
        val tries = sources.map { url -> async { runCatching { getManifest(url) } } }
        // 谁先成功用谁；都失败才算失败
        val pending = tries.toMutableList()
        var last: Throwable? = null
        while (pending.isNotEmpty()) {
            val (done, result) = select {
                pending.forEach { d -> d.onAwait { d to it } }
            }
            pending.remove(done)
            result.onSuccess { manifest ->
                pending.forEach { it.cancel() }
                return@coroutineScope manifest
            }
            last = result.exceptionOrNull()
        }
        throw IOException("no manifest", last)
    }

    private fun getManifest(url: String): UpdateManifest {
        val request = Request.Builder().url(url).header("Cache-Control", "no-cache").build()
        http.newCall(request).execute().use { res ->
            if (!res.isSuccessful) throw IOException("HTTP ${res.code}")
            return manifestJson.decodeFromString(res.body.string())
        }
    }

    private fun fetchApk(version: String, file: UpdateFile): File {
        val dir = File(context.cacheDir, "updates")
        dir.listFiles()?.forEach { it.delete() }
        dir.mkdirs()
        val out = File(dir, "rebox-$version.apk")
        val request = Request.Builder().url(file.versioned ?: file.url).build()
        http.newCall(request).execute().use { res ->
            if (!res.isSuccessful) throw IOException("HTTP ${res.code}")
            val total = file.size.takeIf { it > 0 } ?: res.body.contentLength()
            res.body.byteStream().use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var read = 0L
                    var shown = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        read += n
                        if (total > 0) {
                            val pct = (read * 100 / total).toInt()
                            if (pct != shown) {
                                shown = pct
                                _state.value = UpdateState.Downloading(version, read.toFloat() / total)
                            }
                        }
                    }
                }
            }
        }
        if (file.size > 0 && out.length() != file.size) {
            out.delete()
            throw IOException("size ${out.length()} != ${file.size}")
        }
        val info = context.packageManager.getPackageArchiveInfo(out.path, 0)
        if (info?.packageName != context.packageName) {
            out.delete()
            throw IOException("not our package")
        }
        return out
    }

    companion object {
        val SOURCES = listOf(
            "https://dl.uebox.ai/rebox/dl/manifest.json",
            "https://uebox.cn-sy1.rains3.com/rebox/dl/manifest.json",
        )
        private const val KEY_DISMISSED = "dismissed"
        private const val STALE_MS = 6 * 60 * 60 * 1000L
        private val manifestJson = Json { ignoreUnknownKeys = true }
        private val defaultHttp: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
        }
    }
}
