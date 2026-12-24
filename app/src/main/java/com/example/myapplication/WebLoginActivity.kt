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

    private var capturedRemid: String? = null
    private var capturedSid: String? = null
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

        // Configure CookieManager
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptCookie(true)
        cookieManager.setAcceptThirdPartyCookies(webView, true)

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
                checkAndExtractCookies()
            }

            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?
            ): Boolean {
                val url = request?.url?.toString()
                Log.d(TAG, "shouldOverrideUrlLoading: $url")
                checkAndExtractCookies()
                return false
            }

            override fun shouldInterceptRequest(
                view: WebView?,
                request: WebResourceRequest?
            ): WebResourceResponse? {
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
                checkAndExtractCookies()

                // Evaluate JS document.cookie as a fallback
                webView.evaluateJavascript("document.cookie") { jsCookie ->
                    if (!jsCookie.isNullOrEmpty() && jsCookie != "null") {
                        val cookieMap = parseCookieString(jsCookie)
                        if (capturedRemid == null && cookieMap.containsKey("remid")) {
                            capturedRemid = cookieMap["remid"]
                        }
                        if (capturedSid == null && cookieMap.containsKey("sid")) {
                            capturedSid = cookieMap["sid"]
                        }
                        if (capturedRemid != null && capturedSid != null) {
                            checkCompletion()
                        }
                    }
                }
            }
        }

        // 200ms 高频极速轮询协程：跨多 Domain 检查 CookieManager
        lifecycleScope.launch {
            while (!countdownStarted) {
                delay(200)
                checkAndExtractCookies()
            }
        }

        Log.d(TAG, "Loading URL: $LOGIN_URL")
        webView.loadUrl(LOGIN_URL)
    }

    private fun checkAndExtractCookies() {
        if (countdownStarted) return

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
                if (capturedRemid == null && cookieMap.containsKey("remid")) {
                    capturedRemid = cookieMap["remid"]
                    Log.d(TAG, "Successfully captured remid from [$url]: $capturedRemid")
                }
                if (capturedSid == null && cookieMap.containsKey("sid")) {
                    capturedSid = cookieMap["sid"]
                    Log.d(TAG, "Successfully captured sid from [$url]: $capturedSid")
                }
            }
        }

        if (capturedRemid != null && capturedSid != null) {
            checkCompletion()
        }
    }

    private fun parseCookieString(cookieString: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        val pairs = cookieString.split(";")
        for (pair in pairs) {
            val parts = pair.trim().split("=", limit = 2)
            if (parts.size == 2) {
                val key = parts[0].trim()
                val value = parts[1].trim()
                map[key] = value
                map[key.lowercase(Locale.US)] = value
            }
        }
        return map
    }

    private fun checkCompletion() {
        if (capturedRemid != null && capturedSid != null && !countdownStarted) {
            countdownStarted = true
            Log.d(TAG, "Both remid and sid captured! Saving session and closing Activity...")
            SessionManager.saveSession(this, capturedRemid!!, capturedSid!!)
            runOnUiThread {
                statusBanner.visibility = View.VISIBLE
            }
            lifecycleScope.launch {
                delay(1500)
                finish()
            }
        }
    }

    override fun onDestroy() {
        webView.destroy()
        super.onDestroy()
    }
}
