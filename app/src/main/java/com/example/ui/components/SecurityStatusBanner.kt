package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GppGood
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.PhonelinkLock
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.security.DeviceSecurityStatus
import com.example.security.SecurityLockLevel

@Composable
fun SecurityStatusBanner(
    status: DeviceSecurityStatus,
    modifier: Modifier = Modifier,
    compact: Boolean = false
) {
    val (badgeText, descriptionText, icon, containerColor, contentColor) = when (status.lockLevel) {
        SecurityLockLevel.LOCK_TASK_ACTIVE -> SecurityBannerVisuals(
            badge = stringResource(R.string.security_badge_locked),
            description = stringResource(R.string.security_desc_locked),
            icon = Icons.Filled.Lock,
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
        )

        SecurityLockLevel.SCREEN_PINNING_ACTIVE -> SecurityBannerVisuals(
            badge = stringResource(R.string.security_badge_pinned),
            description = stringResource(R.string.security_desc_pinned),
            icon = Icons.Filled.PhonelinkLock,
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer
        )

        SecurityLockLevel.DEVICE_OWNER_READY -> SecurityBannerVisuals(
            badge = stringResource(R.string.security_badge_device_owner),
            description = stringResource(R.string.security_desc_device_owner),
            icon = Icons.Filled.GppGood,
            containerColor = MaterialTheme.colorScheme.tertiaryContainer,
            contentColor = MaterialTheme.colorScheme.onTertiaryContainer
        )

        SecurityLockLevel.PERSONAL_DEVICE_STANDARD -> SecurityBannerVisuals(
            badge = stringResource(R.string.security_badge_personal),
            description = stringResource(R.string.security_desc_personal),
            icon = Icons.Filled.Shield,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    }

    Card(
        modifier = modifier
            .fillMaxWidth()
            .testTag("security_status_card"),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor
        ),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.7f)),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp)
    ) {
        Column(modifier = Modifier.padding(if (compact) 14.dp else 16.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.10f),
                    contentColor = MaterialTheme.colorScheme.primary
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(if (compact) 7.dp else 8.dp)
                            .size(if (compact) 20.dp else 22.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.home_security_status_title),
                        style = MaterialTheme.typography.labelMedium,
                        color = contentColor.copy(alpha = 0.78f)
                    )
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.titleMedium,
                        color = contentColor
                    )
                }
            }

            if (!compact) {
                Spacer(modifier = Modifier.height(10.dp))

                Text(
                    text = descriptionText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = contentColor.copy(alpha = 0.88f)
                )
            }

            Spacer(modifier = Modifier.height(if (compact) 10.dp else 12.dp))

            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusChip(
                    text = stringResource(
                        R.string.security_detail_api_format,
                        status.androidRelease,
                        status.apiLevel
                    )
                )
                Spacer(modifier = Modifier.width(2.dp))
                StatusChip(
                    text = if (status.isPinningSupported) {
                        stringResource(R.string.security_detail_pinning_supported)
                    } else {
                        stringResource(R.string.security_detail_pinning_limited)
                    }
                )
            }
        }
    }
}

@Composable
private fun StatusChip(text: String) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceVariant,
        contentColor = MaterialTheme.colorScheme.onSurfaceVariant
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
        )
    }
}

private data class SecurityBannerVisuals(
    val badge: String,
    val description: String,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val containerColor: androidx.compose.ui.graphics.Color,
    val contentColor: androidx.compose.ui.graphics.Color
)
