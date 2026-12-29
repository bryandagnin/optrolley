package dev.optrolley.autoroute.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.optrolley.autoroute.AppViewModel
import dev.optrolley.autoroute.Buzz
import dev.optrolley.autoroute.R
import dev.optrolley.autoroute.ScanEvent
import dev.optrolley.autoroute.scan.BarcodeDecoder
import dev.optrolley.autoroute.scan.Scanner
import dev.optrolley.core.Barcode
import dev.optrolley.core.State
import dev.optrolley.core.nameFor

/** Square, as the camera is asked to crop (CameraScanner): nothing shown is left unread at the sides. */
private val VIEWFINDER = 132.dp

/** While it is paused there is nothing to aim, and the list is what wants the room. */
private val PAUSED = 64.dp

/** How far above the pad the thumb goes before it has left it. */
private val SLIDE_OFF = 24.dp

/** Held no longer than this, the pad was tapped. */
private const val TAP_MS = 300L

/** The pad while the thumb is on it: the last code read, if any, and whether the thumb has slid off to cancel. */
data class Held(val code: Barcode? = null, val off: Boolean = false)

/** What the thumb does on the pad (D23). */
interface Thumb {
    fun pressed()
    fun moved(off: Boolean)
    fun lifted(tapped: Boolean, off: Boolean)

    /** The press was taken away, e.g. by a system gesture. */
    fun lost()
}

/**
 * The one control for the camera (D23), under the thumb and as wide as the
 * screen: held, the camera looks and what it sees is said above ([Seen]);
 * lifted, that is done. Sliding up off it cancels. A tap keeps the camera on ([on]) and
 * another turns it off, for a pile of empties. It is the last thing on the
 * screen, so what appears above it never moves it from under the thumb.
 */
@Composable
fun ScanPad(thumb: Thumb, held: Held?, on: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val current by rememberUpdatedState(thumb)
    val cancelling = held?.off == true
    val (title, hint) = when {
        on -> stringResource(R.string.pad_on) to stringResource(R.string.pad_on_hint)
        held == null -> stringResource(R.string.pad_rest) to stringResource(R.string.pad_rest_hint)
        // Mostly under the thumb, so only what needs no reading. Both lines are
        // always filled: an empty one is shorter, and the pad would move.
        cancelling -> stringResource(R.string.pad_lift_to_cancel) to stringResource(R.string.pad_slide_back)
        else -> stringResource(R.string.pad_slide_to_cancel) to stringResource(R.string.pad_lift_when_done)
    }
    val toggle = stringResource(if (on) R.string.stop_scanning else R.string.scan_barcodes)
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (cancelling) colors.errorContainer else colors.primary)
            .pointerInput(Unit) {
                val edge = -SLIDE_OFF.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    current.pressed()
                    var off = false
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id }
                        if (change == null || (change.isConsumed && change.pressed)) {
                            current.lost()
                            break
                        }
                        val isOff = change.position.y < edge
                        if (isOff != off) {
                            off = isOff
                            current.moved(off)
                        }
                        change.consume()
                        if (!change.pressed) {
                            current.lifted(tapped = change.uptimeMillis - down.uptimeMillis < TAP_MS, off = off)
                            break
                        }
                    }
                }
            }
            .semantics(mergeDescendants = true) {
                role = Role.Button
                // A screen reader's press is a tap: it cannot hold.
                onClick(toggle) {
                    current.pressed()
                    current.lifted(tapped = true, off = false)
                    true
                }
            }
            .testTag(Tags.SCAN_BUTTON)
            .padding(vertical = 12.dp, horizontal = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        val ink = if (cancelling) colors.onErrorContainer else colors.onPrimary
        Text(title, style = MaterialTheme.typography.titleLarge, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(hint, style = MaterialTheme.typography.bodyMedium, color = ink, maxLines = 1)
    }
}

/** What the held pad sees and what lifting would do, said above the pad: the thumb covers what is on it. */
@Composable
fun Seen(held: Held, tick: Boolean, state: State, modifier: Modifier = Modifier) {
    val name = held.code?.let { state.nameFor(it) }
    val entry = held.code?.let { state.codes[it] }?.let { item -> state.entries.firstOrNull { it.item == item } }
    val title = when {
        held.code == null -> stringResource(R.string.pad_looking)
        else -> name ?: stringResource(R.string.new_barcode)
    }
    val hint = when {
        held.off -> R.string.pad_lift_to_cancel
        held.code == null -> R.string.pad_slide_to_cancel
        name == null -> R.string.pad_lift_to_name
        tick && entry == null -> R.string.pad_not_on_list
        tick && entry?.ticked == true -> R.string.pad_already_ticked
        tick -> R.string.pad_lift_to_tick
        entry != null -> R.string.pad_already_on_list
        else -> R.string.pad_lift_to_add
    }
    Column(modifier.semantics(mergeDescendants = true) {}.testTag(Tags.SCAN_SEEN)) {
        Text(title, style = MaterialTheme.typography.titleLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(stringResource(hint), style = MaterialTheme.typography.bodyLarge)
    }
}

/**
 * What the camera sees, above the pad and never over an entry (O3). The
 * square in its middle is where a code is read. Decoding pauses while
 * [paused], e.g. while a code is being named.
 */
@Composable
fun Viewfinder(scanner: Scanner, paused: Boolean, tick: Boolean, state: State, onCode: (Barcode) -> Unit, modifier: Modifier = Modifier) {
    val buzzer = rememberBuzzer()
    val side = if (paused) PAUSED else VIEWFINDER
    Box(
        modifier
            .size(side)
            .clip(RoundedCornerShape(12.dp))
            .background(Color.Black)
            .testTag(Tags.SCAN_MINIMAP),
    ) {
        scanner.Viewfinder(
            active = !paused,
            onCode = { code ->
                // A stray is felt as less than a scan, so the two are told apart without looking.
                val item = state.codes[code]
                val stray = tick && item != null && state.entries.none { it.item == item }
                buzzer.buzz(if (stray) Buzz.STRAY else Buzz.SCANNED)
                onCode(code)
            },
            modifier = Modifier.fillMaxSize(),
        )
        // Where a code has to be to be read.
        Box(
            Modifier.align(Alignment.Center)
                .size(side * BarcodeDecoder.ZONE)
                .border(2.dp, Color.White.copy(alpha = 0.85f), RoundedCornerShape(8.dp)),
        )
    }
}

/** Add or tick what is scanned. Not recorded: what it leads to is (tier 4 §7.1). */
@Composable
fun ScanModeSwitch(tick: Boolean, onTick: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    SingleChoiceSegmentedButtonRow(modifier) {
        SegmentedButton(
            selected = !tick,
            onClick = { onTick(false) },
            shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
            modifier = Modifier.testTag(Tags.SCAN_MODE_ADD),
        ) { Text(stringResource(R.string.scan_mode_add)) }
        SegmentedButton(
            selected = tick,
            onClick = { onTick(true) },
            shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
            modifier = Modifier.testTag(Tags.SCAN_MODE_TICK),
        ) { Text(stringResource(R.string.scan_mode_tick)) }
    }
}

/** What the last scan did, with Undo while it still stands and Change to relink its code. */
@Composable
fun LastScan(event: ScanEvent, state: State, vm: AppViewModel, onChange: () -> Unit) {
    val entry = state.entries.firstOrNull { it.item == event.item }
    // Naming the code is something this scan did too, even where nothing was added.
    val named = event.linked && state.codes[event.code] == event.item
    val undoable = named || when {
        event.ticked -> entry?.ticked == true
        event.added -> entry != null && !entry.ticked
        else -> false
    }
    val status = when {
        event.stray -> R.string.scan_stray
        event.linked && !undoable -> R.string.scan_undone
        event.ticked && !undoable -> R.string.scan_undone
        event.ticked && event.added -> R.string.scan_added_and_ticked
        event.ticked -> R.string.scan_ticked
        event.added && entry == null -> R.string.scan_undone
        event.added -> R.string.scan_added
        entry?.ticked == true -> R.string.scan_already_ticked
        else -> R.string.scan_already_on_list
    }
    Row(
        Modifier.fillMaxWidth()
            .semantics(mergeDescendants = true) {}
            .testTag(Tags.scanEvent(event.id)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            stringResource(R.string.scan_event, event.name, stringResource(status)),
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(start = 8.dp),
        )
        if (event.stray && entry?.ticked != true) {
            TextButton(onClick = { vm.strayMeant(event) }, modifier = Modifier.testTag(Tags.scanMeant(event.id))) { Text(stringResource(R.string.add_and_tick)) }
        }
        if (undoable) {
            TextButton(onClick = { vm.undoScan(event) }, modifier = Modifier.testTag(Tags.scanUndo(event.id))) { Text(stringResource(R.string.undo)) }
        }
        TextButton(onClick = onChange, modifier = Modifier.testTag(Tags.scanChange(event.id))) { Text(stringResource(R.string.change)) }
    }
}

/** A code waiting to be told what it is, and the [name] it has now, if that is what is being changed. */
data class Asking(val name: String)

/** Says what is wanted: one of the rows above, or a name. */
@Composable
internal fun AskingTitle(asking: Asking, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            stringResource(if (asking.name.isEmpty()) R.string.new_barcode else R.string.what_is_this_code),
            style = MaterialTheme.typography.titleMedium,
        )
        Text(stringResource(R.string.naming_hint), style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * Where a code is named that is not a row of the list. It takes the add
 * bar's place, so the list stays there to be tapped: another brand of
 * something wanted is one tap, and something new is typed as it would be to
 * add it, with names used before offered.
 */
@Composable
internal fun NamingBar(asking: Asking, state: State, onCancel: () -> Unit, onSave: (String) -> Unit) {
    var name by rememberSaveable(asking.name) { mutableStateOf(asking.name) }
    val typed = name.trim().lowercase()
    val suggestions = remember(typed, state.known) {
        if (typed.isEmpty()) {
            emptyList()
        } else {
            state.known.entries
                // What is typed already is not offered back; matched by name, as an id need not be the name.
                .filter { it.value.lowercase().startsWith(typed) && it.value.trim().lowercase() != typed }
                .sortedBy { it.value.lowercase() }
                .take(10)
        }
    }
    if (suggestions.isNotEmpty()) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(suggestions, key = { it.key.value }) { (key, suggested) ->
                SuggestionChip(
                    onClick = { onSave(suggested) },
                    label = { Text(suggested, fontWeight = FontWeight.Medium) },
                    modifier = Modifier.testTag(Tags.namingTyped(key)),
                )
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = name,
            onValueChange = { name = it },
            placeholder = { Text(stringResource(R.string.name_something_else)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (name.isNotBlank()) onSave(name) }),
            modifier = Modifier.weight(1f).testTag(Tags.NAMING_FIELD),
        )
        TextButton(onClick = onCancel, modifier = Modifier.testTag(Tags.NAMING_CANCEL)) { Text(stringResource(R.string.cancel)) }
        TextButton(
            onClick = { onSave(name) },
            enabled = name.isNotBlank(),
            modifier = Modifier.testTag(Tags.NAMING_SAVE),
        ) { Text(stringResource(R.string.save)) }
    }
}
