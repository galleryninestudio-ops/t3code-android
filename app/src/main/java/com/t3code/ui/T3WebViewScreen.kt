package com.t3code.ui

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.t3code.BuildConfig
import com.t3code.diagnostics.LogStore
import com.t3code.supervisor.ServerStatus
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayInputStream
import java.util.concurrent.TimeUnit

/**
 * Hosts `t3code`'s `apps/web` inside an Android WebView with same-origin overlay injection,
 * `CookieManager` cookie forwarding, main-looper origin-cached `@JavascriptInterface`, and
 * `WebView.destroy()` lifecycle recovery.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun T3WebViewScreen(
    serverUrl: String,
    serverPort: Int,
    logStore: LogStore,
    onOpenExternalUrl: (String) -> Unit,
    onFileChooser: (ValueCallback<Array<Uri>>) -> Unit,
    onImportFolderRequest: () -> Unit,
    onExportWorkspaceRequest: (String) -> Unit,
    serverStatus: ServerStatus = ServerStatus.Starting,
    recentLogs: List<String> = emptyList(),
    onRetryStart: () -> Unit = {},
    onOpenDiagnostics: () -> Unit = {},
) {
    val context = LocalContext.current
    var recreateGeneration by remember { mutableIntStateOf(0) }
    val httpClient = remember {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    val webViewRef = remember(recreateGeneration) { arrayOfNulls<WebView>(1) }

    DisposableEffect(recreateGeneration) {
        onDispose {
            webViewRef[0]?.let { wv ->
                wv.stopLoading()
                wv.destroy()
            }
            webViewRef[0] = null
        }
    }

    if (serverUrl.isBlank()) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = T3Colors.Background,
            contentColor = T3Colors.Foreground,
        ) {
            Box(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    T3LogoMark(size = 56.dp)
                    if (serverStatus is ServerStatus.Failed) {
                        Text(
                            text = "T3 Code Server Failed to Start",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = T3Colors.Foreground,
                        )
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            color = T3Colors.DangerSurface,
                            border = BorderStroke(1.dp, T3Colors.DangerBorder),
                        ) {
                            Text(
                                text = serverStatus.error,
                                fontSize = 12.sp,
                                fontFamily = FontFamily.Monospace,
                                color = T3Colors.DangerText,
                                modifier = Modifier.padding(14.dp),
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = onRetryStart,
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = T3Colors.ProminentAction,
                                    contentColor = T3Colors.ProminentActionForeground,
                                ),
                            ) {
                                Text("Retry Start", fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = onOpenDiagnostics,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, T3Colors.BorderCard),
                            ) {
                                Text("Open Logs", color = T3Colors.Foreground)
                            }
                        }
                    } else {
                        Text(
                            text = "Starting T3 Code Engine",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = T3Colors.Foreground,
                        )
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                            color = T3Colors.Primary,
                        )
                        val latest = recentLogs.lastOrNull()
                        if (!latest.isNullOrBlank()) {
                            Text(
                                text = latest,
                                fontSize = 11.sp,
                                fontFamily = FontFamily.Monospace,
                                color = T3Colors.ForegroundMuted,
                            )
                        }
                    }
                }
            }
        }
        return
    }

    val expectedOrigin = "http://127.0.0.1:$serverPort"
    val bridge = remember(expectedOrigin) {
        T3AndroidBridge(
            context = context,
            expectedOrigin = expectedOrigin,
            onImportFolder = onImportFolderRequest,
            onExportWorkspace = onExportWorkspaceRequest,
            onOpenExternalUrl = onOpenExternalUrl,
        )
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = { ctx ->
            WebView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                )
                setBackgroundColor(android.graphics.Color.BLACK)
                clearCacheIfVersionChanged(ctx, this)
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    databaseEnabled = true
                    useWideViewPort = true
                    loadWithOverviewMode = true
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                }
                addJavascriptInterface(bridge, "t3AndroidBridge")
                webChromeClient = object : WebChromeClient() {
                    override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                        if (msg.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                            logStore.append("webview", "JS error (${msg.lineNumber()}): ${msg.message()}")
                        }
                        return super.onConsoleMessage(msg)
                    }

                    override fun onShowFileChooser(
                        webView: WebView?,
                        filePathCallback: ValueCallback<Array<Uri>>?,
                        fileChooserParams: FileChooserParams?,
                    ): Boolean {
                        if (filePathCallback == null) return false
                        onFileChooser(filePathCallback)
                        return true
                    }
                }
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        bridge.updateCommittedOrigin(url)
                        super.onPageStarted(view, url, favicon)
                    }

                    override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                        bridge.updateCommittedOrigin(url)
                        super.doUpdateVisitedHistory(view, url, isReload)
                    }

                    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                        val target = request?.url?.toString() ?: return false
                        if (isAllowedLocalOrigin(target, serverPort)) return false
                        onOpenExternalUrl(target)
                        return true
                    }

                    override fun shouldInterceptRequest(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): WebResourceResponse? {
                        val url = request?.url?.toString() ?: return null
                        if (!isAllowedLocalOrigin(url, serverPort)) return null

                        val path = request.url.path.orEmpty()
                        if (path == "/__t3_android/mobile.css") {
                            return serveAsset(ctx, "overlay/web-mobile/mobile.css", "text/css")
                        }
                        if (path == "/__t3_android/android_bridge.js") {
                            return serveAsset(ctx, "overlay/web-mobile/android_bridge.js", "application/javascript")
                        }
                        if (request.isForMainFrame && (path == "/" || path == "/index.html")) {
                            return fetchAndInjectIndexHtml(url, httpClient)
                        }
                        return null
                    }

                    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                        logStore.append("webview", "Renderer terminated (didCrash=${detail?.didCrash()}); recreating WebView")
                        Handler(Looper.getMainLooper()).post { recreateGeneration++ }
                        return true
                    }
                }
                loadUrl(serverUrl)
                webViewRef[0] = this
            }
        },
        update = { wv ->
            if (wv.url == null) wv.loadUrl(serverUrl)
        },
    )
}

class T3AndroidBridge(
    private val context: Context,
    private val expectedOrigin: String,
    private val onImportFolder: () -> Unit,
    private val onExportWorkspace: (String) -> Unit,
    private val onOpenExternalUrl: (String) -> Unit,
) {
    @Volatile
    private var committedOrigin: String = ""

    fun updateCommittedOrigin(url: String?) {
        val parsed = url?.let { runCatching { java.net.URI(it) }.getOrNull() }
        committedOrigin = if (parsed != null && parsed.scheme != null && parsed.host != null) {
            val portPart = if (parsed.port != -1) ":${parsed.port}" else ""
            "${parsed.scheme}://${parsed.host}$portPart"
        } else {
            ""
        }
    }

    internal fun isAuthorizedOrigin(): Boolean = committedOrigin == expectedOrigin

    @JavascriptInterface
    fun copyText(text: String) {
        if (!isAuthorizedOrigin()) return
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("t3code", text))
    }

    @JavascriptInterface
    fun importWorkspaceFolder() {
        if (!isAuthorizedOrigin()) return
        Handler(Looper.getMainLooper()).post { onImportFolder() }
    }

    @JavascriptInterface
    fun exportWorkspace(projectName: String) {
        if (!isAuthorizedOrigin()) return
        Handler(Looper.getMainLooper()).post { onExportWorkspace(projectName) }
    }

    @JavascriptInterface
    fun openExternalUrl(url: String) {
        if (!isAuthorizedOrigin()) return
        Handler(Looper.getMainLooper()).post { onOpenExternalUrl(url) }
    }
}

internal fun isAllowedLocalOrigin(url: String, serverPort: Int): Boolean {
    val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return false
    return uri.scheme == "http" && uri.host == "127.0.0.1" && uri.port == serverPort
}

private fun clearCacheIfVersionChanged(context: Context, webView: WebView) {
    val prefs = context.getSharedPreferences("t3code_webview_prefs", Context.MODE_PRIVATE)
    val last = prefs.getInt("last_version_code", -1)
    if (last != BuildConfig.VERSION_CODE) {
        webView.clearCache(true)
        prefs.edit().putInt("last_version_code", BuildConfig.VERSION_CODE).apply()
    }
}

private fun serveAsset(context: Context, assetPath: String, mimeType: String): WebResourceResponse? {
    val bytes = runCatching { context.assets.open(assetPath).use { it.readBytes() } }.getOrNull() ?: return null
    val headers = mapOf("Cache-Control" to "no-store", "Content-Length" to bytes.size.toString())
    return WebResourceResponse(mimeType, "utf-8", 200, "OK", headers, ByteArrayInputStream(bytes))
}

internal fun injectMobileOverlayIntoHtml(html: String): String {
    val injection = """
        <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no, viewport-fit=cover" />
        <link rel="stylesheet" href="/__t3_android/mobile.css" />
        <script src="/__t3_android/android_bridge.js" defer></script>
    """.trimIndent()
    return if (html.contains("</head>", ignoreCase = true)) {
        html.replaceFirst(Regex("</head>", RegexOption.IGNORE_CASE), "$injection\n</head>")
    } else {
        "$injection\n$html"
    }
}

private fun fetchAndInjectIndexHtml(url: String, httpClient: OkHttpClient): WebResourceResponse? {
    val cookie = CookieManager.getInstance().getCookie(url)
    val req = Request.Builder().url(url).apply {
        if (!cookie.isNullOrBlank()) header("Cookie", cookie)
    }.build()
    return runCatching {
        httpClient.newCall(req).execute().use { resp ->
            val rawHtml = resp.body?.string() ?: return null
            val injected = injectMobileOverlayIntoHtml(rawHtml).toByteArray(Charsets.UTF_8)
            val headers = linkedMapOf<String, String>()
            for ((k, v) in resp.headers) {
                if (k.equals("content-length", true) || k.equals("content-security-policy", true)) continue
                headers[k] = v
            }
            headers["Content-Length"] = injected.size.toString()
            WebResourceResponse("text/html", "utf-8", resp.code, resp.message.ifEmpty { "OK" }, headers, ByteArrayInputStream(injected))
        }
    }.getOrNull()
}
