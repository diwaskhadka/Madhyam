package dev.madhyam.ui

import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.TweenSpec
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import kotlin.math.abs
import kotlin.math.pow

/**
 * The app's motion: everything starts at full speed and settles, nothing eases in.
 */
object Motion {
    /** Ease-out: 1 - (1 - t)^power. Panels use 4, rows of posters 5. */
    fun easeOut(power: Float) = Easing { t -> 1f - (1f - t).pow(power) }

    /** The menu and the category column opening or closing (they push the page): 380 ms. */
    fun <T> panel(): TweenSpec<T> = tween(380, easing = easeOut(4f))

    /** Up or Down in a list: the list moves under a fixed highlight in 195 ms. */
    val listScroll: AnimationSpec<Float> = tween(195, easing = easeOut(2.5f))

    /** Down to another row of posters: 310 ms. */
    val rowScroll: AnimationSpec<Float> = tween(310, easing = easeOut(5f))

    /** A film's or series' page appearing over the grid, and going on Back. */
    const val DETAILS_FADE_MS = 150

    /** Another section's page appearing. */
    const val SECTION_FADE_MS = 250

    val fadeEasing = easeOut(2f)
}

/**
 * The focused row stays at the same place, a third down the list, and the list moves under it,
 * as Android TV does by default (that pivot), but with the timing above instead of a spring.
 */
@OptIn(ExperimentalFoundationApi::class)
class PivotScroll(private val animation: AnimationSpec<Float>, private val pivot: Float = 0.3f) : BringIntoViewSpec {
    @Deprecated("Still read by Compose 1.9 for bring-into-view")
    override val scrollAnimationSpec: AnimationSpec<Float> get() = animation

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
        val itemSize = abs(size)
        val target = pivot * containerSize
        // An item too tall for the space under the pivot lines up with the bottom instead.
        val leading = if (itemSize <= containerSize && containerSize - target < itemSize) containerSize - itemSize else target
        return offset - leading
    }
}

val ListScrollSpec = PivotScroll(Motion.listScroll)
val RowScrollSpec = PivotScroll(Motion.rowScroll)
