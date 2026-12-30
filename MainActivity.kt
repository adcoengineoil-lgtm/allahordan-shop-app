package com.allahordan.shop

import android.Manifest
import android.annotation.SuppressLint
import android.app.DownloadManager
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.google.firebase.messaging.FirebaseMessaging

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var progressBar: ProgressBar
    private lateinit var errorView: View
    private lateinit var errorMessage: TextView
    private var loadFailed = false
    private var webViewGone = false
    private var fileCallback: ValueCallback<Array<Uri>>? = null
    private var pendingDownload: (() -> Unit)? = null

    private val storeUrl by lazy { getString(R.string.store_url).trim() }
    private val storeConfigured by lazy {
        storeUrl.startsWith("https://") && !storeUrl.contains("REPLACE")
    }

    private val filePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val data = result.data
        val clip = data?.clipData
        val uris: Array<Uri>? = when {
            result.resultCode != RESULT_OK || data == null -> null
            clip != null -> Array(clip.itemCount) { clip.getItemAt(it).uri }
            else -> data.data?.let { arrayOf(it) }
        }
        fileCallback?.onReceiveValue(uris)
        fileCallback = null
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) checkFullScreenPermission()
        else toast(R.string.notifications_denied)
    }

    private val storagePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) pendingDownload?.invoke() else toast(R.string.download_failed)
        pendingDownload = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        setSupportActionBar(findViewById<Toolbar>(R.id.toolbar))
        applyInsets()

        webView = findViewById(R.id.webView)
        progressBar = findViewById(R.id.progressBar)
        errorView = findViewById(R.id.errorView)
        errorMessage = findViewById(R.id.errorMessage)
        findViewById<Button>(R.id.retryButton).setOnClickListener { retry() }

        setUpWebView()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (webView.canGoBack()) {
                    errorView.visibility = View.GONE
                    webView.goBack()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                    isEnabled = true
                }
            }
        })

        if (!storeConfigured) {
            showError(getString(R.string.store_not_configured))
        } else {
            val requested = trustedUrl(intent)
            if (requested != null) webView.loadUrl(requested)
            else if (savedInstanceState == null || webView.restoreState(savedInstanceState) == null) {
                webView.loadUrl(storeUrl)
            }
        }

        CallAlerts.createChannels(this)
        setUpMessaging()
        if (savedInstanceState == null) requestAlertPermissions()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (storeConfigured) trustedUrl(intent)?.let { webView.loadUrl(it) }
    }

    override fun onStart() {
        super.onStart()
        isVisible = true
    }

    override fun onStop() {
        isVisible = false
        CookieManager.getInstance().flush()
        super.onStop()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (!webViewGone) webView.saveState(outState)
    }

    override fun onDestroy() {
        fileCallback?.onReceiveValue(null)
        fileCallback = null
        if (!webViewGone) destroyWebView()
        super.onDestroy()
    }

    private fun destroyWebView() {
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, MENU_REFRESH, 0, R.string.menu_refresh)
        menu.add(0, MENU_SETTINGS, 1, R.string.menu_alert_settings)
        menu.add(0, MENU_TOKEN, 2, R.string.menu_copy_token)
        if (BuildConfig.DEBUG) menu.add(0, MENU_TEST, 3, R.string.menu_test_alert)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            MENU_REFRESH -> retry()
            MENU_SETTINGS -> startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
            )
            MENU_TOKEN -> copyToken()
            MENU_TEST -> {
                // Ten seconds of delay so you can lock the phone first.
                toast(R.string.test_alert_scheduled)
                val app = applicationContext
                webView.postDelayed({
                    val call = CallData.create(
                        "test-${System.currentTimeMillis()}",
                        app.getString(R.string.test_alert_title),
                        app.getString(R.string.test_alert_body),
                        ""
                    )
                    CallAlerts.ring(app, call)
                    if (isVisible) {
                        app.startActivity(
                            call.putInto(Intent(app, CallActivity::class.java))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }, 10_000L)
            }
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    private fun applyInsets() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.mainRoot)) { view, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or
                    WindowInsetsCompat.Type.displayCutout() or
                    WindowInsetsCompat.Type.ime()
            )
            view.updatePadding(bars.left, bars.top, bars.right, bars.bottom)
            WindowInsetsCompat.CONSUMED
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setUpWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = true
            builtInZoomControls = true
            displayZoomControls = false
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)

        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val uri = request.url
                if (uri.scheme == "http" || uri.scheme == "https") return false
                openExternally(uri)
                return true
            }

            override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                loadFailed = false
                progressBar.visibility = View.VISIBLE
            }

            override fun onPageFinished(view: WebView, url: String?) {
                progressBar.visibility = View.GONE
                if (!loadFailed) errorView.visibility = View.GONE
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame) showError(getString(R.string.load_error))
            }

            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                if (request.isForMainFrame && response.statusCode >= 500) {
                    showError(getString(R.string.server_error, response.statusCode))
                }
            }

            // SSL errors keep the default behaviour: the load is cancelled.

            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                // The old WebView cannot be reused. Rebuild the screen with a new one.
                webViewGone = true
                destroyWebView()
                recreate()
                return true
            }
        }

        webView.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) {
                progressBar.progress = newProgress
                progressBar.visibility = if (newProgress < 100) View.VISIBLE else View.GONE
            }

            override fun onShowFileChooser(
                view: WebView,
                callback: ValueCallback<Array<Uri>>,
                params: WebChromeClient.FileChooserParams
            ): Boolean {
                fileCallback?.onReceiveValue(null)
                fileCallback = callback
                return try {
                    val intent = params.createIntent()
                    if (params.mode == WebChromeClient.FileChooserParams.MODE_OPEN_MULTIPLE) {
                        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                    filePicker.launch(intent)
                    true
                } catch (e: ActivityNotFoundException) {
                    fileCallback = null
                    toast(R.string.no_app_found)
                    false
                }
            }
        }

        webView.setDownloadListener { url, userAgent, contentDisposition, mimeType, _ ->
            val start = { download(url, userAgent, contentDisposition, mimeType) }
            val needsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) !=
                PackageManager.PERMISSION_GRANTED
            if (needsPermission) {
                pendingDownload = start
                storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                start()
            }
        }
    }

    private fun download(url: String, userAgent: String, contentDisposition: String?, mimeType: String?) {
        if (!URLUtil.isNetworkUrl(url)) {
            // blob: and data: links are generated inside the page and cannot be fetched here.
            toast(R.string.download_unsupported)
            return
        }
        try {
            val fileName = URLUtil.guessFileName(url, contentDisposition, mimeType)
            val request = DownloadManager.Request(Uri.parse(url))
                .setTitle(fileName)
                .setMimeType(mimeType)
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName)
                .addRequestHeader("User-Agent", userAgent)
            CookieManager.getInstance().getCookie(url)?.let { request.addRequestHeader("Cookie", it) }
            getSystemService(DownloadManager::class.java).enqueue(request)
            toast(R.string.download_started)
        } catch (e: Exception) {
            toast(R.string.download_failed)
        }
    }

    private fun openExternally(uri: Uri) {
        try {
            val intent = if (uri.scheme == "intent") {
                Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME).apply {
                    // Web content may only reach activities that accept browser links.
                    addCategory(Intent.CATEGORY_BROWSABLE)
                    component = null
                    selector = null
                }
            } else {
                Intent(Intent.ACTION_VIEW, uri)
            }
            startActivity(intent)
        } catch (e: Exception) {
            toast(R.string.no_app_found)
        }
    }

    /** A link from a push message is opened only if it is https on the store's own host. */
    private fun trustedUrl(intent: Intent?): String? {
        val value = intent?.getStringExtra(EXTRA_URL) ?: return null
        val uri = Uri.parse(value)
        return value.takeIf { uri.scheme == "https" && uri.host == Uri.parse(storeUrl).host }
    }

    private fun showError(message: String) {
        loadFailed = true
        progressBar.visibility = View.GONE
        errorMessage.text = message
        errorView.visibility = View.VISIBLE
    }

    private fun retry() {
        if (!storeConfigured) return
        errorView.visibility = View.GONE
        if (webView.url == null) webView.loadUrl(storeUrl) else webView.reload()
    }

    private fun setUpMessaging() {
        try {
            val messaging = FirebaseMessaging.getInstance()
            messaging.token.addOnSuccessListener { MyFirebaseMessagingService.saveToken(applicationContext, it) }
            val topic = getString(R.string.fcm_topic).trim()
            if (topic.isNotEmpty()) messaging.subscribeToTopic(topic)
        } catch (e: Exception) {
            toast(R.string.firebase_not_configured)
        }
    }

    private fun copyToken() {
        val token = MyFirebaseMessagingService.savedToken(this)
        if (token == null) {
            toast(R.string.firebase_not_configured)
            return
        }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("FCM token", token))
        toast(R.string.token_copied)
    }

    private fun requestAlertPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            checkFullScreenPermission()
        }
    }

    /** Android 14+ may require the user to allow full-screen alerts in Settings. */
    private fun checkFullScreenPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        if (getSystemService(NotificationManager::class.java).canUseFullScreenIntent()) return
        AlertDialog.Builder(this)
            .setTitle(R.string.full_screen_title)
            .setMessage(R.string.full_screen_message)
            .setNegativeButton(R.string.later, null)
            .setPositiveButton(R.string.open_settings) { _, _ ->
                try {
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                            Uri.fromParts("package", packageName, null)
                        )
                    )
                } catch (e: ActivityNotFoundException) {
                    toast(R.string.no_app_found)
                }
            }
            .show()
    }

    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()

    companion object {
        const val EXTRA_URL = "url"
        private const val MENU_REFRESH = 1
        private const val MENU_SETTINGS = 2
        private const val MENU_TOKEN = 3
        private const val MENU_TEST = 4

        /** True while the store screen is on screen. */
        var isVisible = false
            private set
    }
}
