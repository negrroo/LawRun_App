package cyborg.kaka.lawrun.utils

import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ProgressBar
import androidx.appcompat.widget.SwitchCompat

/**
 * Paints the parts of a screen a layout cannot: the active profile's colour is
 * only known at runtime, so bars, switches and buttons are tinted from code.
 * Pure view work, no shell calls.
 */
/** A screen that can repaint itself from the stored colour. */
interface Repaints {
    fun repaint()
}

object Theming {

    fun tint(view: View, color: Int) {
        when (view) {
            is ProgressBar -> {
                view.progressTintList = ColorStateList.valueOf(color)
                view.progressBackgroundTintList = ColorStateList.valueOf(
                    Color.argb(70, Color.red(color), Color.green(color), Color.blue(color))
                )
            }
            is SwitchCompat -> {
                view.thumbTintList = ColorStateList.valueOf(color)
                view.trackTintList = ColorStateList.valueOf(
                    Color.argb(120, Color.red(color), Color.green(color), Color.blue(color))
                )
            }
            is Button -> view.backgroundTintList = ColorStateList.valueOf(color)
            is ViewGroup -> for (i in 0 until view.childCount) tint(view.getChildAt(i), color)
        }
    }
}
