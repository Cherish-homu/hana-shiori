package io.github.hanashiori.reader.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.core.graphics.withSave
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.roundToInt

@Composable
internal fun TextPageCurl(
    state: TextCurlState<TextSnapshot>,
    rightToLeft: Boolean,
    paper: Int,
    enabled: Boolean,
    onTap: (Float, Float) -> Unit,
) {
    val tap by rememberUpdatedState(onTap)
    val fold = state.fold
    LaunchedEffect(fold) {
        if (fold == null || !fold.settling) return@LaunchedEffect
        val start = state.progress
        val end = if (fold.returning) 0f else 1f
        val duration = when {
            fold.returning -> 110
            state.queued != 0 -> 95
            start > 0f -> (165 * (1f - start)).roundToInt().coerceAtLeast(65)
            else -> 210
        }
        val easing = if (start > 0f) LinearOutSlowInEasing else FastOutSlowInEasing
        animate(start, end, animationSpec = tween(duration, easing = easing)) { value, _ ->
            state.advance(fold, value)
        }
        state.finish(fold)
    }

    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { clip = true }
            .pointerInput(state, rightToLeft, enabled) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    if (enabled) state.touchDown()
                    val width = size.width.coerceAtLeast(1).toFloat()
                    val height = size.height.coerceAtLeast(1).toFloat()
                    val slop = viewConfiguration.touchSlop
                    val tracker = VelocityTracker()
                    tracker.addPosition(down.uptimeMillis, down.position)
                    var swiping = false
                    var axis = 0
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.singleOrNull()
                        if (change == null || change.id != down.id || change.isConsumed) {
                            state.cancelDrag()
                            break
                        }
                        change.consume()
                        tracker.addPosition(change.uptimeMillis, change.position)
                        val offset = change.position - down.position
                        if (axis == 0 && offset.getDistance() > slop) {
                            // A swipe may start anywhere, including the centre.
                            axis = if (offset.x < 0f) -1 else 1
                            swiping = enabled && abs(offset.x) > abs(offset.y) * 1.15f
                        }
                        val delta = if (rightToLeft) axis else -axis
                        val distance = offset.x * axis
                        if (swiping) {
                            val tilt = (down.position.y / height * 2f - 1f).coerceIn(-1f, 1f)
                            state.drag(delta, (distance - slop) / width, tilt)
                        }
                        if (!change.pressed) {
                            if (axis == 0) {
                                tap((down.position.x / width).coerceIn(0f, 1f), (down.position.y / height).coerceIn(0f, 1f))
                            } else if (swiping) {
                                val speed = tracker.calculateVelocity().x * axis
                                if (shouldTurn(distance, speed, width, slop)) state.request(delta)
                                else state.cancelDrag()
                            }
                            break
                        }
                    }
                }
            }
            .drawWithCache {
                val renderer = PaperRenderer(size.width, size.height, paper, rightToLeft)
                onDrawBehind {
                    val canvas = drawContext.canvas.nativeCanvas
                    val frame = state.fold
                    if (frame == null) {
                        renderer.flat(canvas, state.visible?.bitmap)
                    } else {
                        renderer.curl(canvas, frame, state.progress)
                    }
                }
            }
    )
}

internal fun shouldTurn(distance: Float, velocity: Float, width: Float, slop: Float): Boolean {
    if (distance <= slop || velocity < -width * .65f) return false
    return distance >= width * .18f || (distance >= width * .045f && velocity > width * .75f)
}

/** Draw the moving sheet and its reflection in fold-local coordinates. All
 * paints and gradients live for the viewport's lifetime, not just one frame. */
private class PaperRenderer(
    private val width: Float,
    private val height: Float,
    private val paper: Int,
    private val rtl: Boolean,
) {
    private val rect = RectF(0f, 0f, width, height)
    private val ink = Paint(Paint.FILTER_BITMAP_FLAG)
    private val reverse = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = 44 }
    private val side = if (rtl) -1f else 1f
    private val spread = width * .09f
    private val extent = width + height
    private val shadow = Paint().apply {
        shader = LinearGradient(0f, 0f, spread, 0f,
            intArrayOf(0x55000000, 0x1A000000, 0x00000000), null, Shader.TileMode.CLAMP)
    }
    private val bend = Paint().apply {
        shader = LinearGradient(0f, 0f, spread * 1.5f, 0f,
            intArrayOf(0x37000000, 0x1A000000, 0x26FFFFFF, 0x00FFFFFF), null, Shader.TileMode.CLAMP)
    }

    fun flat(canvas: Canvas, page: Bitmap?) {
        if (page == null) canvas.drawColor(paper) else canvas.drawBitmap(page, null, rect, ink)
    }

    fun curl(canvas: Canvas, frame: CurlFold<TextSnapshot>, progress: Float) {
        val forward = frame.direction > 0
        val front = if (forward) frame.source.bitmap else frame.destination.bitmap
        val under = if (forward) frame.destination.bitmap else frame.source.bitmap
        val t = if (forward) progress else 1f - progress
        if (t <= 0f || t >= 1f) return flat(canvas, if (t <= 0f) front else under)
        val x = width * (if (rtl) t else 1f - t)
        val y = height / 2f
        val lift = 4f * t * (1f - t)
        val angle = side * atan(width / height * .38f * frame.tilt * lift) * (180f / Math.PI.toFloat())
        flat(canvas, under)
        canvas.withSave {
            translate(x, y)
            rotate(angle)
            scale(side, 1f)
            shadow.alpha = (255 * lift).roundToInt()
            drawRect(0f, -extent, spread, extent, shadow)
            clipRect(-extent, -extent, 0f, extent)
            withSave {
                scale(side, 1f)
                rotate(-angle)
                translate(-x, -y)
                flat(this, front)
            }
            // Reflect the folded portion across the moving crease. Only the
            // paper back shows through, so the underlying page stays legible.
            scale(-side, 1f)
            rotate(-angle)
            translate(-x, -y)
            withSave {
                if (!rtl) translate(rect.right, 0f)
                scale(side, 1f)
                drawRect(0f, 0f, spread, rect.bottom, shadow)
            }
            clipRect(rect)
            drawColor(paper)
            drawBitmap(front, null, rect, reverse)
            translate(x, y)
            rotate(angle)
            scale(side, 1f)
            drawRect(0f, -extent, spread * 1.5f, extent, bend)
        }
    }
}
