package com.skeler.scanely.audit

import android.Manifest
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.net.Uri
import android.print.PrintManager
import android.util.Log
import androidx.compose.material3.Text
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import com.skeler.scanely.core.common.UriNames
import com.skeler.scanely.docchat.presentation.screen.BLOCK_GAP
import com.skeler.scanely.docchat.presentation.screen.LIST_GAP
import com.skeler.scanely.ui.components.printHtml
import com.skeler.scanely.ui.components.rememberResolved
import java.util.Collections
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.skeler.scanely.core.text.MdBlock
import com.skeler.scanely.core.transcribe.AudioRecorder
import com.skeler.scanely.docchat.presentation.screen.replyBlockItems
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class RecorderAndChatDeviceTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    // The test phone sits on a secure lock screen; the host activity shows over it instead.
    @Before
    fun showOverLockScreen() {
        compose.activityRule.scenario.onActivity {
            it.setShowWhenLocked(true)
            it.setTurnScreenOn(true)
        }
    }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    /** The longest the main looper went without running a 2 ms heartbeat while [block] ran. */
    private class MainStallProbe {
        private val handler = Handler(Looper.getMainLooper())
        private var last = 0L
        var worstMs = 0L
        private var running = false
        private val beat = object : Runnable {
            override fun run() {
                val now = SystemClock.uptimeMillis()
                if (last != 0L) worstMs = maxOf(worstMs, now - last)
                last = now
                if (running) handler.postDelayed(this, 2)
            }
        }

        fun start() {
            last = 0L
            worstMs = 0L
            running = true
            handler.post(beat)
        }

        fun stop() {
            running = false
        }
    }

    @Test
    fun recorderRapidStartStopAndANormalRecordingThatPlays() = runBlocking<Unit> {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        // The compose host activity puts the app in the foreground, which the microphone service needs.
        compose.setContent { }
        val recorder = AudioRecorder(context)
        val probe = MainStallProbe()
        withContext(Dispatchers.Main) {
            delay(500)
            val slowMessages = mutableListOf<String>()
            var dispatchStart = 0L
            var dispatching = ""
            Looper.getMainLooper().setMessageLogging { line ->
                if (line.startsWith(">>>>>")) {
                    dispatchStart = SystemClock.uptimeMillis()
                    dispatching = line
                } else if (line.startsWith("<<<<<")) {
                    val took = SystemClock.uptimeMillis() - dispatchStart
                    if (took >= 10) slowMessages += "$took ms: ${dispatching.take(160)}"
                }
            }
            probe.start()
            repeat(10) {
                val started = async { recorder.start() }
                val stopped = async { recorder.stop() }
                assertTrue(started.await())
                stopped.await()?.delete()
            }
            probe.stop()
            Looper.getMainLooper().setMessageLogging(null)
            note("rapid start/stop x10: worst main stall ${probe.worstMs} ms")
            slowMessages.forEach { note("  slow main message $it") }
            assertTrue(recorder.state.value is AudioRecorder.State.Idle)
            assertTrue(!recorder.isRecording)

            assertTrue(recorder.start())
            delay(1_500)
            recorder.pause()
            assertTrue((recorder.state.value as AudioRecorder.State.Recording).paused)
            delay(500)
            recorder.resume()
            delay(1_500)
            val level = (recorder.state.value as AudioRecorder.State.Recording).elapsedMs
            assertTrue("elapsed $level", level in 2_500..4_500)
            probe.start()
            val stopStarted = SystemClock.uptimeMillis()
            val file: File? = recorder.stop()
            val stopTook = SystemClock.uptimeMillis() - stopStarted
            probe.stop()
            note("stop of a 3 s recording: suspended $stopTook ms, worst main stall ${probe.worstMs} ms")
            assertNotNull(file)
            val durationMs = MediaMetadataRetriever().run {
                setDataSource(file!!.path)
                extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong().also { release() }
            }
            val player = MediaPlayer().apply { setDataSource(file!!.path); prepare() }
            val playable = player.duration
            player.release()
            note("recording ${file!!.length()} bytes, $durationMs ms, player $playable ms")
            assertTrue(durationMs in 2_500..4_500)
            assertTrue(playable > 2_000)
            file.delete()

            assertTrue(recorder.start())
            delay(300)
            recorder.discard()
            assertTrue(recorder.state.value is AudioRecorder.State.Idle)
        }

        // Baseline: what the same MediaRecorder calls cost when made on the main thread directly.
        val baseline = withContext(Dispatchers.Main) { mainThreadRecorderCostMs() }
        note("baseline: prepare+start ${baseline.first} ms, stop+release ${baseline.second} ms on main")
    }

    private suspend fun mainThreadRecorderCostMs(): Pair<Long, Long> {
        val file = File(context.cacheDir, "baseline.m4a")
        val recorder = MediaRecorder(context)
        val t0 = SystemClock.uptimeMillis()
        recorder.setAudioSource(MediaRecorder.AudioSource.MIC)
        recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
        recorder.setAudioChannels(1)
        recorder.setAudioSamplingRate(16_000)
        recorder.setAudioEncodingBitRate(32_000)
        recorder.setOutputFile(file.path)
        recorder.prepare()
        recorder.start()
        val started = SystemClock.uptimeMillis() - t0
        delay(1_000)
        val t1 = SystemClock.uptimeMillis()
        recorder.stop()
        recorder.release()
        val stopped = SystemClock.uptimeMillis() - t1
        file.delete()
        return started to stopped
    }

    @Test
    fun longReplyComposesOnlyTheBlocksOnScreenInOrder() {
        val blocks = (1..200).map { MdBlock.Paragraph(listOf("Block $it")) }
        val state = androidx.compose.foundation.lazy.LazyListState()
        compose.setContent {
            LazyColumn(Modifier.height(400.dp), state = state, reverseLayout = true) {
                replyBlockItems("m", blocks, firstIndex = 0)
            }
        }
        compose.waitForIdle()
        val present = (1..200).count { n ->
            compose.onAllNodes(androidx.compose.ui.test.hasText("Block $n", substring = false)).fetchSemanticsNodes().isNotEmpty()
        }
        note("composed blocks on first frame: $present of 200")
        assertTrue("only on-screen blocks are composed, got $present", present < 40)
        // Reversed list: the reply's last block is at the bottom, earlier ones above it.
        val bottom = compose.onNodeWithText("Block 200").fetchSemanticsNode().boundsInRoot
        val above = compose.onNodeWithText("Block 199").fetchSemanticsNode().boundsInRoot
        assertTrue(above.top < bottom.top)
        runBlocking { withContext(Dispatchers.Main) { state.scrollToItem(199) } }
        compose.waitForIdle()
        compose.onNodeWithText("Block 1").fetchSemanticsNode()
        assertEquals(true, compose.onAllNodes(androidx.compose.ui.test.hasText("Block 200")).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun splitReplyBlocksKeepTheReplysOwnGapInsideTheListsWiderOne() {
        val blocks = (1..30).map { MdBlock.Paragraph(listOf("Block $it")) }
        compose.setContent {
            LazyColumn(
                Modifier.height(400.dp),
                reverseLayout = true,
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(LIST_GAP)
            ) {
                replyBlockItems("m", blocks, firstIndex = 0)
            }
        }
        compose.waitForIdle()
        val lower = compose.onNodeWithText("Block 30").fetchSemanticsNode().boundsInRoot
        val upper = compose.onNodeWithText("Block 29").fetchSemanticsNode().boundsInRoot
        val gapDp = (lower.top - upper.bottom) / context.resources.displayMetrics.density
        note("gap between split reply blocks: $gapDp dp (list gap ${LIST_GAP.value}, reply gap ${BLOCK_GAP.value})")
        assertEquals(BLOCK_GAP.value, gapDp, 1f)
    }

    @Test
    fun longReplyParsedOffMainStillRendersItsFormatting() {
        val text = "## Long heading\n\n" + "A paragraph with **bold** words. ".repeat(400)
        compose.setContent { com.skeler.scanely.docchat.presentation.screen.MarkdownText(text) }
        compose.waitUntil(5_000) {
            compose.onAllNodes(androidx.compose.ui.test.hasText("Long heading")).fetchSemanticsNodes().isNotEmpty()
        }
        assertTrue(compose.onAllNodes(androidx.compose.ui.test.hasText("## Long heading", substring = true)).fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun markdownParseCostByLength() {
        val unit = "## Heading\n\nSome **bold** and *italic* text with a [link](https://example.com) and `code`.\n" +
            "- item one\n- item two\n\n| a | b |\n| --- | --- |\n| 1 | 2 |\n\n"
        for (chars in listOf(2_000, 10_000, 50_000, 200_000)) {
            val text = unit.repeat(chars / unit.length + 1).take(chars)
            repeat(5) { com.skeler.scanely.core.text.MarkdownParser.parse(text) }
            val t0 = System.nanoTime()
            repeat(10) { com.skeler.scanely.core.text.MarkdownParser.parse(text) }
            note("markdown parse $chars chars: ${(System.nanoTime() - t0) / 10 / 1_000} us")
        }
    }

    @Test
    fun displayNameResolvesOncePerPickAndTheLatestPickWins() = runBlocking<Unit> {
        val slow = Uri.parse("content://audit/slow")
        val fast = Uri.parse("content://audit/fast")
        val calls = Collections.synchronizedList(mutableListOf<Pair<Uri, Boolean>>())
        val shown = Collections.synchronizedList(mutableListOf<String?>())
        var uri by mutableStateOf<Uri?>(slow)
        var unrelated by mutableStateOf(0)
        compose.setContent {
            val name = rememberResolved(uri) {
                calls += it to (Looper.myLooper() == Looper.getMainLooper())
                withContext(Dispatchers.IO) {
                    Thread.sleep(if (it == slow) 800 else 50)
                    it.lastPathSegment + ".pdf"
                }
            }
            Text("pick $unrelated")
            SideEffect { shown += name }
        }
        compose.waitForIdle()
        compose.runOnIdle { uri = fast }
        repeat(5) { compose.runOnIdle { unrelated++ } }
        delay(1_500)
        compose.waitForIdle()
        note("display name calls=${calls.map { it.first.lastPathSegment }} shown=${shown.distinct()}")
        assertEquals(listOf(slow, fast), calls.map { it.first })
        assertEquals("fast.pdf", shown.last())
        assertTrue("the slow pick's name never showed", "slow.pdf" !in shown)

        // The real lookup, on a real provider, from the main thread.
        val file = File(context.cacheDir, "pdf-tools/Audit name.pdf").apply { parentFile?.mkdirs(); writeText("x") }
        val real = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)
        val name = withContext(Dispatchers.Main) { UriNames.displayNameOffMain(context, real) }
        assertEquals("Audit name.pdf", name)
    }

    @Test
    fun realPrintPreviewHoldsTheWebViewUntilClosedThenReleasesItOnce() = runBlocking<Unit> {
        compose.setContent { }
        val activity = compose.activity
        val view = withContext(Dispatchers.Main) { CountingWebView(activity) }
        withContext(Dispatchers.Main) {
            printHtml(view, "<h1>Audit print</h1><p>preview</p>", "audit_preview") { adapter ->
                activity.getSystemService(PrintManager::class.java).print("audit_preview", adapter, null)
            }
        }
        delay(4_000)
        val listed = shell("dumpsys print").contains("audit_preview")
        val top = shell("dumpsys activity activities").lineSequence().firstOrNull { "topResumedActivity" in it }?.trim()
        note("print preview: job listed=$listed, top=$top, destroyed while open=${view.destroyed}")
        assertTrue(listed)
        assertEquals(0, view.destroyed)
        shell("input keyevent KEYCODE_BACK")
        val deadline = SystemClock.uptimeMillis() + 15_000
        while (view.destroyed == 0 && SystemClock.uptimeMillis() < deadline) delay(200)
        delay(1_000)
        note("print preview closed: destroyed=${view.destroyed}")
        assertEquals(1, view.destroyed)
    }

    private class CountingWebView(context: android.content.Context) : android.webkit.WebView(context) {
        @Volatile
        var destroyed = 0

        override fun destroy() {
            destroyed++
            super.destroy()
        }
    }

    private fun shell(command: String): String =
        instrumentation.uiAutomation.executeShellCommand(command).let { fd ->
            android.os.ParcelFileDescriptor.AutoCloseInputStream(fd).bufferedReader().use { it.readText() }
        }

    // One UI drops app Log.i lines; the numbers go to a file read with run-as.
    private fun note(line: String) {
        Log.i("AuditTest", line)
        File(context.filesDir, "audit.log").appendText(line + "\n")
    }
}
