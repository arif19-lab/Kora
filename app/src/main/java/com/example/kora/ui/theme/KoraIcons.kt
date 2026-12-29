package com.example.kora.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Exact thin rounded-stroke vector icons matching Mika (24x24 viewBox, 22dp, 1.7f stroke). */
object KoraIcons {
    private val IconSize = 22.dp
    private const val STROKE = 1.7f

    private fun stroke(name: String, vararg paths: String, width: Float = STROKE): ImageVector =
        ImageVector.Builder(name, IconSize, IconSize, 24f, 24f).apply {
            paths.forEach {
                addPath(
                    addPathNodes(it),
                    stroke = SolidColor(Color.Black),
                    strokeLineWidth = width,
                    strokeLineCap = StrokeCap.Round,
                    strokeLineJoin = StrokeJoin.Round,
                )
            }
        }.build()

    val Menu = stroke("menu", "M4 7 h16 M4 12 h16 M4 17 h10")
    val New = stroke("new", "M12 20 h8", "M16.5 3.5 a2.1 2.1 0 0 1 3 3 L7 19 l-4 1 l1 -4 z")
    val Back = stroke("back", "M15 5 l-7 7 l7 7")
    val Chevron = stroke("chevron", "M9 6 l6 6 l-6 6", width = 2f)
    val Plus = stroke("plus", "M12 5 v14 M5 12 h14")
    val Up = stroke("up", "M12 19 V5 M6 11 l6 -6 l6 6", width = 2.2f)
    val Mic = stroke("mic", "M9 6 a3 3 0 0 1 6 0 v5 a3 3 0 0 1 -6 0 z", "M5 11 a7 7 0 0 0 14 0", "M12 18 v3")
    val MicOff = stroke("mic-off", "M9 6 a3 3 0 0 1 6 0 v5 a3 3 0 0 1 -6 0 z", "M5 11 a7 7 0 0 0 14 0", "M12 18 v3", "M4 4 l16 16")
    val Handset = stroke(
        "handset",
        "M17.61 18.83 A9.1 9.1 0 0 1 5.18 6.4 A2.5 2.5 0 0 1 7.68 10.73 A4.1 4.1 0 0 0 13.28 16.33 A2.5 2.5 0 0 1 17.61 18.83 Z",
    )
    val More = stroke(
        "more",
        "M4.7 12 a1.3 1.3 0 1 0 2.6 0 a1.3 1.3 0 1 0 -2.6 0",
        "M10.7 12 a1.3 1.3 0 1 0 2.6 0 a1.3 1.3 0 1 0 -2.6 0",
        "M16.7 12 a1.3 1.3 0 1 0 2.6 0 a1.3 1.3 0 1 0 -2.6 0",
    )
    val Trash = stroke("trash", "M4 7 h16 M9 7 V4.5 h6 V7", "M6.5 7 l1 13 h9 l1 -13")
    val Gear = stroke(
        "gear",
        "M9 12 a3 3 0 1 0 6 0 a3 3 0 1 0 -6 0",
        "M19.4 15 a1.7 1.7 0 0 0 0.3 1.8 l0.1 0.1 a2 2 0 1 1 -2.8 2.8 l-0.1 -0.1 a1.7 1.7 0 0 0 -1.8 -0.3 " +
            "a1.7 1.7 0 0 0 -1 1.5 V21 a2 2 0 1 1 -4 0 v-0.1 a1.7 1.7 0 0 0 -1.1 -1.6 a1.7 1.7 0 0 0 -1.8 0.3 " +
            "l-0.1 0.1 a2 2 0 1 1 -2.8 -2.8 l0.1 -0.1 a1.7 1.7 0 0 0 0.3 -1.8 a1.7 1.7 0 0 0 -1.5 -1 H3 " +
            "a2 2 0 1 1 0 -4 h0.1 a1.7 1.7 0 0 0 1.6 -1.1 a1.7 1.7 0 0 0 -0.3 -1.8 l-0.1 -0.1 a2 2 0 1 1 2.8 -2.8 " +
            "l0.1 0.1 a1.7 1.7 0 0 0 1.8 0.3 H9 a1.7 1.7 0 0 0 1 -1.5 V3 a2 2 0 1 1 4 0 v0.1 a1.7 1.7 0 0 0 1 1.5 " +
            "a1.7 1.7 0 0 0 1.8 -0.3 l0.1 -0.1 a2 2 0 1 1 2.8 2.8 l-0.1 0.1 a1.7 1.7 0 0 0 -0.3 1.8 V9 " +
            "a1.7 1.7 0 0 0 1.5 1 H21 a2 2 0 1 1 0 4 h-0.1 a1.7 1.7 0 0 0 -1.5 1 z",
    )
    val Spark = stroke(
        "spark",
        "M12 3 l1.9 5.6 L19.5 10.5 L13.9 12.4 L12 18 l-1.9 -5.6 L4.5 10.5 l5.6 -1.9 z",
        "M19 17 l0.7 2 l2 0.7 l-2 0.7 L19 22.4 l-0.7 -2 l-2 -0.7 l2 -0.7 z",
    )
    val Phone = stroke(
        "phone",
        "M9 2.5 h6 a2.5 2.5 0 0 1 2.5 2.5 v14 a2.5 2.5 0 0 1 -2.5 2.5 h-6 a2.5 2.5 0 0 1 -2.5 -2.5 v-14 a2.5 2.5 0 0 1 2.5 -2.5 z",
        "M11 18.5 h2",
    )
    val Hand = stroke(
        "hand",
        "M8.4 12 V5.4 a1.44 1.44 0 0 1 2.88 0 V10.8 m0 -5.4 v-1.2 a1.44 1.44 0 0 1 2.88 0 V10.8 m0 -4.2 a1.44 1.44 0 0 1 2.88 0 " +
            "V14.4 a6 6 0 0 1 -6 6 h-0.6 a5.4 5.4 0 0 1 -4.32 -2.16 L4.2 15 a1.56 1.56 0 0 1 2.4 -1.92 L8.4 14.4",
    )
    val Bell = stroke("bell", "M18 16 V11 a6 6 0 1 0 -12 0 v5 l-2 2 h16 z M10 20.5 a2 2 0 0 0 4 0")
    val Chat = stroke(
        "chat",
        "M4 6 a2 2 0 0 1 2 -2 h12 a2 2 0 0 1 2 2 v8 a2 2 0 0 1 -2 2 h-7 l-4.5 3.5 V16 h-0.5 a2 2 0 0 1 -2 -2 z",
        "M8 8.5 h8 M8 12 h5",
    )
    val Screens = stroke(
        "screens",
        "M3.5 5.5 h13 a1.5 1.5 0 0 1 1.5 1.5 v7 a1.5 1.5 0 0 1 -1.5 1.5 h-13 a1.5 1.5 0 0 1 -1.5 -1.5 v-7 a1.5 1.5 0 0 1 1.5 -1.5 z",
        "M7.5 19 h9 M12 15.5 v3",
        "M19.5 8.5 h1 a1.5 1.5 0 0 1 1.5 1.5 v7 a1.5 1.5 0 0 1 -1.5 1.5 h-1",
    )
    val Down = stroke("down", "M6 9 l6 6 l6 -6", width = 2f)
    val HangUp = stroke(
        "hang-up",
        "M3.5 14.5 c0 -3 3.8 -5.5 8.5 -5.5 s8.5 2.5 8.5 5.5 l-0.3 1.3 a1 1 0 0 1 -1.2 0.7 l-3 -0.8 a1 1 0 0 1 -0.7 -1 v-1.6 " +
            "c-2.1 -0.7 -4.5 -0.7 -6.6 0 v1.6 a1 1 0 0 1 -0.7 1 l-3 0.8 a1 1 0 0 1 -1.2 -0.7 z",
    )
    val Keyboard = stroke(
        "keyboard",
        "M5.5 6 h13 a2.5 2.5 0 0 1 2.5 2.5 v7 a2.5 2.5 0 0 1 -2.5 2.5 h-13 a2.5 2.5 0 0 1 -2.5 -2.5 v-7 a2.5 2.5 0 0 1 2.5 -2.5 z",
        "M7 10 h.01 M10.3 10 h.01 M13.7 10 h.01 M17 10 h.01 M8 14.5 h8",
    )
    val Sound = stroke(
        "sound",
        "M4.2 9.6 h3.6 l4.8 -3.6 v12 l-4.8 -3.6 h-3.6 z",
        "M16.2 8.4 a5.1 5.1 0 0 1 0 7.2 M19.2 5.4 a9.2 9.2 0 0 1 0 13.2",
    )
    val Mute = stroke(
        "mute",
        "M4.2 9.6 h3.6 l4.8 -3.6 v12 l-4.8 -3.6 h-3.6 z",
        "M16.8 9.6 l4.8 4.8 M21.6 9.6 l-4.8 4.8",
    )
    val Link = stroke(
        "link",
        "M10 14 a4.5 4.5 0 0 0 6.4 0 l3 -3 a4.5 4.5 0 0 0 -6.4 -6.4 L12 5.6 M14 10 a4.5 4.5 0 0 0 -6.4 0 l-3 3 a4.5 4.5 0 0 0 6.4 6.4 l1 -1",
    )
    val Shield = stroke(
        "shield",
        "M12 3 l7.5 3 v5.5 c0 4.6 -3.2 8.4 -7.5 9.5 c-4.3 -1.1 -7.5 -4.9 -7.5 -9.5 V6 z",
    )
    val Close = stroke("close", "M6 6 l12 12 M18 6 L6 18", width = 2f)
    val Lock = stroke(
        "lock",
        "M7 11 V8 a5 5 0 0 1 10 0 v3",
        "M6 11 h12 a2 2 0 0 1 2 2 v6 a2 2 0 0 1 -2 2 H6 a2 2 0 0 1 -2 -2 v-6 a2 2 0 0 1 2 -2 z",
        "M12 15.5 v1.8",
    )
    val Play = stroke(
        "play",
        "M8 6.2 a1 1 0 0 1 1.5 -0.86 l8.6 5.2 a1 1 0 0 1 0 1.72 l-8.6 5.2 A1 1 0 0 1 8 16.6 Z",
    )
}
