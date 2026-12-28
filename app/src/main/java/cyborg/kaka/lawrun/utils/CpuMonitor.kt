package cyborg.kaka.lawrun.utils

import com.topjohnwu.superuser.Shell

object CpuMonitor {

    data class CoreFreq(val core: Int, val mhz: Int, val maxMhz: Int) // mhz == -1 means offline
    data class Snapshot(val usage: Int, val cores: List<CoreFreq>, val tempC: Double)

    private var lastTotal = 0L
    private var lastIdle = 0L

    private fun run(cmd: String): List<String> = try {
        Shell.su(cmd).exec().out
    } catch (e: Exception) {
        emptyList()
    }

    fun hasRoot(): Boolean = try {
        Shell.rootAccess()
    } catch (e: Exception) {
        false
    }

    fun sample(): Snapshot {
        return Snapshot(sampleUsage(), sampleFreqs(), sampleTemp())
    }

    // Overall CPU usage % computed from /proc/stat deltas between two samples
    private fun sampleUsage(): Int {
        val line = run("cat /proc/stat").firstOrNull { it.startsWith("cpu ") } ?: return -1
        val p = line.trim().split(Regex("\\s+")).drop(1).mapNotNull { it.toLongOrNull() }
        if (p.size < 5) return -1
        val idle = p[3] + p[4] // idle + iowait
        val total = p.sum()
        val dTotal = total - lastTotal
        val dIdle = idle - lastIdle
        lastTotal = total
        lastIdle = idle
        if (dTotal <= 0) return -1
        return (((dTotal - dIdle) * 100) / dTotal).toInt().coerceIn(0, 100)
    }

    // Current + max frequency of every core; current -1 when the core is offline
    private fun sampleFreqs(): List<CoreFreq> {
        val script =
            "for c in /sys/devices/system/cpu/cpu[0-9]*; do i=\${c##*cpu}; mx=\$(cat \$c/cpufreq/scaling_max_freq 2>/dev/null || cat \$c/cpufreq/cpuinfo_max_freq 2>/dev/null || echo 0); if [ -f \$c/cpufreq/scaling_cur_freq ]; then cur=\$(cat \$c/cpufreq/scaling_cur_freq); else cur=-1; fi; echo \"\$i \$cur \$mx\"; done"
        return run(script).mapNotNull {
            val s = it.trim().split(" ")
            if (s.size != 3) return@mapNotNull null
            val core = s[0].toIntOrNull() ?: return@mapNotNull null
            val cur = s[1].toLongOrNull() ?: return@mapNotNull null
            val max = s[2].toLongOrNull() ?: 0L
            CoreFreq(core, if (cur < 0) -1 else (cur / 1000).toInt(), (max / 1000).toInt())
        }.sortedBy { it.core }
    }

    // Anchored match for CPU/SoC sensor zone types. Unanchored substrings are
    // unsafe ("soc" also matches battery fuel-gauge labels like "battery_soc"),
    // so anything not anchored here (PMIC, battery, charger, modem, skin, GPU,
    // fuel gauge, ...) is excluded; when provenance is ambiguous we show nothing.
    private val CPU_ZONE_PATTERN =
        Regex("^(cpu|kryo|soc[0-9_.\\-]|apc[0-9_.\\-]|cluster[0-9_.\\-]|big[0-9_.\\-]|little[0-9_.\\-])")

    // Highest plausible CPU/SoC zone value (degrees C). 0.0 when no credible
    // CPU sensor exists, so the UI shows "Temp: --" instead of a wrong number.
    // Zone temps are millidegree Celsius per the kernel thermal sysfs ABI.
    private fun sampleTemp(): Double {
        val script =
            "for z in /sys/class/thermal/thermal_zone*; do t=\$(cat \$z/type 2>/dev/null); v=\$(cat \$z/temp 2>/dev/null); echo \"\$t \$v\"; done"
        return run(script)
            .mapNotNull { line ->
                val s = line.trim().split(Regex("\\s+"), limit = 2)
                if (s.size != 2) return@mapNotNull null
                val type = s[0].toLowerCase()
                if (!CPU_ZONE_PATTERN.containsMatchIn(type)) return@mapNotNull null
                val v = s[1].toDoubleOrNull() ?: return@mapNotNull null
                // plausible range for a running SoC only: 5..125 C (millidegree)
                if (v !in 5000.0..125000.0) return@mapNotNull null
                v
            }
            .maxOrNull()
            ?.div(1000.0) ?: 0.0
    }
}

