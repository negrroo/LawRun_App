package cyborg.kaka.lawrun.utils

import android.content.Context
import cyborg.kaka.lawrun.R

/** A screen that repaints itself when the applied profile changes. */
interface ThemeAware {
    fun onThemeChanged()
}

/**
 * The active profile's colour, kept in memory.
 *
 * The old app read the profile once and stored the result in a hidden TextView
 * that every screen then read back, so only one place ever paid for the root
 * call. This keeps that shape: MainActivity does the one read, off the main
 * thread, and every screen paints from the value cached here. Nothing on a
 * screen ever runs a shell command, so opening a tab cannot block the UI.
 */
object Theme {

    const val PROP = "persist.lawrun.profile"

    /** Last known applied profile, "1" until the activity has read it. */
    @Volatile
    var profileId: String = "1"
        private set

    @Volatile
    private var cached: Int = 0

    /** Called from the one place that read the profile, and from a profile tap. */
    fun set(id: String) {
        profileId = id
        cached = 0
    }

    /** Never blocks and never runs a shell command. */
    fun current(ctx: Context): Int {
        val c = cached
        if (c != 0) return c
        val fresh = colorFor(ctx, profileId)
        cached = fresh
        return fresh
    }

    private fun colorFor(ctx: Context, id: String): Int = when (id) {
        "0" -> ctx.getColor(R.color.balance_2300ma)
        "2" -> ctx.getColor(R.color.battery_1800ma)
        "3" -> ctx.getColor(R.color.performance_3300ma)
        "4" -> ctx.getColor(R.color.gaming_3500ma)
        else -> ctx.getColor(R.color.e_balance_2800ma)
    }
}
