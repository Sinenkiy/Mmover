package com.divinegames.mmover

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.widget.LinearLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.Espresso.pressBack
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.action.ViewActions.swipeLeft
import androidx.test.espresso.action.ViewActions.swipeRight
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.preference.PreferenceManager
import com.google.android.material.button.MaterialButton
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.Locale

@RunWith(AndroidJUnit4::class)
class HelpScreensTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext

    @Before fun theme() = applyPortingTestTheme()

    @Test fun repeatGuideAccessibilityExposesAndPerformsScroll() {
        ActivityScenario.launch<InfoActivity>(InfoActivity.howToUseIntent(context)).use { scenario ->
            awaitLayout(scenario, R.id.infoScroll)
            scenario.onActivity {
                val scroll = it.findViewById<View>(R.id.infoScroll)
                // Exercises NestedScrollView's real AndroidX accessibility delegate, including
                // AccessibilityActionCompat initialization (the reported ACTION_SCROLL_IN_DIRECTION crash).
                val info = scroll.createAccessibilityNodeInfo()
                try {
                    assertTrue("The instruction must expose accessible scrolling", info.isScrollable)
                    assertTrue(info.actionList.any { action ->
                        action.id == android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    })
                    assertTrue(scroll.performAccessibilityAction(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null))
                } finally {
                    @Suppress("DEPRECATION")
                    info.recycle()
                }
            }
            val deadline = SystemClock.elapsedRealtime() + 5000
            var moved = false
            while (!moved && SystemClock.elapsedRealtime() < deadline) {
                scenario.onActivity { moved = it.findViewById<View>(R.id.infoScroll).scrollY > 0 }
                if (!moved) SystemClock.sleep(50)
            }
            assertTrue("Accessibility scroll must actually move the instruction", moved)
        }
    }

    @Test fun horizontalSwipesChangePagesWithoutCompletingOnboarding() {
        val prefs = context.getSharedPreferences("MyPrefs", Context.MODE_PRIVATE)
        val completed = prefs.all["lastSeenVersionCode"]
        val intent = Intent(context, StartActivity::class.java).putExtra("forceOnboarding", true)
        ActivityScenario.launch<StartActivity>(intent).use { scenario ->
            awaitLayout(scenario, R.id.startButton)
            var rtl = false
            scenario.onActivity {
                rtl = it.findViewById<View>(R.id.onboardingScroll).layoutDirection == View.LAYOUT_DIRECTION_RTL
            }
            onView(withId(R.id.onboardingScroll)).perform(if (rtl) swipeRight() else swipeLeft())
            scenario.onActivity {
                assertEquals(it.getString(R.string.guide_progress, 2, 3),
                    it.findViewById<TextView>(R.id.pageCounter).text.toString())
            }
            onView(withId(R.id.onboardingScroll)).perform(if (rtl) swipeLeft() else swipeRight())
            scenario.onActivity {
                assertEquals(it.getString(R.string.guide_progress, 1, 3),
                    it.findViewById<TextView>(R.id.pageCounter).text.toString())
            }
            assertEquals(completed, prefs.all["lastSeenVersionCode"])
        }
    }

    @Test fun faqExpansionSurvivesRecreationAndCanBeCollapsed() {
        ActivityScenario.launch<InfoActivity>(faqIntent()).use { scenario ->
            awaitLayout(scenario, R.id.faqList)
            screenshot("faq-collapsed")
            scenario.onActivity {
                val list = it.findViewById<LinearLayout>(R.id.faqList)
                assertEquals(5, list.childCount)
                assertEquals(View.GONE, list.getChildAt(0).findViewById<View>(R.id.answerText).visibility)
                list.getChildAt(0).findViewById<View>(R.id.questionButton).performClick()
                list.getChildAt(2).findViewById<View>(R.id.questionButton).performClick()
            }
            scenario.recreate()
            awaitLayout(scenario, R.id.faqList)
            scenario.onActivity {
                val list = it.findViewById<LinearLayout>(R.id.faqList)
                assertEquals(View.VISIBLE, list.getChildAt(0).findViewById<View>(R.id.answerText).visibility)
                assertEquals(View.GONE, list.getChildAt(1).findViewById<View>(R.id.answerText).visibility)
                assertEquals(View.VISIBLE, list.getChildAt(2).findViewById<View>(R.id.answerText).visibility)
                list.getChildAt(2).findViewById<View>(R.id.questionButton).performClick()
                assertEquals(View.GONE, list.getChildAt(2).findViewById<View>(R.id.answerText).visibility)
            }
            instrumentation.waitForIdleSync()
            screenshot("faq-expanded")
        }
    }

    @Test fun onboardingHasCenteredNavigationWithoutFaqAndBackDoesNotCompleteIt() {
        val prefs = context.getSharedPreferences("MyPrefs", Context.MODE_PRIVATE)
        val previous = prefs.all["lastSeenVersionCode"]
        val intent = Intent(context, StartActivity::class.java).putExtra("forceOnboarding", true)
        ActivityScenario.launch<StartActivity>(intent).use { scenario ->
            awaitLayout(scenario, R.id.startButton)
            screenshot("start")
            scenario.onActivity {
                assertOnboardingNavigation(it.findViewById(R.id.onboarding_container), backVisible = false)
                val button = it.findViewById<View>(R.id.startButton)
                val scroll = it.findViewById<View>(R.id.onboardingScroll)
                val scrollRect = Rect().also { rect -> scroll.getGlobalVisibleRect(rect) }
                val buttonRect = Rect().also { rect -> button.getGlobalVisibleRect(rect) }
                assertTrue("Scrollable text must stay above the fixed button", scrollRect.bottom <= buttonRect.top)
                assertTrue("Start must fit the screen", button.bottom <= (button.parent as View).height)
            }
            onView(withId(R.id.startButton)).perform(click())
            onView(withId(R.id.previousButton)).check(matches(isCompletelyDisplayed()))
            scenario.onActivity {
                assertOnboardingNavigation(it.findViewById(R.id.onboarding_container), backVisible = true)
            }
            onView(withId(R.id.previousButton)).perform(click())
            scenario.onActivity {
                assertEquals(it.getString(R.string.guide_progress, 1, 3),
                    it.findViewById<TextView>(R.id.pageCounter).text.toString())
                assertOnboardingNavigation(it.findViewById(R.id.onboarding_container), backVisible = false)
            }
            repeat(2) { onView(withId(R.id.startButton)).perform(click()) }
            pressBack()
            onView(withId(R.id.startButton)).check(matches(isCompletelyDisplayed()))
            assertEquals(previous, prefs.all["lastSeenVersionCode"])
            scenario.recreate()
            onView(withId(R.id.startButton)).check(matches(isDisplayed()))
            scenario.onActivity {
                assertEquals(it.getString(R.string.guide_progress, 2, 3),
                    it.findViewById<TextView>(R.id.pageCounter).text.toString())
                assertOnboardingNavigation(it.findViewById(R.id.onboarding_container), backVisible = true)
            }
        }
        assertEquals(previous, prefs.all["lastSeenVersionCode"])
    }

    @Test fun repeatGuideContainsAllStepsAndFaqWithoutChangingCompletion() {
        val prefs = context.getSharedPreferences("MyPrefs", Context.MODE_PRIVATE)
        val completed = prefs.all["lastSeenVersionCode"]
        val unfinishedPage = prefs.all[StartActivity.PAGE_KEY]
        val unfinishedVersion = prefs.all[StartActivity.PAGE_VERSION_KEY]
        ActivityScenario.launch<InfoActivity>(InfoActivity.howToUseIntent(context)).use { scenario ->
            awaitLayout(scenario, R.id.repeatGuide)
            scenario.onActivity {
                val guide = it.findViewById<LinearLayout>(R.id.repeatGuide)
                assertEquals(5, guide.childCount)
                assertEquals(View.GONE, it.findViewById<View>(R.id.faqList).visibility)
                assertEquals(View.GONE, it.findViewById<View>(R.id.reviewSection).visibility)
            }
            onView(withId(R.id.faqButton)).perform(scrollTo())
            screenshot("repeat-guide-faq-button")
            onView(withId(R.id.faqButton)).perform(click())
            awaitFocusedFaq()
            onView(withId(R.id.faqList)).check(matches(isDisplayed()))
            pressBack()
            awaitLayout(scenario, R.id.repeatGuide)
            onView(withId(R.id.repeatGuide)).check(matches(isDisplayed()))
            scenario.recreate()
            assertEquals(completed, prefs.all["lastSeenVersionCode"])
            assertEquals(unfinishedPage, prefs.all[StartActivity.PAGE_KEY])
            assertEquals(unfinishedVersion, prefs.all[StartActivity.PAGE_VERSION_KEY])
        }
    }

    @Test fun genericInformationStillDisplaysRequestedText() {
        val intent = Intent(context, InfoActivity::class.java)
            .putExtra("EXTRA_TEXT_RES_ID", R.string.help_compatibility)
            .putExtra("EXTRA_TITLE_RES_ID", R.string.app_name)
        ActivityScenario.launch<InfoActivity>(intent).use { scenario ->
            scenario.onActivity {
                assertEquals(View.GONE, it.findViewById<View>(R.id.faqList).visibility)
                assertEquals(it.getString(R.string.help_compatibility),
                    it.findViewById<TextView>(R.id.infoTextView).text.toString())
            }
        }
    }

    @Test fun everyLanguageHasMatchingNonEmptyQuestionsAndAnswers() {
        for (language in listOf("en", "ru", "de", "fr")) {
            val configuration = Configuration(context.resources.configuration)
            configuration.setLocale(Locale.forLanguageTag(language))
            val resources = context.createConfigurationContext(configuration).resources
            val questions = resources.getStringArray(R.array.faq_questions)
            val answers = resources.getStringArray(R.array.faq_answers)
            assertEquals(language, 5, questions.size)
            assertEquals(language, questions.size, answers.size)
            assertTrue(language, questions.all { it.isNotBlank() } && answers.all { it.isNotBlank() })
        }
    }

    @Test fun translatedScreensFitAndRemainScrollable() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val key = "Locale.Helper.Selected.Language"
        val previous = prefs.getString(key, null)
        val previousLocale = Locale.getDefault()
        try {
            for (language in listOf("en", "ru", "de", "fr")) {
                LocaleHelper.setNewLocale(context, language)
                val intent = Intent(context, StartActivity::class.java).putExtra("forceOnboarding", true)
                ActivityScenario.launch<StartActivity>(intent).use { scenario ->
                    awaitLayout(scenario, R.id.startButton)
                    repeat(3) { page ->
                        onView(withId(R.id.startButton)).check(matches(isCompletelyDisplayed()))
                        if (page > 0) onView(withId(R.id.previousButton)).check(matches(isCompletelyDisplayed()))
                        screenshot("start-$language-$page")
                        scenario.onActivity {
                            val scroll = it.findViewById<View>(R.id.onboardingScroll)
                            assertTrue("$language page $page has a usable content viewport", scroll.height > 0)
                            assertActionLabelFits(it.findViewById(R.id.startButton),
                                allowWrap = it.resources.configuration.fontScale > 1.2f)
                            assertOnboardingNavigation(it.findViewById(R.id.onboarding_container), backVisible = page > 0)
                            val content = it.findViewById<LinearLayout>(R.id.guideContent)
                            if (page == 0) {
                                assertTrue("$language placement page includes the work-app explanation",
                                    descendants(content).filterIsInstance<TextView>().any { text ->
                                        text.text.toString() == it.getString(R.string.guide_work_apps)
                                    })
                            }
                            if (it.resources.configuration.fontScale <= 1.05f) {
                                assertTrue("$language page $page fits without scrolling at normal font size",
                                    content.height <= scroll.height)
                                val first = content.getChildAt(0)
                                val last = content.getChildAt(content.childCount - 1)
                                val topSpace = first.top
                                val bottomSpace = content.height - last.bottom
                                assertTrue("$language page $page content must be vertically balanced: $topSpace/$bottomSpace",
                                    kotlin.math.abs(topSpace - bottomSpace) <= 4 * it.resources.displayMetrics.density)
                                if (first is ImageView) {
                                    assertTrue("Illustration must not collapse into a thumbnail",
                                        first.height >= 132 * it.resources.displayMetrics.density - 1)
                                }
                            }
                            for (text in descendants(content).filterIsInstance<TextView>()) {
                                repeat(text.lineCount) { line -> assertEquals(0, text.layout.getEllipsisCount(line)) }
                            }
                            if (content.height > scroll.height) {
                                val footer = it.findViewById<View>(R.id.onboardingFooter)
                                val footerBefore = IntArray(2).also(footer::getLocationOnScreen)
                                scroll.scrollTo(0, content.height)
                                assertTrue("Enlarged text must actually scroll", scroll.scrollY > 0)
                                val last = content.getChildAt(content.childCount - 1)
                                val lastPosition = IntArray(2).also(last::getLocationOnScreen)
                                val viewport = IntArray(2).also(scroll::getLocationOnScreen)
                                assertTrue("Last content line must be reachable above the footer",
                                    lastPosition[1] + last.height <= viewport[1] + scroll.height)
                                assertArrayEquals("Navigation must stay fixed while reading",
                                    footerBefore, IntArray(2).also(footer::getLocationOnScreen))
                                scroll.scrollTo(0, 0)
                            }
                        }
                        if (page < 2) onView(withId(R.id.startButton)).perform(click())
                    }
                }
                ActivityScenario.launch<InfoActivity>(faqIntent()).use { scenario ->
                    awaitLayout(scenario, R.id.faqList)
                    scenario.onActivity {
                        val list = it.findViewById<LinearLayout>(R.id.faqList)
                        assertTrue(list.width <= (560 * it.resources.displayMetrics.density).toInt())
                        repeat(list.childCount) { index ->
                            val text = list.getChildAt(index).findViewById<TextView>(R.id.questionText)
                            assertTrue(text.width > 0)
                            repeat(text.lineCount) { line -> assertEquals(0, text.layout.getEllipsisCount(line)) }
                        }
                    }
                    onView(withId(R.id.rateAppButton)).perform(scrollTo()).check(matches(isDisplayed()))
                    scenario.onActivity {
                        val button = it.findViewById<TextView>(R.id.rateAppButton)
                        assertEquals(it.getString(R.string.manual_review_button), button.text.toString())
                        assertTrue(it.findViewById<View>(R.id.reviewSection).isShown)
                        repeat(button.lineCount) { line -> assertEquals(0, button.layout.getEllipsisCount(line)) }
                    }
                    screenshot("faq-$language")
                }
            }
        } finally {
            prefs.edit().apply { if (previous == null) remove(key) else putString(key, previous) }.commit()
            Locale.setDefault(previousLocale)
        }
    }

    @Test fun scaledCenteredNavigationFitsAt320And360DpWithoutBreakingWords() {
        val intent = Intent(context, StartActivity::class.java).putExtra("forceOnboarding", true)
        ActivityScenario.launch<StartActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                for (language in listOf("en", "ru", "de", "fr")) {
                    val configuration = Configuration(activity.resources.configuration).apply {
                        fontScale = 2f
                        setLocale(Locale.forLanguageTag(language))
                    }
                    // An Activity inflater retains AppCompat's factory and can create widgets
                    // with the host locale. Start from the Application inflater for this
                    // isolated size/locale fixture, including XML content descriptions.
                    val application = activity.applicationContext
                    val themed = ContextThemeWrapper(application.createConfigurationContext(configuration), R.style.Theme_MMover)
                    val inflater = LayoutInflater.from(application).cloneInContext(themed)
                    for (widthDp in listOf(320, 360)) {
                        val root = inflater.inflate(R.layout.activity_onboarding, null) as ViewGroup
                        root.layoutDirection = configuration.layoutDirection
                        val back = root.findViewById<MaterialButton>(R.id.previousButton)
                        val next = root.findViewById<TextView>(R.id.startButton)
                        back.visibility = View.VISIBLE
                        back.isEnabled = true
                        next.setText(R.string.guide_finish)
                        root.findViewById<TextView>(R.id.pageCounter).text = themed.getString(R.string.guide_progress, 3, 3)
                        val density = themed.resources.displayMetrics.density
                        val width = (widthDp * density).toInt()
                        val height = (800 * density).toInt()
                        root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                        root.layout(0, 0, width, height)
                        assertActionLabelFits(next, allowWrap = next.resources.configuration.fontScale > 1.2f)
                        assertOnboardingNavigation(root, backVisible = true)
                    }
                }
            }
        }
    }

    private fun assertOnboardingNavigation(root: ViewGroup, backVisible: Boolean) {
        assertNull("Onboarding has no FAQ action; it remains in the repeatable guide", root.findViewById<View>(R.id.faqButton))
        val footer = root.findViewById<ViewGroup>(R.id.onboardingFooter)
        val actions = root.findViewById<ViewGroup>(R.id.onboardingActions)
        val next = root.findViewById<TextView>(R.id.startButton)
        val counter = root.findViewById<TextView>(R.id.pageCounter)
        val back = root.findViewById<MaterialButton>(R.id.previousButton)
        val density = root.resources.displayMetrics.density
        fun bounds(view: View) = Rect(0, 0, view.width, view.height).also {
            root.offsetDescendantRectToMyCoords(view, it)
        }
        val footerBounds = bounds(footer)
        val nextBounds = bounds(next)
        val counterBounds = bounds(counter)
        val backBounds = bounds(back)
        assertTrue("Footer stays within its 560dp maximum", footer.width <= 560 * density + 1)
        assertEquals("Main action spans the footer's inner width",
            footer.width - footer.paddingLeft - footer.paddingRight, next.width)
        assertEquals("Main action is centered in the footer", footerBounds.exactCenterX(), nextBounds.exactCenterX(), 1f)
        assertEquals("Main action is centered on the screen",
            (root.paddingLeft + root.width - root.paddingRight) / 2f, nextBounds.exactCenterX(), 1f)
        assertEquals("Page counter is centered above the main action", nextBounds.exactCenterX(), counterBounds.exactCenterX(), 1f)
        assertTrue("Counter stays above the main action", counterBounds.bottom <= nextBounds.top)
        assertTrue("Back/counter row is separate from the main action", bounds(actions).bottom <= nextBounds.top)
        assertTrue("Main action fits the screen", nextBounds.left >= 0 && nextBounds.right <= root.width &&
            nextBounds.top >= 0 && nextBounds.bottom <= root.height)
        assertTrue("Main action retains its large touch target", next.height >= 56 * density - 1)
        assertTrue("Back is icon-only", back.text.isNullOrEmpty())
        assertNotNull("Back icon is present", back.icon)
        assertEquals(root.context.getString(R.string.back_button), back.contentDescription.toString())
        assertTrue("Back retains a 48dp touch target", back.width >= 48 * density - 1 && back.height >= 48 * density - 1)
        assertEquals(if (backVisible) View.VISIBLE else View.INVISIBLE, back.visibility)
        assertEquals(backVisible, back.isEnabled)
        assertActionLabelFits(counter)
        if (backVisible) {
            assertTrue("Back does not overlap the centered counter",
                if (actions.layoutDirection == View.LAYOUT_DIRECTION_RTL) backBounds.left >= counterBounds.right
                else backBounds.right <= counterBounds.left)
            assertTrue("Back stays within the screen", backBounds.left >= 0 && backBounds.right <= root.width &&
                backBounds.top >= 0 && backBounds.bottom <= root.height)
        }
    }

    private fun assertActionLabelFits(view: TextView, allowWrap: Boolean = false) {
        // Large accessibility fonts can make a localized CTA two lines. Preserve the chosen
        // text size and whole words; normal text and the page counter remain single-line.
        if (allowWrap) {
            assertTrue("${view.text}: enlarged action must fit in at most two lines", view.lineCount in 1..2)
        } else {
            assertEquals("${view.text}: action must remain one line", 1, view.lineCount)
        }
        val layout = view.layout
        val textWidth = view.width - view.compoundPaddingLeft - view.compoundPaddingRight
        repeat(view.lineCount) { line ->
            assertEquals("${view.text}: line $line must not be ellipsized", 0, layout.getEllipsisCount(line))
            assertTrue("${view.text}: line $line must fit its available width",
                layout.getLineWidth(line) <= textWidth + 1f)
            if (line < view.lineCount - 1) {
                val end = layout.getLineEnd(line)
                val text = layout.text
                assertTrue("${view.text}: wrapping must not split a word",
                    text.getOrNull(end - 1)?.isWhitespace() == true || text.getOrNull(end)?.isWhitespace() == true)
            }
        }
    }

    private fun descendants(root: View): List<View> = buildList {
        add(root)
        if (root is ViewGroup) {
            repeat(root.childCount) { addAll(descendants(root.getChildAt(it))) }
        }
    }

    private fun faqIntent() = Intent(context, InfoActivity::class.java)
        .putExtra("EXTRA_TITLE_RES_ID", R.string.menu_faq)
        .putExtra("EXTRA_TEXT_RES_ID", R.string.faq_text)

    private fun awaitFocusedFaq() {
        val monitor = ActivityLifecycleMonitorRegistry.getInstance()
        val deadline = SystemClock.elapsedRealtime() + 5000
        while (SystemClock.elapsedRealtime() < deadline) {
            var ready = false
            instrumentation.runOnMainSync {
                ready = monitor.getActivitiesInStage(Stage.RESUMED).filterIsInstance<InfoActivity>().any {
                    !it.intent.getBooleanExtra(InfoActivity.EXTRA_HOW_TO_USE, false) &&
                        it.intent.getIntExtra("EXTRA_TEXT_RES_ID", 0) == R.string.faq_text &&
                        it.hasWindowFocus() && it.findViewById<View>(R.id.faqList).isShown
                }
            }
            if (ready) return
            SystemClock.sleep(50)
        }
        fail("FAQ destination did not resume with a focused, visible question list")
    }

    private fun <T : android.app.Activity> awaitLayout(scenario: ActivityScenario<T>, id: Int) {
        val deadline = SystemClock.elapsedRealtime() + 5000
        while (SystemClock.elapsedRealtime() < deadline) {
            var ready = false
            scenario.onActivity { ready = it.findViewById<View>(id).height > 0 && it.hasWindowFocus() }
            if (ready) {
                instrumentation.waitForIdleSync()
                return
            }
            SystemClock.sleep(50)
        }
        fail("Help screen was not laid out")
    }

    private fun screenshot(name: String) {
        // Let the system window transition finish before capturing the display.
        // Assertions above use layout/idle synchronization, not this visual-only delay.
        SystemClock.sleep(500)
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val directory = File(context.getExternalFilesDir(null), "help-screens").apply { mkdirs() }
        File(directory, "$name.png").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
    }
}
