package net.jooti.bareshell

import android.app.Activity
import android.app.AlertDialog
import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteException
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.icu.util.ULocale
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.concurrent.Executors

internal const val ACTION_PERSONALIZATION_CHANGED = "net.jooti.bareshell.PERSONALIZATION_CHANGED"

internal class SettingsWork(context: Context) {
    private val app = context.applicationContext
    private val store = SettingsStore(context)
    private val configuration = ConfigurationStore(context)
    private val history = ContactHistoryStore(context)
    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    var settings = LauncherSettings()
        private set
    var status = 0
        private set
    var busy = false
        private set
    var resetCompleted = false
        private set
    var listener: (() -> Unit)? = null
    var calendars: CalendarRead<List<DeviceCalendar>>? = null
        private set
    private var loadingCalendars = false

    init {
        when (val result = store.load()) {
            is SettingsRead.Ready -> settings = result.settings
            SettingsRead.Invalid -> status = R.string.settings_invalid
        }
    }

    private fun perform(message: Int, operation: () -> Boolean, success: () -> Unit = {}) {
        if (busy) return
        busy = true
        status = R.string.settings_saving
        listener?.invoke()
        executor.submit {
            val saved = try {
                operation()
            } catch (error: SQLiteException) {
                Log.e("BareShellSettings", "Contact history operation failed", error)
                false
            } catch (error: SecurityException) {
                Log.e("BareShellSettings", "Settings operation was denied", error)
                false
            }
            handler.post {
                busy = false
                status = if (saved) message else R.string.settings_save_failed
                if (saved) {
                    success()
                    app.sendBroadcast(Intent(ACTION_PERSONALIZATION_CHANGED).setPackage(app.packageName))
                }
                listener?.invoke()
            }
        }
    }

    fun save(next: LauncherSettings) = perform(R.string.settings_saved, { store.save(next) }) { settings = next }
    fun loadCalendars() {
        if (loadingCalendars) return
        loadingCalendars = true
        executor.submit {
            val result = CalendarRepository(app).calendars()
            handler.post {
                loadingCalendars = false
                calendars = result
                listener?.invoke()
            }
        }
    }
    fun reset() = perform(R.string.settings_saved, { configuration.reset() }) { resetCompleted = true }
    fun clearHistory() = perform(R.string.history_cleared, {
        history.clearHistory()
        PageCacheStore(app).clearContacts()
        true
    })

    fun close() {
        listener = null
        executor.submit { history.close() }
        executor.shutdown()
    }
}

class SettingsActivity : Activity() {
    private lateinit var work: SettingsWork
    private lateinit var body: LinearLayout
    private lateinit var appliedSettings: LauncherSettings
    private lateinit var scroll: ScrollView
    private var homeRequestInFlight = false
    private var calendarChooserWanted = false
    private var calendarDialog: AlertDialog? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase.fontSizeContext())
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        appliedSettings = (SettingsStore(applicationContext).load() as? SettingsRead.Ready)?.settings ?: LauncherSettings()
        applyAppearance(appliedSettings)
        super.onCreate(savedInstanceState)
        homeRequestInFlight = savedInstanceState?.getBoolean("home_request_in_flight") == true
        calendarChooserWanted = savedInstanceState?.getBoolean("calendar_chooser") ?: intent.getBooleanExtra("calendar_settings", false)
        work = lastNonConfigurationInstance as? SettingsWork ?: SettingsWork(applicationContext)
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(appearanceColor(R.color.background))
        }
        scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(body)
            setBackgroundColor(appearanceColor(R.color.background))
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    view.setPadding(bars.left + dp(24), bars.top, bars.right + dp(24), bars.bottom + dp(24))
                } else {
                    @Suppress("DEPRECATION")
                    view.setPadding(insets.systemWindowInsetLeft + dp(24), insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight + dp(24), insets.systemWindowInsetBottom + dp(24))
                }
                insets
            }
        }
        setContentView(scroll)
        scroll.requestApplyInsets()
        scroll.post { scroll.scrollTo(0, savedInstanceState?.getInt("settings_scroll") ?: 0) }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean("home_request_in_flight", homeRequestInFlight)
        outState.putInt("settings_scroll", scroll.scrollY)
        outState.putBoolean("calendar_chooser", calendarChooserWanted || calendarDialog?.isShowing == true)
        super.onSaveInstanceState(outState)
    }

    override fun onStart() {
        super.onStart()
        work.listener = ::render
        render()
    }

    override fun onResume() {
        super.onResume()
        work.loadCalendars()
        render()
    }

    @Deprecated("Uses the native Activity result API without additional dependencies")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == DEFAULT_HOME_REQUEST) {
            homeRequestInFlight = false
            render()
        }
    }

    override fun onStop() {
        work.listener = null
        super.onStop()
    }

    @Deprecated("Retains only application-context work, never an Activity or its views")
    override fun onRetainNonConfigurationInstance(): Any = work

    override fun onDestroy() {
        calendarDialog?.dismiss()
        if (!isChangingConfigurations) work.close()
        super.onDestroy()
    }

    private fun render() {
        if (work.settings.appearanceTheme != appliedSettings.appearanceTheme ||
            work.settings.appearanceFont != appliedSettings.appearanceFont ||
            work.settings.appearanceFontSize != appliedSettings.appearanceFontSize) {
            recreate()
            return
        }
        if (work.resetCompleted) {
            setResult(RESULT_RESET)
            finish()
            return
        }
        body.removeAllViews()
        body.addView(textLabel(getString(R.string.settings_title), R.id.settings_title, true))
        body.addView(textLabel(getString(R.string.wizard_back), R.id.settings_back).apply {
            onTextClick { finish() }
        })
        fun action(text: String, id: Int, click: () -> Unit) {
            body.addView(textLabel(text, id, true).apply {
                isEnabled = !work.busy
                onTextClick { if (!work.busy) click() }
            }, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        action(getString(R.string.settings_top_count, work.settings.topAppsCount), R.id.settings_top_count) { count(true) }
        action(getString(R.string.settings_close_count, work.settings.closeContactsCount), R.id.settings_close_count) { count(false) }
        body.addView(textLabel(getString(R.string.calendar), R.id.calendar_heading, true).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
        })
        val availableCalendars = (work.calendars as? CalendarRead.Loaded)?.value.orEmpty()
        val calendarName = work.settings.eventCalendars?.let { getString(R.string.calendar_selected_count, it.size) }
            ?: getString(R.string.calendar_automatic)
        action(getString(R.string.calendar_source_setting, calendarName), R.id.calendar_source_setting) {
            chooseCalendar()
        }
        val writeCalendar = defaultWriteCalendar(selectedCalendars(availableCalendars, work.settings), work.settings)
        action(getString(R.string.calendar_write_setting, writeCalendar?.name ?: getString(R.string.option_choose)),
            R.id.calendar_write_setting) { chooseWriteCalendar() }
        val dates = CalendarDates(this, work.settings.dateSystem)
        val systemName = if (!dates.supported) getString(R.string.calendar_system_unavailable) else if (work.settings.dateSystem == "device") {
            getString(R.string.calendar_device_system, dates.name)
        } else dates.name
        action(getString(R.string.calendar_system_setting, systemName), R.id.calendar_system_setting) { chooseDateSystem() }
        action(getString(R.string.calendar_format_setting, dateFormatLabel(work.settings.dateFormat)),
            R.id.calendar_format_setting) { chooseDateFormat() }
        action(getString(R.string.calendar_weekday_setting, getString(weekdayLabel(work.settings.weekday))),
            R.id.calendar_weekday_setting) { chooseWeekday() }
        val defaultHome = isDefaultHome()
        action(getString(if (defaultHome) R.string.default_home_current else R.string.default_home_set), R.id.settings_default_home) {
            if (!homeRequestInFlight && !defaultHome) {
                homeRequestInFlight = requestDefaultHome(DEFAULT_HOME_REQUEST)
                render()
            }
        }
        body.findViewById<android.view.View>(R.id.settings_default_home).isEnabled =
            !work.busy && !homeRequestInFlight && !defaultHome
        body.addView(textLabel(getString(R.string.appearance_title), R.id.appearance_heading, true).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
        })
        fun appearanceGroup(title: Int, headingId: Int, description: Int, descriptionId: Int) {
            body.addView(textLabel(getString(title), headingId).apply {
                textSize = 20f
                setPadding(paddingLeft, dp(32), paddingRight, paddingBottom)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
            })
            body.addView(textLabel(getString(description), descriptionId))
        }
        appearanceGroup(R.string.theme_title, R.id.theme_heading, R.string.theme_explanation, R.id.theme_explanation)
        AppearanceTheme.entries.forEach { option ->
            val palette = option.palette(isNightAppearance())
            body.addView(textLabel(
                getString(R.string.theme_preview,
                    if (option == AppearanceTheme.SYSTEM) getString(
                        R.string.theme_system_resolved, getString(if (isNightAppearance()) R.string.theme_dark else R.string.theme_light),
                    ) else getString(option.labelRes),
                    getString(if (option == work.settings.appearanceTheme) R.string.option_selected else R.string.option_choose)),
                R.id.theme_option,
            ).apply {
                setTextColor(palette.foreground)
                isSelected = option == work.settings.appearanceTheme
                isEnabled = !work.busy
                onTextClick { if (!work.busy && option != work.settings.appearanceTheme) work.save(work.settings.copy(appearanceTheme = option)) }
                foreground = background
                setBackgroundColor(palette.background)
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            })
        }
        appearanceGroup(R.string.font_title, R.id.font_heading, R.string.font_explanation, R.id.font_explanation)
        AppearanceFont.entries.forEach { option ->
            body.addView(textLabel(
                getString(R.string.font_preview, getString(option.labelRes),
                    getString(if (option == work.settings.appearanceFont) R.string.option_selected else R.string.option_choose)),
                R.id.font_option,
            ).apply {
                typeface = option.typeface
                isSelected = option == work.settings.appearanceFont
                isEnabled = !work.busy
                onTextClick { if (!work.busy && option != work.settings.appearanceFont) work.save(work.settings.copy(appearanceFont = option)) }
            })
        }
        appearanceGroup(R.string.font_size_title, R.id.font_size_heading,
            R.string.font_size_explanation, R.id.font_size_explanation)
        AppearanceFontSize.entries.forEach { option ->
            body.addView(textLabel(
                getString(R.string.font_size_option, getString(option.labelRes),
                    getString(if (option == work.settings.appearanceFontSize) R.string.option_selected else R.string.option_choose)),
                R.id.font_size_option,
            ).apply {
                isSelected = option == work.settings.appearanceFontSize
                isEnabled = !work.busy
                onTextClick {
                    if (!work.busy && option != work.settings.appearanceFontSize) {
                        work.save(work.settings.copy(appearanceFontSize = option))
                    }
                }
            })
        }
        action(getString(R.string.reset_wizard), R.id.settings_reset) {
            confirm(R.string.reset_wizard, R.string.reset_wizard_explanation, work::reset)
        }
        action(getString(R.string.clear_contact_history), R.id.settings_clear_history) {
            confirm(R.string.clear_contact_history, R.string.clear_history_explanation, work::clearHistory)
        }
        body.addView(textLabel(getString(R.string.contact_history_explanation), R.id.settings_explanation))
        if (work.status != 0) body.addView(textLabel(getString(work.status), R.id.settings_status).apply {
            accessibilityLiveRegion = android.view.View.ACCESSIBILITY_LIVE_REGION_POLITE
        })
        body.addView(textLabel(installedVersion(), R.id.settings_app_version))
        if (calendarChooserWanted && !work.busy && calendarDialog == null && work.calendars != null) {
            calendarChooserWanted = false
            chooseCalendar()
        }
    }

    private fun chooseCalendar() {
        val repository = CalendarRepository(this)
        if (!repository.canRead()) {
            val permissions = getSharedPreferences("permission_state", MODE_PRIVATE)
            if (permissions.getBoolean("calendar_read_requested", false) &&
                !shouldShowRequestPermissionRationale(Manifest.permission.READ_CALENDAR)) {
                try {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                } catch (error: android.content.ActivityNotFoundException) {
                    Log.e("BareShellSettings", "Calendar permission settings unavailable", error)
                    android.widget.Toast.makeText(this, R.string.calendar_permissions_unavailable, android.widget.Toast.LENGTH_LONG).show()
                } catch (error: SecurityException) {
                    Log.e("BareShellSettings", "Calendar permission settings denied", error)
                    android.widget.Toast.makeText(this, R.string.calendar_permissions_unavailable, android.widget.Toast.LENGTH_LONG).show()
                }
            } else {
                calendarChooserWanted = true
                requestPermissions(arrayOf(Manifest.permission.READ_CALENDAR), CALENDAR_READ_REQUEST)
            }
            return
        }
        val result = work.calendars
        if (result !is CalendarRead.Loaded) {
            android.widget.Toast.makeText(this, R.string.calendar_load_failed, android.widget.Toast.LENGTH_LONG).show()
            work.loadCalendars()
            return
        }
        val sources = result.value
        if (sources.isEmpty() && work.settings.eventCalendars.isNullOrEmpty()) {
            android.widget.Toast.makeText(this, R.string.calendar_no_sources, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val identities = sources.map { it.identity } + work.settings.eventCalendars.orEmpty().filter { selected ->
            sources.none { it.identity == selected }
        }
        val selected = selectedCalendars(sources, work.settings).map { it.identity }.toMutableSet().apply {
            addAll(work.settings.eventCalendars.orEmpty())
        }
        val labels = identities.map { identity ->
            sources.firstOrNull { it.identity == identity }?.let { calendarLabel(it, sources) }
                ?: getString(R.string.calendar_missing_choice, identity.account)
        }
        calendarDialog = AlertDialog.Builder(this).setTitle(R.string.calendar_choose_source)
            .setMultiChoiceItems(labels.toTypedArray(), identities.map { it in selected }.toBooleanArray()) { _, which, checked ->
                if (checked) selected.add(identities[which]) else selected.remove(identities[which])
            }.setPositiveButton(R.string.task_save) { _, _ ->
                if (!work.busy) {
                    val next = identities.filter { it in selected }
                    work.save(work.settings.copy(eventCalendars = next,
                        writeCalendar = work.settings.writeCalendar?.takeIf { it in next }))
                }
            }.setNegativeButton(android.R.string.cancel, null).show().apply {
                setOnDismissListener { calendarDialog = null }
            }
    }

    private fun calendarLabel(source: DeviceCalendar, sources: List<DeviceCalendar>): String {
        val name = if (sources.count { it.name == source.name } > 1) {
            getString(R.string.calendar_source_choice, source.name, source.identity.account)
        } else source.name
        return if (source.writable) name else getString(R.string.calendar_readonly_label, name)
    }

    private fun chooseWriteCalendar() {
        if (!CalendarRepository(this).canRead()) { chooseCalendar(); return }
        val result = work.calendars
        if (result !is CalendarRead.Loaded) {
            android.widget.Toast.makeText(this, R.string.calendar_load_failed, android.widget.Toast.LENGTH_LONG).show()
            work.loadCalendars()
            return
        }
        val sources = selectedCalendars(result.value, work.settings).filter { it.writable }
        if (sources.isEmpty()) {
            android.widget.Toast.makeText(this, R.string.calendar_no_writable, android.widget.Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this).setTitle(R.string.calendar_choose_write)
            .setSingleChoiceItems(sources.map { calendarLabel(it, sources) }.toTypedArray(),
                sources.indexOfFirst { it.identity == defaultWriteCalendar(sources, work.settings)?.identity }) { dialog, which ->
                if (!work.busy) {
                    work.save(work.settings.copy(writeCalendar = sources[which].identity))
                    dialog.dismiss()
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == CALENDAR_READ_REQUEST) {
            if (grantResults.isNotEmpty()) getSharedPreferences("permission_state", MODE_PRIVATE).edit()
                .putBoolean("calendar_read_requested", true).apply()
            calendarChooserWanted = CalendarRepository(this).canRead()
            work.loadCalendars()
        }
    }

    private fun chooseDateSystem() {
        val locale = ULocale.forLocale(resources.configuration.locales[0])
        val choices = listOf("device") + CalendarDates.available(locale)
        val labels = choices.map { choice ->
            val dates = CalendarDates(this, choice)
            val name = if (choice == "device") getString(R.string.calendar_device_system, dates.name) else dates.name
            "$name\n${dates.format(java.time.LocalDate.now())}"
        }
        AlertDialog.Builder(this).setTitle(R.string.calendar_choose_system)
            .setSingleChoiceItems(labels.toTypedArray(), choices.indexOf(work.settings.dateSystem)) { dialog, which ->
                if (!work.busy) {
                    work.save(work.settings.copy(dateSystem = choices[which]))
                    dialog.dismiss()
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun dateFormatLabel(format: CalendarDateFormat): String = format.pattern ?: getString(when (format) {
        CalendarDateFormat.SHORT -> R.string.calendar_format_short
        CalendarDateFormat.MEDIUM -> R.string.calendar_format_medium
        CalendarDateFormat.LONG -> R.string.calendar_format_long
        else -> error("Expected localized date format")
    })

    private fun chooseDateFormat() {
        val dates = CalendarDates(this, work.settings.dateSystem)
        val options = CalendarDateFormat.entries
        val labels = options.map { format ->
            val label = dateFormatLabel(format)
            if (dates.supported) "$label\n${dates.heading(java.time.LocalDate.now(), work.settings.copy(dateFormat = format))}" else label
        }
        AlertDialog.Builder(this).setTitle(R.string.calendar_choose_format)
            .setSingleChoiceItems(labels.toTypedArray(), options.indexOf(work.settings.dateFormat)) { dialog, which ->
                if (!work.busy) {
                    work.save(work.settings.copy(dateFormat = options[which]))
                    dialog.dismiss()
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun weekdayLabel(option: CalendarWeekday): Int =
        if (option == CalendarWeekday.FULL) R.string.calendar_weekday_full else R.string.calendar_weekday_short

    private fun chooseWeekday() {
        val options = CalendarWeekday.entries
        AlertDialog.Builder(this).setTitle(R.string.calendar_choose_weekday)
            .setSingleChoiceItems(options.map { getString(weekdayLabel(it)) }.toTypedArray(),
                options.indexOf(work.settings.weekday)) { dialog, which ->
                if (!work.busy) {
                    work.save(work.settings.copy(weekday = options[which]))
                    dialog.dismiss()
                }
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    @Suppress("DEPRECATION")
    private fun installedVersion(): String = try {
        val info = packageManager.getPackageInfo(packageName, 0)
        val name = info.versionName?.takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Installed app has no version name")
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
        getString(R.string.app_version, name, code)
    } catch (error: PackageManager.NameNotFoundException) {
        Log.e("BareShellSettings", "Installed app version is unavailable", error)
        getString(R.string.app_version_unavailable)
    } catch (error: IllegalStateException) {
        Log.e("BareShellSettings", "Installed app version is invalid", error)
        getString(R.string.app_version_unavailable)
    }

    private fun count(apps: Boolean) {
        val current = if (apps) work.settings.topAppsCount else work.settings.closeContactsCount
        AlertDialog.Builder(this)
            .setTitle(if (apps) R.string.top_apps_count else R.string.close_contacts_count)
            .setSingleChoiceItems(listCountOptions.map(Int::toString).toTypedArray(), listCountOptions.indexOf(current)) { dialog, which ->
                if (!work.busy) {
                    val value = listCountOptions[which]
                    work.save(if (apps) work.settings.copy(topAppsCount = value) else work.settings.copy(closeContactsCount = value))
                    dialog.dismiss()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirm(title: Int, message: Int, action: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(android.R.string.ok) { _, _ -> if (!work.busy) action() }
            .show()
    }

    companion object {
        const val RESULT_RESET = RESULT_FIRST_USER
        private const val DEFAULT_HOME_REQUEST = 1
        private const val CALENDAR_READ_REQUEST = 2
    }
}
