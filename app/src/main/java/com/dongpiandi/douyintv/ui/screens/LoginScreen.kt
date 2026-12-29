package com.dongpiandi.douyintv.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import android.util.Base64
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.dongpiandi.douyintv.network.DouyinApi
import com.dongpiandi.douyintv.ui.theme.Accent
import com.dongpiandi.douyintv.ui.theme.FocusRing
import com.dongpiandi.douyintv.ui.theme.Ink
import com.dongpiandi.douyintv.ui.theme.Panel
import com.dongpiandi.douyintv.ui.theme.PanelRaised
import com.dongpiandi.douyintv.ui.theme.TextPrimary
import com.dongpiandi.douyintv.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener
import kotlin.coroutines.resume

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun LoginScreen(
    isSessionCookie: (String) -> Boolean,
    onLoggedIn: (String) -> Unit,
    onClose: () -> Unit,
    embedded: Boolean = false,
) {
    val context = LocalContext.current
    val closeFocusRequester = remember { FocusRequester() }
    val refreshFocusRequester = remember { FocusRequester() }
    var qrImage by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var handled by remember { mutableStateOf(false) }
    var probeGeneration by remember { mutableStateOf(0) }
    var phase by remember { mutableStateOf(QR_STATE_WAITING) }
    var commitPending by remember { mutableStateOf(false) }
    var debugLine by remember { mutableStateOf("") }
    val clearTransientError: () -> Unit = { error = null }
    val setTransientError: (String) -> Unit = { message ->
        val current = error.orEmpty()
        if (!current.startsWith("已获取登录 Cookie")) error = message
    }
    val webView = remember {
        WebView(context).apply {
            setBackgroundColor(AndroidColor.BLACK)
            WebView.setWebContentsDebuggingEnabled(true)
            CookieManager.getInstance().setAcceptCookie(true)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                loadsImagesAutomatically = true
                userAgentString = DouyinApi.USER_AGENT
                useWideViewPort = true
                loadWithOverviewMode = true
                builtInZoomControls = false
                displayZoomControls = false
                setSupportMultipleWindows(false)
                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_DEFAULT
            }
            isFocusable = false
            isFocusableInTouchMode = false
            isLongClickable = false
            isHapticFeedbackEnabled = false
            if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
                WebViewCompat.addDocumentStartJavaScript(
                    this,
                    DESKTOP_LOGIN_JS,
                    setOf("*"),
                )
                WebViewCompat.addDocumentStartJavaScript(
                    this,
                    AUTO_OPEN_LOGIN_JS,
                    setOf("*"),
                )
                WebViewCompat.addDocumentStartJavaScript(
                    this,
                    QR_HOOK_JS,
                    setOf("*"),
                )
            }
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                    if (phase != QR_STATE_CONFIRMED) {
                        qrImage = null
                        error = null
                        phase = QR_STATE_WAITING
                    }
                }

                override fun onPageCommitVisible(view: WebView?, url: String?) {
                    view?.evaluateJavascript(QR_HOOK_JS, null)
                    view?.evaluateJavascript(AUTO_OPEN_LOGIN_JS, null)
                }

                override fun onPageFinished(view: WebView?, url: String?) {
                    view?.evaluateJavascript(QR_HOOK_JS, null)
                    view?.evaluateJavascript(AUTO_OPEN_LOGIN_JS, null)
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: android.webkit.WebResourceRequest?,
                    webError: android.webkit.WebResourceError?,
                ) {
                    if (request?.isForMainFrame == true && phase != QR_STATE_CONFIRMED) {
                        qrImage = null
                        error = "登录页加载失败，请检查网络后重试"
                    }
                }

                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: android.webkit.WebResourceRequest?,
                ): Boolean {
                    val uri = request?.url ?: return true
                    val scheme = uri.scheme?.lowercase()
                    // 登录完成后可能经过字节系其他域名，http(s) 全部放行，只拦自定义 scheme。
                    return scheme != "https" && scheme != "http"
                }
            }
            loadUrl("https://www.douyin.com/user/self")
        }
    }

    DisposableEffect(webView) {
        onDispose {
            webView.removeCallbacks(null)
            webView.stopLoading()
            webView.loadUrl("about:blank")
            webView.destroy()
        }
    }

    LaunchedEffect(webView, embedded) {
        delay(80)
        val focusRequester = if (embedded) refreshFocusRequester else closeFocusRequester
        runCatching { focusRequester.requestFocus() }
        while (isActive && !handled) {
            val cookie = collectSessionCookie(isSessionCookie)
            if (cookie != null) {
                handled = true
                commitPending = true
                CookieManager.getInstance().flush()
                onLoggedIn(cookie)
                break
            }
            delay(600)
        }
    }

    // 已经检测到登录态但界面没有被关掉，说明保存登录态失败，直接把错误显示出来。
    LaunchedEffect(commitPending) {
        if (commitPending) {
            delay(1_800)
            qrImage = null
            error = "已获取登录 Cookie，但保存登录态失败，请反馈这一提示"
        }
    }

    // 二维码单独提取出来用原生控件绘画：不再依赖抖音网页弹窗的布局。
    LaunchedEffect(webView, probeGeneration) {
        delay(1_000)
        var lastSrc = ""
        var attempts = 0
        var confirmTicks = 0
        var redirectTried = false
        var navigateTried = false
        var lastPolls = -1
        var lastPollChangeAt = System.currentTimeMillis()
        var lastSrcChangeAt = System.currentTimeMillis()
        while (isActive && !handled) {
            webView.evaluateJavascriptSuspend(QR_HOOK_JS)
            val snapshot = parseQrSnapshot(webView.evaluateJavascriptSuspend(QR_STATE_JS))
            val now = System.currentTimeMillis()
            if (snapshot.src.isNotEmpty() && snapshot.src != lastSrc) {
                val decoded = decodeQrBitmap(snapshot.src)
                if (decoded != null) {
                    lastSrc = snapshot.src
                    lastSrcChangeAt = now
                    qrImage = decoded
                }
            }
            if (snapshot.polls != lastPolls) {
                lastPolls = snapshot.polls
                lastPollChangeAt = now
            }
            debugLine = snapshot.debug +
                " srcAge=" + ((now - lastSrcChangeAt) / 1000L) + "s" +
                (if (snapshot.lastBody.isNotEmpty()) "\n" + snapshot.lastBody else "")
            // 网页端轮询若已停（页面被判定隐藏、请求出错等），重新触发一次轮询。
            val waitingScan = snapshot.state == QR_STATE_READY || snapshot.state == QR_STATE_SCANNED
            if (waitingScan && now - lastPollChangeAt >= 6_000L) {
                lastPollChangeAt = now
                webView.evaluateJavascriptSuspend(RESTART_POLL_JS)
            }
            when (snapshot.state) {
                QR_STATE_READY -> {
                    attempts = 0
                    confirmTicks = 0
                    phase = QR_STATE_READY
                    clearTransientError()
                }

                QR_STATE_SCANNED -> {
                    attempts = 0
                    confirmTicks = 0
                    phase = QR_STATE_SCANNED
                    clearTransientError()
                }

                QR_STATE_CONFIRMED -> {
                    attempts = 0
                    confirmTicks += 1
                    phase = QR_STATE_CONFIRMED
                    if (confirmTicks <= 1) clearTransientError()
                    val redirect = snapshot.redirect
                    if (!redirectTried && redirect.isNotEmpty()) {
                        redirectTried = true
                        webView.evaluateJavascriptSuspend(redirectFetchJs(redirect))
                    }
                    if (confirmTicks == 3 && !navigateTried) {
                        navigateTried = true
                        val target = redirect.ifEmpty { DOUYIN_HOME_URL }
                        webView.post { webView.loadUrl(target) }
                    }
                    if (confirmTicks >= 12) {
                        val hint = snapshot.description.trim()
                        setTransientError(
                            if (hint.isNotEmpty()) "登录未完成：$hint"
                            else "登录未完成，未获取到登录 Cookie",
                        )
                    }
                }

                QR_STATE_EXPIRED -> {
                    attempts = 0
                    phase = QR_STATE_EXPIRED
                    setTransientError("二维码已过期，正在自动刷新")
                    webView.evaluateJavascriptSuspend(QR_REFRESH_JS)
                }

                else -> {
                    phase = QR_STATE_WAITING
                    attempts += 1
                    if (attempts >= 30) {
                        setTransientError("二维码未出现，请点击“刷新二维码”")
                    }
                }
            }
            delay(800)
        }
    }

    val refreshLogin: () -> Unit = {
        error = null
        qrImage = null
        probeGeneration += 1
        webView.reload()
    }

    if (embedded) {
        EmbeddedLoginScreen(
            webView = webView,
            qrImage = qrImage,
            error = error,
            phase = phase,
            debugLine = debugLine,
            refreshFocusRequester = refreshFocusRequester,
            onRefresh = refreshLogin,
        )
        return
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(Ink),
    ) {
        val railWidth: Dp = if (maxWidth < 760.dp) 190.dp else 230.dp
        Row(modifier = Modifier.fillMaxSize()) {
            LoginRail(
                width = railWidth,
                qrImage = qrImage,
                error = error,
                phase = phase,
                closeFocusRequester = closeFocusRequester,
                refreshFocusRequester = refreshFocusRequester,
                onRefresh = refreshLogin,
                onClose = onClose,
            )

            Surface(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .padding(top = 12.dp, bottom = 12.dp, end = 12.dp),
                color = Color.Black,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
            ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    AndroidView(
                        factory = { webView },
                        modifier = Modifier.fillMaxSize(),
                    )
                    QrLoginCover(
                        qrImage = qrImage,
                        error = error,
                        phase = phase,
                        debugLine = debugLine,
                        modifier = Modifier.matchParentSize(),
                    )
                }
            }
        }
    }
}

@Composable
private fun EmbeddedLoginScreen(
    webView: WebView,
    qrImage: Bitmap?,
    error: String?,
    phase: String,
    debugLine: String,
    refreshFocusRequester: FocusRequester,
    onRefresh: () -> Unit,
) {
    val statusText = when {
        error != null -> error
        phase == QR_STATE_CONFIRMED -> "已确认，正在登录"
        phase == QR_STATE_SCANNED -> "已扫码，请在手机上确认"
        qrImage != null -> "二维码已显示，等待扫码"
        else -> "正在唤起二维码"
    }
    val statusColor = when {
        error != null -> MaterialTheme.colorScheme.error
        qrImage != null || phase == QR_STATE_SCANNED || phase == QR_STATE_CONFIRMED -> FocusRing
        else -> TextSecondary
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "扫码登录",
            modifier = Modifier.fillMaxWidth(),
            color = TextPrimary,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.size(3.dp))
        Text(
            text = "使用抖音 App 扫一扫，手机确认后自动登录",
            modifier = Modifier.fillMaxWidth(),
            color = TextSecondary,
            style = MaterialTheme.typography.bodyMedium.copy(
                fontSize = 11.sp,
                lineHeight = 14.sp,
            ),
        )
        Spacer(Modifier.size(8.dp))
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            color = Color.Black,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                AndroidView(
                    factory = { webView },
                    modifier = Modifier.fillMaxSize(),
                )
                QrLoginCover(
                    qrImage = qrImage,
                    error = error,
                    phase = phase,
                    debugLine = debugLine,
                    modifier = Modifier.matchParentSize(),
                )
            }
        }
        Spacer(Modifier.size(7.dp))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = PanelRaised.copy(alpha = 0.86f),
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.22f)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "●",
                    color = statusColor,
                    style = MaterialTheme.typography.labelMedium,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = statusText,
                    color = statusColor,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 10.5.sp,
                        lineHeight = 13.sp,
                    ),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.size(6.dp))
        LoginButton(
            label = "刷新二维码",
            modifier = Modifier.fillMaxWidth(),
            focusRequester = refreshFocusRequester,
            onClick = onRefresh,
        )
    }
}

@Composable
private fun LoginRail(
    width: Dp,
    qrImage: Bitmap?,
    error: String?,
    phase: String,
    closeFocusRequester: FocusRequester,
    refreshFocusRequester: FocusRequester,
    onRefresh: () -> Unit,
    onClose: () -> Unit,
) {
    val statusText = when {
        error != null -> error
        phase == QR_STATE_CONFIRMED -> "已确认\n正在登录"
        phase == QR_STATE_SCANNED -> "已扫码\n请在手机上确认"
        qrImage != null -> "二维码已显示\n等待手机确认"
        else -> "正在唤起二维码"
    }
    val statusColor = when {
        error != null -> MaterialTheme.colorScheme.error
        qrImage != null || phase == QR_STATE_SCANNED || phase == QR_STATE_CONFIRMED -> FocusRing
        else -> TextSecondary
    }

    Column(
        modifier = Modifier
            .width(width)
            .fillMaxHeight()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF161A24), Ink),
                ),
            )
            .padding(horizontal = 16.dp, vertical = 16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = "抖音",
                color = Accent,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelLarge,
            )
            Spacer(Modifier.width(4.dp))
            Text(
                text = "TV",
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.labelLarge,
            )
        }
        Spacer(Modifier.size(12.dp))
        Text(
            text = "扫码登录",
            color = TextPrimary,
            style = MaterialTheme.typography.headlineLarge,
        )
        Spacer(Modifier.size(4.dp))
        Text(
            text = "登录只用于获取账号授权\n视频仍在原生界面播放",
            color = TextSecondary,
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.size(10.dp))
        Text(
            text = "① 打开抖音 App\n② 首页左上角 → 扫一扫\n③ 手机确认后自动返回",
            color = TextSecondary.copy(alpha = 0.92f),
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.weight(1f))
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = PanelRaised.copy(alpha = 0.86f),
            shape = RoundedCornerShape(11.dp),
            border = BorderStroke(1.dp, statusColor.copy(alpha = 0.22f)),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "●",
                    color = statusColor,
                    style = MaterialTheme.typography.labelMedium,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = statusText,
                    color = statusColor,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Spacer(Modifier.size(8.dp))
        LoginButton(
            label = "重新显示二维码",
            modifier = Modifier.fillMaxWidth(),
            focusRequester = refreshFocusRequester,
            onClick = onRefresh,
        )
        Spacer(Modifier.size(7.dp))
        LoginButton(
            label = "关闭",
            modifier = Modifier.fillMaxWidth(),
            focusRequester = closeFocusRequester,
            primary = true,
            onClick = onClose,
        )
    }
}

@Composable
private fun QrLoginCover(
    qrImage: Bitmap?,
    error: String?,
    phase: String,
    debugLine: String,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.background(Ink),
        contentAlignment = Alignment.Center,
    ) {
        if (qrImage != null) {
            BoxWithConstraints(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center,
            ) {
                val imageSide = minOf(maxWidth * 0.62f, maxHeight * 0.66f).coerceAtLeast(72.dp)
                Surface(
                    color = Color.White,
                    shape = RoundedCornerShape(20.dp),
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Image(
                            bitmap = remember(qrImage) { qrImage.asImageBitmap() },
                            contentDescription = "抖音登录二维码",
                            contentScale = ContentScale.Fit,
                            filterQuality = FilterQuality.None,
                            modifier = Modifier.size(imageSide),
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = when (phase) {
                                QR_STATE_CONFIRMED -> "已确认，正在登录…"
                                QR_STATE_SCANNED -> "已扫码，请在手机上确认"
                                else -> "打开抖音 App 扫一扫"
                            },
                            color = Color(0xFF161823),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                if (error == null) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(30.dp),
                        color = Accent,
                        strokeWidth = 3.dp,
                    )
                    Spacer(Modifier.size(10.dp))
                    Text(
                        text = if (phase == QR_STATE_CONFIRMED) "正在完成登录…" else "正在打开抖音授权页",
                        color = TextSecondary,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                } else {
                    Text(
                        text = error,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 18.dp),
                    )
                }
            }
        }
        if (debugLine.isNotEmpty()) {
            Text(
                text = debugLine,
                color = Color(0xFF9AA0AA),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    lineHeight = 13.sp,
                ),
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun LoginButton(
    label: String,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Surface(
        modifier = modifier
            .heightIn(min = 36.dp)
            .focusRequester(focusRequester)
            .onFocusChanged { focused = it.isFocused }
            .focusable()
            .onPreviewKeyEvent { event ->
                if (
                    (event.key == Key.DirectionCenter || event.key == Key.Enter) &&
                    event.type == KeyEventType.KeyDown
                ) {
                    if (event.nativeKeyEvent.repeatCount == 0) onClick()
                    true
                } else {
                    false
                }
            },
        color = when {
            focused -> FocusRing
            primary -> Accent
            else -> Panel
        },
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(
            1.dp,
            if (focused) FocusRing else Color.White.copy(alpha = 0.12f),
        ),
    ) {
        Text(
            text = label,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 8.dp),
            color = if (focused) Color(0xFF17120B) else TextPrimary,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            textAlign = TextAlign.Center,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private const val QR_STATE_WAITING = "waiting"
private const val QR_STATE_READY = "ready"
private const val QR_STATE_SCANNED = "scanned"
private const val QR_STATE_CONFIRMED = "confirmed"
private const val QR_STATE_EXPIRED = "expired"

private const val DOUYIN_HOME_URL = "https://www.douyin.com/user/self"

private val SESSION_COOKIE_URLS = listOf(
    "https://www.douyin.com",
    "https://www.douyin.com/user/self",
    "https://sso.douyin.com",
    "https://www.iesdouyin.com",
)

private fun collectSessionCookie(isSessionCookie: (String) -> Boolean): String? {
    val manager = CookieManager.getInstance()
    val cookies = linkedMapOf<String, String>()
    for (url in SESSION_COOKIE_URLS) {
        val header = runCatching { manager.getCookie(url) }.getOrNull() ?: continue
        header.split(';').forEach { part ->
            val separator = part.indexOf('=')
            if (separator <= 0) return@forEach
            val name = part.substring(0, separator).trim()
            val value = part.substring(separator + 1).trim()
            if (name.isNotEmpty() && value.isNotEmpty()) cookies[name] = value
        }
    }
    if (cookies.isEmpty()) return null
    val combined = cookies.entries.joinToString("; ") { (name, value) -> "$name=$value" }
    return combined.takeIf(isSessionCookie)
}

private fun redirectFetchJs(url: String): String =
    "(function(){try{fetch(${JSONObject.quote(url)},{credentials:'include',redirect:'follow'})" +
        ".catch(function(){});return 'ok';}catch(e){return 'err';}})()"

private data class QrSnapshot(
    val state: String,
    val src: String,
    val redirect: String,
    val description: String,
    val polls: Int,
    val debug: String,
    val lastBody: String,
)

private fun parseQrSnapshot(raw: String?): QrSnapshot {
    if (raw.isNullOrBlank()) return emptySnapshot()
    return runCatching {
        val unquoted = (JSONTokener(raw).nextValue() as? String) ?: raw
        val obj = JSONObject(unquoted)
        QrSnapshot(
            obj.optString("state", QR_STATE_WAITING),
            obj.optString("src", ""),
            obj.optString("redirect", ""),
            obj.optString("description", ""),
            obj.optInt("polls", 0),
            obj.optString("debug", ""),
            obj.optString("lastBody", ""),
        )
    }.getOrDefault(emptySnapshot())
}

private fun emptySnapshot() = QrSnapshot(QR_STATE_WAITING, "", "", "", 0, "", "")

private suspend fun decodeQrBitmap(dataUrl: String): Bitmap? = withContext(Dispatchers.Default) {
    runCatching {
        val base64 = dataUrl.substringAfter("base64,", "")
        if (base64.isEmpty()) return@runCatching null
        val bytes = Base64.decode(base64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    }.getOrNull()
}

private suspend fun WebView.evaluateJavascriptSuspend(script: String): String =
    suspendCancellableCoroutine { continuation ->
        post {
            evaluateJavascript(script) { result ->
                if (continuation.isActive) continuation.resume(result.orEmpty())
            }
        }
    }

private const val QR_HOOK_JS = """
    (function () {
      try {
        try {
          Object.defineProperty(document, 'visibilityState', {
            get: function () { return 'visible'; },
            configurable: true
          });
          Object.defineProperty(document, 'hidden', {
            get: function () { return false; },
            configurable: true
          });
          try { document.hasFocus = function () { return true; }; } catch (e) {}
        } catch (e) {}
        var st = window.__dyTvQr || {
          status: '', redirect: '', description: '', errorCode: 0, at: 0,
          polls: 0, http: 0, errors: 0, lastError: '', lastBody: '',
          gotQr: false, token: ''
        };
        window.__dyTvQr = st;
        if (window.__dyTvQrHooked) return 'ok';
        window.__dyTvQrHooked = true;
        function record(url, text, http) {
          try {
            var obj = JSON.parse(text);
            var d = obj && obj.data ? obj.data : obj;
            if (!d) return;
            if (url.indexOf('get_qrcode') >= 0) {
              st.gotQr = true;
              st.token = String(d.token || '');
              return;
            }
            st.status = String(d.status || '');
            st.redirect = String(d.redirect_url || '');
            st.description = String(d.description || '');
            st.errorCode = Number(d.error_code || 0);
            st.at = Date.now();
            st.http = http || 0;
            st.lastBody = String(text).slice(0, 160);
          } catch (e) {}
        }
        var origOpen = XMLHttpRequest.prototype.open;
        var origSend = XMLHttpRequest.prototype.send;
        XMLHttpRequest.prototype.open = function (method, url) {
          try { this.__dyTvUrl = String(url || ''); } catch (e) {}
          return origOpen.apply(this, arguments);
        };
        XMLHttpRequest.prototype.send = function () {
          try {
            var xhr = this;
            var u = xhr.__dyTvUrl || '';
            if (u.indexOf('check_qrconnect') >= 0 || u.indexOf('get_qrcode') >= 0) {
              if (u.indexOf('check_qrconnect') >= 0) st.polls += 1;
              xhr.addEventListener('load', function () {
                try { record(u, xhr.responseText || '', xhr.status); } catch (e) {}
              });
              xhr.addEventListener('error', function () { st.errors += 1; st.lastError = 'xhr-error'; });
              xhr.addEventListener('timeout', function () { st.errors += 1; st.lastError = 'xhr-timeout'; });
              xhr.addEventListener('abort', function () { st.errors += 1; st.lastError = 'xhr-abort'; });
            }
          } catch (e) {}
          return origSend.apply(this, arguments);
        };
        if (typeof window.fetch === 'function') {
          var origFetch = window.fetch;
          window.fetch = function (input) {
            var url = '';
            try {
              url = typeof input === 'string' ? input : (input && input.url) || '';
            } catch (e) {}
            var p = origFetch.apply(this, arguments);
            try {
              if (url.indexOf('check_qrconnect') >= 0 || url.indexOf('get_qrcode') >= 0) {
                if (url.indexOf('check_qrconnect') >= 0) st.polls += 1;
                p.then(function (resp) {
                  try {
                    resp.clone().text().then(function (t) { record(url, t, resp.status); });
                  } catch (e) {}
                }).catch(function () { st.errors += 1; st.lastError = 'fetch-error'; });
              }
            } catch (e) {}
            return p;
          };
        }
        try {
          window.addEventListener('error', function (ev) {
            st.lastError = 'js:' + String((ev && ev.message) || '').slice(0, 80);
          });
          window.addEventListener('unhandledrejection', function (ev) {
            var r = ev && ev.reason;
            st.lastError = 'rej:' + String((r && (r.message || r.description)) || r || '').slice(0, 80);
          });
        } catch (e) {}
        return 'ok';
      } catch (e) {
        return 'err';
      }
    })();
"""

private const val QR_STATE_JS = """
    (function () {
      try {
        var st = window.__dyTvQr || {};
        var hookStatus = String(st.status || '');
        var redirect = String(st.redirect || '');
        var description = String(st.description || '');
        var box = document.querySelector('#douyin_login_comp_scan_code_qrcode');
        var img = box ? box.querySelector('img') : null;
        if (!img) {
          var candidates = document.querySelectorAll('img[src^="data:image"]');
          for (var i = 0; i < candidates.length; i++) {
            var el = candidates[i];
            var parent = el.parentElement;
            var key = (
              String(el.id || '') + ' ' + String(el.className || '') + ' ' +
              String((parent && parent.id) || '') + ' ' + String((parent && parent.className) || '')
            ).toLowerCase();
            if (key.indexOf('qr') >= 0 || key.indexOf('scan') >= 0) {
              img = el;
              break;
            }
          }
        }
        var src = img && img.src ? img.src : '';
        if (!src || src.indexOf('data:image') !== 0) src = '';
        var scopes = [
          document.querySelector('#douyin_login_comp_scan_code'),
          document.querySelector('#animate_qrcode_container'),
        ];
        var scopeText = '';
        var expired = false;
        for (var j = 0; j < scopes.length; j++) {
          var scope = scopes[j];
          if (!scope) continue;
          var text = (scope.textContent || '').replace(/\s+/g, '');
          if (j === 0) scopeText = text;
          if (text.indexOf('失效') >= 0 || text.indexOf('过期') >= 0) expired = true;
        }
        if (document.querySelector('#douyin_login_comp_scan_code_qrcode_expired')) expired = true;
        var domScanned = scopeText.indexOf('已扫码') >= 0 ||
          scopeText.indexOf('扫码成功') >= 0 ||
          scopeText.indexOf('请在手机') >= 0;
        var domConfirmed = scopeText.indexOf('已确认') >= 0 ||
          scopeText.indexOf('正在登录') >= 0 ||
          scopeText.indexOf('登录中') >= 0;
        var state = 'waiting';
        if (hookStatus === '3' || hookStatus === 'confirmed' || domConfirmed) {
          state = 'confirmed';
        } else if (hookStatus === '2' || hookStatus === 'scanned' || domScanned) {
          state = 'scanned';
        } else if (expired) {
          state = 'expired';
        } else if (src) {
          state = 'ready';
        }
        var ago = st.at ? Math.round((Date.now() - st.at) / 1000) : -1;
        var debug = 'polls=' + (st.polls || 0) +
          ' last=' + hookStatus + '/' + (st.errorCode || 0) +
          ' http=' + (st.http || 0) +
          ' xerr=' + (st.errors || 0) +
          ' vis=' + document.visibilityState +
          ' hid=' + document.hidden +
          ' qr=' + (st.gotQr ? 1 : 0) +
          ' tok=' + (st.token ? st.token.length : 0) +
          ' ago=' + ago + 's' +
          (st.lastError ? ' e=' + st.lastError : '') +
          ' url=' + location.host + location.pathname;
        return JSON.stringify({
          state: state,
          src: src,
          redirect: redirect,
          description: description,
          polls: Number(st.polls || 0),
          debug: debug,
          lastBody: String(st.lastBody || '').slice(0, 120)
        });
      } catch (e) {
        return JSON.stringify({
          state: 'waiting', src: '', redirect: '', description: '',
          polls: 0, debug: 'err:' + String(e), lastBody: ''
        });
      }
    })();
"""

private const val RESTART_POLL_JS = """
    (function () {
      try {
        document.dispatchEvent(new Event('visibilitychange'));
        window.dispatchEvent(new Event('focus'));
        return 'ok';
      } catch (e) {
        return 'err';
      }
    })();
"""

private const val QR_REFRESH_JS = """
    (function () {
      try {
        if (window.__dyTvQr) {
          window.__dyTvQr.status = '';
          window.__dyTvQr.redirect = '';
        }
      } catch (e) {}
      try {
        const scopes = [
          document.querySelector('#douyin_login_comp_scan_code'),
          document.querySelector('#animate_qrcode_container'),
        ];
        for (let i = 0; i < scopes.length; i++) {
          const scope = scopes[i];
          if (!scope) continue;
          const nodes = Array.from(scope.querySelectorAll('button, div, span, a, p'));
          for (let j = 0; j < nodes.length; j++) {
            const el = nodes[j];
            const text = (el.textContent || '').replace(/\s+/g, '');
            if (text.indexOf('刷新') < 0 || text.length > 12) continue;
            const rect = el.getBoundingClientRect();
            if (rect.width > 0 && rect.height > 0) {
              try { el.click(); return 'clicked'; } catch (_) {}
            }
          }
        }
      } catch (_) {}
      return 'none';
    })();
"""

private const val AUTO_OPEN_LOGIN_JS = """
    (() => {
      const visible = (el) => {
        const rect = el.getBoundingClientRect();
        const style = getComputedStyle(el);
        return rect.width > 0 &&
          rect.height > 0 &&
          style.display !== 'none' &&
          style.visibility !== 'hidden';
      };
      const loginButton = () => {
        const e2eButton = document.querySelector('[data-e2e="login-button"]');
        if (
          e2eButton &&
          !e2eButton.disabled &&
          visible(e2eButton)
        ) {
          return e2eButton;
        }
        const candidates = Array.from(
          document.querySelectorAll(
            'button, a, [role="button"], div, span'
          )
        );
        return candidates.find((el) => {
          const text = (el.innerText || '').replace(/\s+/g, '').trim();
          const style = getComputedStyle(el);
          return text === '登录' &&
            !el.disabled &&
            visible(el) &&
            (
              el.tagName === 'BUTTON' ||
              el.tagName === 'A' ||
              el.getAttribute('role') === 'button' ||
              style.cursor === 'pointer'
            );
        }) || null;
      };
      const stop = () => {
        clearInterval(globalThis.__douyinTvAutoLoginTimer);
        globalThis.__douyinTvAutoLoginTimer = null;
      };
      const clickLogin = () => {
        const loginOpen = Array.from(
          document.querySelectorAll(
            '.douyin_login_new_class, [data-e2e="qrcode-login-container"]'
          )
        ).some(visible);
        if (loginOpen) {
          stop();
          return;
        }
        const button = loginButton();
        if (!button) return;
        const now = Date.now();
        if (now - (globalThis.__douyinTvAutoLoginLastClick || 0) < 1_800) return;
        globalThis.__douyinTvAutoLoginLastClick = now;
        try { button.click(); } catch (_) {}
      };
      if (!globalThis.__douyinTvAutoLoginTimer) {
        globalThis.__douyinTvAutoLoginTimer = setInterval(clickLogin, 750);
      }
      clickLogin();
    })();
"""

private const val DESKTOP_LOGIN_JS = """
    (() => {
      const define = (target, property, value) => {
        try {
          Object.defineProperty(target, property, {
            get: () => value,
            configurable: true,
          });
        } catch (_) {}
      };
      define(Navigator.prototype, 'maxTouchPoints', 0);
      define(Navigator.prototype, 'platform', 'Win32');
      define(Navigator.prototype, 'userAgentData', {
        brands: [
          { brand: 'Google Chrome', version: '131' },
          { brand: 'Chromium', version: '131' },
        ],
        mobile: false,
        platform: 'Windows',
      });
      define(Screen.prototype, 'width', 1280);
      define(Screen.prototype, 'height', 720);
      define(Screen.prototype, 'availWidth', 1280);
      define(Screen.prototype, 'availHeight', 720);
      try {
        Object.defineProperty(document, 'visibilityState', {
          get: () => 'visible',
          configurable: true,
        });
        Object.defineProperty(document, 'hidden', {
          get: () => false,
          configurable: true,
        });
      } catch (_) {}
      try { document.hasFocus = () => true; } catch (_) {}
    })();
"""
