package cyborg.kaka.lawrun.utils

import com.topjohnwu.superuser.Shell

object AppsMonitor {

    data class Proc(val pid: Int, val name: String, val cpuPercent: Int)

    private const val SNAP = "LAWRUN_SNAP_MARKER"

    // Top processes by CPU% over a ~1s window, from /proc/<pid>/stat deltas.
    // Fields are counted from the end so process names with spaces parse fine.
    fun topApps(limit: Int = 12): List<Proc> {
        val out = try {
            Shell.su(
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

        // HZ is 100 on Android kernels and the window is ~1s, so jiffies delta ~= CPU%.
        // A busy-phone window only ever has a few processes that moved; on an idle
        // phone it can be one. The rest of the list is filled with the processes
        // that used the most CPU since boot, so the card is never nearly empty.
        val live = second.mapNotNull { (pid, t2) ->
            val t1 = first[pid] ?: return@mapNotNull null
            val d = (t2 - t1).toInt()
            if (d <= 0) null else pid to d
        }.sortedByDescending { it.second }.toMutableList()

        if (live.size < limit) {
            val uptime = try {
                Shell.su("cat /proc/uptime").exec().out.firstOrNull()
                    ?.trim()?.split(" ")?.firstOrNull()?.toDoubleOrNull() ?: 0.0
            } catch (e: Exception) {
                0.0
            }
            if (uptime > 0) {
                val taken = live.map { it.first }.toSet()
                val byUptime = second.mapNotNull { (pid, total) ->
                    if (pid in taken) return@mapNotNull null
                    // jiffies / (uptime * HZ) * 100 == total / uptime
                    val pct = (total / uptime).toInt()
                    if (pct <= 0) null else pid to pct
                }.sortedByDescending { it.second }.take(limit - live.size)
                live.addAll(byUptime)
            }
        }
        val deltas = live.take(limit)
        if (deltas.isEmpty()) return emptyList()

        val pids = deltas.joinToString(" ") { it.first.toString() }
        // Full process name from cmdline (comm is truncated to 15 chars); kernel threads fall back to comm
        val names = try {
            Shell.su("for p in $pids; do n=\$(tr '\\0' ' ' < /proc/\$p/cmdline 2>/dev/null); n=\${n%% *}; [ -z \"\$n\" ] && n=\$(cat /proc/\$p/comm 2>/dev/null); echo \"\$p \$n\"; done").exec().out
        } catch (e: Exception) {
            emptyList()
        }
        val nameMap = HashMap<Int, String>()
        for (line in names) {
            val s = line.trim().split(" ", limit = 2)
            if (s.size == 2 && s[1].isNotEmpty()) s[0].toIntOrNull()?.let { pid ->
                var n = s[1]
                if (n.startsWith('/')) n = n.substringAfterLast('/')
                nameMap[pid] = n
            }
        }

        return deltas.map { (pid, d) ->
            Proc(pid, nameMap[pid] ?: "pid $pid", d.coerceIn(0, 999))
        }
    }
}
