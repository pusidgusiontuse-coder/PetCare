package ru.petcarehome.mobile

import android.Manifest
import android.app.Activity
import android.provider.Settings
import android.os.Handler
import android.os.Looper
import android.content.pm.PackageManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import java.net.URL
import java.util.concurrent.Executors
import javax.net.ssl.HttpsURLConnection

class MainActivity : Activity() {
    private lateinit var web: WebView
    private lateinit var progress: ProgressBar
    private lateinit var errorPanel: LinearLayout
    private val noticeHandler = Handler(Looper.getMainLooper())
    private var mainPageReady = false
    private val noticeTick = object : Runnable {
        override fun run() {
            if (mainPageReady) AndroidNotices.refreshRegistration(this@MainActivity)
            noticeHandler.postDelayed(this, 3_000)
        }
    }
    private var failedUrl: String? = null
    private var upload: ValueCallback<Array<Uri>>? = null
    private var download: Download? = null
    private val io = Executors.newSingleThreadExecutor()

    private data class Download(val url: String, val name: String, val type: String)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val frame = FrameLayout(this).apply {
            setBackgroundColor(Color.rgb(246, 243, 229))
        }
        web = WebView(this)
        frame.addView(web, FrameLayout.LayoutParams(-1, -1))
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            contentDescription = getString(R.string.loading)
            max = 100
        }
        frame.addView(progress, FrameLayout.LayoutParams(-1, dp(3), Gravity.TOP))
        errorPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(16), dp(24), dp(16))
            visibility = View.GONE
            addView(TextView(this@MainActivity).apply { setText(R.string.offline_title); textSize = 23f; gravity = Gravity.CENTER })
            addView(TextView(this@MainActivity).apply { setText(R.string.offline_detail); gravity = Gravity.CENTER })
            addView(Button(this@MainActivity).apply {
                setText(R.string.retry)
                setOnClickListener { web.loadUrl(failedUrl?.takeIf { isPetCare(Uri.parse(it)) } ?: HOME) }
            })
        }
        frame.addView(errorPanel, FrameLayout.LayoutParams(-1, -1))
        frame.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val safe = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            }
            insets
        }
        setContentView(frame)
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, ::back)
        }
        AndroidNotices.register(this)
        setupWebView()
        if (savedInstanceState == null || web.restoreState(savedInstanceState) == null) {
            web.loadUrl(if (intent.getBooleanExtra(AndroidNotices.INBOX_EXTRA, false)) INBOX else HOME)
        }
    }

    @Suppress("SetJavaScriptEnabled")
    private fun setupWebView() {
        web.settings.apply {
            val model = if (Build.MODEL.startsWith("sdk_") || Build.FINGERPRINT.startsWith("generic"))
                "Emulator" else Build.MODEL
            val safeModel = model.replace(Regex("[^a-zA-Z0-9 ._-]"), "").take(45).ifBlank { "Android device" }
            val version = Build.VERSION.RELEASE.replace(Regex("[^0-9.]"), "").ifBlank { Build.VERSION.SDK_INT.toString() }
            userAgentString = "PetCareAndroid/" + BuildConfig.VERSION_CODE + " (Android " + version + "; " + safeModel + ") " + userAgentString
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false)
        }
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, false)
        web.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (request.isForMainFrame && isPetCare(uri) && uri.path == "/android/notification-settings") {
                    if (request.hasGesture()) openNoticeSettings()
                    return true
                }
                if (isPetCare(uri)) return false
                if (request.isForMainFrame && (uri.scheme == "https" || request.hasGesture() &&
                    (uri.scheme == "mailto" || uri.scheme == "tel"))) {
                    openExternal(uri)
                }
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                failedUrl = null
                web.visibility = View.VISIBLE
                errorPanel.visibility = View.GONE
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) showError(request.url.toString())
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame && response.statusCode >= 400) showError(request.url.toString())
            }

            override fun onPageFinished(view: WebView, url: String?) {
                CookieManager.getInstance().flush()
                if (failedUrl == null && isPetCare(Uri.parse(url.orEmpty()))) {
                    mainPageReady = true
                    view.evaluateJavascript(HIDE_INSTALL, null)
                    askNoticePermissionOnce()
                }
            }
        }
        web.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, value: Int) {
                progress.progress = value
                progress.visibility = if (value < 100 && failedUrl == null) View.VISIBLE else View.GONE
            }

            override fun onShowFileChooser(view: WebView, callback: ValueCallback<Array<Uri>>, params: FileChooserParams): Boolean {
                if (!isPetCare(Uri.parse(view.url.orEmpty()))) return false
                upload?.onReceiveValue(null)
                upload = callback
                val accepted = params.acceptTypes.flatMap { it.split(",") }
                    .map(String::trim).filter { "/" in it }
                val choose = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = accepted.singleOrNull() ?: "*/*"
                    if (accepted.size > 1) putExtra(Intent.EXTRA_MIME_TYPES, accepted.toTypedArray())
                    putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                }
                try {
                    startActivityForResult(choose, PICK_FILE)
                } catch (_: ActivityNotFoundException) {
                    upload?.onReceiveValue(null)
                    upload = null
                    toast(R.string.file_picker_error)
                }
                return true
            }
        }
        web.setDownloadListener { url, _, disposition, mime, _ -> offerDownload(url, disposition, mime) }
    }

    private fun offerDownload(url: String, disposition: String?, mime: String?) {
        if (download != null || !isPetCare(Uri.parse(web.url.orEmpty()))) return
        if (!isPetCare(Uri.parse(url)) && !url.startsWith("data:")) {
            toast(R.string.download_browser)
            return
        }
        val name = URLUtil.guessFileName(url.takeUnless { it.startsWith("data:") } ?: "document", disposition, mime)
        val file = Download(url, name, mime?.takeIf { "/" in it } ?: "application/octet-stream")
        download = file
        try {
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = file.type
                putExtra(Intent.EXTRA_TITLE, file.name)
            }, SAVE_FILE)
        } catch (_: ActivityNotFoundException) {
            download = null
            toast(R.string.download_error)
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == PICK_FILE) {
            val uris = if (resultCode != RESULT_OK || data == null) null else {
                val clips = data.clipData
                val chosen = if (clips == null) listOfNotNull(data.data)
                    else List(clips.itemCount) { clips.getItemAt(it).uri }
                chosen.filter { it.scheme == "content" }.takeIf { it.isNotEmpty() }?.toTypedArray()
            }
            upload?.onReceiveValue(uris)
            upload = null
        } else if (requestCode == SAVE_FILE) {
            val file = download
            download = null
            if (resultCode == RESULT_OK && file != null) data?.data?.let { save(file, it) }
        }
    }

    private fun save(file: Download, destination: Uri) {
        val cookie = if (isPetCare(Uri.parse(file.url))) CookieManager.getInstance().getCookie(file.url) else null
        io.execute {
            val result = runCatching {
                if (file.url.startsWith("data:")) {
                    val parts = file.url.split(',', limit = 2)
                    require(parts.size == 2 && parts[0].endsWith(";base64") && parts[1].length <= MAX_FILE * 2)
                    contentResolver.openOutputStream(destination)!!.use { it.write(Base64.decode(parts[1], Base64.DEFAULT)) }
                } else {
                    val server = URL(file.url).openConnection() as HttpsURLConnection
                    try {
                        server.instanceFollowRedirects = false
                        server.connectTimeout = 15_000
                        server.readTimeout = 20_000
                        if (cookie != null) server.setRequestProperty("Cookie", cookie)
                        check(server.responseCode == 200)
                        server.inputStream.use { input ->
                            require(server.contentLengthLong <= MAX_FILE)
                            contentResolver.openOutputStream(destination)!!.use { output ->
                                val buffer = ByteArray(8192)
                                var total = 0L
                                while (true) {
                                    val size = input.read(buffer)
                                    if (size < 0) break
                                    total += size
                                    require(total <= MAX_FILE)
                                    output.write(buffer, 0, size)
                                }
                            }
                        }
                    } finally {
                        server.disconnect()
                    }
                }
            }
            runOnUiThread { toast(if (result.isSuccess) R.string.download_saved else R.string.download_error) }
        }
    }

    private fun openExternal(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            toast(R.string.no_handler)
        }
    }

    override fun onResume() {
        super.onResume()
        noticeHandler.post(noticeTick)
    }

    override fun onPause() {
        noticeHandler.removeCallbacks(noticeTick)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.getBooleanExtra(AndroidNotices.INBOX_EXTRA, false)) web.loadUrl(INBOX)
    }

    private fun askNoticePermissionOnce() {
        if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        val preferences = getSharedPreferences("petcare_android", MODE_PRIVATE)
        if (preferences.getBoolean("asked_notifications", false)) return
        preferences.edit().putBoolean("asked_notifications", true).apply()
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 9)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 9) AndroidNotices.refreshRegistration(this)
    }

    private fun openNoticeSettings() {
        startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
    }

    private fun showError(url: String) {
        failedUrl = url
        web.visibility = View.INVISIBLE
        progress.visibility = View.GONE
        errorPanel.visibility = View.VISIBLE
    }

    private fun back() {
        if (web.canGoBack()) web.goBack() else finish()
    }

    @Deprecated("Used on Android below API 33")
    override fun onBackPressed() = back()

    override fun onSaveInstanceState(outState: Bundle) {
        web.saveState(outState)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        upload?.onReceiveValue(null)
        io.shutdown()
        (web.parent as? FrameLayout)?.removeView(web)
        web.destroy()
        super.onDestroy()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    private fun isPetCare(uri: Uri) = uri.scheme == "https" && uri.host in HOSTS &&
        uri.userInfo == null && uri.port in setOf(-1, 443)

    private companion object {
        const val HOME = AndroidNotices.ORIGIN + "/"
        const val INBOX = HOME + "#/profile/notifications"
        const val HIDE_INSTALL = "(function(){if(!document.getElementById('native-android-shell')){" +
            "const s=document.createElement('style');s.id='native-android-shell';" +
            "s.textContent='#settings-app{display:none!important}';document.head.appendChild(s);}})();"
        const val PICK_FILE = 7
        const val SAVE_FILE = 8
        const val MAX_FILE = 100L * 1024 * 1024
        val HOSTS = setOf("petcarehome.ru", "www.petcarehome.ru")
    }
}
