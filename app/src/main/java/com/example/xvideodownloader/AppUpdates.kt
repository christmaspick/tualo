package com.example.xvideodownloader

import android.content.Context
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.pm.PackageInfoCompat
import androidx.lifecycle.MutableLiveData
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

internal data class UpdateStatus(
    val text: String,
    val busy: Boolean = false,
    val ready: File? = null,
)

internal object AppUpdates {
    private const val root = "https://raw.githubusercontent.com/christmaspick/tualo"
    private val running = AtomicBoolean()
    val status = MutableLiveData(UpdateStatus("发现新版后自动下载，安装前会请你确认。"))

    private fun <T> get(path: String, read: (java.io.InputStream) -> T): T {
        val c = URL("$root/$path").openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 12000
            c.readTimeout = 35000
            c.useCaches = false
            c.setRequestProperty("Accept-Encoding", "identity")
            val code = c.responseCode
            check(code == 200) {
                when (code) {
                    404 -> "更新源暂不可访问，请确认仓库已公开且版本文件已发布。"
                    429 -> "请求频繁，请稍后再试。"
                    else -> "更新源访问失败（HTTP $code）"
                }
            }
            return c.inputStream.use(read)
        } finally {
            c.disconnect()
        }
    }

    @Suppress("DEPRECATION")
    private fun verify(context: Context, file: File, u: UpdateInfo) {
        val pm = context.packageManager
        val flags =
            if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES
            else PackageManager.GET_SIGNATURES
        val installed = pm.getPackageInfo(context.packageName, flags)
        val apk = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: error("无法读取安装包")
        fun signatures(info: PackageInfo) =
            (if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners
                else info.signatures)
                ?.toSet()
                .orEmpty()
        val expected = signatures(installed)
        check(
            apk.packageName == context.packageName &&
                PackageInfoCompat.getLongVersionCode(apk) == u.code.toLong() &&
                apk.versionName == u.version &&
                expected.isNotEmpty() &&
                expected == signatures(apk)
        ) {
            "安装包版本或签名与当前应用不符，已停止更新。"
        }
    }

    fun checkNow(context: Context) {
        if (!running.compareAndSet(false, true)) return
        val app = context.applicationContext
        status.value = UpdateStatus("正在检查更新…", true)
        thread(name = "tualo-update") {
            val dir = File(app.filesDir, "updates")
            val tmp = File(dir, "incoming.apk")
            try {
                val update =
                    get("main/updates.json") { stream ->
                        val bytes = ByteArray(16384)
                        var size = 0
                        while (size < bytes.size) {
                            val n = stream.read(bytes, size, bytes.size - size)
                            if (n < 0) break
                            size += n
                        }
                        require(size < bytes.size)
                        newerRelease(
                            String(bytes, 0, size, Charsets.UTF_8),
                            BuildConfig.VERSION_CODE,
                        )
                    }
                if (update == null) {
                    dir.listFiles()?.forEach { it.delete() }
                    status.postValue(UpdateStatus("当前已是最新版本 · ${BuildConfig.VERSION_NAME}"))
                    return@thread
                }
                check("arm64-v8a" in Build.SUPPORTED_ABIS) { "发现 ${update.version}，尚未发布适配此设备的安装包。" }
                check(dir.isDirectory || dir.mkdirs()) { "无法创建更新目录" }
                val dest = File(dir, update.filename)
                dir.listFiles()?.filter { it != dest }?.forEach { it.delete() }
                val cached =
                    dest.isFile &&
                        dest.length() == update.bytes &&
                        runCatching {
                                dest.inputStream().use { update.copyChecked(it, null) {} }
                                verify(app, dest, update)
                            }
                            .isSuccess
                if (!cached) {
                    dest.delete()
                    check(dir.usableSpace > update.bytes) { "存储空间不足，请清理后重试。" }
                    fun progress(n: Int) {
                        status.postValue(UpdateStatus("正在下载 ${update.version} · $n%", true))
                    }
                    progress(0)
                    get("${update.commit}/${update.filename}") { stream ->
                        tmp.outputStream().use { update.copyChecked(stream, it, ::progress) }
                    }
                    status.postValue(UpdateStatus("正在验证安装包…", true))
                    verify(app, tmp, update)
                    check(tmp.renameTo(dest)) { "无法保存安装包" }
                }
                status.postValue(UpdateStatus("新版 ${update.version} 已下载并验证", ready = dest))
            } catch (e: Exception) {
                val message =
                    when (e) {
                        is IllegalStateException -> e.message ?: "检查失败"
                        is java.io.IOException -> "无法连接更新源或保存文件，请检查网络和存储空间。"
                        else -> "更新信息或安装包无效，请稍后重试。"
                    }
                ErrorLog.add(app, "版本更新", message, e)
                status.postValue(UpdateStatus(message))
            } finally {
                tmp.delete()
                running.set(false)
            }
        }
    }
}
