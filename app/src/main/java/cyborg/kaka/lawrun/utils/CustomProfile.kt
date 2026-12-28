package cyborg.kaka.lawrun.utils

import com.topjohnwu.superuser.ShellUtils

/**
 * Bridge to the Custom Profile support that already exists inside the LawRun
 * Profiles module (v5.x). The module reads plain text files and applies them
 * after the Default preset, but only while persist.lawrun.profile is 1:
 *
 *   /sdcard/LawRun-Kernel/CustomProfile/Enable            "CustomProfile = 1"
 *   .../SetValues/CPU/Little_Cluster_MIN  Little_Cluster_MAX  Governor
 *   .../SetValues/CPU/BIG_Cluster_MIN     BIG_Cluster_MAX
 *   .../SetValues/GPU/Low_Freq            High_Freq            Governor
 *   .../SetValues/Scheduler/Scheduler
 *   .../SetValues/TCPcongestion/TCP
 *
 * Every shell call here is a single short command. A previous version sent one
 * long multi-line script through the root shell and returned nothing on a real
 * device; short commands match what the rest of this app already does.
 */
object CustomProfile {

    private const val LR = "/sdcard/LawRun-Kernel"
    const val BASE = "$LR/CustomProfile"
    private const val SET = "$BASE/SetValues"

    const val ENABLE_FILE = "$BASE/Enable"
    const val MODULE_DIR = "/data/adb/modules/LawRunProfiles"
    const val SCRIPT = "$MODULE_DIR/includes/LRK.spa"

    /** The unit the kernel reports for a value. CPU cpufreq nodes speak kHz,
     *  the kgsl GPU devfreq nodes speak Hz, and writing the raw number back is
     *  what the module does, so the stored value never changes; only the label
     *  needs the right divisor. */
    enum class Scale { KHZ, HZ, NONE }

    /** One editable value: its label, the file the module reads, where the list
     *  of allowed values comes from, and the unit of that list. */
    enum class Field(
        val label: String,
        val file: String,
        val source: Source,
        val scale: Scale = Scale.NONE
    ) {
        LITTLE_MIN("Little cluster min", "$SET/CPU/Little_Cluster_MIN", Source.LITTLE_FREQ, Scale.KHZ),
        LITTLE_MAX("Little cluster max", "$SET/CPU/Little_Cluster_MAX", Source.LITTLE_FREQ, Scale.KHZ),
        BIG_MIN("Big cluster min", "$SET/CPU/BIG_Cluster_MIN", Source.BIG_FREQ, Scale.KHZ),
        BIG_MAX("Big cluster max", "$SET/CPU/BIG_Cluster_MAX", Source.BIG_FREQ, Scale.KHZ),
        CPU_GOV("CPU governor", "$SET/CPU/Governor", Source.CPU_GOV),
        GPU_MIN("GPU min", "$SET/GPU/Low_Freq", Source.GPU_FREQ, Scale.HZ),
        GPU_MAX("GPU max", "$SET/GPU/High_Freq", Source.GPU_FREQ, Scale.HZ),
        GPU_GOV("GPU governor", "$SET/GPU/Governor", Source.GPU_GOV),
        SCHED("I/O scheduler", "$SET/Scheduler/Scheduler", Source.SCHED),
        TCP("TCP congestion", "$SET/TCPcongestion/TCP", Source.TCP)
    }

    enum class Source { LITTLE_FREQ, BIG_FREQ, CPU_GOV, GPU_FREQ, GPU_GOV, SCHED, TCP }

    /** Everything the screen needs. [report] is a plain text dump for a one-tap
     *  diagnostic, so a broken device can be diagnosed from a screenshot. */
    data class Snapshot(
        val root: Boolean,
        val moduleInstalled: Boolean,
        val enabled: Boolean,
        val available: Map<Source, List<String>>,
        val saved: Map<Field, String>,
        val current: Map<Field, String>,
        val report: String
    ) {
        fun values(field: Field): List<String> = available[field.source] ?: emptyList()
        fun effective(field: Field, chosen: Map<Field, String>): String = chosen[field] ?: saved[field] ?: ""
    }

    // ---------------------------------------------------------------- shell

    private fun sh(cmd: String): String = try {
        ShellUtils.fastCmd(cmd).trim()
    } catch (t: Throwable) {
        ""
    }

    private fun dirExists(path: String): Boolean = sh("test -d '$path' && echo 1 || echo 0") == "1"

    private fun exists(path: String): Boolean = sh("test -e '$path' && echo 1 || echo 0") == "1"

    fun read(path: String): String = sh("cat '$path' 2>/dev/null")

    private fun firstDir(vararg paths: String): String? = paths.firstOrNull { dirExists(it) }

    private fun tokens(raw: String): List<String> =
        raw.split(" ", "\n", "\t").map { it.trim() }.filter { it.isNotEmpty() }

    // ---------------------------------------------------------------- probe

    /** Read the device, the module's files and the live kernel values. Blocking. */
    fun probe(): Snapshot {
        val id = sh("id")
        val root = id.contains("uid=0")

        val little = firstDir("/sys/devices/system/cpu/cpufreq/policy0", "/sys/devices/system/cpu/cpu0/cpufreq")
        val big = firstDir("/sys/devices/system/cpu/cpufreq/policy4", "/sys/devices/system/cpu/cpu4/cpufreq")
        val gpu = firstDir("/sys/class/kgsl/kgsl-3d0")?.let { "$it/devfreq" }
            ?: firstDir("/sys/class/devfreq/gpufreq")
        // Scheduler choices live per queue, and on a blk-mq kernel one queue can
        // offer only "none" while another offers real schedulers. Offer the union
        // and write to every queue that accepts the choice.
        val queues = schedQueues()
        val queueOptions = queues.associateWith { q ->
            tokens(read(q)).map { it.replace("[", "").replace("]", "") }.filter { it.isNotEmpty() }
        }
        val realQueues = queues.filterNot { virtualQueue(it) }
        val realScheds = realQueues.mapNotNull { queueOptions[it] }.flatten().distinct().sorted()
        // If no real disk is visible at all, still offer something rather than an
        // empty screen, but the report says so.
        val scheds = realScheds.ifEmpty { queueOptions.values.flatten().distinct().sorted() }
        val storageNode = storageSchedNode()
        // Never take the choice from a RAM or loop disk: it only ever offers "none"
        val schedNode = realQueues
            .filter { (queueOptions[it]?.size ?: 0) > 1 }
            .maxByOrNull { queueOptions[it]!!.size }
            ?: realQueues.firstOrNull { it == storageNode }
            ?: realQueues.firstOrNull { q ->
                q.contains("/sd") || q.contains("/mmcblk") || q.contains("/ufs")
            }
            ?: realQueues.firstOrNull() ?: ""

        val littleFreqs = little?.let { tokens(read("$it/scaling_available_frequencies")) } ?: emptyList()
        val bigFreqs = big?.let { tokens(read("$it/scaling_available_frequencies")) } ?: emptyList()
        val cpuGovs = little?.let { tokens(read("$it/scaling_available_governors")) } ?: emptyList()
        val gpuFreqs = gpu?.let { tokens(read("$it/available_frequencies")) } ?: emptyList()
        val gpuGovs = gpu?.let { tokens(read("$it/available_governors")) } ?: emptyList()
        val tcpAvail = tokens(read("/proc/sys/net/ipv4/tcp_available_congestion_control"))

        val saved = HashMap<Field, String>()
        val current = HashMap<Field, String>()
        Field.values().forEach { f ->
            read(f.file).takeIf { it.isNotEmpty() }?.let { saved[f] = it }
            read(currentNode(f, little, big, gpu, schedNode)).takeIf { it.isNotEmpty() }?.let { current[f] = it }
        }

        val moduleInstalled = dirExists(MODULE_DIR)
        val enabled = exists(ENABLE_FILE) && read(ENABLE_FILE).contains("CustomProfile = 1")

        val moduleProp = read("$MODULE_DIR/module.prop")
        val moduleLines = moduleProp.split("\n").map { it.trim() }
        val moduleVersion = moduleLines.firstOrNull { it.startsWith("version=") }
            ?.substringAfter("version=")?.trim()?.takeIf { it.isNotEmpty() }
            ?: moduleLines.firstOrNull { it.startsWith("versionCode=") }
                ?.substringAfter("versionCode=")?.trim()?.let { "code $it" }
            ?: "unknown"
        val enableRaw = read(ENABLE_FILE)
        val logTail = sh("tail -n 3 '$LR/Profiles/log.txt' 2>/dev/null")

        val report = buildString {
            append("root: ").append(if (root) id.ifEmpty { "yes" } else "NOT granted").append('\n')
            append("module: ").append(if (moduleInstalled) "installed, version $moduleVersion" else "missing").append('\n')
            append("custom enabled: ").append(enabled)
                .append(" (Enable file: ").append(if (enableRaw.isEmpty()) "absent" else "\"" + enableRaw + "\"").append(")").append('\n')
            append("little dir: ").append(little ?: "not found").append('\n')
            append("big dir: ").append(big ?: "not found").append('\n')
            append("gpu dir: ").append(gpu ?: "not found").append('\n')
            append("sched node: ").append(schedNode.ifEmpty { "not found" }).append('\n')
            append("little freqs: ").append(littleFreqs.size).append(" -> ").append(littleFreqs.take(4).joinToString(" ")).append('\n')
            append("big freqs: ").append(bigFreqs.size).append(" -> ").append(bigFreqs.take(4).joinToString(" ")).append('\n')
            append("cpu governors: ").append(cpuGovs.joinToString(" ")).append('\n')
            append("gpu freqs: ").append(gpuFreqs.size).append('\n')
            append("gpu governors: ").append(gpuGovs.joinToString(" ")).append('\n')
            append("real block queues: ").append(realQueues.size)
                .append(if (realQueues.isEmpty()) " (none visible from the app)" else "").append('\n')
            append("schedulers: ").append(scheds.joinToString(" ").ifEmpty { "none" }).append('\n')
            queueOptions.entries.take(10).forEach { (q, opts) ->
                append("  ").append(q).append(" -> ").append(opts.joinToString(" ").ifEmpty { "unreadable" })
                    .append('\n')
            }
            saved[Field.SCHED]?.let { want ->
                if (!scheds.contains(want)) {
                    append("scheduler note: this kernel does not offer \"").append(want)
                        .append("\"; offered: ").append(scheds.joinToString(" ").ifEmpty { "none" })
                        .append('\n')
                }
            }
            append("tcp available: ").append(tcpAvail.joinToString(" ")).append('\n')
            Field.values().forEach { f ->
                append(f.label).append(": saved=").append(saved[f] ?: "-")
                    .append(" live=").append(current[f] ?: "-").append('\n')
            }
            append("msm_performance cpu_min_freq: ").append(read(MSM_MIN).ifEmpty { "not exposed" }).append('\n')
            append("msm_performance cpu_max_freq: ").append(read(MSM_MAX).ifEmpty { "not exposed" }).append('\n')
            append("module log tail: ").append(logTail.ifEmpty { "empty" }).append('\n')
            if (enabled && logTail.contains("FAILED")) {
                append("note: the module log checks the device against its own preset. ")
                append("It does not read these custom values, so FAILED there is expected ")
                append("while a custom value differs from the preset.\n")
            }
        }

        return Snapshot(
            root = root,
            moduleInstalled = moduleInstalled,
            enabled = enabled,
            available = mapOf(
                Source.LITTLE_FREQ to littleFreqs,
                Source.BIG_FREQ to bigFreqs,
                Source.CPU_GOV to cpuGovs,
                Source.GPU_FREQ to gpuFreqs,
                Source.GPU_GOV to gpuGovs,
                Source.SCHED to scheds,
                Source.TCP to tcpAvail
            ),
            saved = saved,
            current = current,
            report = report
        )
    }

    /**
     * The queue of the disk that actually holds /data. zram and loop queues come
     * first or last in /sys/block and offer nothing but "none", so picking by
     * name alone can land on a RAM disk instead of the phone's storage.
     */
    private fun storageSchedNode(): String {
        val src = sh("awk '\$2==\"/data\"{print \$1}' /proc/mounts 2>/dev/null").trim()
        val base = src.substringAfterLast('/')
        if (base.isEmpty()) return ""
        val candidates = listOf(
            base,
            base.replace(Regex("p\\d+$"), ""),
            base.replace(Regex("\\d+$"), "")
        ).distinct()
        for (name in candidates) {
            if (name.isEmpty()) continue
            val node = "/sys/block/$name/queue/scheduler"
            if (exists(node)) return node
        }
        return ""
    }

    /**
     * Every scheduler node we can find. Some kernels only expose the real disks
     * through /sys/class/block or /sys/devices, and a glob that misses them
     * leaves only the RAM and loop queues, which offer nothing but "none".
     */
    /** RAM disks, loop devices and mappers are never the phone's storage. */
    private fun virtualQueue(path: String): Boolean =
        path.contains("/loop") || path.contains("/zram") || path.contains("/ram") ||
            path.contains("/dm-") || path.contains("/md")

    /**
     * The queue of the device behind a mount, reached through /sys/dev/block.
     * This does not depend on /sys/block listing anything at all, which is the
     * case on his phone, and it follows a mapper down to the real disk.
     */
    private fun mountQueue(point: String): String {
        val majmin = sh("awk '\\$5==\"$point\"{print \\$3}' /proc/self/mountinfo 2>/dev/null")
            .trim().lineSequence().firstOrNull() ?: return ""
        if (majmin.isEmpty()) return ""
        val direct = "/sys/dev/block/$majmin/queue/scheduler"
        if (exists(direct)) return direct
        return sh("ls -d /sys/dev/block/$majmin/slaves/*/queue/scheduler 2>/dev/null | head -1").trim()
    }

    private fun schedQueues(): List<String> {
        val found = LinkedHashSet<String>()
        listOf(
            "ls -d /sys/block/*/queue/scheduler 2>/dev/null",
            "ls -d /sys/class/block/*/queue/scheduler 2>/dev/null",
            "find /sys/devices -maxdepth 10 -name scheduler -path '*/queue/scheduler' 2>/dev/null | head -30",
            "nsenter -t 1 -m -- ls -d /sys/block/*/queue/scheduler 2>/dev/null"
        ).forEach { cmd ->
            sh(cmd).split("\n").map { it.trim() }.filter { it.isNotEmpty() }
                .forEach { found.add(it) }
        }
        // The exact node the module's own check reads (LRK.init.Check.sh), and
        // the other names a phone's storage can have.
        listOf("sda", "sdb", "sdc", "mmcblk0", "mmcblk1").forEach { disk ->
            val node = "/sys/block/$disk/queue/scheduler"
            if (exists(node)) found.add(node)
        }
        // The device behind /data, reached without /sys/block at all
        listOf("/data", "/").forEach { point ->
            val node = mountQueue(point)
            if (node.isNotEmpty()) found.add(node)
        }
        // One entry per real queue: /sys/block and /sys/devices are the same file
        val byReal = LinkedHashMap<String, String>()
        found.forEach { path ->
            val real = sh("readlink -f '$path' 2>/dev/null").trim().ifEmpty { path }
            if (!byReal.containsKey(real)) byReal[real] = path
        }
        return byReal.values.toList()
    }

    /** Write the chosen scheduler into every queue that offers it. */
    private fun writeScheduler(value: String) {
        schedQueues().forEach { q ->
            val options = tokens(read(q)).map { it.replace("[", "").replace("]", "") }
            if (options.contains(value)) writeFile(q, value)
        }
    }

    /** True when at least one queue now reports the wanted scheduler as active. */
    fun schedulerActive(value: String): Boolean =
        schedQueues().any { q ->
            val t = read(q)
            val open = t.indexOf('[')
            val close = t.indexOf(']')
            if (open >= 0 && close > open) t.substring(open + 1, close) == value else false
        }

    /**
     * A cluster minimum can read high for a moment when an input boost raises it
     * on touch. Sample a few times instead of once, so a value that does hold is
     * not reported as failed.
     */
    fun minHeld(field: Field, wanted: String): Boolean {
        repeat(3) {
            val node = liveNodes()[field] ?: return false
            if (normalize(field, read(node)) == wanted) return true
            try {
                Thread.sleep(700)
            } catch (e: InterruptedException) {
            }
        }
        return false
    }

    private fun currentNode(f: Field, little: String?, big: String?, gpu: String?, schedNode: String): String =
        when (f) {
            Field.LITTLE_MIN -> little?.let { "$it/scaling_min_freq" } ?: ""
            Field.LITTLE_MAX -> little?.let { "$it/scaling_max_freq" } ?: ""
            Field.BIG_MIN -> big?.let { "$it/scaling_min_freq" } ?: ""
            Field.BIG_MAX -> big?.let { "$it/scaling_max_freq" } ?: ""
            Field.CPU_GOV -> little?.let { "$it/scaling_governor" } ?: ""
            Field.GPU_MIN -> gpu?.let { "$it/min_freq" } ?: ""
            Field.GPU_MAX -> gpu?.let { "$it/max_freq" } ?: ""
            Field.GPU_GOV -> gpu?.let { "$it/governor" } ?: ""
            Field.SCHED -> schedNode
            Field.TCP -> "/proc/sys/net/ipv4/tcp_congestion_control"
        }

    // ---------------------------------------------------------------- writes

    /** Where each value lives in the live kernel, resolved once per call. */
    fun liveNodes(): Map<Field, String> {
        val little = firstDir("/sys/devices/system/cpu/cpufreq/policy0", "/sys/devices/system/cpu/cpu0/cpufreq")
        val big = firstDir("/sys/devices/system/cpu/cpufreq/policy4", "/sys/devices/system/cpu/cpu4/cpufreq")
        val gpu = firstDir("/sys/class/kgsl/kgsl-3d0")?.let { "$it/devfreq" }
            ?: firstDir("/sys/class/devfreq/gpufreq")
        val schedNodes = sh("for f in /sys/block/*/queue/scheduler; do echo \"\$f\"; done")
            .split("\n").map { it.trim() }.filter { it.isNotEmpty() }
        val schedNode = schedNodes
            .filterNot { n ->
                n.contains("/loop") || n.contains("/ram") || n.contains("/dm-") || n.contains("/zram")
            }
            .map { n -> n to tokens(read(n)) }
            .filter { it.second.size > 1 }
            .maxByOrNull { it.second.size }?.first
            ?: schedNodes.firstOrNull() ?: ""
        val map = HashMap<Field, String>()
        Field.values().forEach { f ->
            val path = currentNode(f, little, big, gpu, schedNode)
            if (path.isNotEmpty()) map[f] = path
        }
        return map
    }

    /**
     * Write the values straight into the kernel, in an order that cannot clamp
     * itself: maximums first, then minimums. Some Qualcomm kernels also keep a
     * floor in msm_performance, which perfd reapplies, so that is set too when
     * the kernel exposes it. Returns a plain log of what was written and what
     * the kernel answered, for the Report button.
     */
    fun forceApply(values: Map<Field, String>): List<String> {
        val log = ArrayList<String>()
        val nodes = liveNodes()
        val order = listOf(
            Field.GPU_MAX, Field.BIG_MAX, Field.LITTLE_MAX,
            Field.BIG_MIN, Field.LITTLE_MIN, Field.GPU_MIN,
            Field.CPU_GOV, Field.GPU_GOV, Field.TCP
        )
        order.forEach { f ->
            val v = values[f] ?: return@forEach
            val node = nodes[f] ?: return@forEach
            writeFile(node, v)
            log.add("wrote ${f.label} = $v to $node (reads back " + read(node) + ")")
        }
        values[Field.SCHED]?.let { wanted ->
            writeScheduler(wanted)
            log.add("wrote I/O scheduler = $wanted to every queue that offers it (active now: " +
                (if (schedulerActive(wanted)) "yes" else "no") + ")")
        }
        // msm_performance floor/ceiling, format "cluster:freq cluster:freq"
        val msmMin = read(MSM_MIN)
        if (msmMin.isNotEmpty()) {
            log.add("msm_performance cpu_min_freq = $msmMin")
            val wanted = mapOf(
                "0" to values[Field.LITTLE_MIN],
                "4" to values[Field.BIG_MIN],
                "6" to values[Field.BIG_MIN],
                "7" to values[Field.BIG_MIN]
            )
            val parts = msmMin.split(" ").mapNotNull { part ->
                val bits = part.split(":")
                if (bits.size != 2) return@mapNotNull null
                val want = wanted[bits[0]] ?: return@mapNotNull null
                bits[0] + ":" + want
            }
            if (parts.isNotEmpty()) {
                val rewritten = parts.joinToString(" ")
                writeFile(MSM_MIN, rewritten)
                log.add("msm_performance cpu_min_freq set to $rewritten (reads back " + read(MSM_MIN) + ")")
            }
        } else {
            log.add("msm_performance cpu_min_freq not exposed on this kernel")
        }
        return log
    }

    private const val MSM_MIN = "/sys/module/msm_performance/parameters/cpu_min_freq"
    private const val MSM_MAX = "/sys/module/msm_performance/parameters/cpu_max_freq"

    fun saveValue(field: Field, value: String) = writeFile(field.file, value)

    fun writeFile(path: String, value: String) {
        val dir = path.substringBeforeLast('/')
        sh("mkdir -p '$dir'")
        sh("echo '$value' > '$path'")
    }

    fun setEnabled(enabled: Boolean) {
        if (enabled) writeFile(ENABLE_FILE, "CustomProfile = 1") else sh("rm -f '$ENABLE_FILE'")
    }

    /** Apply through the module's own script, the same call its loop makes. */
    fun applyNow(): Boolean = applyProfile("ebalance")

    /** Apply one of the module's profiles by name: battery, balance, ebalance, performance, gaming. */
    fun applyProfile(name: String): Boolean {
        if (!dirExists(MODULE_DIR)) return false
        sh("cd / && sh '$SCRIPT' $name")
        return true
    }

    /** The module's script name for a stored profile id. */
    fun profileName(id: String): String = when (id.trim()) {
        "0" -> "balance"
        "1" -> "ebalance"
        "2" -> "battery"
        "3" -> "performance"
        "4" -> "gaming"
        else -> "ebalance"
    }

    /** The name the app shows for a stored profile id, matching the Profiles screen. */
    fun profileLabel(id: String): String = when (id.trim()) {
        "0" -> "Balance"
        "1" -> "Default"
        "2" -> "Battery"
        "3" -> "Performance"
        "4" -> "Gaming"
        else -> "Default"
    }

    /** The scheduler node reports the active one in brackets. */
    fun normalize(field: Field, raw: String): String {
        val t = raw.trim()
        if (field != Field.SCHED) return t
        val open = t.indexOf('[')
        val close = t.indexOf(']')
        if (open >= 0 && close > open) return t.substring(open + 1, close)
        return t.split(" ").firstOrNull() ?: t
    }

    /**
     * Human form of a stored value. CPU nodes are kHz and GPU nodes are Hz, but
     * a few devices do it the other way round, so the magnitude is sanity
     * checked instead of trusting the node alone. The stored value is untouched.
     */
    fun display(field: Field, raw: String): String {
        if (raw.isEmpty()) return "not set"
        val v = raw.toLongOrNull() ?: return raw
        return when (field.scale) {
            Scale.KHZ -> {
                val mhz = if (v > 50_000_000L) v / 1_000_000L else v / 1_000L
                "$mhz MHz"
            }
            Scale.HZ -> {
                val mhz = if (v < 10_000_000L) v / 1_000L else v / 1_000_000L
                "$mhz MHz"
            }
            Scale.NONE -> raw
        }
    }
}
