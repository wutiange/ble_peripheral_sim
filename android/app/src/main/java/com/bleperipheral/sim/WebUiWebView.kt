package com.bleperipheral.sim

import android.annotation.SuppressLint
import android.content.Context
import android.util.AttributeSet
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * WebView wrapper that keeps page content clear of system bars by default.
 * Pass [drawBehindSystemBars] only when the page explicitly handles safe areas.
 */
class WebUiWebView(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {
    val webView = WebView(context)
    private var drawBehindSystemBars = false

    init {
        setBackgroundColor(context.getColor(R.color.brand_background))
        webView.apply {
            layoutParams = LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            setBackgroundColor(context.getColor(R.color.brand_background))
            configureSettings()
        }
        addView(webView)
        ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
            if (drawBehindSystemBars) {
                view.setPadding(0, 0, 0, 0)
                insets
            } else {
                val safeArea = insets.getInsets(
                    WindowInsetsCompat.Type.systemBars() or
                        WindowInsetsCompat.Type.displayCutout() or
                        WindowInsetsCompat.Type.ime(),
                )
                view.setPadding(
                    safeArea.left,
                    safeArea.top,
                    safeArea.right,
                    safeArea.bottom,
                )
                WindowInsetsCompat.CONSUMED
            }
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        ViewCompat.requestApplyInsets(this)
    }

    fun loadUrl(url: String) {
        webView.loadUrl(url)
    }

    /** Opts this page into drawing behind system bars when it handles safe areas itself. */
    fun setDrawBehindSystemBars(enabled: Boolean) {
        if (drawBehindSystemBars == enabled) return
        drawBehindSystemBars = enabled
        ViewCompat.requestApplyInsets(this)
    }

    fun canGoBack(): Boolean = webView.canGoBack()

    fun goBack() {
        webView.goBack()
    }

    fun resume() {
        webView.onResume()
    }

    fun pause() {
        webView.onPause()
    }

    fun release() {
        webView.stopLoading()
        webView.destroy()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun WebView.configureSettings() {
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            setSupportZoom(false)
            builtInZoomControls = false
            displayZoomControls = false
            allowFileAccess = false
            allowContentAccess = false
            mediaPlaybackRequiresUserGesture = false
        }
    }
}
