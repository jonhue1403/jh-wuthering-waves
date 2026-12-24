package com.jh.wuwa.runtime

import android.content.Context
import android.os.SystemClock
import com.jh.wuwa.core.ColorFrame
import com.jh.wuwa.core.ScreenEchoes
import com.jh.wuwa.core.SenseRequest
import com.jh.wuwa.core.Senses
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Fake recogniser. Tests cannot load the Android model binaries, so the reader is replaced. */
private class FakeReader(
    private val behaviour: (ColorFrame, SenseRequest) -> Senses,
) : ScreenReader {
    val reads = AtomicInteger()
    val closes = AtomicInteger()

    override fun read(frame: ColorFrame, request: SenseRequest): Senses {
        reads.incrementAndGet()
        return behaviour(frame, request)
    }

    override fun close() {
        closes.incrementAndGet()
    }
}

private data class Reply(val senses: Senses?, val failure: String?)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PerceptionTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val original = Perception.createReader

    @After
    fun restoreReader() {
        Perception.createReader = original
        Perception.release()
        awaitIdle()
    }

    private fun frame() = ColorFrame(4, 4, IntArray(16) { 0xFF000000.toInt() }, SystemClock.elapsedRealtime())

    private fun awaitIdle() {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30)
        while (!Perception.idle) {
            if (System.nanoTime() > deadline) fail("Perception stayed busy")
            Thread.sleep(5)
        }
    }

    /** Submits one image and waits for whichever callback answers it. */
    private fun submitAndAwait(request: SenseRequest = SenseRequest(text = true)): Reply {
        val replies = LinkedBlockingQueue<Reply>()
        Perception.submit(
            context, frame(), request,
            onResult = { replies.put(Reply(it, null)) },
            onFailure = { replies.put(Reply(null, it)) },
        )
        val reply = replies.poll(30, TimeUnit.SECONDS) ?: throw AssertionError("No answer from Perception")
        awaitIdle()
        return reply
    }

    private fun readerReturning(senses: Senses = Senses.NONE) = FakeReader { _, _ -> senses }

    @Test
    fun imagesOfferedWhileBusyAreDroppedNotQueued() {
        val gate = CountDownLatch(1)
        val entered = CountDownLatch(1)
        val reader = FakeReader { _, _ ->
            entered.countDown()
            assertTrue("Test gate never opened", gate.await(30, TimeUnit.SECONDS))
            Senses.NONE
        }
        Perception.createReader = { reader }
        val first = LinkedBlockingQueue<Reply>()
        Perception.submit(context, frame(), SenseRequest(text = true),
            onResult = { first.put(Reply(it, null)) }, onFailure = { first.put(Reply(null, it)) })
        assertTrue(entered.await(30, TimeUnit.SECONDS))
        assertFalse(Perception.idle)

        val droppedCalls = AtomicInteger()
        repeat(3) {
            Perception.submit(context, frame(), SenseRequest(text = true),
                onResult = { droppedCalls.incrementAndGet() }, onFailure = { droppedCalls.incrementAndGet() })
        }
        gate.countDown()

        assertNotNull(first.poll(5, TimeUnit.SECONDS))
        awaitIdle()
        Thread.sleep(100)
        assertEquals("Offers made while busy must not be answered later", 0, droppedCalls.get())
        assertEquals("Only the first image may be read", 1, reader.reads.get())
    }

    @Test
    fun resultsArriveThroughTheResultCallback() {
        val expected = Senses(echoes = ScreenEchoes(emptyList(), 42L))
        Perception.createReader = { readerReturning(expected) }
        val reply = submitAndAwait()
        assertEquals(expected, reply.senses)
        assertNull(reply.failure)
    }

    @Test
    fun theReaderIsCreatedOnceAndReusedForLaterImages() {
        val creations = AtomicInteger()
        val reader = readerReturning()
        Perception.createReader = {
            creations.incrementAndGet()
            reader
        }
        repeat(3) { submitAndAwait() }
        assertEquals(1, creations.get())
        assertEquals(3, reader.reads.get())
        assertEquals(0, reader.closes.get())
    }

    @Test
    fun releaseClosesTheReaderAndTheNextImageCreatesANewOne() {
        val readers = mutableListOf<FakeReader>()
        Perception.createReader = { readerReturning().also { readers += it } }
        submitAndAwait()
        assertEquals(1, readers.size)

        Perception.release()
        // The worker is single-threaded, so this image runs after the release has closed the reader.
        assertNotNull(submitAndAwait().senses)
        assertEquals(1, readers[0].closes.get())
        assertEquals(2, readers.size)
        assertEquals(1, readers[1].reads.get())
        assertEquals(0, readers[1].closes.get())
    }

    @Test
    fun anExceptionBecomesAReadableFailureAndTheNextImageStillWorks() {
        var failNext = true
        val healthy = Senses(echoes = ScreenEchoes(emptyList(), 7L))
        Perception.createReader = {
            FakeReader { _, _ ->
                if (failNext) {
                    failNext = false
                    throw IllegalStateException("Text model input was empty")
                }
                healthy
            }
        }
        val failed = submitAndAwait()
        assertEquals("Text model input was empty", failed.failure)
        assertNull(failed.senses)
        assertEquals(healthy, submitAndAwait().senses)
    }

    @Test
    fun anExceptionWithoutAMessageIsNamedByItsClass() {
        Perception.createReader = { FakeReader { _, _ -> throw RuntimeException() } }
        assertEquals("RuntimeException", submitAndAwait().failure)
    }

    @Test
    fun aLinkageErrorBecomesAProcessorMessageAndTheNextImageStillWorks() {
        var broken = true
        Perception.createReader = {
            FakeReader { _, _ ->
                if (broken) { broken = false; throw UnsatisfiedLinkError("libonnxruntime.so missing") }
                Senses.NONE
            }
        }
        assertEquals(
            "this phone's processor is not supported (UnsatisfiedLinkError)",
            submitAndAwait().failure,
        )
        assertEquals(Senses.NONE, submitAndAwait().senses)
    }

    @Test
    fun outOfMemoryBecomesAReadableFailureAndTheNextImageStillWorks() {
        var starved = true
        Perception.createReader = {
            FakeReader { _, _ ->
                if (starved) { starved = false; throw OutOfMemoryError("Java heap space") }
                Senses.NONE
            }
        }
        assertEquals("not enough free memory", submitAndAwait().failure)
        assertEquals(Senses.NONE, submitAndAwait().senses)
    }

    @Test
    fun aFailingReaderCreationIsReportedAndRetriedOnTheNextImage() {
        var attempts = 0
        Perception.createReader = {
            attempts++
            if (attempts == 1) throw IllegalStateException("Model file is missing")
            readerReturning()
        }
        assertEquals("Model file is missing", submitAndAwait().failure)
        assertEquals(Senses.NONE, submitAndAwait().senses)
        assertEquals(2, attempts)
    }

    @Test
    fun aLinkageErrorWhileCreatingTheReaderIsAlsoReadable() {
        var attempts = 0
        Perception.createReader = {
            attempts++
            if (attempts == 1) throw UnsatisfiedLinkError("no native code")
            readerReturning()
        }
        assertEquals(
            "this phone's processor is not supported (UnsatisfiedLinkError)",
            submitAndAwait().failure,
        )
        assertEquals(Senses.NONE, submitAndAwait().senses)
    }

    @Test
    fun aFailureFreesTheBusyFlagSoTheNextOfferIsAccepted() {
        Perception.createReader = { FakeReader { _, _ -> throw OutOfMemoryError() } }
        assertEquals("not enough free memory", submitAndAwait().failure)
        assertTrue(Perception.idle)
        assertEquals("not enough free memory", submitAndAwait().failure)
    }
}
