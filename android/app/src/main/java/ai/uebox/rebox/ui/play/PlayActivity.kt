package ai.uebox.rebox.ui.play

import ai.uebox.rebox.R
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * 全屏玩一个试玩。只开 [Playtest.isPlaytestUrl] 认的地址，页面里点到别的网站交给外部浏览器。
 * 不给页面开任何 JS 接口；存档（IndexedDB）按网址留在 Rebox 里，下次打开还在。
 */
class PlayActivity : ComponentActivity() {
    private var web: WebView? = null
    private var backAt = 0L

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.dataString?.takeIf(Playtest::isPlaytestUrl) ?: return finish()
        val host = Uri.parse(url).host
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()

        // 有的手机系统 WebView 被停用或正在更新，这时只能交给浏览器
        val view = runCatching { WebView(this) }.getOrElse {
            openOutside(url)
            return finish()
        }
        web = view
        view.setBackgroundColor(Color.BLACK)
        with(view.settings) {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
        }
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                if (request.url.host == host) return false
                openOutside(request.url.toString())
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                // 这里已经是全屏，试玩页自带的「全屏」按钮多余；引擎起来前把它判成不能全屏，按钮就不出来
                view.evaluateJavascript(
                    "Object.defineProperty(document, 'fullscreenEnabled', { get: function () { return false }, configurable: true })",
                    null,
                )
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (!request.isForMainFrame) return
                Toast.makeText(this@PlayActivity, R.string.play_load_failed, Toast.LENGTH_LONG).show()
                finish()
            }

            // 游戏太大、内存不够时页面进程会被系统杀掉；不接住的话整个 Rebox 跟着退出
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                Toast.makeText(this@PlayActivity, R.string.play_crashed, Toast.LENGTH_LONG).show()
                web = null
                view.destroy()
                finish()
                return true
            }
        }
        setContentView(view)
        view.loadUrl(url)

        // 全屏游戏里侧滑很容易误触返回：按两次才退出
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val now = SystemClock.elapsedRealtime()
                if (now - backAt < 2000) {
                    finish()
                } else {
                    backAt = now
                    Toast.makeText(this@PlayActivity, R.string.play_back_again, Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    private fun openOutside(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, R.string.playtest_no_browser, Toast.LENGTH_LONG).show()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    // 切到后台就停：省电，也不在后台出声
    override fun onPause() {
        web?.onPause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        web?.onResume()
    }

    override fun onDestroy() {
        web?.destroy()
        web = null
        super.onDestroy()
    }
}
