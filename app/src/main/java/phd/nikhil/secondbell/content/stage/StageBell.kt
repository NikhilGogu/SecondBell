package phd.nikhil.secondbell.content.stage

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.pico.spatial.core.ecs.Entity
import com.pico.spatial.core.ecs.LoadType
import com.pico.spatial.core.ecs.ObjectAudioComponent
import com.pico.spatial.core.ecs.audio.AudioPlayerController
import com.pico.spatial.core.ecs.resource.AudioResource
import com.pico.spatial.core.ecs.resource.ResourceLoadingException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "StageBell"

/** Synthesised by tools/synth_bell.py. */
private const val BELL_PATH = "asset://audio/exchange_bell.wav"
private const val BELL_NAME = "exchange_bell"

/** How far the bell has got towards its first ring. */
enum class BellState {
    /** The sound is loading, or the pause stand has not entered the scene yet. */
    Loading,

    /** Prepared on the pause stand, so a ring plays at once. */
    Ready,

    /** The sound could not be loaded or prepared in time, so every reopening stays silent. */
    Silent,
}

/**
 * The exchange bell, heard from the pause stand as its auction reopens. The sound is loaded when
 * the Stage opens, so the first ring is on time, and the source is an object audio component on the
 * stand's anchor, so the bell comes from the stand and fades with distance.
 */
class StageBell {
    private var sound: AudioResource? = null
    private var anchor: Entity? = null
    private var player: AudioPlayerController? = null

    /**
     * Loading until the bell is ready or known to stay silent. Stage playback waits for it to settle, and
     * [stopWaiting] ends that wait.
     */
    var state by mutableStateOf(BellState.Loading)
        private set

    fun onLoaded(sound: AudioResource) {
        this.sound = sound
        prepareWhenReady()
    }

    /** A failed load is final, so the lesson plays on without the bell. */
    fun onLoadFailed() {
        state = BellState.Silent
    }

    /** Gives up on a bell still loading: it stays silent, and a sound or stand that arrives later is ignored. */
    fun stopWaiting() {
        if (state == BellState.Loading) state = BellState.Silent
    }

    /** Makes [entity] the source of the bell. */
    fun attachTo(entity: Entity) {
        entity.components.set(ObjectAudioComponent())
        anchor = entity
        prepareWhenReady()
    }

    fun ring() {
        val player = player
        if (player == null) {
            Log.w(TAG, "Bell not rung: $state")
            return
        }
        if (player.isPlaying()) player.stop()
        player.play()
        Log.i(TAG, "Bell rang from the pause stand")
    }

    fun release() {
        player?.run {
            stop()
            close()
        }
        sound?.close()
        player = null
        sound = null
        anchor = null
    }

    private fun prepareWhenReady() {
        val sound = sound ?: return
        val anchor = anchor ?: return
        if (state != BellState.Loading) return
        val prepared = anchor.prepareAudio(sound)
        if (prepared.valid) {
            player = prepared
            state = BellState.Ready
        } else {
            prepared.close()
            state = BellState.Silent
            Log.e(TAG, "The bell could not be prepared on the pause stand, so the reopening stays silent")
        }
    }
}

/** A bell that loads with the calling composable and is stopped and released when it leaves. */
@Composable
fun rememberStageBell(): StageBell {
    val bell = remember { StageBell() }
    LaunchedEffect(bell) {
        try {
            bell.onLoaded(withContext(Dispatchers.IO) { AudioResource.load(BELL_NAME, BELL_PATH, LoadType.FROM_ASSETS) })
        } catch (e: ResourceLoadingException) {
            Log.e(TAG, "The bell could not be loaded, so the reopening stays silent", e)
            bell.onLoadFailed()
        }
    }
    DisposableEffect(bell) { onDispose(bell::release) }
    return bell
}
