package net.jooti.bareshell

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.util.Log

internal fun Context.loadSearchAppIcon(component: ComponentName): Bitmap {
    val source = try {
        packageManager.getActivityIcon(component)
    } catch (error: PackageManager.NameNotFoundException) {
        Log.w("BareShellIcons", "Search app icon no longer available: $component", error)
        packageManager.defaultActivityIcon
    } catch (error: Resources.NotFoundException) {
        Log.w("BareShellIcons", "Search app icon resource unavailable: $component", error)
        packageManager.defaultActivityIcon
    } catch (error: SecurityException) {
        Log.w("BareShellIcons", "Search app icon access denied: $component", error)
        packageManager.defaultActivityIcon
    }.mutate()
    val size = dp(28)
    val inset = dp(2)
    return Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also { bitmap ->
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val radius = dp(4).toFloat()
        canvas.drawRoundRect(0f, 0f, size.toFloat(), size.toFloat(), radius, radius, paint)
        val layer = canvas.saveLayer(inset.toFloat(), inset.toFloat(), (size - inset).toFloat(),
            (size - inset).toFloat(), Paint().apply {
                colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
            })
        val width = source.intrinsicWidth.takeIf { it > 0 } ?: 1
        val height = source.intrinsicHeight.takeIf { it > 0 } ?: 1
        val scale = (size - 2 * inset).toFloat() / maxOf(width, height)
        val iconWidth = (width * scale).toInt()
        val iconHeight = (height * scale).toInt()
        val left = (size - iconWidth) / 2
        val top = (size - iconHeight) / 2
        source.setBounds(left, top, left + iconWidth, top + iconHeight)
        source.draw(canvas)
        canvas.restoreToCount(layer)
        paint.apply {
            color = Color.BLACK
            style = Paint.Style.STROKE
            strokeWidth = dp(1).toFloat()
        }
        val edge = paint.strokeWidth / 2
        canvas.drawRoundRect(edge, edge, size - edge, size - edge, radius, radius, paint)
    }
}
