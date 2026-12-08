package com.finals.lr.ui.mascot

/**
 * Geometry of the Brown mascot, sliced out of the `u32-brown-body.png` parts
 * atlas. Kotlin mirrors docs/design/assets/mascot/rig.json, which stays the
 * design-side source of truth.
 *
 * Offsets are rig units on a [CANVAS_WIDTH] x [CANVAS_HEIGHT] canvas. Scale the
 * whole canvas by [RENDER_SCALE]; scaling parts individually breaks the rig.
 */
enum class RigPart(
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val pivotX: Float,
    val pivotY: Float,
    /** Shadow, cape and legs must not steal taps near a card edge. */
    val touchable: Boolean,
) {
    SHADOW(53, 184, 63, 20, 0.5f, 0.5f, false),
    CAPE(44, 94, 80, 62, 0.5f, 0.10f, false),
    LEG_LEFT(58, 147, 30, 41, 0.5f, 0.10f, false),
    LEG_RIGHT(81, 151, 29, 37, 0.5f, 0.10f, false),
    TORSO(55, 111, 60, 45, 0.5f, 0.90f, true),
    ARM_LEFT(38, 115, 33, 37, 0.72f, 0.14f, true),
    ARM_RIGHT(101, 117, 29, 32, 0.18f, 0.16f, true),
    HEAD(47, 44, 76, 73, 0.5f, 0.96f, true),
    ;

    companion object {
        /** Draw order, back to front. */
        val DRAW_ORDER: List<RigPart> = listOf(
            SHADOW, CAPE, LEG_LEFT, LEG_RIGHT, TORSO, ARM_LEFT, ARM_RIGHT, HEAD,
        )
    }
}

object BrownRig {
    const val CANVAS_WIDTH: Int = 170
    const val CANVAS_HEIGHT: Int = 210
    const val RENDER_SCALE: Float = 0.56f

    /** Where the feet sit inside the canvas; used to stand him on a card edge. */
    const val GROUND_Y: Int = 194

    val renderedWidth: Int get() = (CANVAS_WIDTH * RENDER_SCALE).toInt()
    val renderedHeight: Int get() = (CANVAS_HEIGHT * RENDER_SCALE).toInt()
}
