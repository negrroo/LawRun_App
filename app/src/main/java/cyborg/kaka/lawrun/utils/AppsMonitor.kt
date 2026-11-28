package cyborg.kaka.lawrun.utils

import com.topjohnwu.superuser.Shell

object AppsMonitor {

    data class Proc(val pid: Int, val name: String, val cpuPercent: Int)

    private const val SNAP = "LAWRUN_SNAP_MARKER"

    // Top processes by CPU% over a ~1s window, from /proc/<pid>/stat deltas.
    // Fields are counted from the end so process names with spaces parse fine.
    fun topApps(limit: Int = 12): List<Proc> {
        val out = try {
            Shell.cmd(
                "cat /proc/[0-9]*/stat 2>/dev/null",
                "echo $SNAP",
                "sleep 1",
                "cat /proc/[0-9]*/stat 2>/dev/null"
            ).exec().out
        } catch (e: Exception) {
            return emptyList()
        }

        val first = HashMap<Int, Long>()
        val second = HashMap<Int, Long>()
        var intoSecond = false
        for (line in out) {
            val t = line.trim()
            if (t == SNAP) {
                intoSecond = true
                continue
            }
            val parts = t.split(Regex("\\s+"))
            if (parts.size < 20) continue
            val pid = parts[0].toIntOrNull() ?: continue
            // utime = field 14, stime = field 15, counted from the end
            val utime = parts.getOrNull(parts.size - 39)?.toLongOrNull() ?: continue
            val stime = parts.getOrNull(parts.size - 38)?.toLongOrNull() ?: continue
            val total = utime + stime
            if (intoSecond) second[pid] = total else first[pid] = total
        }
        if (second.isEmpty()) return emptyList()

        // HZ is 100 on Android kernels and the window is ~1s, so jiffies delta ~= CPU%
        val deltas = second.mapNotNull { (pid, t2) ->
            val t1 = first[pid] ?: return@mapNotNull null
            val d = (t2 - t1).toInt()
            if (d <= 0) null else pid to d
        }.sortedByDescending { it.second }.take(limit)
        if (deltas.isEmpty()) return emptyList()

        val pids = deltas.joinToString(" ") { it.first.toString() }
        val names = try {
            Shell.cmd("for p in $pids; do echo \"\$p \$(cat /proc/\$p/comm 2>/dev/null)\"; done").exec().out
        } catch (e: Exception) {
            emptyList()
        }
        val nameMap = HashMap<Int, String>()
        for (line in names) {
            val s = line.trim().split(" ", limit = 2)
            if (s.size == 2) s[0].toIntOrNull()?.let { nameMap[it] = s[1] }
        }

        return deltas.map { (pid, d) ->
            Proc(pid, nameMap[pid] ?: "pid $pid", d.coerceIn(0, 999))
        }
    }
}
