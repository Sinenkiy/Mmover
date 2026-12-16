package com.divinegames.mmover

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.view.LayoutInflater
import android.widget.FrameLayout
import androidx.appcompat.view.ContextThemeWrapper
import androidx.appcompat.widget.SwitchCompat
import androidx.preference.PreferenceGroupAdapter
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.divinegames.mmover.databinding.ActivityMainBinding
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StealthSwitchResourcesTest {
    @Test fun settingsSwitchInflatesThroughPreferenceAdapterWithoutDensitySpecificBitmaps() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
                for (density in listOf(160, 240, 320, 560, 640)) {
                    val base = instrumentation.targetContext
                    val config = Configuration(base.resources.configuration).apply {
                        densityDpi = density
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                    }
                    val context = ContextThemeWrapper(base.createConfigurationContext(config), R.style.Theme_MMover_Settings)
                    // PreferenceFragmentCompat applies this overlay before inflating preferences.
                    val preferenceTheme = android.util.TypedValue()
                    context.theme.resolveAttribute(androidx.preference.R.attr.preferenceTheme, preferenceTheme, true)
                    context.theme.applyStyle(preferenceTheme.resourceId.takeIf { it != 0 }
                        ?: androidx.preference.R.style.PreferenceThemeOverlay, true)
                    val manager = PreferenceManager(context).apply {
                        sharedPreferencesName = "switch-resource-test"
                    }
                    try {
                        val screen = manager.inflateFromResource(context, R.xml.preferences, null)
                        val preference = requireNotNull(screen.findPreference<SwitchPreferenceCompat>("vibration_enabled"))
                        preference.isPersistent = false
                        val adapter = PreferenceGroupAdapter(screen)
                        val position = adapter.getPreferenceAdapterPosition(preference)
                        val holder = adapter.onCreateViewHolder(FrameLayout(context), adapter.getItemViewType(position))
                        adapter.onBindViewHolder(holder, position)
                        val toggle = holder.findViewById(androidx.preference.R.id.switchWidget) as SwitchCompat
                        assertXmlGeometry(toggle.thumbDrawable)
                        assertXmlGeometry(toggle.trackDrawable)
                        toggle.isEnabled = true
                        toggle.isChecked = false
                        val offTrack = centerColor(toggle.trackDrawable)
                        val enabledThumb = centerColor(toggle.thumbDrawable)
                        holder.itemView.performClick()
                        adapter.onBindViewHolder(holder, position)
                        assertTrue("The preference row must toggle vibration", preference.isChecked && toggle.isChecked)
                        assertNotEquals("Checked state remains visible", offTrack, centerColor(toggle.trackDrawable))
                        toggle.isEnabled = false
                        assertNotEquals("Disabled state remains visible", enabledThumb, centerColor(toggle.thumbDrawable))
                    } finally {
                        manager.sharedPreferences?.edit()?.clear()?.commit()
                    }
                }
            }
        }
    }

    @Test fun mainSwitchInflatesAndDrawsWithoutDensitySpecificBitmaps() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for (night in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
                for (density in listOf(160, 240, 320, 560, 640)) {
                    val base = instrumentation.targetContext
                    val config = Configuration(base.resources.configuration).apply {
                        densityDpi = density
                        uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
                    }
                    val context = ContextThemeWrapper(base.createConfigurationContext(config), R.style.Theme_MMover)
                    // Exercise the real layout and constructor, not a drawable set after inflation.
                    val toggle = ActivityMainBinding.inflate(LayoutInflater.from(context)).modeSwitch
                    assertXmlGeometry(toggle.thumbDrawable)
                    assertXmlGeometry(toggle.trackDrawable)
                    toggle.isEnabled = true
                    toggle.isChecked = false
                    val offTrack = centerColor(toggle.trackDrawable)
                    val enabledThumb = centerColor(toggle.thumbDrawable)
                    toggle.isChecked = true
                    assertNotEquals("Checked state remains visible", offTrack, centerColor(toggle.trackDrawable))
                    toggle.isEnabled = false
                    assertNotEquals("Disabled state remains visible", enabledThumb, centerColor(toggle.thumbDrawable))
                }
            }
        }
    }

    private fun assertXmlGeometry(drawable: Drawable) {
        when (drawable) {
            is GradientDrawable -> Unit
            is InsetDrawable -> assertXmlGeometry(requireNotNull(drawable.drawable))
            else -> throw AssertionError("Switch must not depend on density PNGs: ${drawable.javaClass.name}")
        }
    }

    private fun centerColor(drawable: Drawable): Int {
        assertTrue(drawable.intrinsicWidth > 0 && drawable.intrinsicHeight > 0)
        val bitmap = Bitmap.createBitmap(drawable.intrinsicWidth, drawable.intrinsicHeight, Bitmap.Config.ARGB_8888)
        return try {
            drawable.setBounds(0, 0, bitmap.width, bitmap.height)
            drawable.draw(Canvas(bitmap))
            bitmap.getPixel(bitmap.width / 2, bitmap.height / 2).also {
                assertTrue("Switch must draw visible pixels", Color.alpha(it) > 0)
            }
        } finally {
            bitmap.recycle()
        }
    }
}
