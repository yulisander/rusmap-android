package com.alex.rusmap.ui.signals

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import androidx.core.graphics.createBitmap
import com.alex.rusmap.core.domain.model.SignalPhase

/**
 * The traffic-light symbol of RusMap, drawn in code (the same drawing on the map, in the countdown markers and in the
 * legend): a rounded dark housing with its lenses on a short post, with a white edge so that it stands out on the day
 * and the night map alike.
 *
 * - [State.Unknown] — a position from OpenStreetMap: every lens dark and outlined, a «?» badge at the corner. No colour,
 *   no cycle: the phase is not known.
 * - [State.Lit] — fresh live data: only the lens of the reported phase is lit (red at the top, yellow in the middle, green
 *   at the bottom), the other two dimmed.
 *
 * [Kind.VEHICLE] has three lenses on a post; [Kind.CROSSING] (a signalised pedestrian crossing) two lenses over a
 * zebra, so that the two can be told apart. Sizes are in dp of a [WIDTH_DP] × [HEIGHT_DP] box whose bottom centre
 * ([ANCHOR_X_DP], [HEIGHT_DP]) is the foot of the post: the point that stands on the map.
 */
object TrafficLightGlyph {
    enum class Kind { VEHICLE, CROSSING }

    sealed interface State {
        data object Unknown : State
        data class Lit(val phase: SignalPhase) : State
    }

    const val WIDTH_DP = 23f
    const val HEIGHT_DP = 38f

    /** Horizontal centre of the housing and the post: the anchor of the symbol on the map. */
    const val ANCHOR_X_DP = 9f

    const val HOUSING = 0xFF1C2226.toInt()
    const val EDGE = 0xFFFFFFFF.toInt()
    const val LENS_OFF = 0xFF2E3A40.toInt()
    const val LENS_RING = 0xFFA7B6BD.toInt()
    const val BADGE = 0xFFFFFFFF.toInt()
    const val BADGE_MARK = 0xFF1C2226.toInt()
    const val RED = 0xFFFF3B30.toInt()
    const val YELLOW = 0xFFFFC400.toInt()
    const val GREEN = 0xFF1ED760.toInt()

    private const val LENS_RADIUS = 3.3f
    private const val HOUSING_LEFT = 2f
    private const val HOUSING_RIGHT = 16f
    private const val EDGE_WIDTH = 1.6f

    /** Centres (dp) of the lenses of [kind], from the top. */
    fun lensCenters(kind: Kind): List<Float> = when (kind) {
        Kind.VEHICLE -> listOf(11f, 19f, 27f)
        Kind.CROSSING -> listOf(14.5f, 23.5f)
    }

    /** The lens lit for [phase]: red at the top, yellow in the middle, green at the bottom (a crossing: red, green). */
    fun litLensIndex(kind: Kind, phase: SignalPhase): Int = when (kind) {
        Kind.VEHICLE -> when (phase) {
            SignalPhase.RED -> 0
            SignalPhase.YELLOW -> 1
            SignalPhase.GREEN -> 2
        }
        Kind.CROSSING -> if (phase == SignalPhase.GREEN) 1 else 0
    }

    fun lensColor(phase: SignalPhase): Int = when (phase) {
        SignalPhase.RED -> RED
        SignalPhase.YELLOW -> YELLOW
        SignalPhase.GREEN -> GREEN
    }

    /** The symbol as a bitmap at [density] (pixels per dp), for the map's symbol layer. */
    fun bitmap(density: Float, state: State, kind: Kind = Kind.VEHICLE): Bitmap {
        val bitmap = createBitmap((WIDTH_DP * density).toInt().coerceAtLeast(1), (HEIGHT_DP * density).toInt().coerceAtLeast(1))
        draw(Canvas(bitmap), density, state, kind)
        return bitmap
    }

    /** Draws the symbol with its box's top-left corner at the canvas origin. */
    fun draw(canvas: Canvas, density: Float, state: State, kind: Kind = Kind.VEHICLE) {
        val d = density
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val lenses = lensCenters(kind)
        val top = lenses.first() - 6f
        val bottom = lenses.last() + 6f

        // The white edges first (housing, and the post or the zebra of a crossing), then the dark bodies over them, so
        // that the post joins the housing.
        val housing = RectF(HOUSING_LEFT * d, top * d, HOUSING_RIGHT * d, bottom * d)
        val radius = 4f * d
        val post = RectF(7.6f * d, (bottom - 1f) * d, 10.4f * d, (HEIGHT_DP - 0.8f) * d)
        val zebra = RectF(2.6f * d, (bottom + 2.2f) * d, 15.4f * d, (HEIGHT_DP - 0.9f) * d)
        fill.color = EDGE
        when (kind) {
            Kind.VEHICLE -> canvas.drawRect(post.left - EDGE_WIDTH * d, post.top, post.right + EDGE_WIDTH * d, post.bottom + 0.8f * d, fill)
            Kind.CROSSING -> canvas.drawRoundRect(
                RectF(zebra.left - EDGE_WIDTH * d, zebra.top - EDGE_WIDTH * d, zebra.right + EDGE_WIDTH * d, zebra.bottom + 0.9f * d),
                1.8f * d,
                1.8f * d,
                fill,
            )
        }
        canvas.drawRoundRect(
            RectF(housing.left - EDGE_WIDTH * d, housing.top - EDGE_WIDTH * d, housing.right + EDGE_WIDTH * d, housing.bottom + EDGE_WIDTH * d),
            radius + EDGE_WIDTH * d,
            radius + EDGE_WIDTH * d,
            fill,
        )
        fill.color = HOUSING
        when (kind) {
            Kind.VEHICLE -> canvas.drawRect(post, fill)
            Kind.CROSSING -> {
                canvas.drawRoundRect(zebra, 1.2f * d, 1.2f * d, fill)
                fill.color = EDGE
                listOf(4.2f, 8.0f, 11.8f).forEach { x -> canvas.drawRect(x * d, zebra.top + 1.1f * d, (x + 2f) * d, zebra.bottom - 1.1f * d, fill) }
                fill.color = HOUSING
            }
        }
        canvas.drawRoundRect(housing, radius, radius, fill)

        // The lenses: dark with a light ring when off; the lit one in its colour with a glow and a highlight.
        val litPhase = (state as? State.Lit)?.phase
        val lit = litPhase?.let { litLensIndex(kind, it) }
        val cx = ANCHOR_X_DP * d
        lenses.forEachIndexed { index, cy ->
            val y = cy * d
            if (index == lit && litPhase != null) {
                val color = lensColor(litPhase)
                fill.color = color
                fill.alpha = 110
                canvas.drawCircle(cx, y, (LENS_RADIUS + 1.5f) * d, fill)
                fill.alpha = 255
                canvas.drawCircle(cx, y, LENS_RADIUS * d, fill)
                fill.color = 0xCCFFFFFF.toInt()
                canvas.drawCircle(cx - 1.1f * d, y - 1.1f * d, 0.9f * d, fill)
            } else {
                fill.color = LENS_OFF
                if (lit != null) fill.alpha = 150
                canvas.drawCircle(cx, y, LENS_RADIUS * d, fill)
                fill.alpha = 255
                stroke.color = LENS_RING
                stroke.strokeWidth = 1.1f * d
                if (lit != null) stroke.alpha = 110
                canvas.drawCircle(cx, y, LENS_RADIUS * d, stroke)
                stroke.alpha = 255
            }
        }

        // Unknown state: a «?» badge on the top right corner of the housing.
        if (state == State.Unknown) {
            val bx = 17f * d
            val by = (top + 0.5f) * d
            val r = 4.6f * d
            fill.color = BADGE
            canvas.drawCircle(bx, by, r, fill)
            stroke.color = BADGE_MARK
            stroke.strokeWidth = 1.1f * d
            canvas.drawCircle(bx, by, r, stroke)
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = BADGE_MARK
                textSize = 7.4f * d
                typeface = Typeface.DEFAULT_BOLD
                textAlign = Paint.Align.CENTER
            }
            val metrics = text.fontMetrics
            canvas.drawText("?", bx, by - (metrics.ascent + metrics.descent) / 2, text)
        }
    }
}
