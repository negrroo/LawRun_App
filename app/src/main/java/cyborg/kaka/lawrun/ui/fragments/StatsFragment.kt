package cyborg.kaka.lawrun.ui.fragments

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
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
import cyborg.kaka.lawrun.utils.CpuMonitor
import java.util.concurrent.Executors
import kotlin.math.abs


/**
 * Statistics tab: battery and FPS in one compact card, CPU with the core grid,
 * and the top four apps. No long lists, everything in the app's own card style.
 */
class StatsFragment : Fragment() {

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

    // Battery readouts, once a second
    private val batteryRunnable = object : Runnable {
        override fun run() {
            if (isAdded && view != null) renderBattery()
            handler.postDelayed(this, 1000)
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
        renderBattery()
        handler.post(cpuRunnable)
        handler.postDelayed(batteryRunnable, 1000)
        handler.post(appsRunnable)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(cpuRunnable)
        handler.removeCallbacks(batteryRunnable)
        handler.removeCallbacks(appsRunnable)
    }

    // ------------------------------------------------------------- colours

    private fun resetColors() {
        val mainContainer: LinearLayout = activity!!.findViewById(R.id.mainContainer)
        val colorHolder = mainContainer.findViewById<TextView>(R.id.tab_color_holder)
        val themeColor = colorHolder.textColors.defaultColor
        layout.tvBatteryTitle.setTextColor(themeColor)
        layout.tvFpsMeterTitle.setTextColor(themeColor)
        layout.tvCpuMonitorTitle.setTextColor(themeColor)
        layout.tvAppsMonitorTitle.setTextColor(themeColor)
        layout.tvFpsState.setTextColor(themeColor)
        layout.tvBatteryTemp.setTextColor(themeColor)
        layout.tvBatteryCurrent.setTextColor(themeColor)
    }

    // ------------------------------------------------------------- battery

    private fun renderBattery() {
        val ctx = context ?: return

        val status = activity?.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tempTenths = status?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0
        layout.tvBatteryTemp.text = if (tempTenths > 0) "${tempTenths / 10}°C" else "--"

        val manager = ctx.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val microAmps = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: 0
        val state = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_STATUS) ?: 0
        val milliamps = abs(microAmps / 1000)
        layout.tvBatteryCurrent.text = when (state) {
            BatteryManager.BATTERY_STATUS_CHARGING -> "+$milliamps mA"
            BatteryManager.BATTERY_STATUS_FULL -> "full"
            else -> "-$milliamps mA"
        }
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
            row!!.addView(chip)
        }
    }

    // ---------------------------------------------------------------- apps

    private fun loadApps() {
        if (appsBusy) return
        appsBusy = true
        executor.execute {
            val apps = AppsMonitor.topApps(4)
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
        tv.setTextColor(ctx.getColor(R.color.text_dark))
        tv.textSize = 14f
        return tv
    }
}
