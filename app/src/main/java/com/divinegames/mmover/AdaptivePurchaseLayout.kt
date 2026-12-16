package com.divinegames.mmover

import android.content.Context
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.roundToInt

/** Fits the purchase presentation to the actual inset-safe window, without a scroll container. */
class AdaptivePurchaseLayout @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : LinearLayout(context, attrs) {
    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.makeMeasureSpec(minOf(MeasureSpec.getSize(widthMeasureSpec), dp(560)), MeasureSpec.EXACTLY)
        val height = MeasureSpec.getSize(heightMeasureSpec)
        val unbounded = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        // Keep scaled text and 48dp action targets. Remove decoration before compressing content.
        for (compact in 0..3) {
            applyDensity(compact)
            super.onMeasure(width, unbounded)
            if (measuredHeight <= height || MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) break
        }
        super.onMeasure(width, heightMeasureSpec)
    }

    private fun applyDensity(compact: Int) {
        fun visible(id: Int, show: Boolean) {
            findViewById<View>(id).visibility = if (show) VISIBLE else GONE
        }
        visible(R.id.purchaseBadge, compact < 2)
        visible(R.id.purchaseCompactTitle, compact >= 2)
        visible(R.id.purchaseHero, compact < 2)
        visible(R.id.purchaseIllustration, compact == 0)
        visible(R.id.purchaseSubtitle, compact == 0)
        // On the smallest windows a payment status takes the place of the feature list.
        visible(R.id.purchaseBenefits, compact < 2 || findViewById<View>(R.id.purchaseStatus).visibility != VISIBLE)
        val tight = compact == 3
        val gap = when { compact == 0 -> 12; tight -> 2; else -> 4 }
        val vertical = if (tight) 4 else 8
        setPadding(dp(if (compact == 0) 24 else 16), dp(vertical), dp(if (compact == 0) 24 else 16), dp(vertical))
        findViewById<View>(R.id.purchaseHero).setPadding(dp(12), dp(gap), dp(12), dp(gap))
        val pricePadding = when { compact == 0 -> 12; tight -> 4; else -> 6 }
        findViewById<View>(R.id.purchasePriceCard).setPadding(dp(16), dp(pricePadding), dp(16), dp(pricePadding))
        val benefitPadding = if (tight) 0 else 4
        findViewById<View>(R.id.purchaseBenefits).setPadding(0, dp(benefitPadding), 0, dp(benefitPadding))
        val glowPadding = if (tight) 4 else 6
        findViewById<View>(R.id.purchaseBuyGlow).setPadding(dp(glowPadding), dp(glowPadding), dp(glowPadding), dp(glowPadding))
        findViewById<TextView>(R.id.purchaseBuy).apply {
            minHeight = dp(if (tight) 48 else 56)
            setPadding(dp(12), dp(if (tight) 8 else 12), dp(12), dp(if (tight) 8 else 12))
        }
        for (id in intArrayOf(R.id.purchaseBenefitAds, R.id.purchaseBenefitStealth, R.id.purchaseBenefitTimer)) {
            findViewById<TextView>(id).apply {
                minHeight = dp(when { compact == 0 -> 44; tight -> 24; else -> 28 })
                val padding = when { compact == 0 -> 8; tight -> 0; else -> 3 }
                setPadding(dp(4), dp(padding), dp(4), dp(padding))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact >= 2) 14f else 16f)
            }
        }
        for (id in intArrayOf(R.id.purchasePriceCard, R.id.purchaseStatus, R.id.purchaseBuyGlow)) {
            (findViewById<View>(id).layoutParams as LayoutParams).topMargin = dp(gap)
        }
    }
}
