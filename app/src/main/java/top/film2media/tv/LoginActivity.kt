package top.film2media.tv

import android.annotation.SuppressLint
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

class LoginActivity : AppCompatActivity() {

    private lateinit var sessionStore: SessionStore
    private lateinit var webView: WebView
    private lateinit var statusText: TextView

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        sessionStore = SessionStore(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0C0E13"))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(16, 8, 16, 8)
            setBackgroundColor(Color.parseColor("#141821"))
        }

        val fillBtn = Button(this).apply {
            text = "پر کردن یوزر/پس"
            setOnClickListener { fillCredentials() }
        }

        val captureBtn = Button(this).apply {
            text = "ذخیره سشن و بازگشت"
            setOnClickListener {
                val url = webView.url ?: sessionStore.loginUrl
                val cm = CookieManager.getInstance()
                val cookie = listOf(url, sessionStore.loginUrl, sessionStore.baseUrl, SessionStore.DEFAULT_BASE_URL)
                    .mapNotNull { cm.getCookie(it) }
                    .firstOrNull { it.isNotBlank() }
                    .orEmpty()

                if (cookie.isNotBlank()) {
                    sessionStore.sessionCookie = cookie
                    extractPrivateDomainFromWebView {
                        Toast.makeText(this@LoginActivity, "سشن با موفقیت ذخیره شد", Toast.LENGTH_SHORT).show()
                        finish()
                    }
                } else {
                    statusText.text = "هنوز کوکی سشنی پیدا نشد."
                }
            }
        }

        val reloadBtn = Button(this).apply {
            text = "بارگذاری مجدد"
            setOnClickListener { webView.reload() }
        }

        val backBtn = Button(this).apply {
            text = "بازگشت"
            setOnClickListener { finish() }
        }

        statusText = TextView(this).apply {
            text = if (sessionStore.hasSession()) "سشن فعال ✓" else "آماده ورود"
            setTextColor(if (sessionStore.hasSession()) Color.parseColor("#4ADE80") else Color.parseColor("#FACC15"))
            setPadding(16, 0, 16, 0)
            textSize = 12f
            maxLines = 1
        }

        topBar.addView(fillBtn)
        topBar.addView(captureBtn)
        topBar.addView(reloadBtn)
        topBar.addView(backBtn)
        topBar.addView(statusText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        webView = WebView(this).apply {
            setBackgroundColor(Color.parseColor("#0C0E13"))
            isFocusable = true
            isFocusableInTouchMode = true
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.databaseEnabled = true
            settings.javaScriptCanOpenWindowsAutomatically = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.userAgentString = SessionStore.DESKTOP_UA
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    statusText.text = url ?: ""
                    view?.requestFocus()
                    view?.postDelayed({ fillCredentials() }, 600)
                    checkAndSaveLoggedInCookie(url)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?
                ) {
                    if (request?.isForMainFrame == true) {
                        statusText.text = "خطا: ${error?.description ?: error?.errorCode}"
                    }
                }
            }
        }

        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        root.addView(topBar, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        root.addView(webView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        setContentView(root)

        webView.loadUrl(sessionStore.loginUrl)
    }

    private fun checkAndSaveLoggedInCookie(url: String?) {
        val cm = CookieManager.getInstance()
        val cookie = listOfNotNull(url, sessionStore.loginUrl, sessionStore.baseUrl, SessionStore.DEFAULT_BASE_URL)
            .mapNotNull { cm.getCookie(it) }
            .firstOrNull { it.contains("wordpress_logged_in_") }
            .orEmpty()
        if (cookie.isNotBlank()) {
            sessionStore.sessionCookie = cookie
            extractPrivateDomainFromWebView()
            statusText.text = "سشن فعال ذخیره شد ✓"
            statusText.setTextColor(Color.parseColor("#4ADE80"))
        }
    }

    private fun extractPrivateDomainFromWebView(onDone: (() -> Unit)? = null) {
        val js = """
            (function() {
              var el = document.querySelector('.private-domain-box a.domain-badge, a.domain-badge');
              return el && el.href ? el.href : '';
            })();
        """.trimIndent()
        webView.evaluateJavascript(js) { raw ->
            val domain = raw?.trim()?.trim('"')?.trimEnd('/').orEmpty()
            if (domain.startsWith("http://") || domain.startsWith("https://")) {
                sessionStore.baseUrl = domain
                if (sessionStore.loginUrl.isBlank() || sessionStore.loginUrl == SessionStore.DEFAULT_LOGIN_URL) {
                    sessionStore.loginUrl = "$domain/profile/"
                }
                statusText.text = "دامنه اختصاصی ذخیره شد: $domain"
            }
            onDone?.invoke()
        }
    }

    private fun fillCredentials() {
        val userEsc = sessionStore.username.replace("\\", "\\\\").replace("'", "\\'")
        val passEsc = sessionStore.password.replace("\\", "\\\\").replace("'", "\\'")
        val js = """
            (function() {
              var inputs = document.querySelectorAll('input');
              var u = null, p = null;
              for (var i = 0; i < inputs.length; i++) {
                var inp = inputs[i];
                var n = (inp.name + ' ' + inp.id + ' ' + inp.placeholder).toLowerCase();
                if (inp.type === 'password') { p = inp; }
                else if (!u && (inp.type === 'email' || (inp.type === 'text' && n.indexOf('captcha') === -1 && n.indexOf('code') === -1))) {
                  u = inp;
                }
              }
              if (u && !u.value) {
                u.value = '$userEsc';
                u.dispatchEvent(new Event('input', {bubbles: true}));
                u.dispatchEvent(new Event('change', {bubbles: true}));
              }
              if (p && !p.value) {
                p.value = '$passEsc';
                p.dispatchEvent(new Event('input', {bubbles: true}));
                p.dispatchEvent(new Event('change', {bubbles: true}));
              }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js, null)
        webView.requestFocus()
    }
}
