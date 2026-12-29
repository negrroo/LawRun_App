package cyborg.kaka.lawrun.ui.fragments

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import cyborg.kaka.lawrun.utils.Repaints
import cyborg.kaka.lawrun.utils.Theming
import cyborg.kaka.lawrun.R
import cyborg.kaka.lawrun.databinding.FragmentCustomProfileBinding
import cyborg.kaka.lawrun.utils.CustomProfile
import cyborg.kaka.lawrun.utils.CustomProfile.Field
import cyborg.kaka.lawrun.utils.Utils.getProp
import cyborg.kaka.lawrun.utils.Utils.rootCheck
import cyborg.kaka.lawrun.utils.Utils.setProp
import cyborg.kaka.lawrun.utils.Constants.PROP_APPLIED_PROFILE

/**
 * Custom Profile tab.
 *
 * The module already applies a custom profile; this screen writes the files it
 * reads and asks the module's own script to apply them, so both stay in sync.
 * Every value is checked by reading the kernel back, and a one-tap Report shows
 * what the shell actually saw, so a broken device can be diagnosed from a photo.
 */
class CustomProfileFragment : Fragment(), Repaints {

    private lateinit var layout: FragmentCustomProfileBinding
    private val main = Handler(Looper.getMainLooper())
    private val chosen = LinkedHashMap<Field, String>()
    private var snapshot: CustomProfile.Snapshot? = null
    private var busy = false
    private var lastOutcome: String? = null
    private var profileLabel = "Default"
    private val forceLog = ArrayList<String>()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        layout = FragmentCustomProfileBinding.inflate(inflater, container, false)

        layout.switchCustom.setOnCheckedChangeListener { _, checked ->
            if (busy) return@setOnCheckedChangeListener
            setEnabled(checked)
        }
        layout.btnApply.setOnClickListener { applyAll() }
        layout.btnCancelCustom.setOnClickListener { cancelCustom() }
        layout.btnReport.setOnClickListener { showReport() }

        load("Reading this device...")
        applyTheme()
        return layout.root
    }

    override fun onResume() {
        super.onResume()
        applyTheme()
        if (snapshot != null) load(layout.tvStatus.text.toString())
    }

    /** The colour the Profiles screen stored, without asking root for it. */
    private fun profileColor(): Int {
        val act = activity ?: return 0
        return act.findViewById<TextView>(R.id.tab_color_holder).textColors.defaultColor
    }

    /** This screen follows the active profile colour like every other one. */
    private fun applyTheme() {
        if (activity == null) return
        runCatching {
            val themeColor = profileColor()
            Theming.tint(layout.root, themeColor)
            layout.tvCustomTitle.setTextColor(themeColor)
            for (i in 0 until layout.rowsContainer.childCount) {
                layout.rowsContainer.getChildAt(i)
                    .findViewById<TextView>(R.id.tv_value)?.setTextColor(themeColor)
            }
        }
    }

    // Called when the applied profile colour changes
    override fun repaint() {
        if (isAdded && view != null) applyTheme()
    }

    // ------------------------------------------------------------- reading

    private fun load(status: String) {
        layout.tvStatus.text = status
        val ctx = context ?: return
        Thread {
            val snap = try {
                CustomProfile.probe()
            } catch (t: Throwable) {
                null
            }
            val label = try {
                CustomProfile.profileLabel(getProp(PROP_APPLIED_PROFILE))
            } catch (t: Throwable) {
                "Default"
            }
            main.post {
                if (!isAdded) return@post
                if (snap == null) {
                    layout.tvStatus.text = "Could not read the device. Tap Report and send the text."
                    return@post
                }
                snapshot = snap
                profileLabel = label
                render(snap)
            }
        }.start()
    }

    private fun render(snap: CustomProfile.Snapshot) {
        layout.switchCustom.isChecked = snap.enabled
        updateApplyState(snap)
        layout.tvStatus.text = when {
            !snap.root -> "Root was not granted to this app, so nothing can be read or written."
            !snap.moduleInstalled -> "The LawRun Profiles module was not found on this device."
            snap.enabled -> "On. These values are applied with the $profileLabel profile."
            else -> "Off. The $profileLabel profile uses its own preset values."
        }
        // Say it plainly when the kernel does not offer the stored I/O scheduler
        val wantedSched = snap.effective(Field.SCHED, chosen)
        if (snap.values(Field.SCHED).isEmpty()) {
            layout.tvStatus.text = layout.tvStatus.text.toString() +
                " No storage disk is visible to the app, so I/O cannot be set here."
        } else if (wantedSched.isNotEmpty() && !snap.values(Field.SCHED).contains(wantedSched)) {
            layout.tvStatus.text = layout.tvStatus.text.toString() +
                " This kernel does not offer \"" + wantedSched + "\" for I/O."
        }

        layout.rowsContainer.removeAllViews()
        Field.values().forEach { field ->
            val row = layoutInflater.inflate(R.layout.item_custom_row, layout.rowsContainer, false)
            row.findViewById<TextView>(R.id.tv_label).text = field.label
            val value = row.findViewById<TextView>(R.id.tv_value)
            val shown = snap.effective(field, chosen)
            value.text = CustomProfile.display(field, shown)
            if (shown.isEmpty()) value.setTextColor(requireContext().getColor(R.color.text_dark))
            else value.setTextColor(profileColor())
            row.setOnClickListener { pick(field) }
            layout.rowsContainer.addView(row)
        }
    }

    /**
     * Say plainly what the screen expects next. The values are only written to
     * the device when Apply is pressed, so an untouched screen must not look
     * like it already did something.
     */
    private fun updateApplyState(snap: CustomProfile.Snapshot) {
        val view = layout.tvApplyState
        when {
            !snap.root -> {
                view.text = "Root was not granted, so nothing can be applied."
                view.setTextColor(requireContext().getColor(R.color.gaming_3500ma))
            }
            !snap.moduleInstalled -> {
                view.text = "The LawRun Profiles module was not found, so nothing can be applied."
                view.setTextColor(requireContext().getColor(R.color.gaming_3500ma))
            }
            chosen.isNotEmpty() -> {
                view.text = "${chosen.size} change" + (if (chosen.size == 1) "" else "s") +
                    " not applied yet. Press Apply to device."
                view.setTextColor(requireContext().getColor(R.color.performance_3300ma))
            }
            lastOutcome != null -> {
                view.text = lastOutcome
                val failed = lastOutcome!!.contains("not applied ") && !lastOutcome!!.contains("not applied 0")
                view.setTextColor(requireContext().getColor(
                    if (failed) R.color.performance_3300ma else R.color.battery_1800ma
                ))
            }
            snap.enabled -> {
                view.text = "Custom values are on and applied. Change a value and press Apply to device."
                view.setTextColor(requireContext().getColor(R.color.battery_1800ma))
            }
            else -> {
                view.text = "Custom values are off. Turn the switch on, then press Apply to device."
                view.setTextColor(requireContext().getColor(R.color.performance_3300ma))
            }
        }
    }

    private fun pick(field: Field) {
        val snap = snapshot ?: return
        val values = snap.values(field)
        if (values.isEmpty()) {
            Toast.makeText(context, "No values listed for ${field.label} on this device.", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = values.map { CustomProfile.display(field, it) }.toTypedArray()
        val checked = values.indexOf(snap.effective(field, chosen))
        AlertDialog.Builder(requireContext())
            .setTitle(field.label)
            .setSingleChoiceItems(labels, checked) { dialog, which ->
                chosen[field] = values[which]
                lastOutcome = null
                dialog.dismiss()
                snapshot?.let { render(it) }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** One tap: the plain text of everything the shell returned. */
    private fun showReport() {
        val snap = snapshot
        if (snap == null) {
            Toast.makeText(context, "Nothing read yet. Tap Reload first.", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(requireContext())
            .setTitle("What the app sees")
            .setMessage(snap.report)
            .setPositiveButton("Close", null)
            .show()
    }

    // ------------------------------------------------------------- writing

    private fun setEnabled(enabled: Boolean) {
        val ctx = context ?: return
        if (!rootCheck(activity)) return
        busy = true
        layout.tvStatus.text = if (enabled) "Turning custom values on..." else "Turning custom values off..."
        Thread {
            try {
                CustomProfile.setEnabled(enabled)
                if (enabled) {
                    setProp(PROP_APPLIED_PROFILE, "1")
                    CustomProfile.applyNow()
                } else {
                    // Put his own profile back instead of forcing Default on him.
                    val profileId = getProp(PROP_APPLIED_PROFILE)
                    CustomProfile.applyProfile(CustomProfile.profileName(profileId))
                }
            } catch (t: Throwable) {
                // fall through to the re-read, which shows what really happened
            }
            val snap = try {
                CustomProfile.probe()
            } catch (t: Throwable) {
                null
            }
            main.post {
                if (!isAdded) return@post
                busy = false
                layout.tvResult.text = ""
                if (snap != null) {
                    snapshot = snap
                    render(snap)
                } else {
                    layout.tvStatus.text = "Could not read the device. Tap Report and send the text."
                }
            }
        }.start()
    }

    /**
     * Turn custom values off and put the selected profile back on the device now,
     * so nothing of his own stays behind after he says cancel.
     */
    private fun cancelCustom() {
        if (!rootCheck(activity)) return
        busy = true
        forceLog.clear()
        layout.btnApply.isEnabled = false
        layout.tvResult.text = "Turning custom values off..."
        Thread {
            try {
                CustomProfile.setEnabled(false)
                val profileId = getProp(PROP_APPLIED_PROFILE)
                CustomProfile.applyProfile(CustomProfile.profileName(profileId))
            } catch (t: Throwable) {
                // the re-read below shows the real state
            }
            chosen.clear()
            val snap = try {
                CustomProfile.probe()
            } catch (t: Throwable) {
                null
            }
            main.post {
                if (!isAdded) return@post
                busy = false
                layout.btnApply.isEnabled = true
                lastOutcome = "Custom values are off and the selected profile is back on."
                if (snap != null) {
                    snapshot = snap
                    render(snap)
                }
                layout.tvResult.text = ""
            }
        }.start()
    }

    private fun applyAll() {
        val snap = snapshot ?: return
        if (!rootCheck(activity)) return
        if (!snap.moduleInstalled) {
            Toast.makeText(context, "The LawRun Profiles module is not installed.", Toast.LENGTH_LONG).show()
            return
        }
        if (chosen.isEmpty() && snap.saved.isEmpty()) {
            Toast.makeText(context, "Pick at least one value first.", Toast.LENGTH_SHORT).show()
            return
        }
        busy = true
        forceLog.clear()
        layout.btnApply.isEnabled = false
        layout.tvResult.text = "Applying..."
        Thread {
            try {
                chosen.forEach { (field, value) -> CustomProfile.saveValue(field, value) }
                CustomProfile.setEnabled(true)
                setProp(PROP_APPLIED_PROFILE, "1")
                CustomProfile.applyNow()
                // The module writes the files; the app then makes sure the kernel
                // really holds the chosen values instead of leaving a floor behind.
                val wanted = LinkedHashMap<Field, String>()
                Field.values().forEach { f ->
                    val v = chosen[f] ?: CustomProfile.probe().saved[f] ?: ""
                    if (v.isNotEmpty()) wanted[f] = v
                }
                CustomProfile.forceApply(wanted).forEach { line -> forceLog.add(line) }
            } catch (t: Throwable) {
                // the re-read below reports the real state either way
            }
            var after = try {
                CustomProfile.probe()
            } catch (t: Throwable) {
                null
            }
            // A value can read back a moment before the kernel settles it, so a
            // mismatch gets one more look instead of being reported as a failure.
            if (after != null && verify(after).contains("not applied 0").not()) {
                try {
                    Thread.sleep(1500)
                } catch (e: InterruptedException) {
                }
                after = try {
                    CustomProfile.probe()
                } catch (t: Throwable) {
                    after
                }
            }
            val settled = after
            main.post {
                if (!isAdded) return@post
                busy = false
                layout.btnApply.isEnabled = true
                if (settled == null) {
                    layout.tvResult.text = "Could not read the device after applying. Tap Report and send the text."
                    return@post
                }
                snapshot = settled
                val report = verify(settled)
                lastOutcome = report.lineSequence().firstOrNull() ?: "Applied."
                render(settled)
                layout.tvResult.text = if (forceLog.isEmpty()) report
                    else report + "\n\nWhat the app wrote itself:\n" + forceLog.joinToString("\n")
            }
        }.start()
    }

    /** Compare each expected value with what the kernel actually holds. */
    private fun verify(after: CustomProfile.Snapshot): String {
        val expected = LinkedHashMap<Field, String>()
        Field.values().forEach { f ->
            val want = chosen[f] ?: after.saved[f] ?: ""
            if (want.isNotEmpty()) expected[f] = want
        }
        if (expected.isEmpty()) return "Nothing to apply yet: pick a value first."

        val sb = StringBuilder()
        var ok = 0
        var failed = 0
        expected.forEach { (field, want) ->
            val got = CustomProfile.normalize(field, after.current[field] ?: "")
            val held = when (field) {
                Field.LITTLE_MIN, Field.BIG_MIN -> CustomProfile.minHeld(field, want)
                Field.SCHED -> CustomProfile.schedulerActive(want)
                else -> got == want
            }
            if (held) {
                ok++
                sb.append("OK    ").append(field.label).append(": ")
                    .append(CustomProfile.display(field, want)).append('\n')
            } else {
                failed++
                sb.append("FAIL  ").append(field.label).append(": wanted ")
                    .append(CustomProfile.display(field, want)).append(", device holds ")
                    .append(if (got.isEmpty()) "nothing" else CustomProfile.display(field, got)).append('\n')
            }
        }
        return "Applied $ok, not applied $failed\n\n" + sb.toString().trimEnd()
    }

    // Repaint when his tab is opened. The colour comes from the holder the
    // released app already fills, so this runs no shell command.
    @Suppress("DEPRECATION")
    override fun setUserVisibleHint(isVisibleToUser: Boolean) {
        super.setUserVisibleHint(isVisibleToUser)
        if (isVisibleToUser && isAdded && view != null) applyTheme()
    }
}
