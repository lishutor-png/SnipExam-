package com.example.ui.screens.webview

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.SslErrorHandler
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.PhonelinkLock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenshotMonitor
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.TimerOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.security.ExamUrlAllowlist
import com.example.security.ExamLockState
import com.example.ui.theme.brandColors

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ExamWebViewScreen(
    viewModel: ExamWebViewViewModel,
    onFinishExamClick: () -> Unit,
    onSessionMissing: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? Activity
    val lifecycleOwner = LocalLifecycleOwner.current
    val snackbarHostState = remember { SnackbarHostState() }

    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var filePathCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }

    val blockedUrlMsg = stringResource(R.string.exam_blocked_url_msg)
    val backBlockedMsg = stringResource(R.string.exam_back_blocked_msg)

    val fileChooserLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        viewModel.setInternalPickerActive(false)
        val callback = filePathCallback
        filePathCallback = null
        callback?.onReceiveValue(if (uris.isEmpty()) null else uris.toTypedArray())
    }

    // Monitor live network state without dropping active session
    DisposableEffect(context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        viewModel.setNetworkOnline(isNetworkAvailable(cm))

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                viewModel.setNetworkOnline(true)
            }

            override fun onLost(network: Network) {
                viewModel.setNetworkOnline(isNetworkAvailable(cm))
            }
        }
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        runCatching { cm?.registerNetworkCallback(request, callback) }

        onDispose {
            runCatching { cm?.unregisterNetworkCallback(callback) }
        }
    }

    // Refresh lock state, FLAG_SECURE, and multi-window status on resume
    val activityLifecycleOwner = (context as? androidx.lifecycle.LifecycleOwner) ?: lifecycleOwner
    DisposableEffect(activityLifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> viewModel.onResumeSession(activity)
                Lifecycle.Event.ON_STOP -> runCatching { CookieManager.getInstance().flush() }
                else -> Unit
            }
        }
        activityLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { activityLifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(uiState.blockedNavigationMessage) {
        if (uiState.blockedNavigationMessage) {
            snackbarHostState.showSnackbar(blockedUrlMsg)
            viewModel.dismissBlockedUrlMessage()
        }
    }

    LaunchedEffect(uiState.backBlockedMessage) {
        if (uiState.backBlockedMessage) {
            snackbarHostState.showSnackbar(backBlockedMsg)
            viewModel.dismissBackBlockedMessage()
        }
    }

    // Restrict hardware/gesture Back button during exam
    BackHandler(enabled = true) {
        val webView = webViewRef
        if (webView != null && webView.canGoBack()) {
            val backItemUrl = webView.copyBackForwardList().let { list ->
                if (list.currentIndex > 0) list.getItemAtIndex(list.currentIndex - 1)?.url else null
            }
            if (!backItemUrl.isNullOrBlank() &&
                backItemUrl != "about:blank" &&
                ExamUrlAllowlist.isAllowedNavigationUrl(backItemUrl)
            ) {
                webView.goBack()
            } else {
                viewModel.onBackBlocked()
            }
        } else {
            viewModel.onBackBlocked()
        }
    }

    val session = uiState.session
    if (session == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = stringResource(R.string.exit_session_missing),
                    style = MaterialTheme.typography.titleMedium
                )
                Button(onClick = onSessionMissing) {
                    Text(stringResource(R.string.nav_home))
                }
            }
        }
        return
    }

    if (uiState.showTimeExpiredDialog) {
        AlertDialog(
            onDismissRequest = viewModel::dismissTimeExpiredDialog,
            icon = {
                Icon(
                    imageVector = Icons.Filled.TimerOff,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error
                )
            },
            title = {
                Text(stringResource(R.string.exam_time_expired_title))
            },
            text = {
                Text(stringResource(R.string.exam_time_expired_body))
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.dismissTimeExpiredDialog()
                        val bundle = Bundle()
                        webViewRef?.saveState(bundle)
                        viewModel.savedWebViewState = bundle
                        onFinishExamClick()
                    },
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .testTag("btn_time_expired_finish"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.brandColors.ctaContainer,
                        contentColor = MaterialTheme.brandColors.ctaContent
                    )
                ) {
                    Text(stringResource(R.string.exam_time_expired_go_finish))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = viewModel::dismissTimeExpiredDialog,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text(stringResource(R.string.exam_time_expired_stay_submit))
                }
            }
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        contentWindowInsets = WindowInsets(0, 0, 0, 0)
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .navigationBarsPadding()
                .imePadding()
        ) {
            // Top Exam Control Header (Royal Blue, zero address bar)
            ExamWebViewTopBar(
                remainingSeconds = uiState.remainingSeconds,
                hasCountdownTarget = uiState.hasCountdownTarget,
                isTimeExpired = uiState.isTimeExpired,
                lockState = uiState.lockState,
                isScreenCaptureBlocked = uiState.isScreenCaptureBlocked,
                isOnline = uiState.isOnline,
                onReloadClick = { reloadOrLoadExam(webViewRef, session.examUrl) },
                onFinishClick = {
                    val bundle = Bundle()
                    webViewRef?.saveState(bundle)
                    viewModel.savedWebViewState = bundle
                    onFinishExamClick()
                }
            )

            if (uiState.isLoading) {
                LinearProgressIndicator(
                    progress = { (uiState.loadProgress.coerceIn(0, 100)) / 100f },
                    modifier = Modifier.fillMaxWidth(),
                    color = MaterialTheme.brandColors.goldAccent
                )
            }

            // Time-expired alert banner (Forms NOT auto-submitted reminder)
            AnimatedVisibility(visible = uiState.isTimeExpired) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("exam_time_expired_banner")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.TimerOff,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.exam_time_expired_banner),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            // Pinning not active reminder (honest lock status + unexpected unpin alert)
            AnimatedVisibility(visible = uiState.lockState == ExamLockState.UNPINNED) {
                Surface(
                    color = if (uiState.wasUnpinnedUnexpectedly) {
                        MaterialTheme.colorScheme.errorContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                    contentColor = if (uiState.wasUnpinnedUnexpectedly) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("exam_pinning_banner")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = stringResource(
                                if (uiState.wasUnpinnedUnexpectedly) {
                                    R.string.exam_unpinned_alert_banner
                                } else {
                                    R.string.exam_pinning_prompt_banner
                                }
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = { viewModel.requestPinning(activity) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(stringResource(R.string.exam_btn_activate_pinning))
                        }
                    }
                }
            }

            // Multi-window / split-screen warning
            AnimatedVisibility(visible = uiState.isMultiWindowMode) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("exam_multi_window_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.WarningAmber,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(R.string.exam_multi_window_banner),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            // Violation banner if student left app, unpinned screen, or opened split-screen
            AnimatedVisibility(visible = session.totalViolationCount > 0) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("exam_violation_banner")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.WarningAmber,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = stringResource(
                                R.string.exam_violation_banner,
                                session.totalViolationCount
                            ),
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            // Offline warning banner (keeps WebView & session alive)
            AnimatedVisibility(visible = !uiState.isOnline) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("exam_offline_banner")
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CloudOff,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = stringResource(R.string.exam_offline_banner),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        TextButton(
                            onClick = { reloadOrLoadExam(webViewRef, session.examUrl) },
                            modifier = Modifier.minimumInteractiveComponentSize()
                        ) {
                            Text(stringResource(R.string.exam_btn_reload))
                        }
                    }
                }
            }

            // WebView Container
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) {
                AndroidView(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("exam_webview"),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )

                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = true
                                loadWithOverviewMode = true
                                useWideViewPort = true
                                builtInZoomControls = true
                                displayZoomControls = false
                                allowFileAccess = false
                                allowContentAccess = false
                                @Suppress("DEPRECATION")
                                allowFileAccessFromFileURLs = false
                                @Suppress("DEPRECATION")
                                allowUniversalAccessFromFileURLs = false
                                setSupportMultipleWindows(false)
                                mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                    safeBrowsingEnabled = true
                                }
                            }

                            val cookieManager = CookieManager.getInstance()
                            cookieManager.setAcceptCookie(true)
                            cookieManager.setAcceptThirdPartyCookies(this, true)

                            setDownloadListener { _, _, _, _, _ ->
                                viewModel.onBlockedUrlAttempt()
                            }

                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?
                                ): Boolean {
                                    val targetUrl = request?.url?.toString()
                                    return if (ExamUrlAllowlist.isAllowedNavigationUrl(targetUrl)) {
                                        false
                                    } else {
                                        viewModel.onBlockedUrlAttempt()
                                        true
                                    }
                                }

                                override fun onPageStarted(
                                    view: WebView?,
                                    url: String?,
                                    favicon: Bitmap?
                                ) {
                                    viewModel.onPageStarted()
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    runCatching { CookieManager.getInstance().flush() }
                                    viewModel.onPageFinished()
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        viewModel.onPageLoadError()
                                    }
                                }

                                override fun onReceivedSslError(
                                    view: WebView?,
                                    handler: SslErrorHandler?,
                                    error: SslError?
                                ) {
                                    handler?.cancel()
                                    viewModel.onPageLoadError()
                                }
                            }

                            webChromeClient = object : WebChromeClient() {
                                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                    viewModel.onProgressChanged(newProgress)
                                }

                                override fun onShowFileChooser(
                                    webView: WebView?,
                                    callback: ValueCallback<Array<Uri>>?,
                                    fileChooserParams: FileChooserParams?
                                ): Boolean {
                                    filePathCallback?.onReceiveValue(null)
                                    filePathCallback = callback
                                    viewModel.setInternalPickerActive(true)
                                    val mimeTypes = resolveMimeTypes(fileChooserParams?.acceptTypes)
                                    val launched = runCatching {
                                        fileChooserLauncher.launch(mimeTypes)
                                    }
                                    if (launched.isFailure) {
                                        viewModel.setInternalPickerActive(false)
                                        filePathCallback?.onReceiveValue(null)
                                        filePathCallback = null
                                        return false
                                    }
                                    return true
                                }
                            }

                            val savedBundle = viewModel.savedWebViewState
                            if (savedBundle != null) {
                                restoreState(savedBundle)
                            } else {
                                loadUrl(session.examUrl)
                            }
                            webViewRef = this
                        }
                    }
                )

                // Non-blocking loading indicator pill while initial/form page loads
                if (uiState.isLoading && !uiState.hasLoadError) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 12.dp)
                            .testTag("exam_webview_loading_pill")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp
                            )
                            Text(
                                text = stringResource(R.string.exam_webview_loading),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }

                // Friendly error overlay with Retry button
                if (uiState.hasLoadError) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.background)
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                            elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
                        ) {
                            Column(
                                modifier = Modifier.padding(24.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.CloudOff,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(40.dp)
                                )
                                Text(
                                    text = stringResource(R.string.exam_load_error_title),
                                    style = MaterialTheme.typography.titleLarge
                                )
                                Text(
                                    text = stringResource(R.string.exam_load_error_desc),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Button(
                                    onClick = { reloadOrLoadExam(webViewRef, session.examUrl) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(50.dp)
                                        .testTag("btn_retry_webview")
                                ) {
                                    Text(stringResource(R.string.exam_btn_retry))
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            filePathCallback?.onReceiveValue(null)
            filePathCallback = null
            webViewRef?.let { wv ->
                val bundle = Bundle()
                wv.saveState(bundle)
                viewModel.savedWebViewState = bundle
                wv.stopLoading()
                wv.destroy()
            }
            webViewRef = null
        }
    }
}

@Composable
private fun ExamWebViewTopBar(
    remainingSeconds: Long,
    hasCountdownTarget: Boolean,
    isTimeExpired: Boolean,
    lockState: ExamLockState,
    isScreenCaptureBlocked: Boolean,
    isOnline: Boolean,
    onReloadClick: () -> Unit,
    onFinishClick: () -> Unit
) {
    val brand = MaterialTheme.brandColors

    Surface(
        color = brand.headerEnd,
        contentColor = brand.headerContent,
        shadowElevation = 0.dp
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            val isVeryCompact = maxWidth < 360.dp

            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        if (!isVeryCompact) {
                            Text(
                                text = stringResource(R.string.app_name),
                                style = MaterialTheme.typography.titleSmall,
                                color = brand.headerContent,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("exam_brand_title")
                            )
                        }
                        Text(
                            text = stringResource(
                                if (isTimeExpired) {
                                    R.string.exam_status_time_expired
                                } else {
                                    R.string.exam_status_in_progress
                                }
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isTimeExpired) brand.goldAccent else brand.headerContent.copy(alpha = 0.90f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.testTag("exam_status_text")
                        )
                    }

                    // Prominent readable countdown timer
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (isTimeExpired) {
                            MaterialTheme.colorScheme.error
                        } else {
                            brand.headerContent.copy(alpha = 0.16f)
                        }
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Icon(
                                imageVector = if (isTimeExpired) Icons.Filled.TimerOff else Icons.Filled.Timer,
                                contentDescription = stringResource(R.string.exam_timer_remaining_label),
                                tint = if (isTimeExpired) Color.White else brand.goldAccent,
                                modifier = Modifier.size(16.dp)
                            )
                            Text(
                                text = if (hasCountdownTarget) formatDuration(remainingSeconds) else "--:--",
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontWeight = FontWeight.Bold,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = Color.White,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.testTag("exam_timer_text")
                            )
                        }
                    }

                    IconButton(
                        onClick = onReloadClick,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("btn_reload_webview")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = stringResource(R.string.exam_btn_reload),
                            tint = brand.headerContent
                        )
                    }

                    Button(
                        onClick = onFinishClick,
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("btn_finish_exam"),
                        shape = RoundedCornerShape(12.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = brand.goldAccent,
                            contentColor = Color(0xFF1F1600)
                        )
                    ) {
                        Text(
                            text = stringResource(R.string.exam_btn_finish),
                            style = MaterialTheme.typography.labelLarge,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                // Single-line scrollable lock state + FLAG_SECURE + connection badge strip
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val (lockIcon, lockLabel) = when (lockState) {
                        ExamLockState.LOCK_TASK_ACTIVE -> Icons.Filled.Lock to stringResource(R.string.exam_lock_full)
                        ExamLockState.SCREEN_PINNING_ACTIVE -> Icons.Filled.PhonelinkLock to stringResource(R.string.exam_lock_pinned)
                        ExamLockState.UNPINNED -> Icons.Filled.LockOpen to stringResource(R.string.exam_lock_none)
                    }

                    Surface(
                        shape = RoundedCornerShape(50),
                        color = brand.headerContent.copy(alpha = 0.16f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = lockIcon,
                                contentDescription = null,
                                tint = brand.headerContent,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = lockLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = brand.headerContent,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.testTag("exam_lock_status_pill")
                            )
                        }
                    }

                    if (isScreenCaptureBlocked) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = brand.headerContent.copy(alpha = 0.16f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.ScreenshotMonitor,
                                    contentDescription = null,
                                    tint = brand.goldAccent,
                                    modifier = Modifier.size(12.dp)
                                )
                                Text(
                                    text = stringResource(R.string.exam_flag_secure_active),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = brand.headerContent,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.testTag("exam_flag_secure_pill")
                                )
                            }
                        }
                    }

                    Surface(
                        shape = RoundedCornerShape(50),
                        color = brand.headerContent.copy(alpha = 0.16f)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(6.dp)
                                    .clip(CircleShape)
                                    .background(if (isOnline) Color(0xFF34D399) else Color(0xFFF87171))
                            )
                            Icon(
                                imageVector = if (isOnline) Icons.Filled.Wifi else Icons.Filled.CloudOff,
                                contentDescription = null,
                                tint = brand.headerContent,
                                modifier = Modifier.size(12.dp)
                            )
                            Text(
                                text = stringResource(
                                    if (isOnline) R.string.exam_net_online else R.string.exam_net_offline
                                ),
                                style = MaterialTheme.typography.labelSmall,
                                color = brand.headerContent,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatDuration(totalSeconds: Long): String {
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format("%02d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%02d:%02d", minutes, seconds)
    }
}

private fun isNetworkAvailable(cm: ConnectivityManager?): Boolean {
    cm ?: return false
    val active = cm.activeNetwork ?: return false
    val caps = cm.getNetworkCapabilities(active) ?: return false
    return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
}

private fun reloadOrLoadExam(webView: WebView?, examUrl: String) {
    webView ?: return
    val currentUrl = webView.url
    if (currentUrl.isNullOrBlank() || currentUrl == "about:blank") {
        webView.loadUrl(examUrl)
    } else {
        webView.reload()
    }
}

private fun resolveMimeTypes(rawAcceptTypes: Array<String>?): Array<String> {
    if (rawAcceptTypes.isNullOrEmpty()) return arrayOf("*/*")
    val resolved = LinkedHashSet<String>()
    rawAcceptTypes
        .flatMap { it.split(',') }
        .map { it.trim().lowercase() }
        .filter { it.isNotBlank() }
        .forEach { token ->
            when {
                token == "*/*" -> resolved.add("*/*")
                token.contains('/') && !token.contains(' ') -> resolved.add(token)
                token == ".pdf" -> resolved.add("application/pdf")
                token == ".jpg" || token == ".jpeg" -> resolved.add("image/jpeg")
                token == ".png" -> resolved.add("image/png")
                token == ".webp" -> resolved.add("image/webp")
                token == ".doc" -> resolved.add("application/msword")
                token == ".docx" -> resolved.add("application/vnd.openxmlformats-officedocument.wordprocessingml.document")
                token == ".xls" -> resolved.add("application/vnd.ms-excel")
                token == ".xlsx" -> resolved.add("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet")
                token == ".ppt" -> resolved.add("application/vnd.ms-powerpoint")
                token == ".pptx" -> resolved.add("application/vnd.openxmlformats-officedocument.presentationml.presentation")
                token == ".txt" -> resolved.add("text/plain")
                token.startsWith(".") -> return arrayOf("*/*")
            }
        }
    return if (resolved.isEmpty()) arrayOf("*/*") else resolved.toTypedArray()
}
