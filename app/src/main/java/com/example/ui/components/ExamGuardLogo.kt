package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.ui.theme.brandColors

/**
 * Refined SnipExam emblem featuring a layered pearl-white shield,
 * smooth geometric Royal Blue "S" monogram, and a circular golden checkmark badge.
 */
@Composable
fun ExamGuardLogo(
    modifier: Modifier = Modifier,
    size: Dp = 68.dp,
    primaryBlue: Color = MaterialTheme.brandColors.logoBluePrimary,
    deepBlue: Color = MaterialTheme.brandColors.logoBlueDeep,
    goldAccent: Color = MaterialTheme.brandColors.goldAccent
) {
    val description = stringResource(R.string.cd_examguard_logo)
    Box(
        modifier = modifier
            .size(size)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height

            // Main layered shield path
            val shieldPath = Path().apply {
                moveTo(w * 0.50f, h * 0.08f)
                lineTo(w * 0.84f, h * 0.21f)
                lineTo(w * 0.84f, h * 0.50f)
                cubicTo(
                    w * 0.84f, h * 0.72f,
                    w * 0.68f, h * 0.87f,
                    w * 0.50f, h * 0.93f
                )
                cubicTo(
                    w * 0.32f, h * 0.87f,
                    w * 0.16f, h * 0.72f,
                    w * 0.16f, h * 0.50f
                )
                lineTo(w * 0.16f, h * 0.21f)
                close()
            }

            // Crisp white shield fill
            drawPath(
                path = shieldPath,
                brush = Brush.verticalGradient(
                    colors = listOf(
                        Color.White,
                        Color(0xFFEFF6FF)
                    )
                )
            )

            // Crisp inner shield rim highlight
            val innerShieldPath = Path().apply {
                moveTo(w * 0.50f, h * 0.135f)
                lineTo(w * 0.785f, h * 0.245f)
                lineTo(w * 0.785f, h * 0.495f)
                cubicTo(
                    w * 0.785f, h * 0.685f,
                    w * 0.65f, h * 0.815f,
                    w * 0.50f, h * 0.87f
                )
                cubicTo(
                    w * 0.35f, h * 0.815f,
                    w * 0.215f, h * 0.685f,
                    w * 0.215f, h * 0.495f
                )
                lineTo(w * 0.215f, h * 0.245f)
                close()
            }
            drawPath(
                path = innerShieldPath,
                color = primaryBlue.copy(alpha = 0.16f),
                style = Stroke(width = w * 0.022f, join = StrokeJoin.Round)
            )

            // Smooth curved modern "S" monogram in deep Royal Blue
            val sPath = Path().apply {
                moveTo(w * 0.61f, h * 0.35f)
                cubicTo(
                    w * 0.57f, h * 0.30f,
                    w * 0.41f, h * 0.30f,
                    w * 0.38f, h * 0.38f
                )
                cubicTo(
                    w * 0.35f, h * 0.45f,
                    w * 0.43f, h * 0.48f,
                    w * 0.51f, h * 0.50f
                )
                cubicTo(
                    w * 0.60f, h * 0.52f,
                    w * 0.65f, h * 0.56f,
                    w * 0.62f, h * 0.64f
                )
                cubicTo(
                    w * 0.59f, h * 0.72f,
                    w * 0.42f, h * 0.72f,
                    w * 0.37f, h * 0.65f
                )
            }
            drawPath(
                path = sPath,
                brush = Brush.linearGradient(
                    colors = listOf(primaryBlue, deepBlue)
                ),
                style = Stroke(
                    width = w * 0.098f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )

            // Circular Golden Checkmark Seal at bottom-right
            val badgeCenter = Offset(w * 0.75f, h * 0.75f)
            val badgeRadius = w * 0.175f

            drawCircle(
                color = Color.White,
                radius = badgeRadius + w * 0.035f,
                center = badgeCenter
            )
            drawCircle(
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFFFBBF24), goldAccent)
                ),
                radius = badgeRadius,
                center = badgeCenter
            )

            val checkPath = Path().apply {
                moveTo(badgeCenter.x - badgeRadius * 0.46f, badgeCenter.y + badgeRadius * 0.04f)
                lineTo(badgeCenter.x - badgeRadius * 0.10f, badgeCenter.y + badgeRadius * 0.40f)
                lineTo(badgeCenter.x + badgeRadius * 0.48f, badgeCenter.y - badgeRadius * 0.34f)
            }
            drawPath(
                path = checkPath,
                color = Color.White,
                style = Stroke(
                    width = w * 0.055f,
                    cap = StrokeCap.Round,
                    join = StrokeJoin.Round
                )
            )
        }
    }
}
