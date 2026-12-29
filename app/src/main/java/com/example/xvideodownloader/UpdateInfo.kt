package com.example.xvideodownloader

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import org.json.JSONObject

internal data class UpdateInfo(
    val code: Int,
    val version: String,
    val commit: String,
    val bytes: Long,
    val hash: String,
) {
    val filename
        get() = "tualo-$version-arm64-v8a-release.apk"
}

internal fun newerRelease(raw: String, installed: Int): UpdateInfo? {
    val j = JSONObject(raw)
    val code = j.get("versionCode").toString().toInt()
    require(code > 0)
    if (code <= installed) return null
    val u =
        UpdateInfo(
            code,
            j.getString("version"),
            j.getString("commit"),
            j.get("bytes").toString().toLong(),
            j.getString("sha256"),
        )
    require(
        u.version.matches(Regex("""\d{1,5}\.\d{1,5}\.\d{1,5}""")) &&
            u.commit.matches(Regex("[0-9a-f]{40}")) &&
            u.hash.matches(Regex("[0-9a-f]{64}")) &&
            u.bytes in 1L..104857600L
    )
    return u
}

internal fun UpdateInfo.copyChecked(input: InputStream, out: OutputStream?, report: (Int) -> Unit) {
    val digest = MessageDigest.getInstance("SHA-256")
    val buf = ByteArray(65536)
    var total = 0L
    var last = -1
    while (true) {
        val n = input.read(buf)
        if (n < 0) break
        total += n
        check(total <= bytes) { "安装包大小异常" }
        digest.update(buf, 0, n)
        out?.write(buf, 0, n)
        val progress = (total * 100 / bytes).toInt()
        if (progress != last) {
            report(progress)
            last = progress
        }
    }
    check(total == bytes && digest.digest().joinToString("") { "%02x".format(it) } == hash) {
        "安装包校验失败，请重新检查更新"
    }
}
