package io.github.dawndream0.silent.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** Small hand-built line icons so the floating bar does not pull in another icon artifact. */
object NavIcons {
    val Home: ImageVector = ImageVector.Builder(
        name = "NavHome",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(3.5f, 10.5f)
            lineTo(12f, 3.5f)
            lineTo(20.5f, 10.5f)
            moveTo(5.5f, 9.5f)
            lineTo(5.5f, 20f)
            lineTo(18.5f, 20f)
            lineTo(18.5f, 9.5f)
            moveTo(9.5f, 20f)
            lineTo(9.5f, 14f)
            lineTo(14.5f, 14f)
            lineTo(14.5f, 20f)
        }
    }.build()

    val Apps: ImageVector = ImageVector.Builder(
        name = "NavApps",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.7f,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(4.5f, 5.5f)
            lineTo(9.5f, 5.5f)
            lineTo(9.5f, 10.5f)
            lineTo(4.5f, 10.5f)
            close()
            moveTo(14.5f, 5.5f)
            lineTo(19.5f, 5.5f)
            lineTo(19.5f, 10.5f)
            lineTo(14.5f, 10.5f)
            close()
            moveTo(4.5f, 13.5f)
            lineTo(9.5f, 13.5f)
            lineTo(9.5f, 18.5f)
            lineTo(4.5f, 18.5f)
            close()
            moveTo(14.5f, 13.5f)
            lineTo(19.5f, 13.5f)
            lineTo(19.5f, 18.5f)
            lineTo(14.5f, 18.5f)
            close()
        }
    }.build()

    val Config: ImageVector = ImageVector.Builder(
        name = "NavConfig",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).apply {
        path(
            fill = null,
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ) {
            moveTo(4f, 6.5f)
            lineTo(20f, 6.5f)
            moveTo(4f, 12f)
            lineTo(20f, 12f)
            moveTo(4f, 17.5f)
            lineTo(20f, 17.5f)
            moveTo(8.5f, 4.5f)
            lineTo(8.5f, 8.5f)
            moveTo(15.5f, 10f)
            lineTo(15.5f, 14f)
            moveTo(9.5f, 15.5f)
            lineTo(9.5f, 19.5f)
        }
    }.build()
}
