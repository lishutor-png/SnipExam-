package com.example.ui.screens.scanner

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FlashlightOff
import androidx.compose.material.icons.filled.FlashlightOn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.qr.QrDiagnosticStage
import com.example.domain.qr.QrErrorReason
import com.example.ui.theme.brandColors
import com.google.mlkit.vision.barcode.BarcodeScannerOptions
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.common.InputImage
import java.util.concurrent.Executors

@kotlin.OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QrScannerScreen(
    viewModel: QrScannerViewModel,
    onQrVerified: () -> Unit,
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val hasFlashHardware = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FLASH)
    }
    var cameraSupportsFlash by remember { mutableStateOf(hasFlashHardware) }

    val lifecycleOwner = LocalLifecycleOwner.current
    var hasCameraPermission by remember {
        mutableStateOf(
            runCatching {
                ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                    PackageManager.PERMISSION_GRANTED
            }.getOrDefault(false)
        )
    }

    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                hasCameraPermission = runCatching {
                    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                        PackageManager.PERMISSION_GRANTED
                }.getOrDefault(false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            runCatching { permissionLauncher.launch(Manifest.permission.CAMERA) }
        }
    }

    LaunchedEffect(uiState.verifiedNavigateReady) {
        if (uiState.verifiedNavigateReady) {
            viewModel.consumeVerifiedNavigation()
            onQrVerified()
        }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.nav_scan_qr),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                navigationIcon = {
                    IconButton(
                        onClick = onNavigateBack,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("btn_back_scanner")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_navigate_back)
                        )
                    }
                },
                actions = {
                    if (hasCameraPermission && hasFlashHardware && cameraSupportsFlash) {
                        IconButton(
                            onClick = viewModel::toggleTorch,
                            modifier = Modifier
                                .minimumInteractiveComponentSize()
                                .testTag("btn_toggle_torch")
                        ) {
                            Icon(
                                imageVector = if (uiState.isTorchEnabled) {
                                    Icons.Filled.FlashlightOff
                                } else {
                                    Icons.Filled.FlashlightOn
                                },
                                contentDescription = stringResource(
                                    if (uiState.isTorchEnabled) {
                                        R.string.qr_scan_torch_off
                                    } else {
                                        R.string.qr_scan_torch_on
                                    }
                                )
                            )
                        }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.brandColors.headerEnd,
                    titleContentColor = MaterialTheme.brandColors.headerContent,
                    navigationIconContentColor = MaterialTheme.brandColors.headerContent,
                    actionIconContentColor = MaterialTheme.brandColors.headerContent
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (!hasCameraPermission) {
                CameraPermissionPrompt(
                    onRequestPermission = {
                        runCatching { permissionLauncher.launch(Manifest.permission.CAMERA) }
                    },
                    onOpenSettings = {
                        runCatching {
                            val intent = Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.fromParts("package", context.packageName, null)
                            )
                            context.startActivity(intent)
                        }
                    }
                )
            } else {
                CameraQrPreviewContent(
                    isScanningActive = uiState.isScanningActive,
                    isTorchEnabled = uiState.isTorchEnabled,
                    isProcessing = uiState.isProcessing,
                    errorReason = uiState.errorReason,
                    diagnosticStage = uiState.diagnosticStage,
                    diagnosticDetail = uiState.diagnosticDetail,
                    onFlashAvailabilityChanged = { supported -> cameraSupportsFlash = supported },
                    onBarcodeDetected = viewModel::onBarcodeDetected,
                    onRetryScan = viewModel::resumeScanning
                )
            }
        }
    }
}

@Composable
private fun CameraPermissionPrompt(
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Card(
            modifier = Modifier
                .widthIn(max = 480.dp)
                .fillMaxWidth()
                .testTag("camera_permission_card"),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.primaryContainer
                ) {
                    Icon(
                        imageVector = Icons.Filled.CameraAlt,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(16.dp)
                            .size(36.dp)
                    )
                }

                Text(
                    text = stringResource(R.string.qr_permission_title),
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center
                )
                Text(
                    text = stringResource(R.string.qr_permission_desc),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )

                Button(
                    onClick = onRequestPermission,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("btn_grant_camera"),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.brandColors.ctaContainer,
                        contentColor = MaterialTheme.brandColors.ctaContent
                    )
                ) {
                    Text(stringResource(R.string.qr_permission_btn))
                }

                OutlinedButton(
                    onClick = onOpenSettings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .minimumInteractiveComponentSize()
                ) {
                    Text(stringResource(R.string.qr_permission_settings_btn))
                }
            }
        }
    }
}

@OptIn(ExperimentalGetImage::class)
@Composable
private fun CameraQrPreviewContent(
    isScanningActive: Boolean,
    isTorchEnabled: Boolean,
    isProcessing: Boolean,
    errorReason: QrErrorReason?,
    diagnosticStage: QrDiagnosticStage?,
    diagnosticDetail: String?,
    onFlashAvailabilityChanged: (Boolean) -> Unit,
    onBarcodeDetected: (String) -> Unit,
    onRetryScan: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cameraExecutor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember { PreviewView(context) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var isCameraReady by remember { mutableStateOf(false) }
    var cameraUnavailable by remember { mutableStateOf(false) }
    var cameraBindAttempt by remember { mutableStateOf(0) }
    val currentScanningActive by rememberUpdatedState(isScanningActive)
    val currentOnBarcodeDetected by rememberUpdatedState(onBarcodeDetected)
    val currentOnFlashAvailabilityChanged by rememberUpdatedState(onFlashAvailabilityChanged)

    val barcodeScanner = remember {
        runCatching {
            val options = BarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .build()
            BarcodeScanning.getClient(options)
        }.getOrNull()
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { barcodeScanner?.close() }
            runCatching { cameraExecutor.shutdown() }
        }
    }

    LaunchedEffect(boundCamera, isTorchEnabled) {
        runCatching {
            val cam = boundCamera ?: return@runCatching
            if (cam.cameraInfo.hasFlashUnit()) {
                cam.cameraControl.enableTorch(isTorchEnabled)
            }
        }
    }

    DisposableEffect(lifecycleOwner, cameraBindAttempt) {
        val hasCameraFeature = runCatching {
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
        }.getOrDefault(false)

        if (!hasCameraFeature || barcodeScanner == null) {
            isCameraReady = false
            cameraUnavailable = true
            currentOnFlashAvailabilityChanged(false)
            return@DisposableEffect onDispose { }
        }

        isCameraReady = false
        cameraUnavailable = false
        val cameraProviderFuture = runCatching {
            ProcessCameraProvider.getInstance(context)
        }.getOrElse {
            isCameraReady = false
            cameraUnavailable = true
            currentOnFlashAvailabilityChanged(false)
            return@DisposableEffect onDispose { }
        }

        val listener = Runnable {
            val bindResult = runCatching {
                val cameraProvider = cameraProviderFuture.get()
                val preview = Preview.Builder().build().apply {
                    setSurfaceProvider(previewView.surfaceProvider)
                }

                val imageAnalysis = ImageAnalysis.Builder()
                    .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                    .build()

                imageAnalysis.setAnalyzer(cameraExecutor) { imageProxy ->
                    val mediaImage = imageProxy.image
                    if (mediaImage == null || !currentScanningActive) {
                        imageProxy.close()
                        return@setAnalyzer
                    }

                    val processStarted = runCatching {
                        val inputImage = InputImage.fromMediaImage(
                            mediaImage,
                            imageProxy.imageInfo.rotationDegrees
                        )
                        barcodeScanner.process(inputImage)
                            .addOnSuccessListener { barcodes ->
                                val firstValue = barcodes.firstOrNull { !it.rawValue.isNullOrBlank() }?.rawValue
                                if (firstValue != null && currentScanningActive) {
                                    currentOnBarcodeDetected(firstValue)
                                }
                            }
                            .addOnCompleteListener {
                                imageProxy.close()
                            }
                    }.isSuccess
                    if (!processStarted) {
                        runCatching { imageProxy.close() }
                    }
                }

                cameraProvider.unbindAll()
                val camera = cameraProvider.bindToLifecycle(
                    lifecycleOwner,
                    CameraSelector.DEFAULT_BACK_CAMERA,
                    preview,
                    imageAnalysis
                )
                boundCamera = camera
                currentOnFlashAvailabilityChanged(camera.cameraInfo.hasFlashUnit())
                isCameraReady = true
            }
            if (bindResult.isFailure) {
                isCameraReady = false
                cameraUnavailable = true
                currentOnFlashAvailabilityChanged(false)
            }
        }
        runCatching {
            cameraProviderFuture.addListener(listener, ContextCompat.getMainExecutor(context))
        }.onFailure {
            isCameraReady = false
            cameraUnavailable = true
            currentOnFlashAvailabilityChanged(false)
        }

        onDispose {
            runCatching {
                if (cameraProviderFuture.isDone) {
                    cameraProviderFuture.get().unbindAll()
                }
            }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        AndroidView(
            factory = { previewView },
            modifier = Modifier.fillMaxSize()
        )

        // 4-sided dimmed scrim & crisp corner reticle
        ScannerReticleOverlay(
            accentColor = MaterialTheme.brandColors.goldAccent,
            modifier = Modifier.fillMaxSize()
        )

        if (!isCameraReady && !cameraUnavailable) {
            Surface(
                shape = MaterialTheme.shapes.medium,
                color = Color.Black.copy(alpha = 0.72f),
                modifier = Modifier
                    .align(Alignment.Center)
                    .testTag("qr_camera_loading")
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        color = MaterialTheme.brandColors.goldAccent,
                        strokeWidth = 2.5.dp
                    )
                    Text(
                        text = stringResource(R.string.qr_camera_initializing),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White
                    )
                }
            }
        }

        if (cameraUnavailable) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Card(
                    modifier = Modifier
                        .widthIn(max = 460.dp)
                        .fillMaxWidth()
                        .testTag("qr_camera_unavailable_card"),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(36.dp)
                        )
                        Text(
                            text = stringResource(R.string.qr_camera_unavailable_title),
                            style = MaterialTheme.typography.titleLarge,
                            textAlign = TextAlign.Center
                        )
                        Text(
                            text = stringResource(R.string.qr_camera_unavailable_desc),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center
                        )
                        Button(
                            onClick = { cameraBindAttempt++ },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(48.dp)
                                .minimumInteractiveComponentSize()
                        ) {
                            Text(stringResource(R.string.qr_camera_retry_btn))
                        }
                    }
                }
            }
        } else {
            // Bottom instruction, processing, or QR error card
            Column(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .widthIn(max = 560.dp)
                    .fillMaxWidth()
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (isProcessing) {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = MaterialTheme.colorScheme.surface,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(24.dp))
                            Text(
                                text = stringResource(R.string.qr_processing_label),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    }
                } else if (errorReason != null) {
                    QrErrorCard(
                        errorReason = errorReason,
                        diagnosticStage = diagnosticStage,
                        diagnosticDetail = diagnosticDetail,
                        onRetryScan = onRetryScan
                    )
                } else {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = Color.Black.copy(alpha = 0.72f),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = stringResource(R.string.qr_scan_instruction),
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(4.dp))
            }
        }
    }
}

@Composable
internal fun QrErrorCard(
    errorReason: QrErrorReason,
    diagnosticStage: QrDiagnosticStage?,
    diagnosticDetail: String?,
    onRetryScan: () -> Unit,
    modifier: Modifier = Modifier
) {
    val errorText = when (errorReason) {
        QrErrorReason.INVALID_FORMAT -> stringResource(R.string.qr_error_invalid_format)
        QrErrorReason.UNSUPPORTED_URL -> stringResource(R.string.qr_error_unsupported_url)
        QrErrorReason.EMPTY_OR_INVALID_CODE -> stringResource(R.string.qr_error_empty_code)
        QrErrorReason.UNKNOWN_KEY_ID -> stringResource(R.string.qr_error_unknown_key_id)
        QrErrorReason.DECRYPTION_FAILED -> stringResource(R.string.qr_error_decryption_failed)
    }

    val diagnosticMessage = if (diagnosticStage != null) {
        val diagCode = if (!diagnosticDetail.isNullOrBlank()) {
            "${diagnosticStage.name} ($diagnosticDetail)"
        } else {
            diagnosticStage.name
        }
        stringResource(R.string.qr_error_diagnostic_label, diagCode)
    } else {
        stringResource(R.string.qr_error_diagnostic_unavailable)
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("qr_error_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
    ) {
        Column(
            modifier = Modifier
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(imageVector = Icons.Filled.ErrorOutline, contentDescription = null)
                Text(
                    text = stringResource(R.string.qr_error_title),
                    style = MaterialTheme.typography.titleMedium
                )
            }
            Text(
                text = errorText,
                style = MaterialTheme.typography.bodyMedium
            )
            Surface(
                shape = MaterialTheme.shapes.small,
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = diagnosticMessage,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("qr_error_diagnostic")
                )
            }
            FilledTonalButton(
                onClick = onRetryScan,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .minimumInteractiveComponentSize()
                    .testTag("btn_rescan_qr")
            ) {
                Text(stringResource(R.string.qr_error_rescan_btn))
            }
        }
    }
}

@Composable
private fun ScannerReticleOverlay(
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val boxSize = minOf(size.width, size.height) * 0.64f
        val left = (size.width - boxSize) / 2f
        val top = ((size.height - boxSize) / 2f - size.height * 0.06f).coerceAtLeast(24f)
        val right = left + boxSize
        val bottom = (top + boxSize).coerceAtMost(size.height - 24f)
        val actualHeight = (bottom - top).coerceAtLeast(1f)
        val cornerLen = boxSize * 0.16f
        val strokeW = 10f
        val scrimColor = Color.Black.copy(alpha = 0.48f)

        // Dim all 4 sides outside the centered scan square
        drawRect(
            color = scrimColor,
            topLeft = Offset.Zero,
            size = androidx.compose.ui.geometry.Size(size.width, top)
        )
        drawRect(
            color = scrimColor,
            topLeft = Offset(0f, bottom),
            size = androidx.compose.ui.geometry.Size(size.width, (size.height - bottom).coerceAtLeast(0f))
        )
        drawRect(
            color = scrimColor,
            topLeft = Offset(0f, top),
            size = androidx.compose.ui.geometry.Size(left, actualHeight)
        )
        drawRect(
            color = scrimColor,
            topLeft = Offset(right, top),
            size = androidx.compose.ui.geometry.Size((size.width - right).coerceAtLeast(0f), actualHeight)
        )

        // Subtle inner guide border
        drawRect(
            color = Color.White.copy(alpha = 0.35f),
            topLeft = Offset(left, top),
            size = androidx.compose.ui.geometry.Size(boxSize, actualHeight),
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2f)
        )

        // Top-Left
        drawLine(accentColor, Offset(left, top), Offset(left + cornerLen, top), strokeW, StrokeCap.Round)
        drawLine(accentColor, Offset(left, top), Offset(left, top + cornerLen), strokeW, StrokeCap.Round)
        // Top-Right
        drawLine(accentColor, Offset(right - cornerLen, top), Offset(right, top), strokeW, StrokeCap.Round)
        drawLine(accentColor, Offset(right, top), Offset(right, top + cornerLen), strokeW, StrokeCap.Round)
        // Bottom-Left
        drawLine(accentColor, Offset(left, bottom - cornerLen), Offset(left, bottom), strokeW, StrokeCap.Round)
        drawLine(accentColor, Offset(left, bottom), Offset(left + cornerLen, bottom), strokeW, StrokeCap.Round)
        // Bottom-Right
        drawLine(accentColor, Offset(right - cornerLen, bottom), Offset(right, bottom), strokeW, StrokeCap.Round)
        drawLine(accentColor, Offset(right, bottom - cornerLen), Offset(right, bottom), strokeW, StrokeCap.Round)
    }
}
