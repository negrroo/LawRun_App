package cyborg.kaka.lawrun.ui.fragments

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.fragment.app.Fragment
import cyborg.kaka.lawrun.R
import cyborg.kaka.lawrun.databinding.FragmentStatsBinding
import cyborg.kaka.lawrun.services.FPS
import cyborg.kaka.lawrun.services.FPSTile
import cyborg.kaka.lawrun.utils.AppsMonitor
import cyborg.kaka.lawrun.utils.Constants
import cyborg.kaka.lawrun.utils.CpuMonitor
import cyborg.kaka.lawrun.utils.Utils
import cyborg.kaka.lawrun.utils.Constants.PROP_LAWRUN_SUPPORT
import cyborg.kaka.lawrun.utils.Utils.getProp
import java.util.concurrent.Executors


class StatsFragment : Fragment() {

    private lateinit var layout: FragmentStatsBinding // ViewBinding

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    // Refresh CPU Monitor every 1.5s while the tab is visible
    private val cpuRunnable = object : Runnable {
        override fun run() {
            executor.execute {
                val snap = CpuMonitor.sample()
                handler.post {
                    if (isAdded && view != null) renderCpu(snap)
                }
            }
            handler.postDelayed(this, 1500)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        layout = FragmentStatsBinding.inflate(inflater, container, false)

        // FPS On/Off Switch
        layout.switchFpsMeter.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) {
                if (!Settings.canDrawOverlays(activity)) {
                    val packageName = activity!!.packageName
                    val intent = Intent(
                        "android.settings.action.MANAGE_OVERLAY_PERMISSION",
                        Uri.parse("package:$packageName")
                    )
                    activity!!.startActivityForResult(intent, 1)
                } else {
                    activity!!.startForegroundService(Intent(activity, FPS::class.java))
                }
            } else {
                activity!!.stopService(Intent(activity, FPS::class.java))
            }

            // Get FPS Running
            getFPSMeter()
        }

        // Battery Monitor Click
        layout.switchBatteryMonitor.setOnCheckedChangeListener { _, _ ->
            Toast.makeText(
                activity,
                "Currently in beta - Working day/night to add features (Click heart icon on top right corner)",
                Toast.LENGTH_LONG
            ).show()
            layout.switchBatteryMonitor.isChecked = false
        }

        // Best Tweaks Switch Listener
        layout.switchBestTweaks.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked) Utils.setProp(Constants.PROP_BEST_TWEAKS, "1")
            else Utils.setProp(Constants.PROP_BEST_TWEAKS, "0")
            getBestTweaks()
        }

        // Apps Monitor Refresh Click
        layout.tvToggleApps.setOnClickListener {
            appsPaused = !appsPaused
            layout.tvToggleApps.text = if (appsPaused) "PLAY" else "PAUSE"
        }

        // Check LawRun Support
        if (getProp(PROP_LAWRUN_SUPPORT) != "1") {
            disableProfileScreen()
        }

        // Monitors need root; warn once if missing
        if (!CpuMonitor.hasRoot()) {
            layout.tvCpuUsage.text = "CPU: root required"
            layout.tvCpuTemp.text = ""
            layout.tvToggleApps.isEnabled = false
        }

        return layout.root
    }

    // Reset Colors
    private fun resetColors() {
        // GetTheme Color
        val mainContainer: LinearLayout = activity!!.findViewById(R.id.mainContainer)
        val colorHolder = mainContainer.findViewById<TextView>(R.id.tab_color_holder)
        val themeColor = colorHolder.textColors.defaultColor
        layout.tvFpsMeterTitle.setTextColor(themeColor)
        layout.tvBatteryMonitor.setTextColor(themeColor)
        layout.tvBestTweaks.setTextColor(themeColor)
        layout.tvCpuMonitorTitle.setTextColor(themeColor)
        layout.tvAppsMonitorTitle.setTextColor(themeColor)
        layout.tvToggleApps.setTextColor(themeColor)
    }

    // Get FPS Running
    private fun getFPSMeter() {
        layout.switchFpsMeter.isChecked = isFPSServiceAlive()
        FPSTile.Service.isRunning = isFPSServiceAlive()
    }

    // Check FPS Service State
    private fun isFPSServiceAlive(): Boolean {
        val manager = activity!!.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager?
        for (service in manager!!.getRunningServices(Int.MAX_VALUE)) {
            if (FPS::class.java.name == service.service.className) {
                return true
            }
        }
        return false
    }

    // Best Tweaks Switch State
    private fun getBestTweaks() {
        layout.switchBestTweaks.isChecked = Utils.getProp(Constants.PROP_BEST_TWEAKS) == "1"
    }

    // lawRun Not Available
    private fun disableProfileScreen() {
        layout.switchBestTweaks.visibility = View.GONE
    }

    // CPU Monitor

    private fun renderCpu(snap: CpuMonitor.Snapshot) {
        val ctx = context ?: return
        layout.tvCpuUsage.text = if (snap.usage >= 0) "CPU: ${snap.usage}%" else "CPU: --%"
        layout.pbCpuUsage.progress = if (snap.usage >= 0) snap.usage else 0

        // Temp color: green < 60C, orange < 75C, red above
        val tempColor = when {
            snap.tempC <= 0.0 -> R.color.text_dark
            snap.tempC < 60.0 -> R.color.battery_1800ma
            snap.tempC < 75.0 -> R.color.performance_3300ma
            else -> R.color.gaming_3500ma
        }
        layout.tvCpuTemp.text =
            if (snap.tempC > 0.0) "Temp: ${"%.1f".format(snap.tempC)}°C" else "Temp: --"
        layout.tvCpuTemp.setTextColor(ctx.getColor(tempColor))

        layout.llCpuCores.removeAllViews()
        if (snap.cores.isEmpty()) {
            layout.llCpuCores.addView(makeRow(ctx, "Frequency info not available"))
            return
        }
        for (core in snap.cores) {
            val row = LayoutInflater.from(ctx).inflate(R.layout.item_core_freq, layout.llCpuCores, false)
            val tvCore = row.findViewById<TextView>(R.id.tv_core)
            val pb = row.findViewById<ProgressBar>(R.id.pb_core)
            val tvFreq = row.findViewById<TextView>(R.id.tv_freq)
            tvCore.text = "cpu${core.core}"
            if (core.mhz < 0) {
                tvFreq.text = "offline"
                tvFreq.setTextColor(ctx.getColor(R.color.text_dark))
                pb.max = 1
                pb.progress = 0
            } else {
                tvFreq.text = "${core.mhz} MHz"
                pb.max = if (core.maxMhz > 0) core.maxMhz else core.mhz
                pb.progress = core.mhz
            }
            layout.llCpuCores.addView(row)
        }
    }

    // Apps Monitor

    // Auto-refresh every 3s while the tab is visible; one sample at a time, skipped while paused
    private var appsPaused = false
    private var appsBusy = false
    private val appsRunnable = object : Runnable {
        override fun run() {
            if (!appsPaused) loadApps()
            handler.postDelayed(this, 3000)
        }
    }

    private fun loadApps() {
        if (appsBusy) return
        appsBusy = true
        executor.execute {
            val apps = AppsMonitor.topApps(12)
            handler.post {
                appsBusy = false
                if (isAdded && view != null) renderApps(apps)
            }
        }
    }

    private fun renderApps(apps: List<AppsMonitor.Proc>) {
        val ctx = context ?: return
        layout.llAppsList.removeAllViews()
        if (apps.isEmpty()) {
            layout.llAppsList.addView(makeRow(ctx, "No process data"))
            return
        }
        val pm = ctx.packageManager
        val maxPct = apps.maxOf { it.cpuPercent }.coerceAtLeast(1)
        for (proc in apps) {
            val row = LayoutInflater.from(ctx).inflate(R.layout.item_app_usage, layout.llAppsList, false)
            val iv = row.findViewById<ImageView>(R.id.iv_icon)
            val tvName = row.findViewById<TextView>(R.id.tv_name)
            val pb = row.findViewById<ProgressBar>(R.id.pb_app)
            val tvPct = row.findViewById<TextView>(R.id.tv_pct)
            // Full package name comes from cmdline; system processes keep their binary name
            val label = try {
                val info = pm.getApplicationInfo(proc.name, 0)
                iv.setImageDrawable(pm.getApplicationIcon(info))
                pm.getApplicationLabel(info).toString()
            } catch (e: PackageManager.NameNotFoundException) {
                iv.setImageResource(android.R.drawable.sym_def_app_icon)
                proc.name
            }
            tvName.text = label
            pb.max = maxPct
            pb.progress = proc.cpuPercent
            tvPct.text = "${proc.cpuPercent}%"
            layout.llAppsList.addView(row)
        }
    }

    private fun makeRow(ctx: Context, text: String): TextView {
        val tv = TextView(ctx)
        tv.text = text
        tv.textSize = 14f
        tv.typeface = Typeface.MONOSPACE
        tv.setTextColor(ctx.getColor(R.color.pure_white))
        tv.setPadding(0, 6, 0, 6)
        return tv
    }

    // Refresh Fragment
    override fun onStart() {
        super.onStart()
        resetColors()
        getFPSMeter()
        getBestTweaks()
        if (CpuMonitor.hasRoot()) {
            handler.post(cpuRunnable)
            handler.post(appsRunnable)
        }
    }

    override fun onStop() {
        super.onStop()
        handler.removeCallbacks(cpuRunnable)
        handler.removeCallbacks(appsRunnable)
    }

}
