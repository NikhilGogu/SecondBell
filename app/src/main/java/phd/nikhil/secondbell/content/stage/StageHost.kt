package phd.nikhil.secondbell.content.stage

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
import com.pico.spatial.tracking.DataProvider
import com.pico.spatial.tracking.hmd.HMDPose
import com.pico.spatial.tracking.hmd.HMDTrackingProvider
import com.pico.spatial.ui.design.Button
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.design.Text
import com.pico.spatial.ui.foundation.content.SpatialView
import com.pico.spatial.ui.foundation.content.SpatialViewAttachments
import com.pico.spatial.ui.foundation.material.backgroundMaterial
import com.pico.spatial.ui.platform.LengthUnit
import com.pico.spatial.ui.platform.LocalPhysicalLengthConverter
import com.pico.spatial.ui.platform.containers.closeStage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import phd.nikhil.secondbell.content.LessonControls
import phd.nikhil.secondbell.content.LessonPlaybackDriver
import phd.nikhil.secondbell.content.LessonSession
import phd.nikhil.secondbell.content.LocalLessonSession
import phd.nikhil.secondbell.content.pair.EXCHANGE_PAIR_FOOTPRINT
import phd.nikhil.secondbell.content.pair.StageExchangePair
import phd.nikhil.secondbell.content.placement.createTablePlacementController
import kotlin.coroutines.resume
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** ID of the Full Space Stage that puts the lesson on a real table. */
const val EXCHANGE_STAGE_ID = "ExchangeStage"

private const val TAG = "StageHost"

private const val SPATIAL_DATA_PERMISSION = "com.picovr.permission.SPATIAL_DATA"

/**
 * How long a table search waits for a valid head pose before settling for the last valid one or [DefaultViewer].
 * Head tracking reports only once the Stage holds Full Space, which in the emulator came a second after it composed.
 */
private const val HEAD_POSE_WAIT_MS = 2_000L

/** The head is read this often while the Stage is open, so a search starts promptly once tracking is ready. */
private const val HEAD_READ_INTERVAL_MS = 100L

/**
 * How long a placed lesson waits for the bell. The bell has been loading since the Stage opened, so one still
 * not ready this long after the lesson is placed is taken as stuck and stays silent.
 */
private const val BELL_WAIT_MS = 3_000L

/**
 * Floor-relative eye heights, from a viewer sitting low to a tall one standing. A tracker that is not following
 * the head yet reports zeros, and a fallback placed from them would stand half a meter under the floor.
 */
private val UsableEyeHeightM = 0.9f..2.4f

/** A viewer at the Stage origin, eyes 1.6 m up, facing -Z: used only when head tracking stays silent. */
internal val DefaultViewer = PlacementPose(StagePoint(0f, 1.6f, 0f), yawRadians = 0f)

private const val CONTROL_CARD_ID = "StageControlCard"
private const val TABLE_CUE_ID = "StageTableCue"

/** The card is laid out as wide as Home's controls, so they wrap the same way on both surfaces... */
internal val ControlCardLayoutWidth = 900.dp

/**
 * ...and shown this wide: beside a lesson floating in front of the viewer, the card's far edge then stays about
 * 30 degrees off their heading, inside the default field of view.
 */
internal const val CARD_WIDTH_M = 0.33f

/** The card stands this far left of the lesson's footprint, clear of the tickets and the books... */
internal const val CARD_GAP_M = 0.03f

/** ...its bottom edge this far above the lesson's base... */
internal const val CARD_LIFT_M = 0.02f

/** ...and, on a table, turned this far (35 degrees) towards the viewer standing over it. */
internal const val TABLE_CARD_TURN_RADIANS = 0.61f

/**
 * The table cue stands alone ahead of the viewer, clear of the lesson, so it can be large: laid out this wide and
 * shown at [CUE_WIDTH_M], its text is more than twice the size of the card's.
 */
internal val CueLayoutWidth = 600.dp
internal const val CUE_WIDTH_M = 0.5f

/** While the search runs, its card floats this far ahead of the viewer and this far below the eyes. */
internal const val SEARCH_CARD_DISTANCE_M = 0.9f
internal const val SEARCH_CARD_DROP_M = 0.25f

/** About 20 degrees: the table cue names a direction only when the lesson lies at least this far off the heading. */
internal const val CUE_DIRECTION_RADIANS = 0.35f

/** About 30 degrees: a lesson this close to where the viewer looks is plainly in view, so the table cue goes. */
internal const val IN_VIEW_RADIANS = 0.52f

/**
 * Opens the exchange Stage from user actions, one request at a time. Taps while it opens or while it
 * is open do nothing, and a refused or failed open leaves it closed, so Home keeps the lesson.
 */
class StageEntry {
    private var state = State.Closed

    /** [openStage] asks the system for the Stage and returns whether it was allowed. */
    suspend fun enter(openStage: suspend () -> Boolean) {
        if (state != State.Closed) return
        state = State.Opening
        try {
            if (openStage()) state = State.Open
        } finally {
            if (state == State.Opening) state = State.Closed
        }
    }

    fun onStageOpened() {
        state = State.Open
    }

    fun onStageClosed() {
        state = State.Closed
    }

    /** Called from the Stage's content, which is composed exactly while the Stage is open. */
    @Composable
    fun TrackOpen() {
        DisposableEffect(this) {
            onStageOpened()
            onDispose(::onStageClosed)
        }
    }

    private enum class State { Closed, Opening, Open }
}

/**
 * The lesson in Full Space: the exchange pair stands on a table, or in front of the viewer when no
 * table fits, with the lesson controls beside it. Once the lesson stands somewhere and the bell is
 * ready, or known to stay silent, the Stage drives the shared lesson and the pause stand rings the
 * exchange bell at each live reopening; until then the lesson time waits, though never more than
 * [BELL_WAIT_MS] for the bell. [onShowReceipt] asks for the app's one receipt window.
 */
@Composable
fun StageHost(onShowReceipt: () -> Unit) {
    val session = LocalLessonSession.current
    val bell = rememberStageBell()
    ClaimLessonSurface(session)

    val viewer = remember { ViewerReader() }
    val search = rememberTableSearch(viewer)
    val rigPose by search.pose.collectAsState()
    val status by search.status.collectAsState()
    LaunchedEffect(search, bell) { limitBellWait(search.pose, bell) }
    if (canDriveLesson(rigPose, bell.state)) {
        LessonPlaybackDriver(session, LessonSurface.STAGE, onReopen = bell::ring)
    }
    val runs = session.runs
    StageExchangePair(
        orders = runs.orders,
        keep = runs.keep,
        pause = runs.pause,
        elapsedMs = session.elapsedMs,
        selectedId = session.selectedId,
        canInspect = session.canInspect,
        onSelect = { orderId ->
            if (session.canInspect) {
                session.select(orderId)
                onShowReceipt()
            }
        },
        placement = rigPose,
        onBellAnchor = bell::attachTo,
    )
    StageControls(session, rigPose, status, search, onShowReceipt)
    TableCue(tableRig = rigPose.takeIf { status is PlacementStatus.Table }, search.origin, viewer)
}

/**
 * Whether the Stage may move the lesson clock: only once the lesson stands somewhere to be watched and the bell
 * is prepared or will stay silent, so a reopening is never spent on the search or the bell's preload.
 */
internal fun canDriveLesson(rigPose: PlacementPose?, bell: BellState): Boolean =
    rigPose != null && bell != BellState.Loading

/**
 * Once the lesson is first placed, gives the bell [waitMs] to settle and then lets the lesson play without it: a sound
 * that never loads or a pause stand that never enters the scene would otherwise hold the lesson time for good.
 */
internal suspend fun limitBellWait(rigPose: Flow<PlacementPose?>, bell: StageBell, waitMs: Long = BELL_WAIT_MS) {
    rigPose.first { it != null }
    delay(waitMs)
    bell.stopWaiting()
}

/** Hands the lesson clock to the Stage while it is open and back to Home when it closes. */
@Composable
private fun ClaimLessonSurface(session: LessonSession) {
    DisposableEffect(session) {
        session.activeSurface = LessonSurface.STAGE
        onDispose { session.activeSurface = LessonSurface.HOME_VOLUME }
    }
}

/**
 * The control card: beside the lesson's left stand once the lesson stands somewhere, and ahead of the viewer
 * while the search runs.
 */
@Composable
private fun StageControls(
    session: LessonSession,
    rigPose: PlacementPose?,
    status: PlacementStatus,
    search: TableSearch,
    onShowReceipt: () -> Unit,
) {
    var cardHeightM by remember { mutableFloatStateOf(0f) }
    val cardPose = if (rigPose == null) {
        search.origin?.let(::cardAhead)
    } else {
        cardBeside(rigPose, EXCHANGE_PAIR_FOOTPRINT, cardHeightM, cardTurn(status))
    }
    // The panel's content can outlive this composition's lambdas, so it reads its inputs as state.
    val currentStatus by rememberUpdatedState(status)
    val placed by rememberUpdatedState(rigPose != null)
    val scope = rememberCoroutineScope()
    StagePanel(CONTROL_CARD_ID, pose = cardPose, scale = cardScale()) {
        ControlCard(
            session = session,
            status = currentStatus,
            placed = placed,
            onShowReceipt = onShowReceipt,
            onRetry = search::retry,
            onLeave = { scope.launch { closeStage() } },
            modifier = Modifier.onSizeChanged { size ->
                if (size.width > 0) cardHeightM = CARD_WIDTH_M * size.height / size.width
            },
        )
    }
}

/**
 * A lesson locked on a table can stand below the field of view, so a cue takes the search card's place ahead of
 * the viewer and points to the lesson until the viewer has looked at it.
 */
@Composable
private fun TableCue(tableRig: PlacementPose?, origin: PlacementPose?, viewer: ViewerReader) {
    var lessonSeen by remember(tableRig) { mutableStateOf(false) }
    LaunchedEffect(tableRig) {
        if (tableRig == null) return@LaunchedEffect
        snapshotFlow { viewer.current }.first { head -> head != null && head.sees(tableRig.position) }
        lessonSeen = true
    }
    val cue = if (tableRig != null && origin != null && !lessonSeen) tableCue(origin, tableRig) else null
    val currentCue by rememberUpdatedState(cue)
    val cuePose = origin?.takeIf { cue != null }?.let(::cardAhead)
    StagePanel(TABLE_CUE_ID, pose = cuePose, scale = panelScale(CUE_WIDTH_M, CueLayoutWidth)) {
        currentCue?.let { text -> PlacementNote(text, Modifier.width(CueLayoutWidth)) }
    }
}

/** The scale that shows a panel laid out [ControlCardLayoutWidth] wide at [CARD_WIDTH_M]. */
@Composable
private fun cardScale(): Float = panelScale(CARD_WIDTH_M, ControlCardLayoutWidth)

/** The scale that shows a panel laid out [layoutWidth] wide at [widthM] metres. */
@Composable
private fun panelScale(widthM: Float, layoutWidth: Dp): Float {
    val metersPerDp = LocalPhysicalLengthConverter.current.dpToLength(1.dp, LengthUnit.Meters)
    return widthM / (layoutWidth.value * metersPerDp)
}

@Composable
private fun ControlCard(
    session: LessonSession,
    status: PlacementStatus,
    placed: Boolean,
    onShowReceipt: () -> Unit,
    onRetry: () -> Unit,
    onLeave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.width(ControlCardLayoutWidth), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        placementNote(status)?.let { note -> PlacementNote(note) }
        if (placed) {
            LessonControls(session = session, onShowReceipt = onShowReceipt) {
                Button(onClick = onLeave) {
                    Text("Back to the window")
                }
                if (canSearchAgain(status)) {
                    Button(onClick = onRetry) {
                        Text("Look for a table again")
                    }
                }
            }
        }
    }
}

/** Where the lesson stands, as large as the card's emphasised lines: the note and the cue must read at a glance. */
@Composable
private fun PlacementNote(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = PicoTheme.typography.bodyLarge.copy(
            fontSize = 22.sp,
            lineHeight = 28.sp,
            fontWeight = FontWeight.SemiBold,
        ),
        modifier = modifier
            .fillMaxWidth()
            .backgroundMaterial()
            .clip(RoundedCornerShape(24.dp))
            .padding(20.dp),
    )
}

/** What the learner should know about where the lesson stands, or null when it is on a table. */
internal fun placementNote(status: PlacementStatus): String? = when (status) {
    PlacementStatus.Searching -> "Looking for a table to put the lesson on."
    is PlacementStatus.Table -> null
    is PlacementStatus.Fallback -> when (status.reason) {
        FallbackReason.PERMISSION_DENIED ->
            "Without access to spatial data, the lesson stands in front of you instead of on a table."
        FallbackReason.TRACKING_FAILED -> "Table tracking is unavailable, so the lesson stands in front of you."
        FallbackReason.TIMEOUT -> "No free table was found, so the lesson stands in front of you."
        FallbackReason.TABLE_REMOVED -> "The table was lost, so the lesson now stands in front of you."
    }
}

/** A new search can only help when the permission was granted. */
internal fun canSearchAgain(status: PlacementStatus): Boolean =
    status is PlacementStatus.Fallback && status.reason != FallbackReason.PERMISSION_DENIED

/** The table cue's words: which way a [viewer] should look to see the lesson standing at [rig]. */
internal fun tableCue(viewer: PlacementPose, rig: PlacementPose): String {
    val toLesson = viewer.toLocal(rig.position)
    val below = atan2(-toLesson.y, hypot(toLesson.x, toLesson.z))
    val toTheRight = atan2(toLesson.x, -toLesson.z)
    val directions = listOfNotNull(
        "down".takeIf { below > CUE_DIRECTION_RADIANS },
        when {
            toTheRight > CUE_DIRECTION_RADIANS -> "to the right"
            toTheRight < -CUE_DIRECTION_RADIANS -> "to the left"
            else -> null
        },
    )
    return if (directions.isEmpty()) {
        "Table found. The lesson stands on it, just ahead."
    } else {
        "Table found. Look ${directions.joinToString(" and ")} to see the lesson on it."
    }
}

/**
 * How far the card beside the lesson turns towards the viewer. Over a table it turns [TABLE_CARD_TURN_RADIANS]; a
 * lesson floating in front of the viewer keeps it square, since turning would swing its far edge towards them and
 * out of the default field of view.
 */
internal fun cardTurn(status: PlacementStatus): Float =
    if (status is PlacementStatus.Table) TABLE_CARD_TURN_RADIANS else 0f

/**
 * The card's pose beside the left stand, away from the pause stand's shelf: its bottom right corner [CARD_GAP_M]
 * left of the footprint's front-left corner and [CARD_LIFT_M] above the base, so for a viewer in front neither the
 * tickets nor the books stand before it, and the card turned [turnRadians] towards the viewer about that corner.
 */
internal fun cardBeside(rig: PlacementPose, footprint: Footprint, cardHeightM: Float, turnRadians: Float): PlacementPose {
    val halfWidth = CARD_WIDTH_M / 2
    val centre = StagePoint(
        x = -(footprint.widthM / 2 + CARD_GAP_M + halfWidth * cos(turnRadians)),
        y = CARD_LIFT_M + cardHeightM / 2,
        z = footprint.depthM / 2 + halfWidth * sin(turnRadians),
    )
    return PlacementPose(rig.toStage(centre), rig.yawRadians + turnRadians)
}

/** The search card's pose: ahead of the viewer, a little below the eyes, facing them. */
internal fun cardAhead(viewer: PlacementPose): PlacementPose =
    PlacementPose(viewer.toStage(StagePoint(0f, -SEARCH_CARD_DROP_M, -SEARCH_CARD_DISTANCE_M)), viewer.yawRadians)

/** Converts [local], measured in this pose's own frame, into Stage space. */
internal fun PlacementPose.toStage(local: StagePoint): StagePoint {
    val cosYaw = cos(yawRadians)
    val sinYaw = sin(yawRadians)
    return StagePoint(
        x = position.x + local.x * cosYaw + local.z * sinYaw,
        y = position.y + local.y,
        z = position.z - local.x * sinYaw + local.z * cosYaw,
    )
}

/** Converts [point], in Stage space, into this pose's own frame: the inverse of [toStage]. */
internal fun PlacementPose.toLocal(point: StagePoint): StagePoint {
    val dx = point.x - position.x
    val dz = point.z - position.z
    val cosYaw = cos(yawRadians)
    val sinYaw = sin(yawRadians)
    return StagePoint(x = dx * cosYaw - dz * sinYaw, y = point.y - position.y, z = dx * sinYaw + dz * cosYaw)
}

/** A head sample in Stage space: where the eyes are, and [gaze], the unit vector they look along. */
internal data class HeadPose(val eyes: StagePoint, val gaze: StagePoint) {
    /**
     * The pose placement works from: the eyes and the heading, ignoring any pitch or roll of the head. Zero faces
     * -Z and positive values turn left, the same convention as [PlacementPose.yawRadians].
     */
    val viewer: PlacementPose get() = PlacementPose(eyes, yawRadians = atan2(-gaze.x, -gaze.z))
}

/** The direction a head with the rotation (x, y, z, w) looks along: its -Z axis, in Stage space. */
internal fun gazeDirection(x: Float, y: Float, z: Float, w: Float): StagePoint =
    StagePoint(x = -2 * (x * z + w * y), y = 2 * (w * x - y * z), z = 2 * (x * x + y * y) - 1)

/** Whether a lesson can be placed from this sample: every value finite and the eyes at a viewer's height. */
internal fun HeadPose.isUsable(): Boolean =
    listOf(eyes.x, eyes.y, eyes.z, gaze.x, gaze.y, gaze.z).all(Float::isFinite) && eyes.y in UsableEyeHeightM

/** Whether [target] lies within [IN_VIEW_RADIANS] of where this head looks. */
internal fun HeadPose.sees(target: StagePoint): Boolean {
    val dx = target.x - eyes.x
    val dy = target.y - eyes.y
    val dz = target.z - eyes.z
    val along = dx * gaze.x + dy * gaze.y + dz * gaze.z
    return along >= cos(IN_VIEW_RADIANS) * sqrt(dx * dx + dy * dy + dz * dz)
}

private fun HMDPose.toHeadPose() = HeadPose(
    eyes = StagePoint(position.x, position.y, position.z),
    gaze = gazeDirection(rotation.x, rotation.y, rotation.z, rotation.w),
)

private fun yawRotation(yawRadians: Float) = Quat(0f, sin(yawRadians / 2), 0f, cos(yawRadians / 2))

/**
 * The Stage's one reader of the viewer's head. It keeps only samples a lesson can be placed from: tracked,
 * finite and with the eyes at a viewer's height.
 */
private class ViewerReader {
    private val head = HMDTrackingProvider()

    /** The newest sample when it is valid, else null. */
    var current by mutableStateOf<HeadPose?>(null)
        private set

    /** The newest valid sample, however old. */
    private var lastValid: HeadPose? = null

    /** Tracks the head until cancelled, reading it every [HEAD_READ_INTERVAL_MS] and passing on each valid sample. */
    suspend fun follow(onValid: (HeadPose) -> Unit) {
        head.start()
        try {
            while (true) {
                val sample = read()
                current = sample
                if (sample != null) {
                    lastValid = sample
                    onValid(sample)
                }
                delay(HEAD_READ_INTERVAL_MS)
            }
        } finally {
            head.stop()
        }
    }

    /** Waits up to [HEAD_POSE_WAIT_MS] for a valid sample, then settles for the last valid one or [DefaultViewer]. */
    suspend fun awaitViewer(): PlacementPose {
        val sample = withTimeoutOrNull(HEAD_POSE_WAIT_MS) { snapshotFlow { current }.filterNotNull().first() }
        if (sample == null) {
            Log.w(TAG, "No valid head pose in $HEAD_POSE_WAIT_MS ms (tracking ${head.state}, latest ${head.latestData?.hmdPose})")
        }
        return (sample ?: lastValid)?.viewer ?: DefaultViewer
    }

    private fun read(): HeadPose? =
        head.latestData?.hmdPose?.toHeadPose()?.takeIf { head.state == DataProvider.State.STARTED && it.isUsable() }
}

/**
 * One table search per Stage visit, each started from where the viewer stands at that moment: [awaitViewer] gives
 * that pose once a valid head sample arrives or the wait for one ends.
 */
internal class TableSearch(
    private val controller: PlacementController,
    private val scope: CoroutineScope,
    private val awaitViewer: suspend () -> PlacementPose,
    private val log: (String) -> Unit = {},
) {
    val pose get() = controller.pose
    val status get() = controller.status

    /** Where the viewer stood when the latest search began, or null before the first one. */
    var origin by mutableStateOf<PlacementPose?>(null)
        private set

    private var pendingRetry: Job? = null

    suspend fun start(permissionGranted: Boolean) {
        controller.start(permissionGranted, EXCHANGE_PAIR_FOOTPRINT, newOrigin())
    }

    /** Searches again from where the viewer stands, ignoring calls until that search reaches the controller. */
    fun retry() {
        if (pendingRetry?.isActive == true) return
        pendingRetry = scope.launch { controller.retry(newOrigin()) }
    }

    /** Keeps the controller's viewer current, so a lost table falls back in front of them. */
    fun updateViewer(viewer: PlacementPose) {
        controller.updateViewer(viewer)
    }

    fun dispose() {
        controller.dispose()
    }

    private suspend fun newOrigin(): PlacementPose = awaitViewer().also { pose ->
        origin = pose
        log("Table search from $pose")
    }
}

/** Asks for spatial data as the Stage opens; a denial still places the lesson, in front of the viewer. */
@Composable
private fun rememberTableSearch(viewer: ViewerReader): TableSearch {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val search = remember(viewer) {
        TableSearch(
            controller = createTablePlacementController(scope),
            scope = scope,
            awaitViewer = viewer::awaitViewer,
            log = { message -> Log.i(TAG, message) },
        )
    }
    DisposableEffect(search) { onDispose(search::dispose) }
    LaunchedEffect(search) { viewer.follow { head -> search.updateViewer(head.viewer) } }
    LaunchedEffect(search) { search.start(permissionGranted = context.requestSpatialData()) }
    return search
}

/** True once spatial data is granted. Without an Activity to ask from, the answer is no. */
private suspend fun Context.requestSpatialData(): Boolean {
    if (checkSelfPermission(SPATIAL_DATA_PERMISSION) == PackageManager.PERMISSION_GRANTED) return true
    val registry = findActivity()?.activityResultRegistry ?: return false
    return registry.requestPermission(SPATIAL_DATA_PERMISSION)
}

private suspend fun ActivityResultRegistry.requestPermission(permission: String): Boolean {
    var launcher: ActivityResultLauncher<String>? = null
    try {
        return suspendCancellableCoroutine { continuation ->
            launcher = register(permission, ActivityResultContracts.RequestPermission()) { granted ->
                continuation.resume(granted)
            }.apply { launch(permission) }
        }
    } finally {
        launcher?.unregister()
    }
}

private tailrec fun Context.findActivity(): ComponentActivity? = when (this) {
    is ComponentActivity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/** Shows [content] on the panel [id] in Stage space at [pose] and [scale], hidden while [pose] is null. */
@Composable
private fun StagePanel(id: String, pose: PlacementPose?, scale: Float, content: @Composable () -> Unit) {
    val mount = remember { PanelMount(id) }
    val currentPose by rememberUpdatedState(pose)
    val currentScale by rememberUpdatedState(scale)
    SpatialView(
        attachments = { AttachmentPanel(id) { content() } },
        update = { stage, attachments ->
            mount.attach(stage, attachments)
            mount.moveTo(currentPose, currentScale)
        },
        initial = { stage, attachments -> mount.attach(stage, attachments) },
    )
}

/**
 * Adds the SDK panel [id] to the view once it is ready, and moves it to each new pose. The view's own space is the
 * Stage space the pair rig and the table planes use, so a pose goes in as it is: converted from the scene's world
 * space instead, the panel lands away from the lesson it belongs beside.
 */
private class PanelMount(private val id: String) {
    private var panel: Entity? = null

    fun attach(content: SpatialViewContent, attachments: SpatialViewAttachments) {
        if (panel == null) panel = attachments.entity(id)?.also { content.addEntity(it) }
    }

    fun moveTo(pose: PlacementPose?, scale: Float) {
        val panel = panel ?: return
        panel.enabled = pose != null
        if (pose == null) return
        panel.transform
            .setPosition(Vector3(pose.position.x, pose.position.y, pose.position.z))
            .setQuaternion(yawRotation(pose.yawRadians))
            .setScaleVector(Vector3(scale, scale, scale))
    }
}

private val Entity.transform: TransformComponent
    get() = checkNotNull(components[TransformComponent::class.java])
