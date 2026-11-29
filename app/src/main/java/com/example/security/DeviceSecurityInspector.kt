package com.example.security

import android.app.ActivityManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.os.Build

enum class SecurityLockLevel {
    /** Full Android Lock Task Mode (Device Owner / Whitelisted) is currently active. */
    LOCK_TASK_ACTIVE,

    /** Standard Screen Pinning is currently active (not full Device Owner lock). */
    SCREEN_PINNING_ACTIVE,

    /** Device is provisioned as Device Owner / Lock Task permitted and ready for full kiosk mode. */
    DEVICE_OWNER_READY,

    /** Personal device without Device Owner; will rely on user-consented Screen Pinning + focus logging. */
    PERSONAL_DEVICE_STANDARD
}

data class DeviceSecurityStatus(
    val lockLevel: SecurityLockLevel,
    val isDeviceOwner: Boolean,
    val isLockTaskPermitted: Boolean,
    val isPinningSupported: Boolean,
    val androidRelease: String,
    val apiLevel: Int
)

interface SecurityInspector {
    fun inspect(): DeviceSecurityStatus
}

class AndroidDeviceSecurityInspector(
    private val context: Context
) : SecurityInspector {

    override fun inspect(): DeviceSecurityStatus {
        return runCatching {
            val packageName = context.packageName
            val dpm = runCatching {
                context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            }.getOrNull()
            val am = runCatching {
                context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            }.getOrNull()

            val isDeviceOwner = runCatching {
                dpm?.isDeviceOwnerApp(packageName) == true
            }.getOrDefault(false)

            val isLockTaskPermitted = runCatching {
                dpm?.isLockTaskPermitted(packageName) == true
            }.getOrDefault(false)

            val lockTaskState = runCatching {
                am?.lockTaskModeState ?: ActivityManager.LOCK_TASK_MODE_NONE
            }.getOrDefault(ActivityManager.LOCK_TASK_MODE_NONE)

            val lockLevel = when {
                lockTaskState == ActivityManager.LOCK_TASK_MODE_LOCKED ->
                    SecurityLockLevel.LOCK_TASK_ACTIVE

                lockTaskState == ActivityManager.LOCK_TASK_MODE_PINNED ->
                    SecurityLockLevel.SCREEN_PINNING_ACTIVE

                isDeviceOwner || isLockTaskPermitted ->
                    SecurityLockLevel.DEVICE_OWNER_READY

                else ->
                    SecurityLockLevel.PERSONAL_DEVICE_STANDARD
            }

            DeviceSecurityStatus(
                lockLevel = lockLevel,
                isDeviceOwner = isDeviceOwner,
                isLockTaskPermitted = isLockTaskPermitted,
                isPinningSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP,
                androidRelease = Build.VERSION.RELEASE ?: "Unknown",
                apiLevel = Build.VERSION.SDK_INT
            )
        }.getOrElse {
            DeviceSecurityStatus(
                lockLevel = SecurityLockLevel.PERSONAL_DEVICE_STANDARD,
                isDeviceOwner = false,
                isLockTaskPermitted = false,
                isPinningSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP,
                androidRelease = Build.VERSION.RELEASE ?: "Unknown",
                apiLevel = Build.VERSION.SDK_INT
            )
        }
    }
}
