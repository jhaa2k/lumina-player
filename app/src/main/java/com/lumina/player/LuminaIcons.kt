package com.lumina.player

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal enum class Mark {
    Play, Pause, File, Folder, Link, Home, Share, Moon, Settings, Search, Back, Expand, Collapse,
    Sound, Mute, Lock, Unlock, More, MoreVertical, Rotate, Grid, List, ChevronRight, ChevronDown,
    SkipBack, SkipForward, SeekBack, SeekForward, Captions, Brightness, Equalizer,
    Queue, Download, Check, Close, Plus, Heart, Clock, PictureInPicture, Sort, Reset, Camera, Scissors, Info, Gesture, Headphones, Shuffle, Edit, Trash, EqFlat, EqBass, EqVoice, EqCinema, EqRock, EqPop, EqJazz, EqClassical, EqTreble
}

/** Vector strokes in a 24-unit square; decorative because actionable icons have a labeled target. */
@Composable
internal fun LuminaMark(mark: Mark, tint: Color, modifier: Modifier = Modifier.size(22.dp)) {
    Canvas(modifier) {
        val u = this.size.minDimension / 24f
        val origin = Offset((this.size.width - 24f * u) / 2f, (this.size.height - 24f * u) / 2f)
        val outline = Stroke(width = 1.55f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
        fun pt(x: Int, y: Int) = origin + Offset(x * u, y * u)
        fun path(vararg coords: Int, closed: Boolean = false) {
            val shape = Path().apply {
                val first = pt(coords[0], coords[1])
                moveTo(first.x, first.y)
                for (i in 2 until coords.size step 2) {
                    val p = pt(coords[i], coords[i + 1])
                    lineTo(p.x, p.y)
                }
                if (closed) close()
            }
            drawPath(shape, tint, style = outline)
        }
        fun circle(x: Int, y: Int, r: Int) {
            drawCircle(tint, r * u, pt(x, y), style = outline)
        }
        fun dot(x: Int, y: Int) {
            drawCircle(tint, 1.1f * u, pt(x, y))
        }
        fun box(x: Int, y: Int, w: Int, h: Int, r: Int = 2) {
            drawRoundRect(tint, pt(x, y), Size(w * u, h * u), CornerRadius(r * u), style = outline)
        }
        fun arc(x: Int, y: Int, w: Int, h: Int, start: Float, sweep: Float) {
            drawArc(tint, start, sweep, false, pt(x, y), Size(w * u, h * u), style = outline)
        }
        fun speaker() {
            path(4,9, 8,9, 13,5, 13,19, 8,15, 4,15, closed = true)
        }
        when (mark) {
            Mark.EqFlat -> path(3,12,21,12)
            Mark.EqBass -> { path(3,18,7,7,11,11,15,17,21,19); path(3,21,21,21) }
            Mark.EqVoice -> { box(9,3,6,12,3); arc(6,7,12,11,0f,180f); path(12,18,12,22); path(8,22,16,22) }
            Mark.EqCinema -> { box(3,5,18,14); path(7,5,7,19); path(17,5,17,19); path(10,9,15,12,10,15,closed=true) }
            Mark.EqRock -> path(13,2,5,14,11,14,10,22,19,10,13,10,closed=true)
            Mark.EqPop -> { path(8,16,8,5,20,3,20,14); circle(5,17,3); circle(17,15,3) }
            Mark.EqJazz -> { path(6,4,6,15,9,19,14,19,17,15,17,9,21,9,21,13,17,13); dot(10,7); dot(10,11) }
            Mark.EqClassical -> { path(4,3,4,21,20,21,20,3,closed=true); path(8,3,8,21); path(12,3,12,21); path(16,3,16,21); path(6,3,6,12); path(14,3,14,12); path(18,3,18,12) }
            Mark.EqTreble -> { path(3,19,9,17,13,11,17,6,21,4); path(16,4,21,4,21,9) }

            Mark.Shuffle -> { path(4,7, 8,7, 16,17, 20,17); path(17,14, 20,17, 17,20); path(4,17, 8,17, 11,13); path(13,11, 16,7, 20,7); path(17,4, 20,7, 17,10) }
            Mark.Edit -> { path(5,16, 15,6, 19,10, 9,20, 4,21, 5,16, closed = true); path(13,8,17,12) }
            Mark.Trash -> { path(4,6,20,6); path(9,6,9,3,15,3,15,6); path(6,6,7,21,17,21,18,6); path(10,10,10,17); path(14,10,14,17) }
            Mark.Home -> { path(3,11,12,3,21,11); path(6,10,6,21,10,21,10,15,14,15,14,21,18,21,18,10) }
            Mark.Share -> { circle(5,12,2); circle(18,5,2); circle(18,19,2); path(7,11,16,6); path(7,13,16,18) }
            Mark.Moon -> { arc(3,3,18,18,20f,275f); arc(10,2,14,14,95f,155f) }
            Mark.Play -> path(8,5, 19,12, 8,19, closed = true)
            Mark.Pause -> { path(9,5, 9,19); path(15,5, 15,19) }
            Mark.File -> { path(6,3, 14,3, 19,8, 19,21, 6,21, closed = true); path(14,3, 14,8, 19,8) }
            Mark.Folder -> { path(3,19, 3,6, 9,6, 11,8, 21,8, 21,19, closed = true); path(5,11, 19,11) }
            Mark.Link -> {
                arc(3,9,9,9,35f,220f); arc(12,6,9,9,215f,220f)
                path(9,15, 15,9)
            }
            Mark.Settings -> {
                val gear = Path()
                for (tooth in 0 until 8) {
                    for (i in 0 until 4) {
                        val angle = (tooth * 45.0 + listOf(-22.5, -11.0, 11.0, 22.5)[i]) * Math.PI / 180.0
                        val radius = if (i == 1 || i == 2) 10f else 7.8f
                        val x = origin.x + (12f + radius * kotlin.math.cos(angle).toFloat()) * u
                        val y = origin.y + (12f + radius * kotlin.math.sin(angle).toFloat()) * u
                        if (tooth == 0 && i == 0) gear.moveTo(x, y) else gear.lineTo(x, y)
                    }
                }
                gear.close(); drawPath(gear, tint, style = outline); circle(12,12,3)
            }
            Mark.Search -> { circle(10,10,5); path(14,14, 20,20) }
            Mark.Back -> { path(11,5, 4,12, 11,19); path(4,12, 20,12) }
            Mark.Expand -> {
                path(4,9, 4,4, 9,4); path(15,4, 20,4, 20,9)
                path(20,15, 20,20, 15,20); path(9,20, 4,20, 4,15)
            }
            Mark.Collapse -> {
                path(4,9, 9,9, 9,4); path(15,4, 15,9, 20,9)
                path(20,15, 15,15, 15,20); path(9,20, 9,15, 4,15)
            }
            Mark.Sound -> { speaker(); arc(11,8,9,8,-65f,130f); arc(10,5,13,14,-61f,122f) }
            Mark.Mute -> { speaker(); path(17,10, 21,14); path(21,10, 17,14) }
            Mark.Lock, Mark.Unlock -> {
                box(5,10,14,11)
                arc(8,3,8,8,180f,180f)
                path(8,7, 8,10)
                if (mark == Mark.Lock) path(16,7, 16,10)
                path(12,14, 12,17)
            }
            Mark.More -> { dot(6,12); dot(12,12); dot(18,12) }
            Mark.MoreVertical -> { dot(12,6); dot(12,12); dot(12,18) }
            Mark.Rotate -> { arc(3,3,18,18,180f,300f); path(3,5, 3,12, 10,12) }
            Mark.Grid -> { box(4,4,6,6,1); box(14,4,6,6,1); box(4,14,6,6,1); box(14,14,6,6,1) }
            Mark.List -> for (y in 6..18 step 6) { dot(5,y); path(9,y, 20,y) }
            Mark.ChevronRight -> path(9,5, 16,12, 9,19)
            Mark.ChevronDown -> path(5,9, 12,16, 19,9)
            Mark.SkipBack -> { path(5,5, 5,19); path(19,5, 9,12, 19,19, closed = true) }
            Mark.SkipForward -> { path(19,5, 19,19); path(5,5, 15,12, 5,19, closed = true) }
            Mark.SeekBack, Mark.Reset -> { arc(3,3,18,18,180f,300f); path(3,5, 3,12, 10,12) }
            Mark.SeekForward -> { arc(3,3,18,18,0f,-300f); path(21,5, 21,12, 14,12) }
            Mark.Captions -> { box(3,5,18,14); path(6,12, 10,12); path(13,12, 18,12); path(6,15, 14,15); path(17,15, 18,15) }
            Mark.Brightness -> {
                circle(12,12,4)
                path(12,2, 12,4); path(12,20, 12,22); path(2,12, 4,12); path(20,12, 22,12)
                path(5,5, 6,6); path(18,18, 19,19); path(5,19, 6,18); path(18,6, 19,5)
            }
            Mark.Equalizer -> {
                for ((x, y) in listOf(5 to 9, 12 to 15, 19 to 8)) {
                    path(x,4, x,y-2); path(x,y+2, x,20); path(x-2,y, x+2,y)
                }
            }
            Mark.Queue -> { path(4,6, 19,6); path(4,11, 15,11); path(4,16, 11,16); path(15,14, 20,17, 15,20, closed = true) }
            Mark.Download -> { path(12,4, 12,15); path(8,11, 12,15, 16,11); path(5,16, 5,20, 19,20, 19,16) }
            Mark.Check -> path(5,12, 10,17, 19,7)
            Mark.Close -> { path(6,6, 18,18); path(6,18, 18,6) }
            Mark.Plus -> { path(12,5, 12,19); path(5,12, 19,12) }
            Mark.Heart -> {
                fun Path.curve(x1: Int, y1: Int, x2: Int, y2: Int, x: Int, y: Int) {
                    val a = pt(x1, y1); val b = pt(x2, y2); val c = pt(x, y)
                    cubicTo(a.x, a.y, b.x, b.y, c.x, c.y)
                }
                val heart = Path().apply {
                    val start = pt(12,20)
                    moveTo(start.x, start.y)
                    curve(7,16, 3,13, 3,9); curve(3,4, 9,3, 12,8)
                    curve(15,3, 21,4, 21,9); curve(21,13, 17,16, 12,20)
                    close()
                }
                drawPath(heart, tint, style = outline)
            }
            Mark.Camera -> { box(3,7,18,13); path(8,7, 9,4, 15,4, 16,7); circle(12,13,4) }
            Mark.Scissors -> { circle(6,6,3); circle(6,18,3); path(8,8, 21,21); path(8,16, 21,3) }
            Mark.Info -> { circle(12,12,9); dot(12,8); path(12,11, 12,16) }
            Mark.Gesture -> { path(8,13, 8,6, 9,4, 11,4, 12,6, 12,12, 13,10, 15,10, 16,12, 18,11, 20,13, 20,16, 17,21, 11,21, 5,15, 5,13, 7,12, 9,14); }
            Mark.Headphones -> { arc(3,3,18,18,180f,180f); box(3,11,4,8,2); box(17,11,4,8,2) }
            Mark.Clock -> { circle(12,12,8); path(12,7, 12,12, 16,14) }
            Mark.PictureInPicture -> { box(3,5,18,14); box(12,11,6,5,1) }
            Mark.Sort -> { path(4,6, 17,6); path(4,12, 13,12); path(4,18, 9,18); path(18,10, 18,19); path(15,16, 18,19, 21,16) }
        }
    }
}

@Composable
internal fun ActionMark(mark: Mark, label: String, tint: Color, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
        LuminaMark(mark, tint)
    }
}


/** Only the glyph receives a small opposing-color shadow: no scrim, pill or tile. */
@Composable
internal fun LuminaVideoMark(mark: Mark, tint: Color, modifier: Modifier = Modifier.size(22.dp)) {
    Box(modifier) {
        LuminaMark(mark, luminaReadableInk(tint).copy(alpha = .85f * tint.alpha),
            Modifier.matchParentSize().offset(x = .8.dp, y = .8.dp))
        LuminaMark(mark, tint, Modifier.matchParentSize())
    }
}

internal fun TextStyle.luminaVideoShadow(ink: Color): TextStyle =
    copy(shadow = Shadow(luminaReadableInk(ink).copy(alpha = .9f), Offset(1f, 1f), 2f))

@Composable
internal fun LuminaVideoActionMark(mark: Mark, label: String, tint: Color, onClick: () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
        LuminaVideoMark(mark, tint)
    }
}
