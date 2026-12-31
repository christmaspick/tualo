package com.example.xvideodownloader

import android.content.Context
import android.net.Uri
import android.util.Base64
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.security.SecureRandom
import org.json.JSONObject

internal const val callback = "com.example.xvideodownloader://oauth/x"
internal val Context.platformPrefs
    get() = getSharedPreferences("platform_options", Context.MODE_PRIVATE)
internal val Context.includeSensitive
    get() = platformPrefs.getBoolean("include", true)

internal object XAccount {
    private fun encode(bytes: ByteArray) =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    private fun random() = encode(ByteArray(32).also { SecureRandom().nextBytes(it) })

    private fun form(params: Map<String, String>) =
        params.entries.joinToString("&") { Uri.encode(it.key) + "=" + Uri.encode(it.value) }

    @Synchronized
    fun start(context: Context, client: String): Uri {
        require(client.matches(Regex("[a-zA-Z0-9_-]{6,256}")))
        val verifier = random()
        val state = random()
        val store = SearchKeys(context, true)
        store.save(
            store.read() +
                mapOf(
                    "pending" to client,
                    "verifier" to verifier,
                    "state" to state,
                    "started" to System.currentTimeMillis().toString(),
                )
        )
        val challenge = encode(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        return Uri.parse(
            "https://x.com/i/oauth2/authorize?" +
                form(
                    mapOf(
                        "client_id" to client,
                        "redirect_uri" to callback,
                        "response_type" to "code",
                        "scope" to "tweet.read users.read offline.access",
                        "state" to state,
                        "code_challenge" to challenge,
                        "code_challenge_method" to "S256",
                    )
                )
        )
    }

    private fun exchange(store: SearchKeys, client: String, fields: Map<String, String>): String {
        val c = URL("https://api.x.com/2/oauth2/token").openConnection() as HttpURLConnection
        try {
            c.instanceFollowRedirects = false
            c.connectTimeout = 10000
            c.readTimeout = 15000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write(form(fields + ("client_id" to client)).toByteArray()) }
            check(c.responseCode == 200)
            val result = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
            val token = result.getString("access_token")
            check(token.isNotBlank() && !token.contains(Regex("[\\r\\n]")))
            val expiry = System.currentTimeMillis() + result.optLong("expires_in", 7200) * 1000
            store.save(
                mapOf(
                    "client" to client,
                    "access" to token,
                    "expires" to expiry.toString(),
                    "refresh" to
                        result.optString("refresh_token", fields["refresh_token"].orEmpty()),
                )
            )
            return token
        } finally {
            c.disconnect()
        }
    }

    @Synchronized
    fun finish(context: Context, uri: Uri) {
        require(uri.toString().substringBefore("?") == callback)
        val store = SearchKeys(context, true)
        val values = store.read()
        require(values.getValue("state") == uri.getQueryParameter("state"))
        require(System.currentTimeMillis() - values.getValue("started").toLong() in 0L..600000L)
        store.save(values - setOf("pending", "started", "state", "verifier"))
        val code = requireNotNull(uri.getQueryParameter("code"))
        exchange(
            store,
            values.getValue("pending"),
            mapOf(
                "grant_type" to "authorization_code",
                "code" to code,
                "redirect_uri" to callback,
                "code_verifier" to values.getValue("verifier"),
            ),
        )
    }

    @Synchronized fun clear(context: Context) = SearchKeys(context, true).save(emptyMap())

    @Synchronized
    private fun access(context: Context): String? {
        val store = SearchKeys(context, true)
        val data = store.read()
        val token = data["access"] ?: return null
        if (data.getValue("expires").toLong() > System.currentTimeMillis() + 60000) return token
        val refresh = data["refresh"]?.takeIf { it.isNotBlank() } ?: error(tr("X authorization expired", "X 授权已过期", "X 授權已過期"))
        return exchange(
            store,
            data.getValue("client"),
            mapOf("grant_type" to "refresh_token", "refresh_token" to refresh),
        )
    }

    fun lookup(context: Context, link: XLink, control: TransferControl): XPost? {
        val token =
            runCatching { access(context) }.getOrElse { error(tr("Check your connection and reauthorize X under Settings → Content", "X 授权已失效或网络异常，请在「设置 → 内容」重新授权", "X 授權已失效或網路異常，請在「設定 → 內容」重新授權")) }
                ?: return null
        var active: HttpURLConnection? = null
        return control.interruptible({ active?.disconnect() }) {
            val url =
                URL(
                    "https://api.x.com/2/tweets/${link.id}?expansions=attachments.media_keys&media.fields=type,url,variants,width,height,preview_image_url&tweet.fields=possibly_sensitive"
                )
            val c = url.openConnection() as HttpURLConnection
            active = c
            try {
                c.instanceFollowRedirects = false
                c.connectTimeout = 10000
                c.readTimeout = 15000
                c.setRequestProperty("Authorization", "Bearer $token")
                when (c.responseCode) {
                    200 -> {
                        val response =
                            JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                        xApiPost(link, response, context.includeSensitive)
                    }
                    401 -> error(tr("Reauthorize X under Settings → Content", "X 授权已失效，请在「设置 → 内容」重新授权", "X 授權已失效，請在「設定 → 內容」重新授權"))
                    402,
                    403 -> error(tr("Check X API quota, app permissions, age verification and content settings", "X 接口额度或账号权限不足，请检查开发者应用、年龄验证和内容设置", "X 介面額度或賬號許可權不足，請檢查開發者應用、年齡驗證和內容設定"))
                    429 -> error("HTTP 429")
                    else -> null
                }
            } finally {
                c.disconnect()
            }
        }
    }
}
