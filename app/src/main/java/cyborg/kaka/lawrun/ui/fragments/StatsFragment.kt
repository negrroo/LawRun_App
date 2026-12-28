package cyborg.kaka.lawrun.ui.fragments

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import cyborg.kaka.lawrun.utils.Repaints
import cyborg.kaka.lawrun.utils.Theming
import cyborg.kaka.lawrun.R
import cyborg.kaka.lawrun.databinding.FragmentStatsBinding
import cyborg.kaka.lawrun.services.FPS
import cyborg.kaka.lawrun.services.FPSTile
import cyborg.kaka.lawrun.utils.AppsMonitor
import cyborg.kaka.lawrun.utils.CpuMonitor
import java.util.concurrent.Executors


/**
 * Statistics tab: battery and FPS in one compact card, CPU with the core grid,
 * and the top four apps. No long lists, everything in the app's own card style.
 */
class StatsFragment : Fragment(), Repaints {

    private lateinit var layout: FragmentStatsBinding // ViewBinding

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())

    // Refresh CPU every 1.5s while the tab is visible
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

    // Top apps every 3s
    private val appsRunnable = object : Runnable {
        override fun run() {
            loadApps()
            handler.postDelayed(this, 3000)
        }
    }
    private var appsBusy = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        layout = FragmentStatsBinding.inflate(inflater, container, false)

        // FPS meter: the row itself toggles the on-screen meter
        layout.rowFpsMeter.setOnClickListener { toggleFps() }

        // Monitors need root; say so once instead of showing empty cards
        if (!CpuMonitor.hasRoot()) {
            layout.tvCpuUsage.text = "root required"
            layout.tvCpuTemp.text = ""
        }

        return layout.root
    }

    override fun onResume() {
        super.onResume()
        resetColors()
        getFPSMeter()
        handler.post(cpuRunnable)
        handler.post(appsRunnable)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(cpuRunnable)
        handler.removeCallbacks(appsRunnable)
    }

    // ------------------------------------------------------------- colours

    private fun resetColors() {
        val mainContainer: LinearLayout = activity!!.findViewById(R.id.mainContainer)
        val colorHolder = mainContainer.findViewById<TextView>(R.id.tab_color_holder)
        val themeColor = colorHolder.textColors.defaultColor
        layout.tvFpsMeterTitle.setTextColor(themeColor)
        layout.tvCpuMonitorTitle.setTextColor(themeColor)
        layout.tvAppsMonitorTitle.setTextColor(themeColor)
        layout.tvFpsState.setTextColor(themeColor)
        // Bars, switches and buttons follow the active profile colour too
        runCatching { Theming.tint(layout.root, themeColor) }
    }

    // ----------------------------------------------------------------- FPS

    private fun toggleFps() {
        val act = activity ?: return
        val running = isFPSServiceAlive()
        if (running) {
            act.stopService(Intent(act, FPS::class.java))
        } else if (!Settings.canDrawOverlays(act)) {
            val intent = Intent(
                "android.settings.action.MANAGE_OVERLAY_PERMISSION",
                Uri.parse("package:" + act.packageName)
            )
            act.startActivityForResult(intent, 1)
            Toast.makeText(act, "Allow drawing over other apps, then tap FPS meter again.", Toast.LENGTH_LONG).show()
        } else {
            act.startForegroundService(Intent(act, FPS::class.java))
        }
        getFPSMeter()
    }

    private fun getFPSMeter() {
        val running = isFPSServiceAlive()
        FPSTile.Service.isRunning = running
        layout.tvFpsState.text = if (running) "ON" else "OFF"
    }

    private fun isFPSServiceAlive(): Boolean {
        val manager = activity?.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return false
        @Suppress("DEPRECATION")
        for (service in manager.getRunningServices(Int.MAX_VALUE)) {
            if (FPS::class.java.name == service.service.className) return true
        }
        return false
    }

    // ----------------------------------------------------------------- CPU

    private fun renderCpu(snap: CpuMonitor.Snapshot) {
        val ctx = context ?: return
        layout.tvCpuUsage.text = if (snap.usage >= 0) "${snap.usage}%" else "--%"
        layout.pbCpuUsage.progress = if (snap.usage >= 0) snap.usage else 0

        val tempColor = when {
            snap.tempC <= 0.0 -> R.color.text_dark
            snap.tempC < 60.0 -> R.color.battery_1800ma
            snap.tempC < 75.0 -> R.color.performance_3300ma
            else -> R.color.gaming_3500ma
        }
        layout.tvCpuTemp.text = if (snap.tempC > 0.0) "${"%.0f".format(snap.tempC)}°C" else "--"
        layout.tvCpuTemp.setTextColor(ctx.getColor(tempColor))

        layout.llCpuCores.removeAllViews()
        if (snap.cores.isEmpty()) {
            layout.llCpuCores.addView(makeRow(ctx, "Frequency info not available"))
            return
        }
        // Four cores per row keeps the whole chip visible without a long list
        val perRow = 4
        var row: LinearLayout? = null
        snap.cores.forEachIndexed { index, core ->
            if (index % perRow == 0) {
                row = LinearLayout(ctx)
                row!!.orientation = LinearLayout.HORIZONTAL
                layout.llCpuCores.addView(row)
            }
            val chip = LayoutInflater.from(ctx).inflate(R.layout.item_core_chip, row, false)
            val tvCore = chip.findViewById<TextView>(R.id.tv_core)
            val tvFreq = chip.findViewById<TextView>(R.id.tv_freq)
            val pb = chip.findViewById<ProgressBar>(R.id.pb_core)
            tvCore.text = "cpu${core.core}"
            if (core.mhz < 0) {
                tvFreq.text = "off"
                tvFreq.setTextColor(ctx.getColor(R.color.text_dark))
                pb.progress = 0
            } else {
                tvFreq.text = "${core.mhz}"
                val max = if (core.maxMhz > 0) core.maxMhz else core.mhz
                pb.progress = if (max > 0) core.mhz * 100 / max else 0
            }
            runCatching { Theming.tint(chip, profileColor()) }
            row!!.addView(chip)
        }
    }

    // ---------------------------------------------------------------- apps

    private fun loadApps() {
        if (appsBusy) return
        appsBusy = true
        executor.execute {
            // Ask for a couple extra so the app itself can be dropped without leaving a gap
            val apps = AppsMonitor.topApps(6)
            handler.post {
                appsBusy = false
                if (isAdded && view != null) renderApps(apps)
            }
        }
    }

    private fun renderApps(all: List<AppsMonitor.Proc>) {
        val ctx = context ?: return
        // The monitor's own sampling burns CPU, so showing this app as a top consumer
        // is an artefact of measuring it, not real usage.
        val noise = setOf("sh", "su", "cat", "sleep", "echo", "tr", "grep", "awk", "sed", "pid")
        val apps = all.filterNot { proc ->
            val short = proc.name.substringAfterLast('/')
            proc.name == ctx.packageName || noise.contains(short)
        }.take(4)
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
            runCatching { Theming.tint(row, profileColor()) }
            layout.llAppsList.addView(row)
        }
    }

    /** The colour the Profiles screen stored, without asking root for it. */
    private fun profileColor(): Int {
        val act = activity ?: return 0
        return act.findViewById<TextView>(R.id.tab_color_holder).textColors.defaultColor
    }

    private fun makeRow(ctx: Context, text: String): TextView {
        val tv = TextView(ctx)
        tv.text = text
        tv.setTextColor(ctx.getColor(R.color.text_dark))
        tv.textSize = 14f
        return tv
    }

    // Repaint when his tab is opened. The colour comes from the holder the
    // released app already fills, so this runs no shell command.
    @Suppress("DEPRECATION")
    override fun setUserVisibleHint(isVisibleToUser: Boolean) {
        super.setUserVisibleHint(isVisibleToUser)
        if (isVisibleToUser && isAdded && view != null) resetColors()
    }

    // Called when the applied profile colour changes
    override fun repaint() {
        if (isAdded && view != null) resetColors()
    }
}
