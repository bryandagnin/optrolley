package dev.optrolley.autoroute.ui

import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.optrolley.autoroute.AppViewModel
import dev.optrolley.autoroute.HistoryStore
import dev.optrolley.autoroute.RethrowUncaught
import dev.optrolley.autoroute.ScanStops
import kotlinx.coroutines.Dispatchers
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.shadows.ShadowLooper
import java.io.File
import kotlin.test.assertEquals

/** The two options that turn the camera off after a scan (F14): off at first, each its own, kept on the phone. */
@RunWith(AndroidJUnit4::class)
class ScanStopSettingsTest {
    @get:Rule(order = 0)
    val uncaught = RethrowUncaught()

    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `each is switched by itself`() {
        val vm = AppFixture.launch(compose, tmp.root)
        compose.onNodeWithTag(Tags.OVERFLOW).performClick()
        compose.onNodeWithTag(Tags.MENU_SETTINGS).performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(Tags.SETTING_STOP_AFTER_ADD).assertIsOff()
        compose.onNodeWithTag(Tags.SETTING_STOP_AFTER_TICK).assertIsOff()

        compose.onNodeWithTag(Tags.SETTING_STOP_AFTER_TICK).performScrollTo().performClick()
        compose.waitForIdle()
        compose.onNodeWithTag(Tags.SETTING_STOP_AFTER_TICK).assertIsOn()
        assertEquals(ScanStops(afterAdd = false, afterTick = true), vm.scanStops.value)

        compose.onNodeWithTag(Tags.SETTING_STOP_AFTER_ADD).performScrollTo().performClick()
        compose.onNodeWithTag(Tags.SETTING_STOP_AFTER_TICK).performScrollTo().performClick()
        compose.waitForIdle()
        assertEquals(ScanStops(afterAdd = true, afterTick = false), vm.scanStops.value)
    }

    @Test
    fun `each is kept on the phone, apart from the other`() {
        fun start() = AppViewModel(
            HistoryStore(File(tmp.root, "history.jsonl")),
            io = Dispatchers.Unconfined,
            compute = Dispatchers.Unconfined,
            options = File(tmp.root, "options"),
        ).also { ShadowLooper.idleMainLooper() }

        start().setStopAfterTick(true)
        assertEquals(ScanStops(afterAdd = false, afterTick = true), start().scanStops.value)
        start().apply {
            setStopAfterAdd(true)
            setStopAfterTick(false)
        }
        assertEquals(ScanStops(afterAdd = true, afterTick = false), start().scanStops.value)
    }
}
