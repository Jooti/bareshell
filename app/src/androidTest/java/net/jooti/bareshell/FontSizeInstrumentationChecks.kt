package net.jooti.bareshell

import android.app.Activity
import android.app.AlertDialog
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.abs

internal class FontSizeInstrumentationChecks(private val instrumentation: Instrumentation) {
    private val context = instrumentation.targetContext
    private val store = SettingsStore(context)
    private val systemScale = context.applicationContext.resources.configuration.fontScale

    fun run() {
        val original = (store.load() as SettingsRead.Ready).settings
        try {
            persistenceAndFailure()
            AppearanceFont.entries.forEach(::liveSettings)
            searchRestoration()
            systemFontChanges()
        } finally {
            check(store.save(original))
        }
    }

    private fun persistenceAndFailure() {
        val original = LauncherSettings(20, 5, AppearanceTheme.GREEN, AppearanceFont.SYSTEM)
        AppearanceFontSize.entries.forEach { size ->
            val settings = original.copy(appearanceFontSize = size)
            check(store.save(settings))
            check(SettingsStore(context).load() == SettingsRead.Ready(settings))
        }
        val failingContext = object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val delegate = super.getSharedPreferences(name, mode)
                return object : SharedPreferences by delegate {
                    override fun edit(): SharedPreferences.Editor {
                        val editor = delegate.edit()
                        return object : SharedPreferences.Editor by editor {
                            override fun clear(): SharedPreferences.Editor { editor.clear(); return this }
                            override fun putInt(key: String, value: Int): SharedPreferences.Editor {
                                editor.putInt(key, value)
                                return this
                            }
                            override fun putLong(key: String, value: Long): SharedPreferences.Editor {
                                editor.putLong(key, value)
                                return this
                            }
                            override fun putString(key: String, value: String?): SharedPreferences.Editor {
                                editor.putString(key, value)
                                return this
                            }
                            override fun commit(): Boolean { editor.apply(); return false }
                        }
                    }
                }
            }
        }
        val previous = (store.load() as SettingsRead.Ready).settings
        val work = SettingsWork(failingContext)
        try {
            instrumentation.runOnMainSync { work.save(previous.copy(appearanceFontSize = AppearanceFontSize.SMALL)) }
            waitFor("Failed save did not finish") { !work.busy }
            instrumentation.runOnMainSync {
                check(work.settings == previous)
                check(work.status == R.string.settings_save_failed)
            }
            check(SettingsStore(context).load() == SettingsRead.Ready(previous))
        } finally {
            work.close()
        }
    }

    private fun liveSettings(font: AppearanceFont) {
        val original = LauncherSettings(appearanceFont = font,
            appearanceTheme = if (font == AppearanceFont.MONOSPACE) AppearanceTheme.SYSTEM else AppearanceTheme.GREEN)
        check(store.save(original))
        val monitor = instrumentation.addMonitor(SettingsActivity::class.java.name, null, false)
        var activity = instrumentation.startActivitySync(
            Intent(context, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        try {
            layoutSettings(activity, font)
            checkSettings(activity, AppearanceFontSize.DEFAULT)
            // End on Default to exercise removal of the local override too.
            val choices = AppearanceFontSize.entries.filter { it != AppearanceFontSize.DEFAULT } + AppearanceFontSize.DEFAULT
            choices.forEach { size ->
                val previous = activity
                instrumentation.runOnMainSync {
                    val option = textViews(previous.window.decorView).single {
                        it.id == R.id.font_size_option && it.text.startsWith(previous.getString(size.labelRes))
                    }
                    val scroll = option.parent.parent as ScrollView
                    scroll.scrollTo(0, option.top)
                    check(option.performClick())
                }
                waitFor("Settings did not recreate for $size") {
                    val next = monitor.lastActivity
                    next != null && next !== previous && next.findViewById<View>(R.id.font_size_heading) != null
                }
                activity = checkNotNull(monitor.lastActivity)
                layoutSettings(activity, font)
                check(SettingsStore(context).load() == SettingsRead.Ready(original.copy(appearanceFontSize = size)))
                checkSettings(activity, size)
                instrumentation.runOnMainSync {
                    val title = activity.findViewById<TextView>(R.id.settings_title)
                    check((title.parent.parent as ScrollView).scrollY > 0) { "Settings lost its scroll position" }
                }
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.removeMonitor(monitor)
        }
        instrumentation.waitForIdleSync()
    }

    private fun layoutSettings(activity: Activity, font: AppearanceFont) {
        instrumentation.runOnMainSync {
            activity.window.decorView.layoutDirection =
                if (font == AppearanceFont.SYSTEM) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR
        }
        instrumentation.waitForIdleSync()
    }

    private fun checkSettings(activity: Activity, size: AppearanceFontSize) {
        instrumentation.runOnMainSync {
            check(abs(activity.resources.configuration.fontScale - systemScale * size.scale) < .001f)
            check(context.applicationContext.resources.configuration.fontScale == systemScale)
            checkSp(activity.findViewById(R.id.settings_title), 24f)
            val choices = textViews(activity.window.decorView).filter { it.id == R.id.font_size_option }
            check(choices.size == AppearanceFontSize.entries.size)
            check(choices.single { it.isSelected }.text.startsWith(activity.getString(size.labelRes)))
            choices.forEach { label ->
                checkSp(label, 16f)
                check(label.height >= activity.dp(48)) { "Font size reduced a touch target" }
                val layout = checkNotNull(label.layout)
                check(layout.height <= label.height - label.compoundPaddingTop - label.compoundPaddingBottom) {
                    "Font choice clipped vertically"
                }
            }
            checkDialog(activity)
        }
    }

    private fun checkDialog(activity: Activity) {
        val baselineContext = ContextThemeWrapper(context.applicationContext, activity.theme)
        val baseline = AlertDialog.Builder(baselineContext).setMessage("Font size")
            .setPositiveButton(android.R.string.ok, null).create()
        baseline.create()
        val dialog = AlertDialog.Builder(activity).setMessage("Font size")
            .setPositiveButton(android.R.string.ok, null).show()
        try {
            check(dialog.context.resources.configuration.fontScale == activity.resources.configuration.fontScale)
            listOf(android.R.id.message, android.R.id.button1).forEach { id ->
                val reference = checkNotNull(baseline.findViewById<TextView>(id))
                val actual = checkNotNull(dialog.findViewById<TextView>(id))
                // Theme dimensions are rounded to pixels when inflated.
                checkSp(actual, referenceSp(reference), 1.5f)
            }
        } finally {
            dialog.dismiss()
            baseline.dismiss()
        }
    }

    @Suppress("DEPRECATION")
    private fun referenceSp(label: TextView): Float =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            TypedValue.deriveDimension(TypedValue.COMPLEX_UNIT_SP, label.textSize, label.resources.displayMetrics)
        } else label.textSize / label.resources.displayMetrics.scaledDensity

    private fun searchRestoration() {
        @Suppress("DEPRECATION")
        val query = context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0,
        ).first { it.activityInfo.packageName != context.packageName && it.activityInfo.exported &&
            it.activityInfo.enabled && it.activityInfo.applicationInfo.enabled }.loadLabel(context.packageManager).toString()
        val settings = LauncherSettings(appearanceFontSize = AppearanceFontSize.EXTRA_SMALL)
        check(store.save(settings))
        check(ConfigurationStore(context).save(LauncherConfiguration(Page.SEARCH, emptyMap())))
        val monitor = instrumentation.addMonitor(MainActivity::class.java.name, null, false)
        var activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        try {
            waitFor("Search did not appear") { activity.findViewById<View>(R.id.search_input) != null }
            instrumentation.runOnMainSync {
                val input = activity.findViewById<EditText>(R.id.search_input)
                checkSp(input, 24f)
                input.setText(query)
                input.setSelection(0, query.length)
            }
            waitFor("Search result did not appear") { activity.findViewById<View>(R.id.app_row) != null }
            instrumentation.runOnMainSync { checkSp(activity.findViewById(R.id.app_row), 24f) }
            check(store.save(settings.copy(appearanceFontSize = AppearanceFontSize.EXTRA_LARGE)))
            val previous = activity
            instrumentation.runOnMainSync {
                context.sendBroadcast(Intent(ACTION_PERSONALIZATION_CHANGED).setPackage(context.packageName))
            }
            waitFor("Launcher did not refresh after a saved font-size change") {
                val next = monitor.lastActivity
                next != null && next !== previous && next.findViewById<View>(R.id.search_input) != null
            }
            activity = checkNotNull(monitor.lastActivity)
            instrumentation.runOnMainSync {
                val input = activity.findViewById<EditText>(R.id.search_input)
                check(input.text.toString() == query)
                checkSp(input, 24f)
                check(abs(activity.resources.configuration.fontScale -
                    context.applicationContext.resources.configuration.fontScale * AppearanceFontSize.EXTRA_LARGE.scale) < .001f)
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            instrumentation.removeMonitor(monitor)
        }
    }

    private fun checkSp(label: TextView, sp: Float, tolerance: Float = .1f) {
        val expected = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp, label.resources.displayMetrics)
        check(abs(label.textSize - expected) < tolerance) { "Text ${label.id}: ${label.textSize}px, expected ${expected}px" }
    }

    private fun systemFontChanges() {
        val settings = LauncherSettings(appearanceFontSize = AppearanceFontSize.LARGE)
        check(store.save(settings))
        val monitor = instrumentation.addMonitor(SettingsActivity::class.java.name, null, false)
        var activity = instrumentation.startActivitySync(
            Intent(context, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        val nextSystemScale = if (abs(systemScale - 1.1f) < .01f) 1.2f else 1.1f
        try {
            val previous = activity
            setSystemFontScale(nextSystemScale)
            waitFor("System font change did not recreate the scaled Activity") {
                val next = monitor.lastActivity
                next != null && next !== previous && next.findViewById<View>(R.id.font_size_heading) != null &&
                    abs(next.resources.configuration.fontScale - nextSystemScale * settings.appearanceFontSize.scale) < .001f
            }
            activity = checkNotNull(monitor.lastActivity)
            instrumentation.runOnMainSync {
                checkSp(activity.findViewById(R.id.settings_title), 24f)
                check(abs(context.applicationContext.resources.configuration.fontScale - nextSystemScale) < .001f)
            }
            check(SettingsStore(context).load() == SettingsRead.Ready(settings))
        } finally {
            instrumentation.runOnMainSync { checkNotNull(monitor.lastActivity).finish() }
            instrumentation.removeMonitor(monitor)
            setSystemFontScale(systemScale)
            waitFor("System font scale was not restored") {
                abs(context.applicationContext.resources.configuration.fontScale - systemScale) < .001f
            }
        }
    }

    private fun setSystemFontScale(scale: Float) {
        ParcelFileDescriptor.AutoCloseInputStream(
            instrumentation.uiAutomation.executeShellCommand("settings put system font_scale $scale"),
        ).use { check(it.readBytes().isEmpty()) { "Could not change the isolated emulator's font scale" } }
    }

    private fun textViews(view: View): List<TextView> =
        if (view is ViewGroup) (0 until view.childCount).flatMap { textViews(view.getChildAt(it)) }
        else if (view is TextView) listOf(view) else emptyList()

    private fun waitFor(message: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(50)
        }
        error(message)
    }
}
