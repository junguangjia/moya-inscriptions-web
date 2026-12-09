package com.artvenn.app.article

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.artvenn.app.R
import com.artvenn.app.data.LocalSessionIdentity
import com.artvenn.designsystem.ArtVennDesign
import com.artvenn.reading.account.CredentialStoreException
import com.artvenn.reading.account.SessionCredential
import java.io.ByteArrayInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.suspendCoroutine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class ArticleEditorAccess(
    val origin: ArticleEditorOrigin,
    val credential: suspend () -> Pair<String, SessionCredential>?,
)

internal val LocalArticleEditorAccess = staticCompositionLocalOf<ArticleEditorAccess?> { null }

private enum class ArticlePageStatus { CONNECTING, OPEN, FAILED }
private data class ArticleEditorActor(val accountId: String, val revision: Long)
private class ArticleFileRequest(
    val browser: WebView,
    val callback: ValueCallback<Array<Uri>>,
    val mediaTypes: Set<String>,
)

private const val SESSION_COOKIE_NAME = "yoyi-session"
private const val BACK_EVENT = "!window.dispatchEvent(new Event('moya-android-article-back', { cancelable: true }));"
internal fun articleBrowserIntent(url: Uri): Intent =
    Intent(Intent.ACTION_VIEW, url).addCategory(Intent.CATEGORY_BROWSABLE).apply {
        selector = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER)
    }

private val articleCookies by lazy {
    ArticleCookieCoordinator(
        cleanup = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate),
        clear = { CookieManager.getInstance().removeArticleSession(it) },
        write = { origin, credential -> CookieManager.getInstance().writeArticleSession(origin, credential) },
    )
}

@Composable
internal fun ArticleEditorLayer(entry: ArticleEditorEntry, top: Boolean, onClose: () -> Unit) {
    val access = LocalArticleEditorAccess.current
    val identities = LocalSessionIdentity.current
    val identity = identities?.collectAsStateWithLifecycle()?.value
    val close by rememberUpdatedState(onClose)
    if (access == null || identities == null) {
        ArticleEditorNotice(waiting = false, retry = null, onClose = close)
        return
    }
    // Keep the renderer during a foreground recheck, but destroy it if the active actor changes.
    var actor by remember { mutableStateOf<ArticleEditorActor?>(null) }
    val shown = identity?.accountId?.let { ArticleEditorActor(it, identity.revision) }
    val confirmed = shown.takeIf { identity?.confirmedAccountId != null }
    LaunchedEffect(confirmed, shown) {
        if (actor != null && shown != actor) close()
        else if (actor == null && confirmed != null) actor = confirmed
    }
    var started by rememberSaveable { mutableStateOf(false) }
    val currentActor = actor
    if (currentActor == null || currentActor != shown) {
        ArticleEditorNotice(waiting = identity?.checking != false, retry = null, onClose = close)
    } else {
        val initial = if (started && entry == ArticleEditorEntry.NEW) ArticleEditorEntry.DRAFTS else entry
        ArticleEditorWebView(
            access = access,
            actor = currentActor,
            entry = initial,
            top = top,
            credentialStillCurrent = {
                val current = identities.value
                current.accountId == currentActor.accountId && current.revision == currentActor.revision
            },
            onStarted = { started = true },
            onClose = close,
        )
    }
}

@Composable
private fun ArticleEditorWebView(
    access: ArticleEditorAccess,
    actor: ArticleEditorActor,
    entry: ArticleEditorEntry,
    top: Boolean,
    credentialStillCurrent: () -> Boolean,
    onStarted: () -> Unit,
    onClose: () -> Unit,
) {
    val origin = access.origin
    val checkActor by rememberUpdatedState(credentialStillCurrent)
    val close by rememberUpdatedState(onClose)
    val started by rememberUpdatedState(onStarted)
    val initialEntry = remember(actor) { entry }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var view by remember { mutableStateOf<WebView?>(null) }
    var cookieOwner by remember { mutableStateOf<ArticleCookieCoordinator.Owner?>(null) }
    var status by remember { mutableStateOf(ArticlePageStatus.CONNECTING) }
    var attempt by remember { mutableStateOf(0) }
    var hasCommitted by remember { mutableStateOf(false) }
    var pendingFile by remember { mutableStateOf<ArticleFileRequest?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val pending = pendingFile ?: return@rememberLauncherForActivityResult
        val choices = if (result.resultCode == Activity.RESULT_OK) {
            WebChromeClient.FileChooserParams.parseResult(result.resultCode, result.data).orEmpty()
        } else emptyArray()
        scope.launch {
            val files = withContext(Dispatchers.IO) {
                choices.filter { uri ->
                    val authority = uri.authority
                    uri.scheme == "content" && authority != null &&
                        context.packageManager.resolveContentProvider(authority, 0)?.packageName?.let { it != context.packageName } == true &&
                        context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED &&
                        runCatching {
                            context.contentResolver.getType(uri)?.substringBefore('/') in pending.mediaTypes
                        }.getOrDefault(false)
                }.takeIf { it.isNotEmpty() }?.toTypedArray()
            }
            if (pendingFile === pending) {
                pendingFile = null
                pending.callback.onReceiveValue(files.takeIf { view === pending.browser && checkActor() })
            }
        }
    }

    BackHandler(enabled = top) {
        val browser = view
        if (browser != null && status == ArticlePageStatus.OPEN && origin.navigation(browser.url, false) == ArticleNavigation.EDITOR) {
            browser.evaluateJavascript(BACK_EVENT) { handled ->
                if (handled != "true" && view === browser) close()
            }
        } else close()
    }

    val browser = view
    val owner = cookieOwner
    LaunchedEffect(browser, owner, actor, attempt) {
        if (browser == null || owner == null) return@LaunchedEffect
        status = ArticlePageStatus.CONNECTING
        val selected = try {
            access.credential()
        } catch (_: CredentialStoreException) {
            null
        }
        if (selected?.first != actor.accountId || !checkActor()) {
            status = ArticlePageStatus.FAILED
            return@LaunchedEffect
        }
        val cookie = selected.second.takeIf { it.isWellFormed } ?: run {
            status = ArticlePageStatus.FAILED
            return@LaunchedEffect
        }
        val applied = articleCookies.install(owner, cookie, checkActor)
        if (!applied || !checkActor() || !articleCookies.owns(owner) || view !== browser) {
            status = ArticlePageStatus.FAILED
            return@LaunchedEffect
        }
        browser.loadUrl(origin.url(if (hasCommitted && initialEntry == ArticleEditorEntry.NEW) ArticleEditorEntry.DRAFTS else initialEntry))
    }

    Box(Modifier.fillMaxSize().imePadding()) {
        AndroidView(
            modifier = Modifier.fillMaxSize().testTag("article-editor-web-view"),
            factory = { context ->
                WebView(context).apply {
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        allowFileAccess = false
                        allowContentAccess = false
                        javaScriptCanOpenWindowsAutomatically = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        setSupportMultipleWindows(false)
                    }
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            if (!request.isForMainFrame) return !origin.allowsResource(request.url.toString())
                            return when (origin.navigation(request.url.toString(), request.hasGesture())) {
                                ArticleNavigation.EDITOR -> false
                                ArticleNavigation.EXIT -> { close(); true }
                                ArticleNavigation.BLOCK -> true
                                ArticleNavigation.BROWSER -> {
                                    try { context.startActivity(articleBrowserIntent(request.url)) } catch (_: ActivityNotFoundException) { }
                                    true
                                }
                            }
                        }

                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                            val url = request.url.toString()
                            val allowed = if (request.isForMainFrame) origin.navigation(url, false) == ArticleNavigation.EDITOR
                                else origin.allowsResource(url)
                            return if (allowed) null else WebResourceResponse("text/plain", "UTF-8", ByteArrayInputStream(ByteArray(0)))
                        }

                        override fun onPageCommitVisible(view: WebView, url: String) {
                            if (origin.navigation(url, false) == ArticleNavigation.EDITOR &&
                                status != ArticlePageStatus.FAILED && checkActor() &&
                                cookieOwner?.let(articleCookies::owns) == true
                            ) {
                                hasCommitted = true
                                started()
                                status = ArticlePageStatus.OPEN
                            } else {
                                view.stopLoading()
                                status = ArticlePageStatus.FAILED
                            }
                        }

                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                            if (request.isForMainFrame) status = ArticlePageStatus.FAILED
                        }

                        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                            if (request.isForMainFrame) status = ArticlePageStatus.FAILED
                        }

                        override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                            // The WebView cannot be reused after its renderer dies. Saved drafts reopen from the list.
                            close()
                            return true
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onShowFileChooser(
                            webView: WebView,
                            filePathCallback: ValueCallback<Array<Uri>>,
                            fileChooserParams: FileChooserParams,
                        ): Boolean {
                            if (!checkActor() || origin.navigation(webView.url, false) != ArticleNavigation.EDITOR) return false
                            if (pendingFile != null) {
                                filePathCallback.onReceiveValue(null)
                                return true
                            }
                            val types = fileChooserParams.acceptTypes.map { it.substringBefore('/') }
                                .filter { it == "image" || it == "video" }.toSet()
                                .ifEmpty { setOf("image", "video") }
                            pendingFile = ArticleFileRequest(webView, filePathCallback, types)
                            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                                addCategory(Intent.CATEGORY_OPENABLE)
                                type = types.singleOrNull()?.let { "$it/*" } ?: "*/*"
                                putExtra(Intent.EXTRA_MIME_TYPES, types.map { "$it/*" }.toTypedArray())
                                putExtra(Intent.EXTRA_ALLOW_MULTIPLE, fileChooserParams.mode == FileChooserParams.MODE_OPEN_MULTIPLE)
                            }
                            try {
                                picker.launch(intent)
                            } catch (_: ActivityNotFoundException) {
                                pendingFile = null
                                filePathCallback.onReceiveValue(null)
                            }
                            return true
                        }
                    }
                    cookieOwner = articleCookies.open(origin)
                    view = this
                }
            },
            update = { mounted ->
                val interactive = top && status == ArticlePageStatus.OPEN
                mounted.importantForAccessibility = if (interactive) View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
                    else View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            },
            onRelease = { released ->
                pendingFile?.callback?.onReceiveValue(null)
                pendingFile = null
                released.stopLoading()
                released.clearHistory()
                released.destroy()
                if (view === released) {
                    cookieOwner?.let(articleCookies::close)
                    cookieOwner = null
                    view = null
                }
            },
        )
        if (status != ArticlePageStatus.OPEN) ArticleEditorNotice(
            waiting = status == ArticlePageStatus.CONNECTING,
            retry = { attempt += 1 },
            onClose = close,
        )
    }
}

@Composable
private fun ArticleEditorNotice(waiting: Boolean, retry: (() -> Unit)?, onClose: () -> Unit) {
    Box(
        Modifier.fillMaxSize().background(ArtVennDesign.colors.getValue("background-page"))
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        // Descendant buttons receive the gesture before blocking the renderer below.
                        awaitPointerEvent(PointerEventPass.Final).changes.forEach { it.consume() }
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(Modifier.padding(ArtVennDesign.spacing.getValue(6)), horizontalAlignment = Alignment.CenterHorizontally) {
            if (waiting) CircularProgressIndicator()
            Text(
                stringResource(if (waiting) R.string.article_editor_loading else R.string.article_editor_unavailable),
                color = ArtVennDesign.colors.getValue("text-primary"),
            )
            if (!waiting && retry != null) TextButton(onClick = retry) { Text(stringResource(R.string.retry)) }
            TextButton(onClick = onClose) { Text(stringResource(R.string.article_editor_return)) }
        }
    }
}

private suspend fun CookieManager.removeArticleSession(origin: ArticleEditorOrigin): Boolean =
    setArticleCookie(origin, "$SESSION_COOKIE_NAME=; Max-Age=0")

private suspend fun CookieManager.writeArticleSession(origin: ArticleEditorOrigin, credential: SessionCredential): Boolean =
    setArticleCookie(origin, "$SESSION_COOKIE_NAME=${credential.value}")

private suspend fun CookieManager.setArticleCookie(origin: ArticleEditorOrigin, cookie: String): Boolean =
    suspendCoroutine { continuation ->
        val attributes = "Path=/; HttpOnly; SameSite=Lax${if (origin.secure) "; Secure" else ""}"
        setCookie(origin.baseUrl, "$cookie; $attributes") { accepted -> continuation.resume(accepted) }
    }
