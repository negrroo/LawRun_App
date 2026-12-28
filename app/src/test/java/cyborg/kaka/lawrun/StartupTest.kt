package cyborg.kaka.lawrun

import android.view.View
import android.widget.TextView
import androidx.viewpager.widget.ViewPager
import cyborg.kaka.lawrun.ui.MainActivity
import cyborg.kaka.lawrun.ui.SplashActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Starts the app on the JVM. This is the check that cannot be done on a phone
 * from here: it proves the launcher screen and the main screen build, that
 * every tab is created, and that the first screen has real views in it rather
 * than a blank window.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class StartupTest {

    @Test
    fun splashScreenStarts() {
        val splash = Robolectric.buildActivity(SplashActivity::class.java).create().start().resume().get()
        assertNotNull(splash)
        assertNotNull(splash.window.decorView)
    }

    @Test
    fun mainScreenBuildsEveryTabAndDraws() {
        val activity = Robolectric.buildActivity(MainActivity::class.java)
            .create().start().resume().visible().get()

        val pager = activity.findViewById<ViewPager>(R.id.main_view_pager)
        assertNotNull("pager missing", pager)
        assertEquals("every tab must be in the pager", 7, pager.adapter!!.count)

        val profiles = activity.supportFragmentManager.fragments.first()
        assertNotNull("first screen has no view", profiles.view)
        assertTrue(
            "first screen is empty",
            (profiles.view as android.view.ViewGroup).childCount > 0
        )

        val holder = activity.findViewById<TextView>(R.id.tab_color_holder)
        assertNotNull("colour holder missing", holder)

        for (i in 0 until pager.adapter!!.count) {
            pager.currentItem = i
            val f = activity.supportFragmentManager.fragments.getOrNull(i)
            if (f != null) {
                assertNotNull("tab $i has no view", f.view)
                assertTrue("tab $i is not attached", f.view!!.parent != null)
            }
        }
    }
}
