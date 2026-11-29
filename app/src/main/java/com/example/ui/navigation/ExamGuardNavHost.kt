package com.example.ui.navigation

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.data.local.entity.ExamSessionStatus
import com.example.data.local.entity.ExamViolationType
import com.example.di.AppContainer
import com.example.ui.screens.confirm.ExamConfirmationScreen
import com.example.ui.screens.confirm.ExamConfirmationViewModel
import com.example.ui.screens.exam.ExamPreparationScreen
import com.example.ui.screens.exit.ExitExamScreen
import com.example.ui.screens.exit.ExitExamViewModel
import com.example.ui.screens.guide.GuideScreen
import com.example.ui.screens.history.ExamHistoryDetailScreen
import com.example.ui.screens.history.ExamHistoryDetailViewModel
import com.example.ui.screens.history.ExamHistoryScreen
import com.example.ui.screens.history.ExamHistoryViewModel
import com.example.ui.screens.home.HomeScreen
import com.example.ui.screens.home.HomeViewModel
import com.example.ui.screens.identity.StudentIdentityScreen
import com.example.ui.screens.identity.StudentIdentityViewModel
import com.example.ui.screens.recovery.SessionRecoveryScreen
import com.example.ui.screens.recovery.SessionRecoveryViewModel
import com.example.ui.screens.scanner.QrScannerScreen
import com.example.ui.screens.scanner.QrScannerViewModel
import com.example.ui.screens.webview.ExamWebViewScreen
import com.example.ui.screens.webview.ExamWebViewViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

@Composable
fun ExamGuardNavHost(
    appContainer: AppContainer,
    modifier: Modifier = Modifier,
    navController: NavHostController = rememberNavController()
) {
    val homeViewModel: HomeViewModel = viewModel(
        factory = HomeViewModel.Factory(
            studentRepository = appContainer.studentRepository,
            examSessionRepository = appContainer.examSessionRepository,
            securityInspector = appContainer.securityInspector,
            databaseRecovered = appContainer.databaseRecovered,
            onClearDatabaseRecovered = appContainer::clearDatabaseRecoveryNotice
        )
    )
    val homeState by homeViewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val activity = context as? Activity
    val fallbackLifecycle = LocalLifecycleOwner.current
    val activityLifecycleOwner = (context as? LifecycleOwner) ?: fallbackLifecycle
    val isExamInProgress = homeState.activeSession != null &&
        !homeState.hasCorruptedSession &&
        homeState.activeSession?.isActiveOrExpired == true
    var wasBackgroundedDuringExam by rememberSaveable { mutableStateOf(false) }

    // Always open on HomeScreen at startup without auto-launching or auto-redirecting into old sessions.
    // Reset background flag once no active session remains.
    LaunchedEffect(homeState.activeSession) {
        if (homeState.activeSession == null) {
            wasBackgroundedDuringExam = false
        }
    }

    // Enforce FLAG_SECURE whenever a valid exam session is active or time-expired (until teacher code unlocks)
    LaunchedEffect(isExamInProgress, activity) {
        appContainer.securityController.setScreenCaptureBlocked(activity, blocked = isExamInProgress)
    }

    // Record Activity-level backgrounding and sync lock state across ExamWebView & ExitExam screens
    DisposableEffect(activityLifecycleOwner, isExamInProgress) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> {
                    if (isExamInProgress) {
                        appContainer.securityController.setScreenCaptureBlocked(activity, blocked = true)
                        val liveLock = runCatching {
                            appContainer.securityController.inspectLiveLockState()
                        }.getOrNull()
                        val returnedFromBg = wasBackgroundedDuringExam
                        wasBackgroundedDuringExam = false
                        CoroutineScope(Dispatchers.IO).launch {
                            runCatching {
                                if (liveLock != null) {
                                    appContainer.examSessionRepository.updateLockState(liveLock)
                                }
                                if (returnedFromBg) {
                                    appContainer.examSessionRepository.recordAppForegroundLog()
                                }
                            }
                        }
                    }
                }
                Lifecycle.Event.ON_STOP -> {
                    if (isExamInProgress && !appContainer.securityController.isInternalPickerActive) {
                        wasBackgroundedDuringExam = true
                        CoroutineScope(Dispatchers.IO).launch {
                            runCatching {
                                appContainer.examSessionRepository.recordLifecycleViolation(
                                    ExamViolationType.APP_BACKGROUND
                                )
                            }
                        }
                    }
                }
                else -> Unit
            }
        }
        activityLifecycleOwner.lifecycle.addObserver(observer)
        onDispose { activityLifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val safePopBackStack: () -> Unit = {
        if (navController.previousBackStackEntry != null) {
            navController.popBackStack()
        }
    }

    val navigateSingleTop: (Any) -> Unit = { route ->
        navController.navigate(route) {
            launchSingleTop = true
        }
    }

    NavHost(
        navController = navController,
        startDestination = HomeRoute,
        modifier = modifier
    ) {
        composable<HomeRoute> {
            HomeScreen(
                viewModel = homeViewModel,
                onStartExamClick = { hasIdentity, activeSession ->
                    when {
                        activeSession != null &&
                            (activeSession.isActiveOrExpired || !activeSession.isIntegrityValid()) -> {
                            navigateSingleTop(SessionRecoveryRoute)
                        }
                        activeSession?.status == ExamSessionStatus.QR_VERIFIED -> {
                            navigateSingleTop(ExamConfirmRoute)
                        }
                        !hasIdentity -> {
                            navigateSingleTop(StudentIdentityRoute)
                        }
                        else -> {
                            navigateSingleTop(QrScannerRoute)
                        }
                    }
                },
                onScanQrClick = {
                    val active = homeState.activeSession
                    if (active != null && (active.isActiveOrExpired || !active.isIntegrityValid())) {
                        navigateSingleTop(SessionRecoveryRoute)
                    } else {
                        navigateSingleTop(QrScannerRoute)
                    }
                },
                onResumeSessionClick = { activeSession ->
                    if (activeSession.isActiveOrExpired || !activeSession.isIntegrityValid()) {
                        navigateSingleTop(SessionRecoveryRoute)
                    } else {
                        navigateSingleTop(ExamConfirmRoute)
                    }
                },
                onClearCorruptedSession = {
                    homeViewModel.clearCorruptedSession()
                },
                onEditIdentityClick = {
                    navigateSingleTop(StudentIdentityRoute)
                },
                onHistoryClick = {
                    navigateSingleTop(ExamHistoryRoute)
                },
                onGuideClick = {
                    navigateSingleTop(GuideRoute)
                }
            )
        }

        composable<StudentIdentityRoute> {
            val identityViewModel: StudentIdentityViewModel = viewModel(
                factory = StudentIdentityViewModel.Factory(appContainer.studentRepository)
            )
            StudentIdentityScreen(
                viewModel = identityViewModel,
                onNavigateBack = safePopBackStack
            )
        }

        composable<GuideRoute> {
            GuideScreen(
                onMarkSeen = {
                    CoroutineScope(Dispatchers.IO).launch {
                        runCatching { appContainer.studentRepository.markGuideSeen() }
                    }
                },
                onNavigateBack = safePopBackStack
            )
        }

        composable<QrScannerRoute> {
            val scannerViewModel: QrScannerViewModel = viewModel(
                factory = QrScannerViewModel.Factory(appContainer.examSessionRepository)
            )
            QrScannerScreen(
                viewModel = scannerViewModel,
                onQrVerified = {
                    navController.navigate(ExamConfirmRoute) {
                        popUpTo<QrScannerRoute> { inclusive = true }
                    }
                },
                onNavigateBack = safePopBackStack
            )
        }

        composable<ExamConfirmRoute> {
            val confirmViewModel: ExamConfirmationViewModel = viewModel(
                factory = ExamConfirmationViewModel.Factory(
                    examSessionRepository = appContainer.examSessionRepository,
                    studentRepository = appContainer.studentRepository,
                    securityInspector = appContainer.securityInspector,
                    securityController = appContainer.securityController
                )
            )
            ExamConfirmationScreen(
                viewModel = confirmViewModel,
                onFillIdentityClick = {
                    navigateSingleTop(StudentIdentityRoute)
                },
                onStartExamSuccess = {
                    navController.navigate(ExamWebViewRoute) {
                        popUpTo<ExamConfirmRoute> { inclusive = true }
                    }
                },
                onCancelAndRescan = {
                    navController.navigate(QrScannerRoute) {
                        popUpTo<ExamConfirmRoute> { inclusive = true }
                    }
                },
                onNavigateBack = safePopBackStack
            )
        }

        composable<ExamWebViewRoute> {
            val webViewModel: ExamWebViewViewModel = viewModel(
                factory = ExamWebViewViewModel.Factory(
                    examSessionRepository = appContainer.examSessionRepository,
                    studentRepository = appContainer.studentRepository,
                    securityController = appContainer.securityController
                )
            )
            ExamWebViewScreen(
                viewModel = webViewModel,
                onFinishExamClick = {
                    navController.navigate(ExitExamRoute)
                },
                onSessionMissing = {
                    navController.popBackStack<HomeRoute>(inclusive = false)
                }
            )
        }

        composable<ExitExamRoute> {
            val exitViewModel: ExitExamViewModel = viewModel(
                factory = ExitExamViewModel.Factory(
                    examSessionRepository = appContainer.examSessionRepository,
                    securityController = appContainer.securityController
                )
            )
            ExitExamScreen(
                viewModel = exitViewModel,
                onExitCompleted = {
                    navController.popBackStack<HomeRoute>(inclusive = false)
                },
                onBackToExam = {
                    navController.popBackStack()
                }
            )
        }

        composable<SessionRecoveryRoute> {
            val recoveryViewModel: SessionRecoveryViewModel = viewModel(
                factory = SessionRecoveryViewModel.Factory(
                    examSessionRepository = appContainer.examSessionRepository,
                    studentRepository = appContainer.studentRepository,
                    securityInspector = appContainer.securityInspector,
                    securityController = appContainer.securityController
                )
            )
            SessionRecoveryScreen(
                viewModel = recoveryViewModel,
                onResumeToExam = {
                    navController.navigate(ExamWebViewRoute) {
                        popUpTo<SessionRecoveryRoute> { inclusive = true }
                    }
                },
                onGoToExitExam = {
                    navController.navigate(ExitExamRoute)
                },
                onNavigateHome = {
                    navController.popBackStack<HomeRoute>(inclusive = false)
                }
            )
        }

        composable<ExamHistoryRoute> {
            val historyViewModel: ExamHistoryViewModel = viewModel(
                factory = ExamHistoryViewModel.Factory(appContainer.examHistoryRepository)
            )
            ExamHistoryScreen(
                viewModel = historyViewModel,
                onHistoryClick = { historyId ->
                    navigateSingleTop(ExamHistoryDetailRoute(historyId))
                },
                onNavigateBack = safePopBackStack
            )
        }

        composable<ExamHistoryDetailRoute> { backStackEntry ->
            val route = backStackEntry.toRoute<ExamHistoryDetailRoute>()
            val detailViewModel: ExamHistoryDetailViewModel = viewModel(
                factory = ExamHistoryDetailViewModel.Factory(
                    historyId = route.historyId,
                    examHistoryRepository = appContainer.examHistoryRepository
                )
            )
            ExamHistoryDetailScreen(
                viewModel = detailViewModel,
                onNavigateBack = safePopBackStack
            )
        }

        composable<ExamPrepRoute> { backStackEntry ->
            val route = backStackEntry.toRoute<ExamPrepRoute>()
            val homeState by homeViewModel.uiState.collectAsStateWithLifecycle()

            ExamPreparationScreen(
                entryMode = route.entryMode,
                student = homeState.activeStudent,
                securityStatus = homeState.securityStatus,
                onFillIdentityClick = {
                    navigateSingleTop(StudentIdentityRoute)
                },
                onNavigateBack = safePopBackStack
            )
        }
    }
}
