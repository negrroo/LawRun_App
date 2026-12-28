package cyborg.kaka.lawrun.ui

import android.os.Bundle
import android.view.View.INVISIBLE
import android.view.View.VISIBLE
import androidx.appcompat.app.AppCompatActivity
import androidx.viewpager.widget.ViewPager
import cyborg.kaka.lawrun.R
import cyborg.kaka.lawrun.databinding.ActivityMainBinding
import cyborg.kaka.lawrun.ui.fragments.*
import cyborg.kaka.lawrun.ui.fragments.adapters.FragmentsPagerAdapter
import cyborg.kaka.lawrun.utils.Theme
import cyborg.kaka.lawrun.utils.ThemeAware
import cyborg.kaka.lawrun.utils.Utils

class MainActivity : AppCompatActivity() {

    var themeColor = 0 // Self Explanatory
    private lateinit var layout: ActivityMainBinding

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        layout = ActivityMainBinding.inflate(layoutInflater)
        setContentView(layout.root)

        // Tab Title OnClick
        layout.tabProfiles.setOnClickListener { layout.mainViewPager.currentItem = 0 }
        layout.tabCustom.setOnClickListener { layout.mainViewPager.currentItem = 1 }
        layout.tabStats.setOnClickListener { layout.mainViewPager.currentItem = 2 }
        layout.tabKernel.setOnClickListener { layout.mainViewPager.currentItem = 3 }
        layout.tabBattery.setOnClickListener { layout.mainViewPager.currentItem = 4 }
        layout.tabGame.setOnClickListener { layout.mainViewPager.currentItem = 5 }

        // Heart Icon Click
        layout.tabHeart.setOnClickListener { layout.mainViewPager.currentItem = 6 }

        // Apply Colors To Tab Texts After Tab Change
        layout.mainViewPager.addOnPageChangeListener(object : ViewPager.OnPageChangeListener {
            override fun onPageSelected(position: Int) {
                resetColors()
                when (position) {
                    0 -> {
                        layout.textProfiles.setTextColor(themeColor)
                        layout.tabIndicatorProfiles.visibility = VISIBLE
                        layout.tabIndicatorProfiles.setBackgroundColor(themeColor)
                    }
                    1 -> {
                        layout.textCustom.setTextColor(themeColor)
                        layout.tabIndicatorCustom.visibility = VISIBLE
                        layout.tabIndicatorCustom.setBackgroundColor(themeColor)
                    }
                    2 -> {
                        layout.textStats.setTextColor(themeColor)
                        layout.tabIndicatorStats.visibility = VISIBLE
                        layout.tabIndicatorStats.setBackgroundColor(themeColor)
                    }
                    3 -> {
                        layout.textKernel.setTextColor(themeColor)
                        layout.tabIndicatorKernel.visibility = VISIBLE
                        layout.tabIndicatorKernel.setBackgroundColor(themeColor)
                    }
                    4 -> {
                        layout.textBattery.setTextColor(themeColor)
                        layout.tabIndicatorBattery.visibility = VISIBLE
                        layout.tabIndicatorBattery.setBackgroundColor(themeColor)
                    }
                    5 -> {
                        layout.textGame.setTextColor(themeColor)
                        layout.tabIndicatorGame.visibility = VISIBLE
                        layout.tabIndicatorGame.setBackgroundColor(themeColor)
                    }
                }
            }

            override fun onPageScrolled(
                position: Int,
                positionOffset: Float,
                positionOffsetPixels: Int
            ) {
            }

            override fun onPageScrollStateChanged(state: Int) {}
        })

        // Add Pages to Adapter
        addPages()
    }

    // Add Pages To FragmentsPager
    private fun addPages() {
        val pagerAdapter = FragmentsPagerAdapter(supportFragmentManager)
        pagerAdapter.addFragment(ProfilesFragment())
        pagerAdapter.addFragment(CustomProfileFragment())
        pagerAdapter.addFragment(StatsFragment())
        pagerAdapter.addFragment(KernelFragment())
        pagerAdapter.addFragment(BatteryFragment())
        pagerAdapter.addFragment(GameFragment())
        pagerAdapter.addFragment(AboutFragment())

        // Stop Refreshing Tabs
        layout.mainViewPager.offscreenPageLimit = 7

        // Set Adapter
        layout.mainViewPager.adapter = pagerAdapter
    }

    // The one place that reads the applied profile: one root call, off the main
    // thread. Screens only ever read the cached colour, exactly as they used to
    // read it back from the colour holder view.
    override fun onResume() {
        super.onResume()
        refreshTheme()
    }

    private fun refreshTheme() {
        Thread {
            val id = try {
                Utils.getProp(Theme.PROP)
            } catch (t: Throwable) {
                ""
            }
            if (id.isEmpty() || id == Theme.profileId) return@Thread
            runOnUiThread {
                Theme.set(id)
                repaint()
            }
        }.start()
    }

    /** Repaint every screen from the cached colour. No root calls anywhere. */
    fun repaint() {
        supportFragmentManager.fragments.forEach {
            if (it is ThemeAware && it.isAdded && it.view != null) it.onThemeChanged()
        }
        resetColors()
    }

    // Reset To Default Colors
    private fun resetColors() {
        themeColor = layout.tabColorHolder.textColors.defaultColor
        layout.textProfiles.setTextColor(getColor(R.color.text_dark))
        layout.tabIndicatorProfiles.visibility = INVISIBLE
        layout.textCustom.setTextColor(getColor(R.color.text_dark))
        layout.tabIndicatorCustom.visibility = INVISIBLE
        layout.textStats.setTextColor(getColor(R.color.text_dark))
        layout.tabIndicatorStats.visibility = INVISIBLE
        layout.textKernel.setTextColor(getColor(R.color.text_dark))
        layout.tabIndicatorKernel.visibility = INVISIBLE
        layout.textBattery.setTextColor(getColor(R.color.text_dark))
        layout.tabIndicatorBattery.visibility = INVISIBLE
        layout.textGame.setTextColor(getColor(R.color.text_dark))
        layout.tabIndicatorGame.visibility = INVISIBLE
    }
}
