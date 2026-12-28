package cyborg.kaka.lawrun.utils

import android.content.Context
import android.os.Handler
import android.os.Looper
import cyborg.kaka.lawrun.R

/**
 * The active profile's colour, cached.
 *
 * Reading the profile means a root shell call, and a shell call on the main
 * thread is what froze the app: every screen asked for the colour while it was
 * being drawn. The profile id is now cached, the shell read happens on a
 * background thread, and screens paint from the cache immediately and repaint
 * when a fresh value arrives.
 */
object Theme {

    private const val PROP = "persist.lawrun.profile"

    @Volatile
    private var profileId: String? = null

    @Volatile
    private var refreshing = false

    private val main = Handler(Looper.getMainLooper())

    /** Never blocks: uses the last known profile, Default until the first read lands. */
    fun current(ctx: Context): Int = colorFor(ctx, profileId ?: "1")

    /** Set from the tap that changed the profile, so the whole app follows at once. */
    fun setProfile(id: String) {
        profileId = id
    }

    /** Read the profile off the main thread and tell the caller when it changed. */
    fun refresh(ctx: Context, onChanged: () -> Unit) {
        if (refreshing) return
        refreshing = true
        Thread {
            val id = try {
                Utils.getProp(PROP)
            } catch (t: Throwable) {
                ""
            }
            refreshing = false
            if (id.isNotEmpty() && id != profileId) {
                profileId = id
                main.post { onChanged() }
            }
        }.start()
    }

    private fun colorFor(ctx: Context, id: String): Int = when (id) {
        "0" -> ctx.getColor(R.color.balance_2300ma)
        "2" -> ctx.getColor(R.color.battery_1800ma)
        "3" -> ctx.getColor(R.color.performance_3300ma)
        "4" -> ctx.getColor(R.color.gaming_3500ma)
        else -> ctx.getColor(R.color.e_balance_2800ma)
    }
}
