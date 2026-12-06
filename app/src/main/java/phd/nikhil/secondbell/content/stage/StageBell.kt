package phd.nikhil.secondbell.content.stage

import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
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

/**
 * The exchange bell, heard from the pause stand as its auction reopens. The sound is loaded when
 * the Stage opens, so the first ring is on time, and the source is an object audio component on the
 * stand's anchor, so the bell comes from the stand and fades with distance.
 */
class StageBell {
    private var sound: AudioResource? = null
    private var anchor: Entity? = null
    private var player: AudioPlayerController? = null

    fun onLoaded(sound: AudioResource) {
        this.sound = sound
        prepareWhenReady()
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
            Log.w(TAG, "Bell not ready: the sound or the pause stand anchor is missing")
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
        if (player == null) player = anchor.prepareAudio(sound)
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
        }
    }
    DisposableEffect(bell) { onDispose(bell::release) }
    return bell
}
