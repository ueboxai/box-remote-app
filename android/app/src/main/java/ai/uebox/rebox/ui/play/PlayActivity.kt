package ai.uebox.rebox.ui.play

import ai.uebox.rebox.R
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature

/**
 * 全屏玩一个试玩。只开 [Playtest.isPlaytestUrl] 认的地址，页面里点到别的网站交给外部浏览器。
 * 不给页面开任何 JS 接口；存档（IndexedDB）按网址留在 Rebox 里，下次打开还在。
 */
class PlayActivity : ComponentActivity() {
    private var web: WebView? = null
    private var backAt = 0L
    /** 页面要一个文件（`<input type=file>`）时等着选完的回调 */
    private var picking: ValueCallback<Array<Uri>>? = null
    private val pickFile = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        picking?.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data))
        picking = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.dataString?.takeIf(Playtest::isPlaytestUrl) ?: return finish()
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
        // 页面一开始就装上，赶在游戏读全屏能力、建声音之前
        val atStart = WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)
        if (atStart) WebViewCompat.addDocumentStartJavaScript(view, PAGE_SCRIPT, Playtest.origins)
        view.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                // 页面里嵌的框和跳转都留在这里；整页换到试玩以外的网站才交给浏览器
                if (!request.isForMainFrame || Playtest.isPlaytestUrl(request.url.toString())) return false
                openOutside(request.url.toString())
                return true
            }

            override fun onPageFinished(view: WebView, url: String?) {
                if (!atStart) view.evaluateJavascript(PAGE_SCRIPT, null)
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) quit(R.string.play_load_failed)
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (!request.isForMainFrame) return
                quit(if (response.statusCode == 404 || response.statusCode == 410) R.string.play_gone else R.string.play_load_failed)
            }

            // 页面进程没了（内存不够被系统杀掉，或自己崩了）；不接住的话整个 Rebox 跟着退出
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                web = null
                (view.parent as? ViewGroup)?.removeView(view)
                view.destroy()
                quit(if (detail.didCrash()) R.string.play_crashed else R.string.play_killed)
                return true
            }
        }
        // 默认的 WebChromeClient 会弹 alert/confirm/prompt；不设的话这些都被吞掉
        view.webChromeClient = object : WebChromeClient() {
            override fun onShowFileChooser(
                webView: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: FileChooserParams,
            ): Boolean {
                picking?.onReceiveValue(null)
                picking = callback
                return try {
                    pickFile.launch(params.createIntent())
                    true
                } catch (_: ActivityNotFoundException) {
                    picking = null
                    false
                }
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

    // singleTop：连点两下或从对话里再点一个试玩，都在这一个窗口里换，不叠两个游戏
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val url = intent.dataString?.takeIf(Playtest::isPlaytestUrl) ?: return
        if (url == this.intent.dataString) return
        setIntent(intent)
        web?.loadUrl(url)
    }

    private fun quit(message: Int) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        finish()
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

    // 切到后台就停：WebView.onPause 不停脚本计时器，也不停 Web Audio，得自己停
    override fun onPause() {
        web?.run {
            evaluateJavascript("window.__reboxAudio && window.__reboxAudio.pause()", null)
            onPause()
            pauseTimers()
        }
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        web?.run {
            resumeTimers()
            onResume()
            evaluateJavascript("window.__reboxAudio && window.__reboxAudio.resume()", null)
        }
    }

    override fun onDestroy() {
        picking?.onReceiveValue(null)
        picking = null
        web?.destroy()
        web = null
        super.onDestroy()
    }

    private companion object {
        /**
         * - 这里已经是全屏，试玩页自带的「全屏」按钮多余：把全屏能力判成没有，按钮就不出来
         * - 记下页面建的每个 AudioContext，切到后台时挂起、回来再接着放
         */
        const val PAGE_SCRIPT = """
(function () {
  Object.defineProperty(document, 'fullscreenEnabled', { get: function () { return false }, configurable: true });
  var Base = window.AudioContext;
  if (!Base || window.__reboxAudio) return;
  var all = [];
  window.__reboxAudio = {
    pause: function () { all.forEach(function (c) { if (c.state === 'running') { c.__reboxPaused = true; c.suspend(); } }); },
    resume: function () { all.forEach(function (c) { if (c.__reboxPaused) { c.__reboxPaused = false; c.resume(); } }); }
  };
  var Tracked = class extends Base { constructor(options) { super(options); all.push(this); } };
  window.AudioContext = Tracked;
  if (window.webkitAudioContext) window.webkitAudioContext = Tracked;
})();
"""
    }
}
