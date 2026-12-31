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
    val offer: UpdateInfo? = null,
)

internal object AppUpdates {
    private const val root = "https://raw.githubusercontent.com/christmaspick/tualo"
    private val running = AtomicBoolean()
    val status = MutableLiveData(UpdateStatus(""))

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
                    404 -> tr("Update feed unavailable. Check the public release.", "更新源暂不可访问，请确认仓库已公开且版本文件已发布。", "更新源暫不可訪問，請確認倉庫已公開且版本檔案已釋出。")
                    429 -> tr("Too many requests. Try again later.", "请求频繁，请稍后再试。", "請求頻繁，請稍後再試。")
                    else -> when (language) { Language.EN -> "Update service failed (HTTP $code)"; Language.HANT -> "更新源訪問失敗（HTTP $code）"; else -> "更新源访问失败（HTTP $code）" }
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
        val apk = pm.getPackageArchiveInfo(file.absolutePath, flags) ?: error(tr("Cannot read package", "无法读取安装包", "無法讀取安裝包"))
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
            tr("Package version or signature mismatch. Update stopped.", "安装包版本或签名与当前应用不符，已停止更新。", "安裝包版本或簽名與當前應用不符，已停止更新。")
        }
    }

    fun checkNow(context:Context)=runUpdate(context,null)
    fun download(context:Context){
        val offer=status.value?.offer?:return
        runUpdate(context,offer)
    }
    private fun runUpdate(context: Context, approved:UpdateInfo?) {
        if (!running.compareAndSet(false, true)) return
        val app = context.applicationContext
        status.value = UpdateStatus(if(approved==null)tr("Checking for updates…", "正在检查更新…", "正在檢查更新…") else tr("Preparing download…", "正在准备下载…", "正在準備下載…"), true)
        thread(name = "tualo-update") {
            val dir = File(app.filesDir, "updates")
            val tmp = File(dir, "incoming.apk")
            try {
                if(approved==null){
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
                    status.postValue(UpdateStatus(when (language) { Language.EN -> "Up to date · ${BuildConfig.VERSION_NAME}"; Language.HANT -> "當前已是最新版本 · ${BuildConfig.VERSION_NAME}"; else -> "当前已是最新版本 · ${BuildConfig.VERSION_NAME}" }))
                    return@thread
                }
                status.postValue(UpdateStatus(tr("Update available", "发现新版本", "發現新版本"),offer=update))
                return@thread
                }
                val update=approved
                check("arm64-v8a" in Build.SUPPORTED_ABIS) { when (language) { Language.EN -> "Version ${update.version} is unavailable for this device."; Language.HANT -> "發現 ${update.version}，尚未釋出適配此裝置的安裝包。"; else -> "发现 ${update.version}，尚未发布适配此设备的安装包。" } }
                check(dir.isDirectory || dir.mkdirs()) { tr("Cannot create update folder", "无法创建更新目录", "無法建立更新目錄") }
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
                    check(dir.usableSpace > update.bytes) { tr("Free up storage and retry.", "存储空间不足，请清理后重试。", "儲存空間不足，請清理後重試。") }
                    fun progress(n: Int) {
                        status.postValue(UpdateStatus(when (language) { Language.EN -> "Downloading ${update.version} · $n%"; Language.HANT -> "正在下載 ${update.version} · $n%"; else -> "正在下载 ${update.version} · $n%" }, true))
                    }
                    progress(0)
                    get("${update.commit}/${update.filename}") { stream ->
                        tmp.outputStream().use { update.copyChecked(stream, it, ::progress) }
                    }
                    status.postValue(UpdateStatus(tr("Verifying package…", "正在验证安装包…", "正在驗證安裝包…"), true))
                    verify(app, tmp, update)
                    check(tmp.renameTo(dest)) { tr("Cannot save package", "无法保存安装包", "無法儲存安裝包") }
                }
                status.postValue(UpdateStatus(when (language) { Language.EN -> "Version ${update.version} downloaded and verified"; Language.HANT -> "新版 ${update.version} 已下載並驗證"; else -> "新版 ${update.version} 已下载并验证" }, ready = dest))
            } catch (e: Exception) {
                val message =
                    when (e) {
                        is IllegalStateException -> e.message ?: tr("Update check failed", "检查失败", "檢查失敗")
                        is java.io.IOException -> tr("Cannot reach the update service or save the file. Check network and storage.", "无法连接更新源或保存文件，请检查网络和存储空间。", "無法連線更新源或儲存檔案，請檢查網路和儲存空間。")
                        else -> tr("Invalid update information or package. Try again later.", "更新信息或安装包无效，请稍后重试。", "更新資訊或安裝包無效，請稍後重試。")
                    }
                ErrorLog.add(app, tr("Update", "版本更新", "版本更新"), message, e)
                status.postValue(UpdateStatus(message))
            } finally {
                tmp.delete()
                running.set(false)
            }
        }
    }
}
