package com.example.ui.screens.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Badge
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.BuildConfig
import com.example.R
import com.example.data.local.entity.ExamSessionEntity
import com.example.data.local.entity.ExamSessionStatus
import com.example.data.local.entity.StudentIdentityEntity
import com.example.ui.components.ExamActionCardButton
import com.example.ui.components.ExamGuardLogo
import com.example.ui.components.SecurityStatusBanner
import com.example.ui.theme.brandColors

@Composable
fun HomeScreen(
    viewModel: HomeViewModel,
    onStartExamClick: (hasIdentity: Boolean, activeSession: ExamSessionEntity?) -> Unit,
    onScanQrClick: () -> Unit,
    onResumeSessionClick: (ExamSessionEntity) -> Unit,
    onClearCorruptedSession: () -> Unit = viewModel::clearCorruptedSession,
    onEditIdentityClick: () -> Unit,
    onHistoryClick: () -> Unit,
    onGuideClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshSecurityStatus()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.navigationBars.only(
            WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal
        )
    ) { innerPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.TopCenter
        ) {
            val isWide = maxWidth >= 600.dp

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                HomeHeroHeader()

                Column(
                    modifier = Modifier
                        .widthIn(max = if (isWide) 920.dp else 600.dp)
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    val activeSession = uiState.activeSession
                    when {
                        uiState.sessionLoadError -> {
                            SessionIssueRecoveryCard(
                                title = stringResource(R.string.home_session_load_error_title),
                                body = stringResource(R.string.home_session_load_error_desc),
                                cardTestTag = "session_load_error_banner",
                                onClearClick = onClearCorruptedSession
                            )
                        }
                        activeSession != null && uiState.hasCorruptedSession -> {
                            SessionIssueRecoveryCard(
                                title = stringResource(R.string.recovery_corrupted_title),
                                body = stringResource(R.string.home_corrupted_session_desc),
                                cardTestTag = "corrupted_session_banner",
                                onClearClick = onClearCorruptedSession
                            )
                        }
                        activeSession != null && (
                            activeSession.isActiveOrExpired ||
                                activeSession.status == ExamSessionStatus.QR_VERIFIED
                            ) -> {
                            ActiveSessionRecoveryCard(
                                session = activeSession,
                                onResumeClick = { onResumeSessionClick(activeSession) }
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.home_purpose_summary),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("home_purpose_summary")
                    )

                    if (isWide) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                ScanQrPrimaryAction(onScanQrClick = onScanQrClick)
                                SecondaryActionsColumn(
                                    hasIdentity = uiState.activeStudent?.isComplete == true,
                                    activeSession = activeSession,
                                    onStartExamClick = onStartExamClick,
                                    onHistoryClick = onHistoryClick,
                                    onGuideClick = onGuideClick
                                )
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                StudentIdentitySummaryCard(
                                    student = uiState.activeStudent,
                                    onEditClick = onEditIdentityClick
                                )
                                SecurityStatusBanner(
                                    status = uiState.securityStatus,
                                    compact = true
                                )
                            }
                        }
                    } else {
                        ScanQrPrimaryAction(onScanQrClick = onScanQrClick)
                        StudentIdentitySummaryCard(
                            student = uiState.activeStudent,
                            onEditClick = onEditIdentityClick
                        )
                        SecondaryActionsColumn(
                            hasIdentity = uiState.activeStudent?.isComplete == true,
                            activeSession = activeSession,
                            onStartExamClick = onStartExamClick,
                            onHistoryClick = onHistoryClick,
                            onGuideClick = onGuideClick
                        )
                        SecurityStatusBanner(
                            status = uiState.securityStatus,
                            compact = true
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    AppVersionFooter(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun SessionIssueRecoveryCard(
    title: String,
    body: String,
    cardTestTag: String,
    onClearClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(cardTestTag),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = body,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Button(
                onClick = onClearClick,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("btn_clear_corrupted_home"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) {
                Text(stringResource(R.string.home_btn_clear_corrupted_session))
            }
        }
    }
}

@Composable
private fun ActiveSessionRecoveryCard(
    session: ExamSessionEntity,
    onResumeClick: () -> Unit
) {
    val isInProgress = session.isActiveOrExpired
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("active_session_banner"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = if (isInProgress) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                MaterialTheme.colorScheme.tertiaryContainer
            },
            contentColor = if (isInProgress) {
                MaterialTheme.colorScheme.onSecondaryContainer
            } else {
                MaterialTheme.colorScheme.onTertiaryContainer
            }
        ),
        border = BorderStroke(
            1.dp,
            if (isInProgress) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = stringResource(R.string.home_active_session_banner_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Text(
                    text = if (isInProgress) {
                        stringResource(
                            R.string.home_active_session_in_progress,
                            session.totalViolationCount
                        )
                    } else {
                        stringResource(R.string.home_active_session_verified)
                    },
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Button(
                onClick = onResumeClick,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("btn_resume_active_session"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.brandColors.ctaContainer,
                    contentColor = MaterialTheme.brandColors.ctaContent
                )
            ) {
                Text(stringResource(R.string.home_active_session_resume_btn))
            }
        }
    }
}

@Composable
private fun HomeHeroHeader() {
    val brand = MaterialTheme.brandColors

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(bottomStart = 24.dp, bottomEnd = 24.dp))
            .background(brand.headerEnd)
            .statusBarsPadding()
            .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Horizontal))
            .padding(horizontal = 20.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 920.dp)
                .fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = brand.headerContent.copy(alpha = 0.14f),
                border = BorderStroke(1.dp, brand.headerContent.copy(alpha = 0.24f))
            ) {
                Box(
                    modifier = Modifier.padding(8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    ExamGuardLogo(size = 60.dp)
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = stringResource(R.string.app_name),
                    style = MaterialTheme.typography.displaySmall,
                    color = brand.headerContent,
                    modifier = Modifier.testTag("home_app_name")
                )
                Text(
                    text = stringResource(R.string.app_tagline),
                    style = MaterialTheme.typography.bodyMedium,
                    color = brand.headerContent.copy(alpha = 0.92f)
                )
                Surface(
                    shape = RoundedCornerShape(50),
                    color = brand.headerContent.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, brand.headerContent.copy(alpha = 0.25f)),
                    modifier = Modifier.padding(top = 6.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(brand.goldAccent)
                        )
                        Text(
                            text = stringResource(R.string.app_slogan),
                            style = MaterialTheme.typography.labelSmall,
                            color = brand.headerContent,
                            modifier = Modifier.testTag("home_app_slogan")
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StudentIdentitySummaryCard(
    student: StudentIdentityEntity?,
    onEditClick: () -> Unit
) {
    val isComplete = student != null && student.isComplete

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("student_identity_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        ),
        border = BorderStroke(
            width = 1.dp,
            color = if (isComplete) {
                MaterialTheme.colorScheme.outline
            } else {
                MaterialTheme.colorScheme.secondary.copy(alpha = 0.7f)
            }
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                shape = CircleShape,
                color = if (isComplete) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                modifier = Modifier.size(48.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Filled.Badge,
                        contentDescription = null,
                        tint = if (isComplete) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSecondaryContainer
                        },
                        modifier = Modifier.size(24.dp)
                    )
                }
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = stringResource(R.string.home_student_identity_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (isComplete && student != null) {
                    Text(
                        text = student.fullName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("home_student_name")
                    )
                    Text(
                        text = "${student.className} • Absen ${student.attendanceNumber}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.testTag("home_student_meta")
                    )
                } else {
                    Text(
                        text = stringResource(R.string.home_student_identity_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            FilledTonalButton(
                onClick = onEditClick,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .testTag("btn_edit_identity"),
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = if (isComplete) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer
                    },
                    contentColor = if (isComplete) {
                        MaterialTheme.colorScheme.onPrimaryContainer
                    } else {
                        MaterialTheme.colorScheme.onSecondaryContainer
                    }
                )
            ) {
                if (isComplete) {
                    Icon(
                        imageVector = Icons.Filled.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Text(
                    text = stringResource(
                        if (isComplete) {
                            R.string.home_student_identity_cta_edit
                        } else {
                            R.string.home_student_identity_cta_fill
                        }
                    ),
                    modifier = Modifier.padding(start = if (isComplete) 6.dp else 0.dp)
                )
            }
        }
    }
}

@Composable
private fun ScanQrPrimaryAction(
    onScanQrClick: () -> Unit
) {
    ExamActionCardButton(
        title = stringResource(R.string.home_btn_scan_qr),
        subtitle = stringResource(R.string.home_btn_scan_qr_sub),
        icon = Icons.Filled.QrCodeScanner,
        testTag = "btn_scan_qr",
        emphasized = true,
        onClick = onScanQrClick
    )
}

@Composable
private fun SecondaryActionsColumn(
    hasIdentity: Boolean,
    activeSession: ExamSessionEntity?,
    onStartExamClick: (Boolean, ExamSessionEntity?) -> Unit,
    onHistoryClick: () -> Unit,
    onGuideClick: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ExamActionCardButton(
            title = stringResource(R.string.home_btn_history),
            subtitle = stringResource(R.string.home_btn_history_sub),
            icon = Icons.Filled.History,
            testTag = "btn_history",
            emphasized = false,
            onClick = onHistoryClick
        )

        ExamActionCardButton(
            title = stringResource(R.string.home_btn_start_exam),
            subtitle = stringResource(R.string.home_btn_start_exam_sub),
            icon = Icons.Filled.PlayArrow,
            testTag = "btn_start_exam",
            emphasized = false,
            onClick = { onStartExamClick(hasIdentity, activeSession) }
        )

        ExamActionCardButton(
            title = stringResource(R.string.home_btn_guide),
            subtitle = stringResource(R.string.home_btn_guide_sub),
            icon = Icons.AutoMirrored.Filled.MenuBook,
            testTag = "btn_guide",
            emphasized = false,
            onClick = onGuideClick
        )
    }
}

@Composable
private fun AppVersionFooter(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center
    ) {
        Surface(
            shape = MaterialTheme.shapes.small,
            color = MaterialTheme.colorScheme.surfaceVariant
        ) {
            Text(
                text = stringResource(
                    R.string.home_version_format,
                    BuildConfig.VERSION_NAME,
                    BuildConfig.VERSION_CODE
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("app_version_text")
            )
        }
    }
}
