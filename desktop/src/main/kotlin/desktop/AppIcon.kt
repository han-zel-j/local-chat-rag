package desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

internal enum class Mark {
    Sidebar, Import, Refresh, Models, Menu, Sun, Moon, Send, Close, Minimize, Maximize, Chevron,
    Copy, Check, Clear, Chats, Clock, Calendar, Count, Papers, Palette, Profile
}

// Original line drawings on a 20-unit grid. Render directly at the display density.
@Composable
internal fun AppIcon(mark: Mark, color: Color, label: String? = null, edge: Dp = 18.dp) {
    Canvas(Modifier.size(edge).then(if (label == null) Modifier else Modifier.semantics {
        contentDescription = label
    })) {
        val u = size.minDimension / 20f
        val w = if (edge < 12.dp) 2.7f * u else 1.7f * u
        val pen = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun point(x: Int, y: Int) = Offset(x * u, y * u)
        fun line(x: Int, y: Int, a: Int, b: Int) =
            drawLine(color, point(x, y), point(a, b), w, StrokeCap.Round)
        fun box(x: Int, y: Int, width: Int, height: Int, radius: Int) =
            drawRoundRect(color, point(x, y), Size(width * u, height * u),
                CornerRadius(radius * u), style = pen)
        when (mark) {
            Mark.Profile -> {
                drawCircle(color, 3.5f*u, point(10, 6), style = pen)
                drawPath(Path().apply {
                    moveTo(3*u, 17*u)
                    cubicTo(4*u, 10*u, 16*u, 10*u, 17*u, 17*u)
                }, color, style = pen)
            }
            Mark.Palette -> {
                drawPath(Path().apply {
                    moveTo(10*u, 18*u)
                    cubicTo(5*u, 18*u, 2*u, 14*u, 2*u, 10*u)
                    cubicTo(2*u, 5*u, 6*u, 2*u, 10*u, 2*u)
                    cubicTo(15*u, 2*u, 18*u, 5*u, 18*u, 9*u)
                    cubicTo(18*u, 14*u, 10*u, 10*u, 12*u, 15*u)
                    quadraticTo(13*u, 18*u, 10*u, 18*u)
                    close()
                }, color, style = pen)
                for (dot in listOf(point(6, 11), point(7, 7), point(11, 6), point(14, 8))) {
                    drawCircle(color, 1.15f*u, dot)
                }
            }
            Mark.Copy -> {
                box(7, 7, 11, 11, 2)
                drawPath(Path().apply {
                    moveTo(4*u, 13*u)
                    quadraticTo(2*u, 13*u, 2*u, 11*u)
                    lineTo(2*u, 4*u)
                    quadraticTo(2*u, 2*u, 4*u, 2*u)
                    lineTo(11*u, 2*u)
                    quadraticTo(13*u, 2*u, 13*u, 4*u)
                }, color, style = pen)
            }
            Mark.Check -> { line(3, 10, 8, 15); line(8, 15, 17, 5) }
            Mark.Clear -> {
                line(2, 5, 18, 5); line(8, 2, 12, 2)
                line(4, 5, 5, 17); line(5, 17, 15, 17); line(15, 17, 16, 5)
                line(8, 9, 8, 13); line(12, 9, 12, 13)
            }
            Mark.Chats -> {
                drawPath(Path().apply {
                    moveTo(5*u, 14*u); lineTo(5*u, 18*u); lineTo(10*u, 14*u)
                    lineTo(15*u, 14*u); quadraticTo(18*u, 14*u, 18*u, 11*u)
                    lineTo(18*u, 6*u); quadraticTo(18*u, 3*u, 15*u, 3*u)
                    lineTo(5*u, 3*u); quadraticTo(2*u, 3*u, 2*u, 6*u)
                    lineTo(2*u, 11*u); quadraticTo(2*u, 14*u, 5*u, 14*u)
                }, color, style = pen)
                for (x in listOf(6, 10, 14)) drawCircle(color, u, point(x, 9))
            }
            Mark.Clock -> {
                drawCircle(color, 8*u, style = pen)
                line(10, 5, 10, 10); line(10, 10, 14, 12)
            }
            Mark.Calendar -> {
                box(2, 4, 16, 14, 2)
                line(6, 2, 6, 6); line(14, 2, 14, 6); line(3, 9, 17, 9)
                line(6, 13, 9, 13)
            }
            Mark.Count -> {
                line(4, 6, 17, 6); line(3, 14, 16, 14)
                line(8, 2, 6, 18); line(14, 2, 12, 18)
            }
            Mark.Papers -> {
                box(4, 2, 12, 16, 2)
                line(7, 6, 13, 6); line(7, 10, 13, 10); line(7, 14, 10, 14)
            }
            Mark.Sidebar -> {
                box(1, 3, 18, 14, 3)
                line(7, 4, 7, 16)
                drawCircle(color, u, point(4, 7))
            }
            Mark.Import -> {
                line(10, 2, 10, 12)
                line(6, 8, 10, 12)
                line(14, 8, 10, 12)
                drawPath(Path().apply {
                    moveTo(2*u, 12*u); lineTo(2*u, 14*u)
                    quadraticTo(2*u, 17*u, 5*u, 17*u)
                    lineTo(15*u, 17*u); quadraticTo(18*u, 17*u, 18*u, 14*u)
                    lineTo(18*u, 12*u)
                }, color, style = pen)
            }
            Mark.Refresh -> {
                drawArc(color, 5f, 310f, false, point(3, 3), Size(14*u, 14*u), style = pen)
                line(16, 2, 16, 7); line(16, 7, 11, 7)
            }
            Mark.Models -> {
                line(2, 6, 5, 6); line(11, 6, 18, 6)
                line(2, 14, 9, 14); line(15, 14, 18, 14)
                drawCircle(color, 2.5f*u, point(8, 6), style = pen)
                drawCircle(color, 2.5f*u, point(12, 14), style = pen)
            }
            Mark.Menu -> for (x in listOf(3, 10, 17)) drawCircle(color, 1.6f*u, point(x, 10))
            Mark.Sun -> {
                drawCircle(color, 4*u, style = pen)
                repeat(8) {
                    val angle = it * Math.PI / 4
                    val ray = Offset(cos(angle).toFloat(), sin(angle).toFloat()) * u
                    drawLine(color, center + ray * 7f, center + ray * 9f, w, StrokeCap.Round)
                }
            }
            Mark.Moon -> drawPath(Path().apply {
                moveTo(8*u, 2*u)
                cubicTo(5*u, 10*u, 12*u, 15*u, 18*u, 12*u)
                cubicTo(14*u, 23*u, -2*u, 17*u, 3*u, 6*u)
                quadraticTo(5*u, 3*u, 8*u, 2*u)
                close()
            }, color, style = pen)
            Mark.Send -> {
                line(10, 17, 10, 3); line(4, 9, 10, 3); line(16, 9, 10, 3)
            }
            Mark.Close -> { line(4, 4, 16, 16); line(4, 16, 16, 4) }
            Mark.Minimize -> line(3, 10, 17, 10)
            Mark.Maximize -> { line(3, 10, 17, 10); line(10, 3, 10, 17) }
            Mark.Chevron -> { line(7, 4, 13, 10); line(13, 10, 7, 16) }
        }
    }
}
