package com.example.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.theme.brandColors

@Composable
fun ExamActionCardButton(
    title: String,
    subtitle: String,
    icon: ImageVector,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    emphasized: Boolean = false
) {
    val brand = MaterialTheme.brandColors
    val containerColor: Color
    val contentColor: Color
    val subtitleColor: Color
    val iconBoxColor: Color
    val iconTint: Color
    val chevronTint: Color
    val border: BorderStroke?

    if (emphasized) {
        containerColor = brand.ctaContainer
        contentColor = brand.ctaContent
        subtitleColor = brand.ctaContent.copy(alpha = 0.90f)
        iconBoxColor = brand.ctaContent.copy(alpha = 0.16f)
        iconTint = brand.goldAccent
        chevronTint = brand.ctaContent.copy(alpha = 0.92f)
        border = null
    } else {
        containerColor = MaterialTheme.colorScheme.surface
        contentColor = MaterialTheme.colorScheme.onSurface
        subtitleColor = MaterialTheme.colorScheme.onSurfaceVariant
        iconBoxColor = MaterialTheme.colorScheme.primaryContainer
        iconTint = MaterialTheme.colorScheme.primary
        chevronTint = MaterialTheme.colorScheme.onSurfaceVariant
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    }

    Card(
        onClick = onClick,
        modifier = modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .heightIn(min = if (emphasized) 80.dp else 70.dp)
            .testTag(testTag),
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(
            containerColor = containerColor,
            contentColor = contentColor
        ),
        border = border,
        elevation = CardDefaults.cardElevation(
            defaultElevation = if (emphasized) 1.dp else 0.dp
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = if (emphasized) 16.dp else 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Surface(
                shape = MaterialTheme.shapes.small,
                color = iconBoxColor,
                contentColor = iconTint
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(11.dp)
                        .size(24.dp)
                )
            }

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = contentColor
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subtitleColor
                )
            }

            Icon(
                imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                contentDescription = null,
                tint = chevronTint,
                modifier = Modifier.size(24.dp)
            )
        }
    }
}
