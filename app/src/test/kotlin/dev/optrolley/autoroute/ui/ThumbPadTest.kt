package dev.optrolley.autoroute.ui

import android.Manifest
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.optrolley.autoroute.AppViewModel
import dev.optrolley.autoroute.HistoryStore
import dev.optrolley.autoroute.RethrowUncaught
import dev.optrolley.autoroute.scan.Scanner
import dev.optrolley.core.Barcode
import dev.optrolley.core.ItemKey
import dev.optrolley.core.Observation
import kotlinx.coroutines.Dispatchers
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Scanning as one press of the thumb (F12, D23): held to look, lifted to act; and what is asked, asked in place. */
@RunWith(AndroidJUnit4::class)
@Config(qualifiers = "w411dp-h891dp")
class ThumbPadTest {
    @get:Rule(order = 0)
    val uncaught = RethrowUncaught()

    @get:Rule(order = 1)
    val compose = createComposeRule()

    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeScanner : Scanner {
        var active = false
        private var onCode: ((Barcode) -> Unit)? = null

        @Composable
        override fun Viewfinder(active: Boolean, onCode: (Barcode) -> Unit, modifier: Modifier) {
            SideEffect {
                this.active = active
                this.onCode = onCode
            }
            Box(modifier)
        }

        fun scan(code: Barcode) = onCode!!.invoke(code)
    }

    private val breadCode = Barcode("4006381333931")
    private val beansCode = Barcode("96385074")
    private val newCode = Barcode("036000291452")
    private val scanner = FakeScanner()
    private lateinit var vm: AppViewModel

    /** A trip under way at Tesco, eggs ticked; bread's code is known, and beans', which are not on the list. */
    private val midTrip = AppFixture.history + listOf(
        Observation.Ticked(AppFixture.START + 55_000, AppFixture.EGGS),
        Observation.CodeLinked(AppFixture.START + 56_000, breadCode, "Bread"),
        Observation.CodeLinked(AppFixture.START + 57_000, beansCode, "Beans"),
    )

    @Before
    fun grantCamera() {
        shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.CAMERA)
    }

    private fun launch(history: List<Observation> = midTrip) {
        val store = HistoryStore(File(tmp.root, "history.jsonl"))
        store.append(history)
        val clock = AppFixture.Clock()
        vm = AppViewModel(store, clock::read, Dispatchers.Unconfined, Dispatchers.Unconfined)
        compose.setContent { OptrolleyTheme(dark = false) { OptrolleyApp(vm, scanner) } }
        compose.waitForIdle()
    }

    private val pad get() = compose.onNodeWithTag(Tags.SCAN_BUTTON)

    private fun press() {
        pad.performTouchInput { down(center) }
        compose.waitForIdle()
    }

    private fun lift(slideOff: Boolean = false) {
        pad.performTouchInput {
            advanceEventTime(1_000)
            if (slideOff) moveTo(Offset(centerX, -height * 2f))
            up()
        }
        compose.waitForIdle()
    }

    private fun scan(code: Barcode) {
        compose.runOnIdle { scanner.scan(code) }
        compose.waitForIdle()
    }

    private fun click(tag: String) {
        compose.onNodeWithTag(tag).performClick()
        compose.waitForIdle()
    }

    private fun state() = vm.ui.value.state!!
    private fun entry(item: ItemKey) = state().entries.singleOrNull { it.item == item }
    private fun cameraIsOff() = compose.onNodeWithTag(Tags.SCAN_MINIMAP).assertDoesNotExist()

    @Test
    fun `held, it looks and says what it sees, and lifted, it ticks and the camera is off`() {
        launch()
        press()
        compose.onNodeWithTag(Tags.SCAN_MINIMAP).assertIsDisplayed()
        scan(breadCode)
        compose.onNodeWithTag(Tags.SCAN_SEEN).assertTextContains("Bread", substring = true)
        assertFalse(entry(AppFixture.BREAD)!!.ticked, "nothing is done until the thumb lifts")
        lift()
        assertTrue(entry(AppFixture.BREAD)!!.ticked)
        cameraIsOff()
        compose.onNodeWithTag(Tags.scanUndo(vm.ui.value.scans.single().id)).assertIsDisplayed()
    }

    @Test
    fun `what it sees is said above the thumb, and the pad stays where it is`() {
        launch(AppFixture.history + Observation.CodeLinked(AppFixture.START + 55_000, beansCode, "Beans"))
        val atRest = pad.getUnclippedBoundsInRoot()
        press()
        scan(beansCode)
        val seen = compose.onNodeWithTag(Tags.SCAN_SEEN)
        seen.assertIsDisplayed()
        seen.assertTextContains("Beans")
        seen.assertTextContains("Lift to add")
        assertTrue(seen.getUnclippedBoundsInRoot().bottom <= atRest.top, "the name is under the thumb")
        assertEquals(atRest, pad.getUnclippedBoundsInRoot(), "the pad moved under the thumb")
        lift()
        seen.assertDoesNotExist()
    }

    @Test
    fun `sliding off the pad cancels`() {
        launch()
        press()
        scan(breadCode)
        lift(slideOff = true)
        assertFalse(entry(AppFixture.BREAD)!!.ticked)
        assertTrue(vm.ui.value.scans.isEmpty())
        cameraIsOff()
    }

    @Test
    fun `a hold that reads nothing does nothing`() {
        launch()
        press()
        lift()
        assertTrue(vm.ui.value.scans.isEmpty())
        cameraIsOff()
    }

    @Test
    fun `the last pack seen is the one that counts`() {
        launch()
        press()
        scan(beansCode)
        scan(breadCode)
        lift()
        assertTrue(entry(AppFixture.BREAD)!!.ticked)
        assertEquals(1, vm.ui.value.scans.size)
    }

    @Test
    fun `with no store picked a hold adds`() {
        launch(AppFixture.history + Observation.CodeLinked(AppFixture.START + 55_000, beansCode, "Beans"))
        press()
        scan(beansCode)
        lift()
        assertEquals(false, entry(ItemKey("beans"))?.ticked)
    }

    @Test
    fun `a stray is offered, and left alone unless taken`() {
        launch()
        press()
        scan(beansCode)
        lift()
        assertNull(entry(ItemKey("beans")))
        val stray = vm.ui.value.scans.single()
        assertTrue(stray.stray)
        compose.onNodeWithTag(Tags.scanEvent(stray.id)).assertTextContains("Beans not on the list", substring = true)
        click(Tags.scanMeant(stray.id))
        assertTrue(entry(ItemKey("beans"))!!.ticked)
    }

    @Test
    fun `a new code is named by tapping its row, with no dialog in the way`() {
        launch()
        press()
        scan(newCode)
        lift()
        cameraIsOff()
        compose.onNodeWithTag(Tags.NAMING_FIELD).assertIsDisplayed()
        compose.onAllNodes(isDialog()).assertCountEquals(0)
        click(Tags.namingSuggestion(AppFixture.MILK))
        assertEquals(AppFixture.MILK, state().codes[newCode])
        assertTrue(entry(AppFixture.MILK)!!.ticked)
        compose.onNodeWithTag(Tags.NAMING_FIELD).assertDoesNotExist()
    }

    @Test
    fun `undoing a row tapped by mistake unlinks the code as well`() {
        launch()
        press()
        scan(newCode)
        lift()
        click(Tags.namingSuggestion(AppFixture.MILK))
        click(Tags.scanUndo(vm.ui.value.scans.last().id))
        assertFalse(entry(AppFixture.MILK)!!.ticked)
        assertNull(state().codes[newCode])
    }

    @Test
    fun `undo of a code named for something already on the list unlinks it, though the scan added nothing`() {
        launch(AppFixture.history)
        press()
        scan(newCode)
        lift()
        click(Tags.namingSuggestion(AppFixture.MILK))
        assertEquals(AppFixture.MILK, state().codes[newCode])
        click(Tags.scanUndo(vm.ui.value.scans.last().id))
        assertNull(state().codes[newCode])
        assertEquals(false, entry(AppFixture.MILK)?.ticked)
    }

    @Test
    fun `a new code for something not on the list is named by typing, and is no stray`() {
        launch()
        press()
        scan(newCode)
        lift()
        compose.onNodeWithTag(Tags.NAMING_FIELD).performTextInput("Oat drink")
        click(Tags.NAMING_SAVE)
        assertTrue(entry(ItemKey("oat drink"))!!.ticked)
    }

    @Test
    fun `naming can be cancelled, and the rows tick again`() {
        launch()
        press()
        scan(newCode)
        lift()
        click(Tags.NAMING_CANCEL)
        assertTrue(state().codes[newCode] == null)
        click(Tags.entry(AppFixture.MILK))
        assertTrue(entry(AppFixture.MILK)!!.ticked)
    }

    @Test
    fun `typing, the store and the menu are there beside the pad`() {
        launch(AppFixture.history)
        pad.assertIsDisplayed()
        compose.onNodeWithTag(Tags.STORE_PICKER).assertIsDisplayed()
        compose.onNodeWithTag(Tags.OVERFLOW).assertIsDisplayed()
        compose.onNodeWithTag(Tags.ADD_FIELD).performTextInput("Tea")
        click(Tags.ADD_BUTTON)
        assertEquals(false, entry(ItemKey("tea"))?.ticked)
    }
}
