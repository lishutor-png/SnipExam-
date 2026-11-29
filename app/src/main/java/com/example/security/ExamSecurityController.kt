package com.example.security

import android.app.Activity
import android.os.Build
import android.view.WindowManager

enum class ExamLockState {
    LOCK_TASK_ACTIVE,
    SCREEN_PINNING_ACTIVE,
    UNPINNED
}

class ExamSecurityController(
    private val securityInspector: SecurityInspector
) {

    @Volatile
    var isInternalPickerActive: Boolean = false

    fun setScreenCaptureBlocked(activity: Activity?, blocked: Boolean) {
        activity ?: return
        runCatching {
            val window = activity.window ?: return
            val currentlyBlocked =
                (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
            if (blocked && !currentlyBlocked) {
                window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            } else if (!blocked && currentlyBlocked) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }

    fun isScreenCaptureBlocked(activity: Activity?): Boolean {
        activity ?: return false
        return runCatching {
            val window = activity.window ?: return false
            (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        }.getOrDefault(false)
    }

    fun isMultiWindowActive(activity: Activity?): Boolean {
        activity ?: return false
        return runCatching {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity.isInMultiWindowMode
        }.getOrDefault(false)
    }

    fun requestExamLock(activity: Activity?): ExamLockState {
        if (activity == null) return ExamLockState.UNPINNED
        runCatching {
            val current = inspectLiveLockState()
            if (current == ExamLockState.UNPINNED) {
                activity.startLockTask()
            }
        }
        return inspectLiveLockState()
    }

    fun releaseExamLock(activity: Activity?) {
        if (activity == null) return
        setScreenCaptureBlocked(activity, blocked = false)
        runCatching {
            val current = inspectLiveLockState()
            if (current != ExamLockState.UNPINNED) {
                activity.stopLockTask()
            }
        }
    }

    fun inspectLiveLockState(): ExamLockState {
        return when (securityInspector.inspect().lockLevel) {
            SecurityLockLevel.LOCK_TASK_ACTIVE -> ExamLockState.LOCK_TASK_ACTIVE
            SecurityLockLevel.SCREEN_PINNING_ACTIVE -> ExamLockState.SCREEN_PINNING_ACTIVE
            SecurityLockLevel.DEVICE_OWNER_READY,
            SecurityLockLevel.PERSONAL_DEVICE_STANDARD -> ExamLockState.UNPINNED
        }
    }
}
