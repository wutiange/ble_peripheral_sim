package com.bleperipheral.sim

import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.bleperipheral.sim.webui.WebUiServer
import java.net.URI

/** Displays the loopback-hosted control UI inside the app. */
class WebUiActivity : ComponentActivity() {
    private var contentView: WebUiWebView? = null
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null

    private val fileChooserLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val callback = fileChooserCallback
        fileChooserCallback = null
        callback?.onReceiveValue(
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data),
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val targetUrl = intent.getStringExtra(EXTRA_URL)?.takeIf(::isAllowedWebUiUrl)
        if (targetUrl == null) {
            finish()
            return
        }

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.BLACK),
        )
        val content = WebUiWebView(this).apply {
            setDrawBehindSystemBars(
                intent.getBooleanExtra(EXTRA_DRAW_BEHIND_SYSTEM_BARS, false),
            )
        }
        configureWebChrome(content.webView)
        content.webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
                view: WebView?,
                request: WebResourceRequest?,
            ): Boolean {
                val target = request?.url?.toString() ?: return true
                return !isAllowedWebUiUrl(target)
            }
        }
        content.loadUrl(targetUrl)
        contentView = content
        setContentView(content)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val current = contentView
                    if (current?.canGoBack() == true) {
                        current.goBack()
                    } else {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            },
        )
    }

    override fun onResume() {
        super.onResume()
        contentView?.resume()
    }

    override fun onPause() {
        contentView?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        fileChooserCallback?.onReceiveValue(null)
        fileChooserCallback = null
        contentView?.release()
        contentView = null
        super.onDestroy()
    }

    private fun configureWebChrome(webView: WebView) {
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView?,
                filePathCallback: ValueCallback<Array<Uri>>,
                fileChooserParams: WebChromeClient.FileChooserParams,
            ): Boolean = runCatching {
                fileChooserCallback?.onReceiveValue(null)
                fileChooserCallback = filePathCallback
                fileChooserLauncher.launch(fileChooserParams.createIntent())
                true
            }.getOrElse {
                fileChooserCallback = null
                filePathCallback.onReceiveValue(null)
                false
            }
        }
    }

    companion object {
        const val EXTRA_URL = "web_ui_url"
        const val EXTRA_DRAW_BEHIND_SYSTEM_BARS = "draw_behind_system_bars"
    }
}

internal fun isAllowedWebUiUrl(raw: String): Boolean = runCatching { URI(raw) }
    .getOrNull()
    ?.let { uri ->
        uri.scheme == "http" &&
            uri.host == "127.0.0.1" &&
            uri.port == WebUiServer.PORT
    } == true
