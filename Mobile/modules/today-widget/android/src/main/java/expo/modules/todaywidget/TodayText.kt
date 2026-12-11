package expo.modules.todaywidget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Widgets cannot load app fonts, so text is drawn here as white masks and the layout's
 * android:tint colours them using the launcher's light or dark resources.
 */
object TodayText {
  enum class Font(val file: String) {
    SERIF("Newsreader-Medium"),
    SANS("IBMPlexSans-Regular"),
    SANS_MEDIUM("IBMPlexSans-Medium"),
    MONO("IBMPlexMono-Medium"),
  }

  private val cache = HashMap<Font, Typeface>()

  @Synchronized
  private fun typeface(context: Context, font: Font): Typeface =
    cache.getOrPut(font) { Typeface.createFromAsset(context.assets, "fonts/${font.file}.ttf") }

  /** Follows the phone's font size, capped so rows still fit the widget. */
  private fun sp(context: Context, value: Float): Float {
    val metrics = context.resources.displayMetrics
    return value * metrics.density * min(context.resources.configuration.fontScale, 1.15f)
  }

  private fun layout(
    context: Context, text: String, font: Font, size: Float, lineHeight: Float, maxWidth: Int, maxLines: Int,
  ): StaticLayout {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
      typeface = typeface(context, font)
      textSize = sp(context, size)
      color = Color.WHITE
    }
    val width = max(1, min(maxWidth, ceil(Layout.getDesiredWidth(text, paint)).toInt()))
    val natural = paint.fontMetrics.run { descent - ascent }
    return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
      .setLineSpacing(sp(context, lineHeight) - natural, 1f)
      .setIncludePad(false)
      .setMaxLines(maxLines)
      .setEllipsize(TextUtils.TruncateAt.END)
      .setEllipsizedWidth(width)
      .build()
  }

  private fun bitmap(context: Context, width: Int, height: Int): Bitmap =
    Bitmap.createBitmap(max(1, width), max(1, height), Bitmap.Config.ARGB_8888).apply {
      density = context.resources.displayMetrics.densityDpi
    }

  fun render(
    context: Context, text: String, font: Font, size: Float, lineHeight: Float, maxWidth: Int, maxLines: Int = 1,
  ): Bitmap {
    val layout = layout(context, text, font, size, lineHeight, maxWidth, maxLines)
    val result = bitmap(context, layout.width, layout.height)
    layout.draw(Canvas(result))
    return result
  }

  /** The highlighter swipe: one band behind each wrapped line, 6dp wider than its text. */
  fun highlighted(
    context: Context, text: String, size: Float, lineHeight: Float, maxWidth: Int, maxLines: Int,
  ): Pair<Bitmap, Bitmap> {
    val padding = 6 * context.resources.displayMetrics.density
    val layout = layout(context, text, Font.SERIF, size, lineHeight, maxWidth - (padding * 2).toInt(), maxLines)
    val width = layout.width + (padding * 2).toInt()
    val words = bitmap(context, width, layout.height)
    Canvas(words).apply { translate(padding, 0f) }.also { layout.draw(it) }

    val bands = bitmap(context, width, layout.height)
    val canvas = Canvas(bands)
    val fill = Paint().apply { color = Color.WHITE }
    val metrics = layout.paint.fontMetrics
    for (line in 0 until layout.lineCount) {
      val baseline = layout.getLineBaseline(line).toFloat()
      val right = min(layout.getLineMax(line), layout.width.toFloat()) + padding * 2
      canvas.drawRect(0f, baseline + metrics.ascent * 0.92f, right, baseline + metrics.descent, fill)
    }
    return bands to words
  }
}
