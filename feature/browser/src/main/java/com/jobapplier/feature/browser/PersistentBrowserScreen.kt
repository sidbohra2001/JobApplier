package com.jobapplier.feature.browser

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Message
import android.util.Log
import android.view.KeyEvent
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Smartphone
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.gson.JsonParser

private data class BrowserShortcut(val label: String, val url: String)

private val DEFAULT_SHORTCUTS = listOf(
    BrowserShortcut("LinkedIn Jobs", "https://www.linkedin.com/jobs/"),
    BrowserShortcut("LinkedIn Feed", "https://www.linkedin.com/feed/"),
    BrowserShortcut("Naukri", "https://www.naukri.com/")
)

/**
 * Persistent in-app WebView profile for LinkedIn, Naukri, and company ATS pages.
 * Keeps login cookies across sessions inside private app storage, blocks native app deep links
 * (linkedin://, naukri://, intent://), and ONLY extracts visible text when the user explicitly
 * taps "Score This Page". Zero background auto-scrolling or scraping.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun PersistentBrowserScreen(
    pendingUrl: String?,
    onPendingUrlConsumed: () -> Unit,
    profileJson: String,
    isScoring: Boolean,
    onScoreCapturedPage: (url: String, title: String, pageText: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember { mutableStateOf(pendingUrl?.takeIf { it.isNotBlank() } ?: DEFAULT_SHORTCUTS.first().url) }
    var progress by remember { mutableIntStateOf(0) }
    var desktopMode by remember { mutableStateOf(false) }
    var defaultUa by remember { mutableStateOf<String?>(null) }
    var desktopUa by remember { mutableStateOf<String?>(null) }
    var httpErrorBanner by remember { mutableStateOf<String?>(null) }

    fun applyMode(wv: WebView, isDesktop: Boolean) {
        val baseUa = defaultUa ?: wv.settings.userAgentString
        // Keep the genuine WebView UA on mobile so User-Agent matches Sec-CH-UA Client Hints (avoids LinkedIn checkpoint rejection).
        wv.settings.userAgentString = if (isDesktop) (desktopUa ?: baseUa) else baseUa
        wv.settings.useWideViewPort = true
        wv.settings.loadWithOverviewMode = isDesktop
    }

    val copyChips = remember(profileJson) { extractProfileCopyChips(profileJson) }
    val currentHost = remember(currentUrl) {
        runCatching { Uri.parse(currentUrl).host }.getOrNull().orEmpty().ifBlank { "Browser" }
    }

    // Navigate if user clicked "Open & Apply" from Feed
    if (!pendingUrl.isNullOrBlank()) {
        val target = pendingUrl
        webViewRef?.let { wv ->
            if (wv.url != target) {
                currentUrl = target
                wv.loadUrl(target)
            }
            onPendingUrlConsumed()
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        // Top header bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = currentHost,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Persistent login • Stays in-app",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            IconButton(
                onClick = {
                    val next = !desktopMode
                    desktopMode = next
                    httpErrorBanner = null
                    webViewRef?.let { wv ->
                        applyMode(wv, next)
                        wv.reload()
                    }
                },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(
                    imageVector = if (desktopMode) Icons.Rounded.Smartphone else Icons.Rounded.DesktopWindows,
                    contentDescription = if (desktopMode) "Switch to mobile view" else "Switch to desktop view"
                )
            }
            IconButton(onClick = {
                httpErrorBanner = null
                webViewRef?.reload()
            }, modifier = Modifier.size(36.dp)) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Reload page")
            }
            Button(
                onClick = {
                    val wv = webViewRef ?: return@Button
                    // Explicit user-triggered capture of ONLY the currently visible page text.
                    val js = "(function(){return JSON.stringify({url:location.href,title:document.title||'',text:(document.body&&document.body.innerText||'').slice(0,10000)});})();"
                    wv.evaluateJavascript(js) { rawResult ->
                        runCatching {
                            val decoded = JsonParser.parseString(rawResult).asString
                            val obj = JsonParser.parseString(decoded).asJsonObject
                            val url = obj.get("url")?.asString.orEmpty().ifBlank { currentUrl }
                            val title = obj.get("title")?.asString.orEmpty()
                            val text = obj.get("text")?.asString.orEmpty()
                            if (text.isBlank()) {
                                Toast.makeText(context, "No readable text found on this page.", Toast.LENGTH_SHORT).show()
                            } else {
                                onScoreCapturedPage(url, title, text)
                            }
                        }.onFailure {
                            Toast.makeText(context, "Could not read page text.", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                enabled = !isScoring,
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
            ) {
                if (isScoring) {
                    CircularProgressIndicator(strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(14.dp))
                } else {
                    Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(15.dp))
                }
                Spacer(Modifier.width(5.dp))
                Text("Score Page", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            }
        }

        // Quick-link chips (LinkedIn Jobs / Feed / Naukri)
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerLow)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(DEFAULT_SHORTCUTS) { sc ->
                val active = currentUrl.startsWith(sc.url, ignoreCase = true)
                OutlinedButton(
                    onClick = {
                        currentUrl = sc.url
                        webViewRef?.loadUrl(sc.url)
                    },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    border = BorderStroke(
                        1.dp,
                        if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (active) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f)
                        else MaterialTheme.colorScheme.surfaceContainerHigh
                    )
                ) {
                    Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(sc.label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        if (progress in 1..99) {
            LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
        } else {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }

        httpErrorBanner?.let { msg ->
            Surface(
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer,
                shape = RoundedCornerShape(0.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TextButton(
                            onClick = {
                                httpErrorBanner = null
                                webViewRef?.loadUrl("https://www.linkedin.com/login")
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("Retry Login", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                        TextButton(
                            onClick = {
                                httpErrorBanner = null
                                webViewRef?.loadUrl("https://www.linkedin.com/feed/")
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("Try Feed", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                        TextButton(
                            onClick = {
                                runCatching {
                                    context.startActivity(
                                        Intent(Intent.ACTION_VIEW, Uri.parse("https://www.linkedin.com/login"))
                                            .setPackage("com.android.chrome")
                                    )
                                }.onFailure {
                                    runCatching {
                                        context.startActivity(
                                            Intent.createChooser(
                                                Intent(Intent.ACTION_VIEW, Uri.parse(currentUrl)),
                                                "Open in browser"
                                            )
                                        )
                                    }
                                }
                            },
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(13.dp))
                            Spacer(Modifier.width(3.dp))
                            Text("Open Chrome", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { ctx ->
                    WebView(ctx).apply {
                        webViewRef = this
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT
                        )
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.cacheMode = WebSettings.LOAD_DEFAULT
                        settings.builtInZoomControls = true
                        settings.displayZoomControls = false
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        settings.setSupportMultipleWindows(true)
                        // Preserve genuine WebView UA for mobile mode so Sec-CH-UA Client Hints match;
                        // derive desktop UA from the device WebView Chrome version for the optional Desktop toggle.
                        val rawUa = settings.userAgentString
                        val chromeVer = Regex("Chrome/([\\d.]+)").find(rawUa)?.groupValues?.getOrNull(1) ?: "131.0.0.0"
                        defaultUa = rawUa
                        desktopUa = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$chromeVer Safari/537.36"
                        applyMode(this, desktopMode)
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                // Keep http/https inside this WebView; block native app hijacks (linkedin://, naukri://, intent://).
                                return scheme != "https" && scheme != "http"
                            }

                            override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                super.onPageStarted(view, url, favicon)
                                if (!url.isNullOrBlank()) currentUrl = url
                                httpErrorBanner = null
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url)
                                if (!url.isNullOrBlank()) currentUrl = url
                                CookieManager.getInstance().flush()
                            }

                            override fun onReceivedHttpError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                errorResponse: WebResourceResponse?
                            ) {
                                super.onReceivedHttpError(view, request, errorResponse)
                                if (request?.isForMainFrame == true) {
                                    val code = errorResponse?.statusCode ?: 0
                                    val host = request.url?.host.orEmpty()
                                    val path = request.url?.path.orEmpty()
                                    Log.w("JobApplierBrowser", "Main-frame HTTP $code on $host$path")
                                    httpErrorBanner = if (path.contains("checkpoint", ignoreCase = true)) {
                                        "Login verification returned HTTP $code. Try 'Retry Login', toggle Desktop view, or switch to 'Try Feed' if already signed in."
                                    } else {
                                        "Page returned HTTP $code on $host. Tap Reload, toggle Desktop view, or open in Chrome."
                                    }
                                }
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?
                            ) {
                                super.onReceivedError(view, request, error)
                                if (request?.isForMainFrame == true) {
                                    Log.w("JobApplierBrowser", "Main-frame error ${error?.errorCode}: ${error?.description}")
                                    if (httpErrorBanner == null) {
                                        httpErrorBanner = "Could not load page (${error?.description ?: "Network error"}). Tap Retry Login or Open Chrome."
                                    }
                                }
                            }
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }

                            override fun onCreateWindow(
                                view: WebView?,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: Message?
                            ): Boolean {
                                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                val temp = WebView(ctx).apply {
                                    webViewClient = object : WebViewClient() {
                                        override fun shouldOverrideUrlLoading(
                                            wv: WebView?,
                                            req: WebResourceRequest?
                                        ): Boolean {
                                            val target = req?.url?.toString().orEmpty()
                                            if (target.startsWith("http://") || target.startsWith("https://")) {
                                                view?.loadUrl(target)
                                            }
                                            wv?.destroy()
                                            return true
                                        }
                                    }
                                }
                                transport.webView = temp
                                resultMsg.sendToTarget()
                                return true
                            }
                        }

                        setOnKeyListener { _, keyCode, event ->
                            if (keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP && canGoBack()) {
                                goBack()
                                true
                            } else false
                        }

                        loadUrl(currentUrl)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }

        if (copyChips.isNotEmpty()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceContainer)
                    .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 84.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(copyChips) { (label, value) ->
                    Surface(
                        onClick = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                            cm?.setPrimaryClip(ClipData.newPlainText(label, value))
                            Toast.makeText(context, "$label copied", Toast.LENGTH_SHORT).show()
                        },
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        contentColor = MaterialTheme.colorScheme.onSurface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(Icons.Rounded.ContentCopy, contentDescription = null, modifier = Modifier.size(13.dp))
                            Text(label, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }
        }
    }
}

private fun extractProfileCopyChips(profileJson: String): List<Pair<String, String>> = runCatching {
    val obj = JsonParser.parseString(profileJson.removePrefix("\uFEFF").trim()).asJsonObject
    val personal = obj.get("personal")?.takeIf { it.isJsonObject }?.asJsonObject
    val employment = obj.get("employment")?.takeIf { it.isJsonObject }?.asJsonObject
    val personalScopes = listOfNotNull(personal, obj)
    val empScopes = listOfNotNull(employment, obj)

    fun pick(scopes: List<com.google.gson.JsonObject>, vararg keys: String): String {
        for (s in scopes) {
            for (k in keys) {
                val v = s.get(k)?.takeIf { !it.isJsonNull && it.isJsonPrimitive }
                    ?.runCatching { asString.trim() }?.getOrNull().orEmpty()
                if (v.isNotEmpty()) return v
            }
        }
        return ""
    }

    listOf(
        "Name" to pick(personalScopes, "full_name", "name"),
        "Email" to pick(personalScopes, "email"),
        "Phone" to pick(personalScopes, "phone", "mobile"),
        "LinkedIn" to pick(personalScopes, "linkedin_url", "linkedin"),
        "GitHub" to pick(personalScopes, "github_url", "github"),
        "Portfolio" to pick(personalScopes, "portfolio_url", "portfolio"),
        "Current CTC" to pick(empScopes, "current_ctc_lpa", "current_ctc"),
        "Expected CTC" to pick(empScopes, "expected_ctc_lpa", "expected_ctc"),
        "Notice" to pick(empScopes, "notice_period"),
        "Location" to pick(personalScopes, "current_city", "location", "city")
    ).filter { it.second.isNotEmpty() }
}.getOrDefault(emptyList())
