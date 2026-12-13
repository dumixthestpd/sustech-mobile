package edu.sustech.mobile.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import edu.sustech.mobile.R
import edu.sustech.mobile.core.App
import edu.sustech.mobile.core.Credentials
import edu.sustech.mobile.core.runIo
import edu.sustech.mobile.sso.WebLogin
import edu.sustech.mobile.sso.WebService
import okhttp3.Cookie
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A user-driven CAS sign-in. No JS bridge, form inspection or native password fallback. */
class WebLoginActivity : AppCompatActivity() {
    private lateinit var titleText: TextView
    private lateinit var note: TextView
    private lateinit var action: Button
    private lateinit var cancel: Button
    private var browser: WebView? = null
    private val trial = WebLogin()
    private val services = WebService.values()
    private val accepted = linkedMapOf<WebService, List<Cookie>>()
    private var step = 0
    private var busy = false
    private var finished = false
    private var started = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        App.init(applicationContext)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContentView(R.layout.activity_web_login)
        titleText = findViewById(R.id.web_title)
        note = findViewById(R.id.web_note)
        action = findViewById(R.id.web_action)
        cancel = findViewById(R.id.web_cancel)
        cancel.setOnClickListener { finish() }
        action.setOnClickListener { begin() }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun begin() {
        action.visibility = View.GONE
        note.text = getString(R.string.empty_loading)
        started = true
        val web = findViewById<WebView>(R.id.web_cas)
        browser = web
        web.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = android.webkit.WebSettings.LOAD_NO_CACHE
        }
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (!request.isForMainFrame) return false
                if (busy || finished) return true
                val url = request.url.toString().toHttpUrlOrNull() ?: return true
                val service = services[step]
                if (WebService.official(url)) return false
                if (!request.isRedirect || request.method != "GET" || !service.accepts(url)) {
                    complete()
                    return true
                }
                busy = true
                web.visibility = View.GONE
                note.text = getString(R.string.web_checking, label(service))
                runIo(
                    block = { trial.verify(service, url) },
                    onOk = { cookies -> accepted[service] = cookies; advance() },
                    onErr = { advance() },
                )
                return true
            }

            override fun onPageFinished(view: WebView, url: String) {
                if (busy || finished || url.toHttpUrlOrNull()?.let(WebService::official) != true) return
                // A second login form could select a different account. Stop at the first SSO break.
                if (step > 0 && url == services[step].login.toString()) {
                    complete()
                    return
                }
                if (step == 0) {
                    note.text = "cas.sustech.edu.cn"
                    web.visibility = View.VISIBLE
                }
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame && !busy && !finished) complete()
            }
        }
        val manager = CookieManager.getInstance()
        manager.setAcceptThirdPartyCookies(web, false)
        manager.removeAllCookies {
            if (!isDestroyed && !isFinishing) {
                web.visibility = View.VISIBLE
                web.loadUrl(services.first().login.toString())
            }
        }
    }

    private fun label(service: WebService): String = when (service) {
        WebService.BB -> "Blackboard"
        WebService.TIS -> "TIS"
        WebService.CARD -> getString(R.string.service_ecard)
        WebService.WS -> getString(R.string.service_exchange)
    }

    private fun advance() {
        if (isFinishing || isDestroyed || finished) return
        step++
        busy = false
        if (step == services.size) return complete()
        note.text = getString(R.string.web_checking, label(services[step]))
        browser?.loadUrl(services[step].login.toString())
    }

    private fun releaseBrowser() {
        browser?.let {
            browser = null
            it.visibility = View.GONE
            it.stopLoading()
            it.webViewClient = WebViewClient()
            (it.parent as? android.view.ViewGroup)?.removeView(it)
            it.destroy()
        }
        if (started) {
            started = false
            CookieManager.getInstance().apply { removeAllCookies(null); flush() }
        }
    }

    private fun complete() {
        if (finished || isFinishing || isDestroyed) return
        finished = true
        browser?.visibility = View.GONE
        browser?.post { releaseBrowser() }
        titleText.text = getString(R.string.web_result, accepted.size, services.size)
        note.text = services.joinToString("\n") { service ->
            val result = if (service in accepted) R.string.web_ok else R.string.web_unknown
            getString(result, label(service))
        } + "\n\n" + getString(if (accepted.isEmpty()) R.string.web_failed else R.string.web_replace)
        action.visibility = View.VISIBLE
        if (accepted.isEmpty()) {
            action.setText(R.string.web_retry)
            action.setOnClickListener { recreate() }
            return
        }
        action.setText(R.string.web_use)
        action.setOnClickListener {
            action.isEnabled = false
            Credentials.useWebSession(accepted.values.flatten())
            startActivity(Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            finish()
        }
    }

    override fun onDestroy() {
        releaseBrowser()
        super.onDestroy()
    }
}
