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
                text = "正在确认 X 授权…"
                gravity = android.view.Gravity.CENTER
            }
        )
        thread {
            val ok = runCatching { XAccount.finish(applicationContext, uri) }.isSuccess
            runOnUiThread {
                Toast.makeText(
                        applicationContext,
                        if (ok) "X 授权成功" else "未完成 X 授权，请检查客户端和回调地址后重试",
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
        val gap = (16 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(container) { view, insets ->
            val bars =
                insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.ime() or
                        WindowInsetsCompat.Type.displayCutout()
                )
            view.setPadding(gap + bars.left, bars.top, gap + bars.right, bars.bottom)
            insets
        }
    }

    override fun onResume() {
        super.onResume()
        if (browser == null) showOptions()
    }

    private fun showOptions() {
        container.removeAllViews()
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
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
        body.addView(action("‹  返回设置") { finish() })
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
        section("内容可见范围")
        body.addView(
            CheckBox(this).apply {
                text = "包含平台允许的敏感内容"
                isChecked = includeSensitive
                setOnCheckedChangeListener { _, enabled ->
                    platformPrefs.edit { putBoolean("include", enabled) }
                }
            }
        )
        note("此偏好仅适用于有明确分级标记的 X 和 Pixiv 作品。账号年龄与可见范围由平台决定。仅下载有权保存的作品。")
        section("X 解析渠道")
        body.addView(
            CheckBox(this).apply {
                text = "优先使用 FxTwitter 解析公开 X 帖子"
                isChecked = platformPrefs.getBoolean("publicX", PUBLIC_CHANNEL_DEFAULT)
                setOnCheckedChangeListener { _, enabled ->
                    platformPrefs.edit { putBoolean("publicX", enabled) }
                }
            }
        )
        note("开启后会将每条 X 帖子的编号发送到 api.fxtwitter.com，第三方也能看到你的 IP。不会附带账号凭据。媒体从 X 下载，解析失败时继续尝试原有方式。")
        body.addView(
            CheckBox(this).apply {
                text = "启用 VxTwitter 公开解析"
                isChecked = platformPrefs.getBoolean("publicVX", PUBLIC_CHANNEL_DEFAULT)
                setOnCheckedChangeListener { _, enabled ->
                    platformPrefs.edit { putBoolean("publicVX", enabled) }
                }
            }
        )
        note(
            "可用于带敏感标记的公开帖。与 FxTwitter 同时开启时，先尝试 FxTwitter，未取得媒体再向 api.vxtwitter.com 发送帖子编号。第三方会看到 IP，不会收到登录凭据。"
        )
        section("X 账号授权")
        val connected =
            runCatching { SearchKeys(this, true).read().containsKey("access") }.getOrDefault(false)
        note(
            "X · " +
                (if (connected) "已保存授权" else "公开模式") +
                "\n可选用自己的 X 开发者应用授权，解析和下载会使用 API 额度，可能产生费用。请设置原生公共客户端，回调地址如下。"
        )
        body.addView(
            TextView(this).apply {
                text = callback
                setTextIsSelectable(true)
            }
        )
        val client =
            EditText(this).apply {
                hint = "OAuth 2.0 Client ID（非密钥）"
                setSingleLine()
                setText(platformPrefs.getString("client", ""))
            }
        body.addView(client)
        body.addView(
            action("在浏览器中授权 X") {
                val id = client.text.toString().trim()
                runCatching {
                        val target = XAccount.start(this, id)
                        platformPrefs.edit { putString("client", id) }
                        startActivity(
                            Intent(Intent.ACTION_VIEW, target)
                                .addCategory(Intent.CATEGORY_BROWSABLE)
                        )
                    }
                    .onFailure { client.error = "请检查 Client ID 和浏览器是否可用" }
            }
        )
        body.addView(
            action("清除本机 X 授权") {
                thread {
                    XAccount.clear(applicationContext)
                    runOnUiThread { if (!isDestroyed && browser == null) showOptions() }
                }
            }
        )
        section("Pixiv 账号")
        val enabled = platformPrefs.getBoolean("pixiv", false)
        note(
            "Pixiv · " +
                (if (enabled) "已启用官网会话" else "公开模式") +
                "\n在 Pixiv 官网完成登录和浏览设置后，点「使用此会话」。应用仅向 www.pixiv.net 的作品接口发送对应登录状态。"
        )
        body.addView(action("打开 Pixiv 官网登录") { openPixiv() })
        body.addView(
            action("清除本机 Pixiv 会话") {
                AlertDialog.Builder(this)
                    .setMessage("清除应用内网页会话与缓存？手机浏览器不受影响。")
                    .setPositiveButton("清除") { _, _ ->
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
                    .setNegativeButton("取消", null)
                    .show()
            }
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openPixiv() {
        container.removeAllViews()
        val web = WebView(this)
        browser = web
        val row = LinearLayout(this)
        fun close() {
            container.removeView(web)
            web.destroy()
            browser = null
            showOptions()
        }
        row.addView(action("返回") { if (web.canGoBack()) web.goBack() else close() })
        row.addView(
            action("使用此会话") {
                if (web.url?.toUri()?.host != "www.pixiv.net") {
                    Toast.makeText(this, "请先在 Pixiv 官网完成登录并返回主站", Toast.LENGTH_LONG).show()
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
                        host.text = "仅支持 Pixiv 官网登录"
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
