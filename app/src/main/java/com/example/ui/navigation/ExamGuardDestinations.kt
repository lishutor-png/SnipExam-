package com.example.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data object StudentIdentityRoute

@Serializable
data object GuideRoute

@Serializable
data object QrScannerRoute

@Serializable
data object ExamConfirmRoute

@Serializable
data object ExamWebViewRoute

@Serializable
data object ExitExamRoute

@Serializable
data object SessionRecoveryRoute

@Serializable
data object ExamHistoryRoute

@Serializable
data class ExamHistoryDetailRoute(val historyId: Long)

@Serializable
data class ExamPrepRoute(val entryMode: String)
