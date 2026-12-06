package phd.nikhil.secondbell.content.stage

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pico.spatial.core.container.SpatialViewContent
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.TransformComponent
import com.pico.spatial.core.math.Quat
import com.pico.spatial.core.math.Vector3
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
import kotlin.math.sin

/** ID of the Full Space Stage that puts the lesson on a real table. */
const val EXCHANGE_STAGE_ID = "ExchangeStage"

private const val SPATIAL_DATA_PERMISSION = "com.picovr.permission.SPATIAL_DATA"

/** How long the table search waits for head tracking before assuming [DefaultViewer]. */
private const val HEAD_POSE_WAIT_MS = 1_000L

/** A viewer at the Stage origin, eyes 1.6 m up, facing -Z: used only when head tracking stays silent. */
private val DefaultViewer = PlacementPose(StagePoint(0f, 1.6f, 0f), yawRadians = 0f)

private const val CONTROL_CARD_ID = "StageControlCard"

/** The card is laid out as wide as Home's controls, so they wrap the same way on both surfaces... */
private val ControlCardLayoutWidth = 900.dp

/** ...and shown this wide, small enough to stand beside the lesson inside the default field of view. */
internal const val CARD_WIDTH_M = 0.38f

/** The card stands this far left of the lesson's footprint... */
internal const val CARD_GAP_M = 0.06f

/** ...this far above the surface the lesson stands on, or below the base of a floating lesson... */
internal const val CARD_LIFT_M = 0.02f

/** ...turned this far (35 degrees) towards a viewer in front of the lesson. */
internal const val CARD_TURN_RADIANS = 0.61f

/** While the search runs, its card floats this far ahead of the viewer and this far below the eyes. */
internal const val SEARCH_CARD_DISTANCE_M = 0.9f
internal const val SEARCH_CARD_DROP_M = 0.25f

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
 * table fits, with the lesson controls beside it. While the Stage is open it drives the shared
 * lesson, and the pause stand rings the exchange bell at each live reopening. [onShowReceipt] asks
 * for the app's one receipt window.
 */
@Composable
fun StageHost(onShowReceipt: () -> Unit) {
    val session = LocalLessonSession.current
    val bell = rememberStageBell()
    ClaimLessonSurface(session)
    LessonPlaybackDriver(session, LessonSurface.STAGE, onReopen = bell::ring)

    val search = rememberTableSearch()
    val rigPose by search.pose.collectAsState()
    val status by search.status.collectAsState()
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
 * The control card: on the table beside a lesson standing there, under a lesson that floats in front
 * of the viewer, and ahead of the viewer while the search runs.
 */
@Composable
private fun StageControls(
    session: LessonSession,
    rigPose: PlacementPose?,
    status: PlacementStatus,
    search: TableSearch,
    onShowReceipt: () -> Unit,
) {
    val metersPerDp = LocalPhysicalLengthConverter.current.dpToLength(1.dp, LengthUnit.Meters)
    val cardScale = CARD_WIDTH_M / (ControlCardLayoutWidth.value * metersPerDp)
    var cardHeightM by remember { mutableFloatStateOf(0f) }
    val cardPose = when {
        rigPose == null -> search.origin?.let(::cardAhead)
        status is PlacementStatus.Table -> cardBeside(rigPose, EXCHANGE_PAIR_FOOTPRINT, cardHeightM)
        else -> cardBelow(rigPose, EXCHANGE_PAIR_FOOTPRINT, cardHeightM)
    }
    // The panel's content can outlive this composition's lambdas, so it reads its inputs as state.
    val currentStatus by rememberUpdatedState(status)
    val placed by rememberUpdatedState(rigPose != null)
    val scope = rememberCoroutineScope()
    StagePanel(pose = cardPose, scale = cardScale) {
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

@Composable
private fun PlacementNote(text: String) {
    Text(
        text = text,
        style = PicoTheme.typography.bodyLarge,
        modifier = Modifier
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

/**
 * The card's pose beside the left stand, away from the pause stand's shelf: its right edge
 * [CARD_GAP_M] clear of the footprint's front-left corner, so the lesson never hides it, and turned
 * [CARD_TURN_RADIANS] towards the viewer.
 */
internal fun cardBeside(rig: PlacementPose, footprint: Footprint, cardHeightM: Float): PlacementPose {
    val halfWidth = CARD_WIDTH_M / 2
    val centre = StagePoint(
        x = -(footprint.widthM / 2 + CARD_GAP_M + halfWidth * cos(CARD_TURN_RADIANS)),
        y = CARD_LIFT_M + cardHeightM / 2,
        z = footprint.depthM / 2 + halfWidth * sin(CARD_TURN_RADIANS),
    )
    return PlacementPose(rig.toStage(centre), rig.yawRadians + CARD_TURN_RADIANS)
}

/**
 * The card's pose under a lesson that floats in front of the viewer: centred, level with the
 * footprint's front edge and its top edge [CARD_LIFT_M] below the base. A floating lesson stands
 * close, so beside it the card would leave the default field of view; below, it covers nothing.
 */
internal fun cardBelow(rig: PlacementPose, footprint: Footprint, cardHeightM: Float): PlacementPose =
    PlacementPose(rig.toStage(StagePoint(0f, -(CARD_LIFT_M + cardHeightM / 2), footprint.depthM / 2)), rig.yawRadians)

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

/**
 * The heading of the rotation (x, y, z, w) about +Y, ignoring any pitch or roll of the head. Zero
 * faces -Z and positive values turn left, the same convention as [PlacementPose.yawRadians].
 */
internal fun headingYaw(x: Float, y: Float, z: Float, w: Float): Float =
    atan2(2 * (x * z + w * y), 1 - 2 * (x * x + y * y))

private fun HMDPose.toViewerPose() = PlacementPose(
    position = StagePoint(position.x, position.y, position.z),
    yawRadians = headingYaw(rotation.x, rotation.y, rotation.z, rotation.w),
)

private fun yawRotation(yawRadians: Float) = Quat(0f, sin(yawRadians / 2), 0f, cos(yawRadians / 2))

/** One table search per Stage visit, each started from where the viewer stands at that moment. */
private class TableSearch(private val controller: PlacementController) {
    private val head = HMDTrackingProvider()

    val pose get() = controller.pose
    val status get() = controller.status

    /** Where the viewer stood when the latest search began, or null before the first one. */
    var origin by mutableStateOf<PlacementPose?>(null)
        private set

    suspend fun start(permissionGranted: Boolean) {
        head.start()
        // The flow may only report changes, so a still head can leave its first sample in latestData.
        val sample = withTimeoutOrNull(HEAD_POSE_WAIT_MS) { head.dataFlow.first() } ?: head.latestData
        val viewer = sample?.hmdPose?.toViewerPose() ?: DefaultViewer
        origin = viewer
        controller.start(permissionGranted, EXCHANGE_PAIR_FOOTPRINT, viewer)
    }

    fun retry() {
        val viewer = head.latestData?.hmdPose?.toViewerPose() ?: DefaultViewer
        origin = viewer
        controller.retry(viewer)
    }

    fun dispose() {
        controller.dispose()
        head.stop()
    }
}

/** Asks for spatial data as the Stage opens; a denial still places the lesson, in front of the viewer. */
@Composable
private fun rememberTableSearch(): TableSearch {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val search = remember { TableSearch(createTablePlacementController(scope)) }
    DisposableEffect(search) { onDispose(search::dispose) }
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

/** Shows [content] on one panel in Stage space at [pose] and [scale], hidden while [pose] is null. */
@Composable
private fun StagePanel(pose: PlacementPose?, scale: Float, content: @Composable () -> Unit) {
    val mount = remember { PanelMount() }
    DisposableEffect(mount) { onDispose(mount::destroy) }
    val currentPose by rememberUpdatedState(pose)
    val currentScale by rememberUpdatedState(scale)
    SpatialView(
        attachments = { AttachmentPanel(CONTROL_CARD_ID) { content() } },
        update = { stage, attachments ->
            mount.attach(stage, attachments)
            mount.moveTo(currentPose, currentScale)
        },
        initial = { stage, attachments -> mount.attach(stage, attachments) },
    )
}

/** Adds the card's SDK panel to the view once it is ready, and moves it to each new pose. */
private class PanelMount {
    /** An untransformed sibling of the panel that converts Stage-space poses into the view's space. */
    private val frame = Entity()
    private var panel: Entity? = null
    private var added = false

    fun attach(content: SpatialViewContent, attachments: SpatialViewAttachments) {
        if (!added) {
            content.addEntity(frame)
            added = true
        }
        if (panel == null) panel = attachments.entity(CONTROL_CARD_ID)?.also { content.addEntity(it) }
    }

    fun moveTo(pose: PlacementPose?, scale: Float) {
        val panel = panel ?: return
        panel.enabled = pose != null
        if (pose == null) return
        val position = Vector3(pose.position.x, pose.position.y, pose.position.z)
        panel.transform
            .setPosition(frame.convertPositionFrom(position, null))
            .setQuaternion(frame.convertRotationFrom(yawRotation(pose.yawRadians), null))
            .setScaleVector(Vector3(scale, scale, scale))
    }

    fun destroy() {
        frame.destroy()
    }
}

private val Entity.transform: TransformComponent
    get() = checkNotNull(components[TransformComponent::class.java])
