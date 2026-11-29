package com.example.ui.screens.recovery

import android.app.Activity
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.qr.ExamPlatform
import com.example.ui.components.SecurityStatusBanner
import com.example.ui.theme.brandColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionRecoveryScreen(
    viewModel: SessionRecoveryViewModel,
    onResumeToExam: () -> Unit,
    onGoToExitExam: () -> Unit,
    onNavigateHome: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? Activity
    val fallbackLifecycle = LocalLifecycleOwner.current
    val lifecycleOwner = (context as? LifecycleOwner) ?: fallbackLifecycle

    BackHandler(enabled = true) {
        onNavigateHome()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshSecurity()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(uiState.navigateToExam) {
        if (uiState.navigateToExam) {
            viewModel.consumeNavigateToExam()
            onResumeToExam()
        }
    }

    LaunchedEffect(uiState.navigateHome) {
        if (uiState.navigateHome) {
            viewModel.consumeNavigateHome()
            onNavigateHome()
        }
    }

    if (uiState.showPinningDialog) {
        AlertDialog(
            onDismissRequest = viewModel::dismissPinningDialog,
            title = { Text(stringResource(R.string.confirm_pinning_dialog_title)) },
            text = { Text(stringResource(R.string.confirm_pinning_dialog_body)) },
            confirmButton = {
                Button(
                    onClick = { viewModel.confirmPinningAndResume(activity) },
                    modifier = Modifier.minimumInteractiveComponentSize(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.brandColors.ctaContainer,
                        contentColor = MaterialTheme.brandColors.ctaContent
                    )
                ) {
                    Text(stringResource(R.string.confirm_pinning_dialog_proceed))
                }
            },
            dismissButton = {
                TextButton(
                    onClick = viewModel::dismissPinningDialog,
                    modifier = Modifier.minimumInteractiveComponentSize()
                ) {
                    Text(stringResource(R.string.confirm_pinning_dialog_cancel))
                }
            }
        )
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.nav_session_recovery),
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.brandColors.headerEnd,
                    titleContentColor = MaterialTheme.brandColors.headerContent
                )
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                val session = uiState.session
                if (session == null) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                text = stringResource(R.string.exit_session_missing),
                                style = MaterialTheme.typography.titleMedium
                            )
                            Button(
                                onClick = onNavigateHome,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp)
                            ) {
                                Text(stringResource(R.string.nav_home))
                            }
                        }
                    }
                } else if (uiState.isCorrupted) {
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("recovery_corrupted_card"),
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Icon(imageVector = Icons.Filled.ErrorOutline, contentDescription = null)
                                Text(
                                    text = stringResource(R.string.recovery_corrupted_title),
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                            Text(
                                text = stringResource(R.string.recovery_corrupted_body),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Button(
                                onClick = { viewModel.clearCorruptedAndGoHome(activity) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp)
                                    .testTag("btn_clear_corrupted_session")
                            ) {
                                Text(stringResource(R.string.recovery_btn_clear_corrupted))
                            }
                        }
                    }
                } else {
                    Surface(
                        shape = MaterialTheme.shapes.medium,
                        color = if (uiState.isTimeExpired) {
                            MaterialTheme.colorScheme.errorContainer
                        } else {
                            MaterialTheme.colorScheme.secondaryContainer
                        },
                        contentColor = if (uiState.isTimeExpired) {
                            MaterialTheme.colorScheme.onErrorContainer
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("recovery_header_banner")
                    ) {
                        Row(
                            modifier = Modifier.padding(16.dp),
                            verticalAlignment = Alignment.Top,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Restore,
                                contentDescription = null,
                                modifier = Modifier.size(28.dp)
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = stringResource(R.string.recovery_title),
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    text = stringResource(R.string.recovery_subtitle),
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }

                    // Prominent restored countdown card
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("recovery_summary_card"),
                        shape = MaterialTheme.shapes.medium,
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                    ) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Timer,
                                        contentDescription = null,
                                        tint = if (uiState.isTimeExpired) {
                                            MaterialTheme.colorScheme.error
                                        } else {
                                            MaterialTheme.colorScheme.primary
                                        }
                                    )
                                    Text(
                                        text = stringResource(R.string.recovery_label_remaining_time),
                                        style = MaterialTheme.typography.titleMedium
                                    )
                                }
                                Text(
                                    text = formatCountdown(uiState.remainingSeconds),
                                    style = MaterialTheme.typography.headlineSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Bold
                                    ),
                                    color = if (uiState.isTimeExpired) {
                                        MaterialTheme.colorScheme.error
                                    } else {
                                        MaterialTheme.colorScheme.primary
                                    },
                                    modifier = Modifier.testTag("recovery_timer_text")
                                )
                            }

                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

                            RecoveryInfoRow(
                                label = stringResource(R.string.confirm_label_app),
                                value = stringResource(R.string.app_name)
                            )
                            RecoveryInfoRow(
                                label = stringResource(R.string.confirm_label_platform),
                                value = if (session.platform == ExamPlatform.MICROSOFT_FORMS.name) {
                                    stringResource(R.string.confirm_platform_microsoft)
                                } else {
                                    stringResource(R.string.confirm_platform_google)
                                }
                            )
                            RecoveryInfoRow(
                                label = stringResource(R.string.recovery_label_status),
                                value = stringResource(
                                    if (uiState.isTimeExpired) {
                                        R.string.exam_status_time_expired
                                    } else {
                                        R.string.exam_status_in_progress
                                    }
                                ),
                                valueTag = "recovery_status_value"
                            )
                            RecoveryInfoRow(
                                label = stringResource(R.string.recovery_label_violations),
                                value = stringResource(
                                    R.string.recovery_violations_format,
                                    session.totalViolationCount
                                )
                            )
                        }
                    }

                    uiState.student?.takeIf { it.isComplete }?.let { student ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = stringResource(R.string.home_student_identity_title),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = "${student.fullName} — ${student.className} (Absen ${student.attendanceNumber})",
                                    style = MaterialTheme.typography.titleMedium
                                )
                            }
                        }
                    }

                    SecurityStatusBanner(status = uiState.securityStatus)

                    Button(
                        onClick = { viewModel.onResumeExamClicked(activity) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(60.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("btn_recovery_resume_exam"),
                        shape = MaterialTheme.shapes.medium,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.brandColors.ctaContainer,
                            contentColor = MaterialTheme.brandColors.ctaContent
                        )
                    ) {
                        Icon(
                            imageVector = Icons.Filled.PlayArrow,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.size(8.dp))
                        Text(
                            text = stringResource(R.string.recovery_btn_resume),
                            style = MaterialTheme.typography.titleMedium
                        )
                    }

                    OutlinedButton(
                        onClick = onGoToExitExam,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(52.dp)
                            .minimumInteractiveComponentSize()
                            .testTag("btn_recovery_finish_exam"),
                        shape = MaterialTheme.shapes.medium
                    ) {
                        Text(stringResource(R.string.recovery_btn_finish_with_code))
                    }
                }
            }
        }
    }
}

@Composable
private fun RecoveryInfoRow(
    label: String,
    value: String,
    valueTag: String? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = if (valueTag != null) Modifier.testTag(valueTag) else Modifier
        )
    }
}

private fun formatCountdown(totalSeconds: Long): String {
    val safe = totalSeconds.coerceAtLeast(0L)
    val hours = safe / 3600
    val minutes = (safe % 3600) / 60
    val seconds = safe % 60
    return if (hours > 0) {
        String.format("%02d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format("%02d:%02d", minutes, seconds)
    }
}
