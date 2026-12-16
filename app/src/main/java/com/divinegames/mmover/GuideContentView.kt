package com.divinegames.mmover

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.AttributeSet
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat

/** The same content and placement diagram serve onboarding and the repeatable guide. */
class GuideContentView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {
    private var illustration: ImageView? = null
    private var viewportHeight = 0
    private var profileDirty = true
    private var profileWidthSpec = 0
    private var profileFontScale = 0f
    private val spacing = mutableListOf<Spacing>()
    private val cards = mutableListOf<LinearLayout>()
    private val labels = mutableListOf<GuideLabel>()

    private data class Spacing(val view: View, val regular: Int, val compact: Int)
    private data class GuideLabel(val view: TextView, val style: TextStyle)
    private enum class TextStyle(val regularSp: Float) {
        HEADLINE(26f), CARD_HEADING(17f), BODY(16f)
    }

    init {
        orientation = VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(16))
    }

    fun showPage(page: Int) {
        clearContent()
        when (page) {
            0 -> {
                addIllustration(R.drawable.guide_mouse_placement, R.string.guide_placement_image_description)
                addText(R.string.guide_placement_title, headline = true, top = 18, compactTop = 10)
                addText(R.string.guide_placement, top = 10, compactTop = 6)
                addConnectionRow()
                addText(R.string.guide_work_apps, top = 12, compactTop = 8)
            }
            1 -> {
                addIllustration(R.drawable.onboarding_glass, R.string.guide_sensor_image_description)
                addText(R.string.guide_compatibility_title, headline = true, top = 18, compactTop = 10)
                addText(R.string.guide_principle, top = 10, compactTop = 6)
                addCard(GuideIcon.CHECK, R.string.guide_compatibility_heading,
                    R.string.guide_compatibility, top = 18, compactTop = 10)
            }
            else -> {
                addText(R.string.guide_controls_title, headline = true)
                addText(R.string.guide_controls_intro, top = 10, compactTop = 6)
                addCard(GuideIcon.PLAY, R.string.guide_start_heading,
                    R.string.guide_start_stop, top = 20, compactTop = 10)
                addCard(GuideIcon.MOON, R.string.guide_pause_heading,
                    R.string.guide_phases, top = 12, compactTop = 8)
                addCard(GuideIcon.STOP, R.string.guide_stop_heading,
                    R.string.guide_keep_open, top = 12, compactTop = 8)
            }
        }
        requestLayout()
    }

    fun showTroubleshooting() {
        clearContent()
        addText(R.string.guide_troubleshooting_title, headline = true, centered = false)
        addText(R.string.guide_troubleshooting, top = 12, compactTop = 8, centered = false)
    }

    private fun clearContent() {
        removeAllViews()
        illustration = null
        spacing.clear()
        cards.clear()
        labels.clear()
        profileDirty = true
    }

    /** Only onboarding has a fixed viewport; repeat instructions keep their natural section height. */
    fun fitToViewport(height: Int) {
        if (height == viewportHeight) return
        viewportHeight = height
        profileDirty = true
        requestLayout()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        gravity = if (viewportHeight > 0) Gravity.CENTER_VERTICAL else Gravity.TOP
        if (profileDirty || profileWidthSpec != widthMeasureSpec ||
            profileFontScale != resources.configuration.fontScale) {
            profileDirty = false
            profileWidthSpec = widthMeasureSpec
            profileFontScale = resources.configuration.fontScale
            applySpacing(compact = false)
            applyTypography()
            val image = illustration
            var preferredImageHeight = 0
            if (image != null) {
                val availableWidth = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight)
                    .coerceAtLeast(dp(200))
                val drawable = image.drawable
                val aspect = if (drawable.intrinsicWidth > 0) {
                    drawable.intrinsicHeight.toFloat() / drawable.intrinsicWidth
                } else 0.75f
                preferredImageHeight = (availableWidth * aspect).toInt().coerceAtMost(dp(260))
                image.layoutParams.height = preferredImageHeight
            }
            val naturalHeight = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            super.onMeasure(widthMeasureSpec, naturalHeight)
            // Keep accessible text at its chosen size. With enlarged fonts the page scrolls;
            // ordinary text first trades decorative spacing, then a bounded amount of artwork.
            if (viewportHeight > 0 && measuredHeight > viewportHeight &&
                resources.configuration.fontScale <= 1.2f) {
                applySpacing(compact = true)
                super.onMeasure(widthMeasureSpec, naturalHeight)
                if (image != null && measuredHeight > viewportHeight) {
                    val minimumImageHeight = minOf(preferredImageHeight, dp(132))
                    image.layoutParams.height = (preferredImageHeight - (measuredHeight - viewportHeight))
                        .coerceAtLeast(minimumImageHeight)
                    super.onMeasure(widthMeasureSpec, naturalHeight)
                }
                // Long translated headings can still exceed a small viewport after artwork reaches
                // its minimum. Reduce type only as far as necessary, without overriding large fonts.
                if (measuredHeight > viewportHeight) {
                    applyTypography(headlineSize = 24f)
                    super.onMeasure(widthMeasureSpec, naturalHeight)
                }
                if (measuredHeight > viewportHeight) {
                    applyTypography(headlineSize = 22f)
                    super.onMeasure(widthMeasureSpec, naturalHeight)
                }
                if (measuredHeight > viewportHeight) {
                    applyTypography(headlineSize = 22f, compactText = true)
                    super.onMeasure(widthMeasureSpec, naturalHeight)
                }
                if (measuredHeight > viewportHeight) {
                    // Preserve readable type and artwork before trading the last decorative gaps.
                    applySpacing(compact = true, dense = true)
                    super.onMeasure(widthMeasureSpec, naturalHeight)
                }
                // Give any space saved by changed line breaks back to the illustration.
                if (image != null && measuredHeight < viewportHeight) {
                    image.layoutParams.height = (image.layoutParams.height + viewportHeight - measuredHeight)
                        .coerceAtMost(preferredImageHeight)
                }
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun applyTypography(headlineSize: Float = 26f, compactText: Boolean = false) {
        labels.forEach { label ->
            label.view.textSize = when (label.style) {
                TextStyle.HEADLINE -> headlineSize
                TextStyle.CARD_HEADING -> if (compactText) 16f else 17f
                TextStyle.BODY -> if (compactText) 15f else 16f
            }
        }
    }

    private fun applySpacing(compact: Boolean, dense: Boolean = false) {
        val vertical = dp(if (dense) 4 else if (compact) 8 else 16)
        setPadding(dp(20), vertical, dp(20), vertical)
        spacing.forEach {
            val margin = if (dense) (it.compact - 4).coerceAtLeast(0) else if (compact) it.compact else it.regular
            (it.view.layoutParams as LayoutParams).topMargin = dp(margin)
        }
        cards.forEach {
            val padding = dp(if (dense) 8 else if (compact) 10 else 16)
            it.setPadding(padding, padding, padding, padding)
        }
    }

    private fun addIllustration(drawable: Int, description: Int) {
        // AppCompat preserves vector gradients on API 21-23 as well as newer Android.
        illustration = AppCompatImageView(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, dp(240))
            setImageResource(drawable)
            scaleType = ImageView.ScaleType.FIT_CENTER
            contentDescription = context.getString(description)
        }.also(::addView)
    }

    private fun addText(resource: Int, headline: Boolean = false, top: Int = 0,
        compactTop: Int = top, centered: Boolean = false) {
        addSection(text(resource, if (headline) TextStyle.HEADLINE else TextStyle.BODY, bold = headline,
            secondary = !headline).apply {
            gravity = if (centered) Gravity.CENTER else Gravity.START
            if (headline) ViewCompat.setAccessibilityHeading(this, true)
        }, top, compactTop)
    }

    private fun addConnectionRow() {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(icon(GuideIcon.COMPUTER), LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(10) })
            addView(text(R.string.guide_mouse_connected, TextStyle.BODY, bold = true),
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        addSection(row, 18, 10)
    }

    private fun addCard(kind: GuideIcon, heading: Int, body: Int, top: Int, compactTop: Int) {
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(color(R.color.settings_card))
                setStroke(dp(1), color(R.color.settings_border))
            }
        }
        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(icon(kind), LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(10) })
            addView(text(heading, TextStyle.CARD_HEADING, bold = true).apply {
                ViewCompat.setAccessibilityHeading(this, true)
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        card.addView(header, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        // The body uses the full card width, keeping small-screen translations out of a narrow column.
        card.addView(text(body, TextStyle.BODY, secondary = true),
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(5) })
        cards.add(card)
        addSection(card, top, compactTop)
    }

    private fun text(resource: Int, style: TextStyle, bold: Boolean = false, secondary: Boolean = false) =
        TextView(context).apply {
            setText(resource)
            textSize = style.regularSp
            setTextColor(color(if (secondary) R.color.glass_secondary_text else R.color.glass_text))
            if (bold) setTypeface(typeface, Typeface.BOLD)
            includeFontPadding = false
            setLineSpacing(dp(2).toFloat(), 1f)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }.also { labels.add(GuideLabel(it, style)) }

    private fun icon(kind: GuideIcon) = ImageView(context).apply {
        setImageDrawable(GuideIconDrawable(kind, color(R.color.settings_accent)))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    private fun addSection(view: View, top: Int, compactTop: Int) {
        addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(top)
        })
        spacing.add(Spacing(view, top, compactTop))
    }

    private fun color(resource: Int) = ContextCompat.getColor(context, resource)
    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()
}

private enum class GuideIcon { CHECK, COMPUTER, PLAY, MOON, STOP }

/** Small, theme-colored guide glyphs, drawn locally without raster assets. */
private class GuideIconDrawable(private val kind: GuideIcon, color: Int) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        strokeWidth = 1.9f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val glyph = Path().apply {
        when (kind) {
            GuideIcon.CHECK -> { moveTo(7f, 12f); lineTo(10.4f, 15.4f); lineTo(17f, 8.7f) }
            GuideIcon.COMPUTER -> {
                moveTo(12f, 17f); lineTo(12f, 21f); moveTo(7f, 21f); lineTo(17f, 21f)
            }
            GuideIcon.PLAY -> { moveTo(9.5f, 7.5f); lineTo(16.5f, 12f); lineTo(9.5f, 16.5f); close() }
            GuideIcon.MOON -> {
                moveTo(14f, 3.2f)
                cubicTo(7f, 1.5f, 1.5f, 9f, 4.5f, 15.3f)
                cubicTo(7.5f, 22f, 17.5f, 22f, 21f, 14.7f)
                cubicTo(13.5f, 17.2f, 8.3f, 10f, 14f, 3.2f)
                close()
            }
            GuideIcon.STOP -> addRoundRect(5f, 5f, 19f, 19f, 2f, 2f, Path.Direction.CW)
        }
    }

    override fun draw(canvas: Canvas) {
        val checkpoint = canvas.save()
        canvas.translate(bounds.left.toFloat(), bounds.top.toFloat())
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f)
        paint.style = Paint.Style.STROKE
        if (kind == GuideIcon.CHECK || kind == GuideIcon.PLAY) canvas.drawCircle(12f, 12f, 10f, paint)
        if (kind == GuideIcon.COMPUTER) canvas.drawRoundRect(2f, 3f, 22f, 17f, 2f, 2f, paint)
        if (kind == GuideIcon.PLAY || kind == GuideIcon.MOON || kind == GuideIcon.STOP) paint.style = Paint.Style.FILL
        canvas.drawPath(glyph, paint)
        canvas.restoreToCount(checkpoint)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}
