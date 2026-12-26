package com.example.myapplication

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Bundle
import android.util.Log
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

class WebLoginActivity : AppCompatActivity() {

    companion object {
        private const val TAG = "WebLoginActivity"
        const val LOGIN_URL =
            "https://accounts.ea.com/connect/auth?client_id=sparta-companion-web&response_type=code&display=web2/login&locale=en_US&redirect_uri=https%3A%2F%2Fcompanion-api.battlefield.com%2Fcompanion%2Fsso%3Fprotocol%3Dhttps"
    }

    private lateinit var webView: WebView
    private lateinit var progressBar: LinearProgressIndicator
    private lateinit var statusBanner: TextView

    @Volatile
    private var capturedRemid: String? = null
    @Volatile
    private var capturedSid: String? = null
    @Volatile
    private var reachedSsoCallback = false
    @Volatile
    private var countdownStarted = false

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContentView(R.layout.activity_web_login)

        val appBarLayout = findViewById<AppBarLayout>(R.id.app_bar_layout)
        val toolbar = findViewById<MaterialToolbar>(R.id.toolbar)
        progressBar = findViewById(R.id.progress_bar)
        statusBanner = findViewById(R.id.status_banner)
        webView = findViewById(R.id.web_view)

        ViewCompat.setOnApplyWindowInsetsListener(appBarLayout) { view, insets ->
            val systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            view.setPadding(0, systemBars.top, 0, 0)
            insets
        }

        toolbar.setNavigationOnClickListener {
            finish()
        }

        // Configure WebView Settings
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            useWideViewPort = true
            loadWithOverviewMode = true

            // Set standard Chrome User-Agent (stripping "; wv" and "Version/4.0" to prevent EA auth script error 10002)
            val defaultUa = userAgentString
            val customUa = defaultUa.replace("; wv", "").replace(Regex("Version/\\d+\\.\\d+ "), "")
            userAgentString = customUa
            Log.d(TAG, "Custom User-Agent: $customUa")
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                if (newProgress == 100) {
                    progressBar.visibility = View.GONE
                } else {
                    progressBar.visibility = View.VISIBLE
                    progressBar.progress = newProgress
                }
            }

            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                consoleMessage?.let {
                    Log.d(TAG, "JS Console [${it.messageLevel()}]: ${it.message()} (${it.sourceId()}:${it.lineNumber()})")
                }
                return super.onConsoleMessage(consoleMessage)
            }
        }

        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                super.onPageStarted(view, url, favicon)
                Log.d(TAG, "onPageStarted: $url")
                if (url?.contains("companion-api.battlefield.com/companion/sso") == true) {
                    reachedSsoCallback = true
                }
                checkAndExtractCookies()
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString()
                Log.d(TAG, "shouldOverrideUrlLoading: $url")
                if (url?.contains("companion-api.battlefield.com/companion/sso") == true) {
                    reachedSsoCallback = true
                }
                checkAndExtractCookies()
                return false
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
                val url = request?.url?.toString()
                if (url?.contains("companion-api.battlefield.com/companion/sso") == true) {
                    reachedSsoCallback = true
                }
                runOnUiThread {
                    checkAndExtractCookies()
                }
                return super.shouldInterceptRequest(view, request)
            }

            override fun onLoadResource(view: WebView?, url: String?) {
                super.onLoadResource(view, url)
                checkAndExtractCookies()
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                Log.d(TAG, "onPageFinished: $url")
                if (url?.contains("companion-api.battlefield.com/companion/sso") == true) {
                    reachedSsoCallback = true
                }
                checkAndExtractCookies()

                // Evaluate JS document.cookie as a fallback (strip JSON string quotes returned by evaluateJavascript)
                webView.evaluateJavascript("document.cookie") { rawJsCookie ->
                    if (!rawJsCookie.isNullOrEmpty() && rawJsCookie != "null") {
                        val cleaned = rawJsCookie
                            .trim()
                            .removeSurrounding("\"")
                            .replace("\\\"", "\"")
                        val cookieMap = parseCookieString(cleaned)
                        cookieMap["remid"]?.takeIf { it.isNotEmpty() }?.let { capturedRemid = it }
                        cookieMap["sid"]?.takeIf { it.isNotEmpty() }?.let { capturedSid = it }
                        maybeTriggerCompletion()
                    }
                }
            }
        }

        // 登录/重新登录前先彻底清理旧 WebView Cookie，避免 200ms 轮询瞬间抓到过期旧 Cookie 误关闭
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)
        cookieManager.removeAllCookies {
            cookieManager.flush()
            startPollingAndLoad()
        }
    }

    private fun startPollingAndLoad() {
        // 200ms 高频轮询协程：跨多 Domain 持续刷新最新 Cookie（确保重定向轮换后的最终值被捕获）
        lifecycleScope.launch {
            while (!isFinishing && !isDestroyed) {
                delay(200)
                readLatestCookiesFromManager()
                if (!countdownStarted) {
                    maybeTriggerCompletion()
                }
            }
        }

        Log.d(TAG, "Loading URL: $LOGIN_URL")
        webView.loadUrl(LOGIN_URL)
    }

    private fun checkAndExtractCookies() {
        readLatestCookiesFromManager()
        if (!countdownStarted) {
            maybeTriggerCompletion()
        }
    }

    private fun readLatestCookiesFromManager() {
        val cookieManager = CookieManager.getInstance()
        cookieManager.flush()

        val currentUrl = webView.url ?: LOGIN_URL
        val targetUrls = listOf(
            "https://accounts.ea.com",
            "https://accounts.ea.com/",
            "https://accounts.ea.com/connect/auth",
            "https://companion-api.battlefield.com",
            "https://companion-api.battlefield.com/",
            "https://companion-api.battlefield.com/companion/sso",
            "https://ea.com",
            "https://ea.com/",
            "https://battlefield.com",
            "https://battlefield.com/",
            "https://sparta-gw-bf1.battlelog.com",
            currentUrl
        )

        for (url in targetUrls) {
            val cookieStr = try {
                cookieManager.getCookie(url)
            } catch (e: Exception) {
                null
            } ?: continue

            if (cookieStr.isNotEmpty()) {
                val cookieMap = parseCookieString(cookieStr)
                cookieMap["remid"]?.takeIf { it.isNotEmpty() }?.let { newRemid ->
                    if (newRemid != capturedRemid) {
                        capturedRemid = newRemid
                        Log.d(TAG, "Captured/updated remid from [$url]")
                    }
                }
                cookieMap["sid"]?.takeIf { it.isNotEmpty() }?.let { newSid ->
                    if (newSid != capturedSid) {
                        capturedSid = newSid
                        Log.d(TAG, "Captured/updated sid from [$url]")
                    }
                }
            }
        }
    }

    private fun parseCookieString(cookieString: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        val pairs = cookieString.split(";")
        for (pair in pairs) {
            val parts = pair.trim().split("=", limit = 2)
            if (parts.size == 2) {
                val key = parts[0].trim().removeSurrounding("\"")
                val value = parts[1].trim().removeSurrounding("\"")
                if (key.isNotEmpty() && value.isNotEmpty() && !value.equals("deleted", ignoreCase = true)) {
                    map[key] = value
                    map[key.lowercase(Locale.US)] = value
                }
            }
        }
        return map
    }

    private fun maybeTriggerCompletion() {
        if (countdownStarted) return
        val hasBoth = !capturedRemid.isNullOrEmpty() && !capturedSid.isNullOrEmpty()
        // 兼容 PSN 等第三方联合登录：若已到达最终 SSO 回调页且至少拿到了 sid，也允许完成登录
        val hasSsoSid = reachedSsoCallback && !capturedSid.isNullOrEmpty()

        if (hasBoth || hasSsoSid) {
            countdownStarted = true
            runOnUiThread {
                statusBanner.visibility = View.VISIBLE
            }
            lifecycleScope.launch {
                // 等待重定向完全稳定并再读取一次最新 Cookie，确保保存的是轮换后的最终 remid / sid
                delay(1500)
                readLatestCookiesFromManager()
                val finalRemid = capturedRemid.orEmpty()
                val finalSid = capturedSid.orEmpty()
                if (finalRemid.isNotEmpty() || finalSid.isNotEmpty()) {
                    Log.d(TAG, "Saving final cookies (hasRemid=${finalRemid.isNotEmpty()}, hasSid=${finalSid.isNotEmpty()}) and closing Activity...")
                    SessionManager.saveSession(this@WebLoginActivity, finalRemid, finalSid)
                }
                finish()
            }
        }
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
