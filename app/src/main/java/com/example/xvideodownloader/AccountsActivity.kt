package com.example.xvideodownloader

import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import android.webkit.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.concurrent.thread

class XCallbackActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data ?: return finish()
        if (savedInstanceState != null) return finish()
        setContentView(
            TextView(this).apply {
                text = tr("Confirming X authorization…", "正在确认 X 授权…", "正在確認 X 授權…")
                gravity = android.view.Gravity.CENTER
            }
        )
        thread {
            val ok = runCatching { XAccount.finish(applicationContext, uri) }.isSuccess
            runOnUiThread {
                Toast.makeText(
                        applicationContext,
                        if (ok) tr("X authorized", "X 授权成功", "X 授權成功") else tr("X authorization failed. Check your client and callback URL.", "未完成 X 授权，请检查客户端和回调地址后重试", "未完成 X 授權，請檢查客戶端和回撥地址後重試"),
                        Toast.LENGTH_LONG,
                    )
                    .show()
                finish()
            }
        }
    }
}

class AccountsActivity : AppCompatActivity() {
    private var browser: WebView? = null
    private lateinit var container: LinearLayout

    private fun action(label: String, click: () -> Unit) =
        Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { click() }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setContentView(container)
        ViewCompat.setOnApplyWindowInsetsListener(container) { view, insets ->
            val bars =
                insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.ime() or
                        WindowInsetsCompat.Type.displayCutout()
                )
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        if (browser == null) showOptions()
    }

    private fun showOptions() {
        container.removeAllViews()
        container.addView(settingsHeader(getString(R.string.content_title)) {
            onBackPressedDispatcher.onBackPressed()
        })
        val gap = (16 * resources.displayMetrics.density).toInt()
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(gap, 0, gap, gap)
        }
        container.addView(ScrollView(this).apply { addView(body) })
        fun note(value: String) {
            body.addView(
                TextView(this).apply {
                    text = value
                    textSize = 15f
                    setPadding(0, 24, 0, 16)
                }
            )
        }
        fun section(title: String) {
            body.addView(
                TextView(this).apply {
                    text = title
                    textSize = 20f
                    setTypeface(typeface, android.graphics.Typeface.BOLD)
                    setPadding(0, (20 * resources.displayMetrics.density).toInt(), 0, 8)
                }
            )
        }
        section(tr("Content visibility", "内容可见范围", "內容可見範圍"))
        body.addView(
            CheckBox(this).apply {
                text = tr("Include sensitive posts allowed by the platform", "包含平台允许的敏感内容", "包含平臺允許的敏感內容")
                isChecked = includeSensitive
                setOnCheckedChangeListener { _, enabled ->
                    platformPrefs.edit { putBoolean("include", enabled) }
                }
            }
        )
        note(tr("Applies to rated X and Pixiv posts. The platform controls account age and access. Save only content you have permission to download.", "此偏好仅适用于有明确分级标记的 X 和 Pixiv 作品。账号年龄与可见范围由平台决定。仅下载有权保存的作品。", "此偏好僅適用於有明確分級標記的 X 和 Pixiv 作品。賬號年齡與可見範圍由平臺決定。僅下載有權儲存的作品。"))
        section(tr("X providers", "X 解析渠道", "X 解析渠道"))
        body.addView(
            CheckBox(this).apply {
                text = tr("Try FxTwitter first for public X posts", "优先使用 FxTwitter 解析公开 X 帖子", "優先使用 FxTwitter 解析公開 X 帖子")
                isChecked = platformPrefs.getBoolean("publicX", PUBLIC_CHANNEL_DEFAULT)
                setOnCheckedChangeListener { _, enabled ->
                    platformPrefs.edit { putBoolean("publicX", enabled) }
                }
            }
        )
        note(tr("Sends post IDs to api.fxtwitter.com. The provider sees your IP, but receives no credentials. Media comes from X. Other providers are tried on failure.", "开启后会将每条 X 帖子的编号发送到 api.fxtwitter.com，第三方也能看到你的 IP。不会附带账号凭据。媒体从 X 下载，解析失败时继续尝试原有方式。", "開啟後會將每條 X 帖子的編號傳送到 api.fxtwitter.com，第三方也能看到你的 IP。不會附帶賬號憑據。媒體從 X 下載，解析失敗時繼續嘗試原有方式。"))
        body.addView(
            CheckBox(this).apply {
                text = tr("Enable VxTwitter for public posts", "启用 VxTwitter 公开解析", "啟用 VxTwitter 公開解析")
                isChecked = platformPrefs.getBoolean("publicVX", PUBLIC_CHANNEL_DEFAULT)
                setOnCheckedChangeListener { _, enabled ->
                    platformPrefs.edit { putBoolean("publicVX", enabled) }
                }
            }
        )
        note(
            tr("Also handles public posts marked sensitive. If both providers are enabled, api.vxtwitter.com receives the post ID only when FxTwitter finds no media. Your IP is visible to the provider. No credentials are sent.", "可用于带敏感标记的公开帖。与 FxTwitter 同时开启时，先尝试 FxTwitter，未取得媒体再向 api.vxtwitter.com 发送帖子编号。第三方会看到 IP，不会收到登录凭据。", "可用於帶敏感標記的公開帖。與 FxTwitter 同時開啟時，先嚐試 FxTwitter，未取得媒體再向 api.vxtwitter.com 傳送帖子編號。第三方會看到 IP，不會收到登入憑據。")
        )
        section(tr("X authorization", "X 账号授权", "X 賬號授權"))
        val connected =
            runCatching { SearchKeys(this, true).read().containsKey("access") }.getOrDefault(false)
        note(
            "X · " +
                (if (connected) tr("Authorized", "已保存授权", "已儲存授權") else tr("Public mode", "公开模式", "公開模式")) +
                tr("\nOptional. Your X developer app may incur API charges for previewing or downloading. Configure a native public client with this callback URL.", "\n可选用自己的 X 开发者应用授权，解析和下载会使用 API 额度，可能产生费用。请设置原生公共客户端，回调地址如下。", "\n可選用自己的 X 開發者應用授權，解析和下載會使用 API 額度，可能產生費用。請設定原生公共客戶端，回撥地址如下。")
        )
        body.addView(
            TextView(this).apply {
                text = callback
                setTextIsSelectable(true)
            }
        )
        val client =
            EditText(this).apply {
                hint = tr("OAuth 2.0 Client ID (not the secret)", "OAuth 2.0 Client ID（非密钥）", "OAuth 2.0 Client ID（非金鑰）")
                setSingleLine()
                setText(platformPrefs.getString("client", ""))
            }
        body.addView(client)
        body.addView(
            action(tr("Authorize X in browser", "在浏览器中授权 X", "在瀏覽器中授權 X")) {
                val id = client.text.toString().trim()
                runCatching {
                        val target = XAccount.start(this, id)
                        platformPrefs.edit { putString("client", id) }
                        startActivity(
                            Intent(Intent.ACTION_VIEW, target)
                                .addCategory(Intent.CATEGORY_BROWSABLE)
                        )
                    }
                    .onFailure { client.error = tr("Check the client ID and browser", "请检查 Client ID 和浏览器是否可用", "請檢查 Client ID 和瀏覽器是否可用") }
            }
        )
        body.addView(
            action(tr("Remove X authorization", "清除本机 X 授权", "清除本機 X 授權")) {
                thread {
                    XAccount.clear(applicationContext)
                    runOnUiThread { if (!isDestroyed && browser == null) showOptions() }
                }
            }
        )
        section(tr("Pixiv account", "Pixiv 账号", "Pixiv 賬號"))
        body.addView(CheckBox(this).apply {
            text = tr("Automatic Pixiv fallback", "Pixiv 自动切换渠道", "Pixiv 自動切換渠道")
            isChecked = platformPrefs.getBoolean("pixivMirrors", true)
            setOnCheckedChangeListener { _, value -> platformPrefs.edit { putBoolean("pixivMirrors", value) } }
        })
        note(tr("Public fallback sends artwork IDs or image paths to pixiv.cat, pixiv.re and phixiv.net without your session. Disable for Pixiv only.",
            "备用渠道会向 pixiv.cat、pixiv.re 和 phixiv.net 发送作品编号或图片路径，不含登录信息。关闭后仅使用官方渠道。",
            "備用渠道會向 pixiv.cat、pixiv.re 和 phixiv.net 傳送作品編號或圖片路徑，不含登入資訊。關閉後僅使用官方渠道。"))
        val enabled = platformPrefs.getBoolean("pixiv", false)
        note(
            "Pixiv · " +
                (if (enabled) tr("Website session active", "已启用官网会话", "已啟用官網會話") else tr("Public mode", "公开模式", "公開模式")) +
                tr("\nSign in to Pixiv, adjust browsing settings, then tap Use session. The app sends your session only to the artwork API at www.pixiv.net.", "\n在 Pixiv 官网完成登录和浏览设置后，点「使用此会话」。应用仅向 www.pixiv.net 的作品接口发送对应登录状态。", "\n在 Pixiv 官網完成登入和瀏覽設定後，點「使用此會話」。應用僅向 www.pixiv.net 的作品介面傳送對應登入狀態。")
        )
        body.addView(action(tr("Sign in on Pixiv", "打开 Pixiv 官网登录", "開啟 Pixiv 官網登入")) { openPixiv() })
        body.addView(
            action(tr("Clear Pixiv session", "清除本机 Pixiv 会话", "清除本機 Pixiv 會話")) {
                AlertDialog.Builder(this)
                    .setMessage(tr("Clear in-app sessions and cache? Your phone browser is unaffected.", "清除应用内网页会话与缓存？手机浏览器不受影响。", "清除應用內網頁會話與快取？手機瀏覽器不受影響。"))
                    .setPositiveButton(tr("Clear", "清除", "清除")) { _, _ ->
                        platformPrefs.edit { remove("pixiv") }
                        CookieManager.getInstance().removeAllCookies {
                            CookieManager.getInstance().flush()
                        }
                        WebStorage.getInstance().deleteAllData()
                        WebView(this).apply {
                            clearCache(true)
                            destroy()
                        }
                        showOptions()
                    }
                    .setNegativeButton(tr("Cancel", "取消", "取消"), null)
                    .show()
            }
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openPixiv() {
        container.removeAllViews()
        val web = WebView(this)
        browser = web
        fun close() {
            container.removeView(web)
            web.destroy()
            browser = null
            showOptions()
        }
        val row = settingsHeader("Pixiv") { if (web.canGoBack()) web.goBack() else close() }
        row.addView(
            action(tr("Use session", "使用此会话", "使用此會話")) {
                if (web.url?.toUri()?.host != "www.pixiv.net") {
                    Toast.makeText(this, tr("Sign in to Pixiv and return to its home page", "请先在 Pixiv 官网完成登录并返回主站", "請先在 Pixiv 官網完成登入並返回主站"), Toast.LENGTH_LONG).show()
                    return@action
                }
                CookieManager.getInstance().flush()
                platformPrefs.edit { putBoolean("pixiv", true) }
                close()
            }
        )
        container.addView(row)
        val host = TextView(this)
        container.addView(host)
        container.addView(web, LinearLayout.LayoutParams(-1, 0, 1f))
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
        web.webViewClient =
            object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView,
                    request: WebResourceRequest,
                ): Boolean = request.isForMainFrame && !pixivPage(request.url.toString())

                override fun onPageStarted(
                    view: WebView,
                    url: String,
                    icon: android.graphics.Bitmap?,
                ) {
                    if (!pixivPage(url)) {
                        view.stopLoading()
                        host.text = tr("Only Pixiv sign-in is supported", "仅支持 Pixiv 官网登录", "僅支援 Pixiv 官網登入")
                        return
                    }
                    host.text = "https://" + url.toUri().host
                }
            }
        web.loadUrl(
            if (platformPrefs.getBoolean("pixiv", false)) "https://www.pixiv.net/settings.php"
            else
                "https://accounts.pixiv.net/login?return_to=https%3A%2F%2Fwww.pixiv.net%2Fsettings.php"
        )
    }

    override fun onDestroy() {
        browser?.let {
            container.removeView(it)
            it.destroy()
        }
        super.onDestroy()
    }
}
