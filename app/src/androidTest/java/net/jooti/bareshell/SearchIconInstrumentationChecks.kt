package net.jooti.bareshell

import android.app.Instrumentation
import android.content.ComponentName
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.view.View
import android.widget.ListView
import android.widget.TextView

internal class SearchIconInstrumentationChecks(private val instrumentation: Instrumentation) {
    private val context = instrumentation.targetContext

    @Suppress("DEPRECATION")
    fun run() {
        val candidates = context.packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0,
        ).filter { it.activityInfo.packageName != context.packageName && it.activityInfo.exported }
            .distinctBy { it.activityInfo.packageName }
            .map { AppEntry(it.activityInfo.packageName, "Same app name", it.activityInfo.name) }
        check(candidates.size >= 2) { "Install at least two distinct apps on the isolated emulator" }
        val first = candidates.first()
        val firstIcon = context.loadSearchAppIcon(ComponentName(first.packageName, first.activityName))
        val second = candidates.drop(1).firstOrNull {
            !firstIcon.sameAs(context.loadSearchAppIcon(ComponentName(it.packageName, it.activityName)))
        } ?: error("Test needs apps with distinguishable grayscale icons")
        val apps = listOf(first, second)
        val expected = apps.map { context.loadSearchAppIcon(ComponentName(it.packageName, it.activityName)) }
        expected.forEach(::checkMonochrome)
        val missing = context.loadSearchAppIcon(ComponentName("net.jooti.missing.icon", "Missing"))
        checkMonochrome(missing)
        val activity = instrumentation.startActivitySync(
            Intent(context, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        instrumentation.waitForIdleSync()
        var launched: AppEntry? = null
        var held: AppEntry? = null
        val pages = mutableListOf<LauncherPages>()
        try {
            fun page(kind: Page): LauncherPages = LauncherPages(
                context = activity, page = kind, query = "Same",
                launch = { launched = it }, usageSettings = {}, contactsAccess = {},
                contactSettingsNeeded = { false }, retry = {}, selectContact = {},
                toggleNumbers = {}, retryDetails = {}, contactAction = {},
                holdApp = { held = it }, holdContact = {}, appOption = { _, _ -> },
                contactOption = { _, _ -> }, onQuery = {},
            ).also { pages += it }
            lateinit var search: LauncherPages
            lateinit var list: ListView
            val content = PageContent(AppListResult.Loaded(apps), ContactsResult.Loaded(emptyList()))
            instrumentation.runOnMainSync {
                search = page(Page.SEARCH)
                activity.setContentView(search.view)
                search.show(content, SearchMatches(apps, emptyList()), "Same")
                list = search.view.findViewById(R.id.app_list)
            }
            waitFor {
                (0 until list.childCount).map { list.getChildAt(it) }.filterIsInstance<TextView>()
                    .count { it.id == R.id.app_row && it.compoundDrawablesRelative[0] is BitmapDrawable } == 2
            }
            instrumentation.runOnMainSync {
                val adapter = list.adapter
                val firstRow = adapter.getView(1, null, list) as TextView
                val secondRow = adapter.getView(2, null, list) as TextView
                check(firstRow.text == secondRow.text)
                checkIcon(firstRow, expected[0])
                checkIcon(secondRow, expected[1])
                check(firstRow.contentDescription.contains(first.packageName))
                check(secondRow.contentDescription.contains(second.packageName))
                check(!firstRow.hasOnClickListeners()) { "Icon must not steal row actions" }
                list.performItemClick(firstRow, 1, adapter.getItemId(1))
                check(launched == first)
                check(list.onItemLongClickListener.onItemLongClick(list, secondRow, 2, adapter.getItemId(2)))
                check(held == second)

                val recycled = adapter.getView(2, firstRow, list) as TextView
                checkIcon(recycled, expected[1])
                val heading = adapter.getView(0, recycled, list) as TextView
                check(heading.compoundDrawablesRelative.all { it == null }) { "Recycled heading retained app icon" }
                check(heading.compoundDrawablePadding == 0)

                search.view.layoutDirection = View.LAYOUT_DIRECTION_RTL
                val rtlRow = adapter.getView(1, heading, list) as TextView
                checkIcon(rtlRow, expected[0])
                check(rtlRow.compoundDrawablesRelative[2] == null)
                val contact = ContactEntry(1, "Same contact name")
                search.show(content, SearchMatches(emptyList(), listOf(contact)), "Same")
                val contactRow = adapter.getView(1, rtlRow, list) as TextView
                check(contactRow.compoundDrawablesRelative.all { it == null }) { "Contact retained an app icon" }
                search.show(content, SearchMatches(emptyList(), emptyList()), "No match")
                val status = adapter.getView(0, contactRow, list) as TextView
                check(status.compoundDrawablesRelative.all { it == null })
                check(adapter.count == 1)

                listOf(Page.ALL_APPS, Page.FAV_APPS).forEach { kind ->
                    val plain = page(kind)
                    plain.show(content)
                    val plainList = plain.view.findViewById<ListView>(R.id.app_list)
                    val row = plainList.adapter.getView(0, status, plainList) as TextView
                    check(row.compoundDrawablesRelative.all { it == null }) { "$kind should stay text-only" }
                }
            }
            // Pending icon completion must not repopulate results after clearing a query.
            instrumentation.waitForIdleSync()
            instrumentation.runOnMainSync { check(list.adapter.count == 1) }
        } finally {
            instrumentation.runOnMainSync {
                pages.forEach { it.dispose() }
                activity.finish()
            }
        }
    }

    private fun checkIcon(row: TextView, expected: Bitmap) {
        val icon = row.compoundDrawablesRelative[0] as? BitmapDrawable ?: error("Missing Search icon")
        check(icon.bitmap.sameAs(expected)) { "Same-name row received another component's icon" }
        check(icon.bounds.width() == context.dp(28) && icon.bounds.height() == context.dp(28))
        check(row.minHeight >= context.dp(48))
        check(row.compoundDrawablePadding == context.dp(8))
    }

    private fun checkMonochrome(bitmap: Bitmap) {
        var hasDarkDetail = false
        var hasLightDetail = false
        for (y in 0 until bitmap.height) for (x in 0 until bitmap.width) {
            val color = bitmap.getPixel(x, y)
            if (Color.alpha(color) == 0) continue
            val channels = listOf(Color.red(color), Color.green(color), Color.blue(color))
            check(channels.max() - channels.min() <= 1) { "Search icon retained color" }
            if (Color.red(color) < 100) hasDarkDetail = true
            if (Color.red(color) > 220) hasLightDetail = true
        }
        check(hasDarkDetail && hasLightDetail) { "Search icon lacks black/white contrast" }
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 15_000
        while (SystemClock.uptimeMillis() < deadline) {
            var ready = false
            instrumentation.runOnMainSync { ready = condition() }
            if (ready) return
            SystemClock.sleep(50)
        }
        error("Search icons did not load on visible rows")
    }
}
