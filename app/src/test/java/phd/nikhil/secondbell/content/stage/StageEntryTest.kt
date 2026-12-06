package phd.nikhil.secondbell.content.stage

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test

class StageEntryTest {
    private val entry = StageEntry()
    private var requests = 0

    private suspend fun tap(allowed: Boolean = true) = entry.enter {
        requests++
        allowed
    }

    @Test
    fun `taps while the Stage opens send one request`() = runBlocking {
        val answer = CompletableDeferred<Boolean>()
        val opening = launch(start = CoroutineStart.UNDISPATCHED) {
            entry.enter {
                requests++
                answer.await()
            }
        }
        tap()
        tap()
        answer.complete(true)
        opening.join()
        assertEquals(1, requests)
    }

    @Test
    fun `an open Stage ignores taps until it closes`() = runBlocking {
        tap()
        tap()
        assertEquals(1, requests)
        entry.onStageClosed()
        tap()
        assertEquals(2, requests)
    }

    @Test
    fun `a refused Stage can be asked for again`() = runBlocking {
        tap(allowed = false)
        tap()
        assertEquals(2, requests)
    }

    @Test
    fun `a request that throws can be retried`() = runBlocking {
        runCatching { entry.enter { requests++; error("Stage service unavailable") } }
        tap()
        assertEquals(2, requests)
    }

    @Test
    fun `a Stage the system shows before its request returns stays open`() = runBlocking {
        entry.enter {
            requests++
            entry.onStageOpened()
            false
        }
        tap()
        assertEquals(1, requests)
    }
}
