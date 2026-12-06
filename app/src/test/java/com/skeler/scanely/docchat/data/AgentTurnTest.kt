package com.skeler.scanely.docchat.data

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import com.skeler.scanely.core.ai.FatalAiException
import com.skeler.scanely.core.ai.custom.OwnModelDto
import com.skeler.scanely.core.network.ApiJson
import com.skeler.scanely.core.network.LocalWorker
import com.skeler.scanely.testing.EnglishStrings
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Retrofit
import retrofit2.http.Header
import java.net.InetSocketAddress

/** The agent's routing rule, its steps, and following a turn against a local Worker. */
class AgentTurnTest {
    private val worker = LocalWorker()

    @After fun tearDown() = worker.close()

    private val api =
        Retrofit.Builder()
            .baseUrl(worker.baseUrl)
            .addConverterFactory(ApiJson.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(ChatSyncApi::class.java)
    private val client = AgentClient(EnglishStrings.context(), api, api)

    private fun request(
        hasDocument: Boolean = false,
        hasPhoto: Boolean = false,
        templateId: String? = null,
        sourceText: String? = null,
        priorDesignId: String? = null
    ) = RequestEntity(
        replyId = "r", chatId = "c", turnId = "t", prompt = "A report", sourceText = sourceText,
        priorDesignId = priorDesignId, templateId = templateId, ocrReceipt = null, hasDocument = hasDocument,
        hasPhoto = hasPhoto, requestKey = "k", keyCreatedAt = 0
    )

    private val own = OwnModelDto("openai", "https://endpoint.example/chat", "m", mapOf("x-api-key" to "private"))

    @Test fun `own turn starts preserve the custom daily cap refusal`() = runBlocking {
        val message = "You reached today's limit of 100 custom-endpoint turns."
        worker.route("/v1/agent/turns") { 429 to """{"error":{"code":"rate_limited","message":"$message"}}""" }
        try {
            client.start(AgentTurnRequest("c", "hi", emptyList(), ownModel = own), "key")
            fail("expected a refusal")
        } catch (error: FatalAiException) {
            assertEquals("rate_limited", error.result.code)
            assertEquals(message, error.result.message)
        }
    }

    @Test fun `a daily cap refusal on Scanly's model reaches the user as the server wrote it`() = runBlocking {
        val message = "You reached today's limit of 100 Document Agent messages. They come back in about 5 hours."
        // Byte for byte what messageLimit(...).toResponse() in worker/src/agent-store.ts sends.
        worker.route("/v1/agent/turns") {
            429 to """{"error":{"code":"rate_limited","message":"$message","limit":100,"window":"day","resetsAt":1796601600000}}"""
        }
        try {
            client.start(AgentTurnRequest("c", "hi", emptyList()), "key")
            fail("expected a refusal")
        } catch (error: FatalAiException) {
            // AgentTurns.runAgentTurn writes exactly this as the reply.
            assertEquals(ErrorBody(message, retryable = true, code = "rate_limited"), error.result.toReplyBody())
        }
    }

    @Test fun `only a confirmed terminal own-model error unconditionally needs a fresh operation key`() {
        val failed = ErrorBody("bad key", code = "own_model_error", agentTurnId = "accepted")
        assertEquals("retry-accepted", failed.ownModelRetryKey)
        assertEquals(null, failed.copy(code = null).ownModelRetryKey)
        assertEquals(null, failed.copy(agentTurnId = null).ownModelRetryKey)
    }

    @Test fun `an own turn body cannot follow a redirect`() = runBlocking {
        val redirect = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        redirect.createContext("/") {
            it.responseHeaders.add("Location", "${worker.baseUrl}relocated")
            it.sendResponseHeaders(307, -1)
            it.close()
        }
        redirect.start()
        try {
            worker.route("/relocated") { 202 to """{"turnId":"t","deadlineSeconds":10}""" }
            val api = Retrofit.Builder().baseUrl("http://127.0.0.1:${redirect.address.port}/")
                .client(OkHttpClient.Builder().addNetworkInterceptor(ChatModule.ownTurnRedirects).build())
                .addConverterFactory(ApiJson.asConverterFactory("application/json".toMediaType())).build()
                .create(ChatSyncApi::class.java)
            val turn = AgentTurnRequest("c", "hi", emptyList(), ownModel = own)
            try {
                api.startAgentTurn(turn, "k")
                fail("expected redirect to be refused")
            } catch (error: HttpException) {
                assertEquals(307, error.code())
            }
            assertTrue(worker.log.isEmpty())
            assertEquals("t", api.startAgentTurn(turn.copy(ownModel = null), "k").turnId)
        } finally {
            redirect.stop(0)
        }
    }

    @Test fun `starting a turn sends the operation key`() {
        val method = ChatSyncApi::class.java.declaredMethods.single { it.name == "startAgentTurn" }
        assertTrue(
            method.parameterAnnotations.flatten().filterIsInstance<Header>().any { it.value == "X-Idempotency-Key" }
        )
    }

    @Test
    fun `words, pictures, PDFs, scans and changes go to the agent except legacy templates`() {
        assertTrue(request().agentEligible())
        assertTrue(request(priorDesignId = "f").agentEligible())
        assertTrue(request(priorDesignId = "d").agentEligible())
        assertTrue(request(hasDocument = true, sourceText = "ocr").agentEligible())
        assertTrue(request(hasDocument = true).agentEligible())
        assertTrue(request(hasPhoto = true).agentEligible())
        assertTrue(request(sourceText = "scan text").agentEligible())
        assertFalse(request(templateId = "invoice").agentEligible())
    }

    @Test
    fun `a picture to rebuild travels as the PNG or JPEG it is, and a format the agent does not take is left out`() {
        val encoder = java.util.Base64.getEncoder()
        assertEquals("pdf", encoder.encodeToString("%PDF-1.7 x".toByteArray()).agentExtension())
        assertEquals("png", encoder.encodeToString(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10, 0)).agentExtension())
        assertEquals("jpg", encoder.encodeToString(byteArrayOf(-1, -40, -1, -32, 0, 16)).agentExtension())
        assertEquals(null, encoder.encodeToString("RIFF0000WEBP".toByteArray()).agentExtension())
    }

    @Test
    fun `the chosen effort goes with the turn as the Worker's word, and an unknown stored one is Standard`() {
        val request = AgentTurnRequest("c", "hi", emptyList(), effort = AgentEffort.HIGH.wire)
        val sent = ApiJson.encodeToString(AgentTurnRequest.serializer(), request)
        assertTrue(sent, sent.contains("\"effort\":\"high\""))
        assertEquals(listOf("low", "medium", "high"), AgentEffort.entries.map { it.wire })
        assertEquals(AgentEffort.MEDIUM, AgentEffort.fromWire(null))
        assertEquals(AgentEffort.MEDIUM, AgentEffort.fromWire("max"))
        assertEquals(AgentEffort.LOW, AgentEffort.fromWire("low"))
        assertEquals("medium", request().effort)
    }

    @Test
    fun `a PDF is told from a picture by its first bytes`() {
        assertTrue(java.util.Base64.getEncoder().encodeToString("%PDF-1.7 x".toByteArray()).isPdfBase64())
        assertFalse(java.util.Base64.getEncoder().encodeToString(byteArrayOf(-1, -40, -1, 0)).isPdfBase64())
    }

    @Test
    fun `every agent step the worker reports has a label`() {
        val ids = listOf("thinking", "reading", "coding", "previewing", "checking", "designing", "delivering")
        ids.forEach { assertTrue(it, agentStepOf(it) != null) }
        assertEquals(null, agentStepOf("unknown"))
    }

    @Test
    fun `a turn is followed live, then collected, and files arrive once each`() = runBlocking {
        worker.route("/v1/agent/turns/t1/events") {
            200 to listOf(
                """{"type":"step","step":"thinking","at":1}""",
                """{"type":"step","step":"coding","at":2}""",
                """{"type":"file","file":{"id":"f1","name":"report.docx","format":"docx","size":10}}""",
                """{"type":"done","text":"Here it is.","files":[],"pagesBilled":3}"""
            ).joinToString("") { "data: $it\n\n" }
        }
        worker.route("/v1/agent/turns/t1") {
            val file = """{"id":"f1","name":"report.docx","format":"docx","size":10}"""
            val steps = """[{"step":"thinking","at":1}]"""
            200 to """{"state":"done","text":"Here it is.","files":[$file],"pagesBilled":3,"steps":$steps}"""
        }
        val steps = mutableListOf<String>()
        val files = mutableListOf<String>()
        val status = client.follow("t1", 60, { id, _ -> steps += id }) { files += it.id }
        assertEquals("Here it is.", status.text)
        assertEquals(3, status.pagesBilled)
        assertEquals(listOf("f1"), files)
        assertEquals(listOf("thinking", "coding", "thinking"), steps)
    }

    @Test
    fun `a turn waiting for a free agent is told its place until its first step`() = runBlocking {
        worker.route("/v1/agent/turns/t2/events") {
            200 to listOf(
                """{"type":"step","step":"coding","at":1}""",
                """{"type":"queue","position":2,"at":2}""",
                """{"type":"queue","position":0,"at":3}""",
                """{"type":"queue","position":1,"at":4}""",
                """{"type":"step","step":"thinking","at":5}""",
                """{"type":"done","text":"Done.","files":[],"pagesBilled":0}"""
            ).joinToString("") { "data: $it\n\n" }
        }
        worker.route("/v1/agent/turns/t2") { 200 to """{"state":"done","text":"Done.","files":[]}""" }
        val seen = mutableListOf<String>()
        client.follow("t2", 60, { id, _ -> seen += id }, onQueue = { seen += "queue $it" }) {}
        assertEquals(listOf("coding", "queue 2", "queue 1", "thinking"), seen)
    }

    @Test
    fun `web approval opens and closes on stream despite an unknown event`() =
        runBlocking {
            val id = "a".repeat(32)
            worker.route("/v1/agent/turns/t3/events") {
                200 to listOf(
                    """{"type":"approval","approval":{"id":"$id","host":"site.example",""" +
                        """"url":"https://site.example/x?q=1",""" +
                        """"why":"new_url","warn":"query","expiresInMs":120000}}""",
                    """{"type":"something_later","x":1}""",
                    """{"type":"approval_closed","approvalId":"$id","decision":"denied"}""",
                    """{"type":"file","file":{"id":"f1","name":"report.pdf","format":"pdf","size":10}}""",
                    """{"type":"done","text":"Done.","files":[],"pagesBilled":0}"""
                ).joinToString("") { "data: $it\n\n" }
            }
            worker.route("/v1/agent/turns/t3") { 200 to """{"state":"done","text":"Done.","files":[]}""" }
            val asked = mutableListOf<AgentApprovalDto>()
            val closed = mutableListOf<String>()
            val files = mutableListOf<String>()
            client.follow(
                "t3",
                60,
                { _, _ -> },
                onApproval = { asked += it },
                onApprovalClosed = { closed += it }
            ) { files += it.id }
            assertEquals(
                listOf(AgentApprovalDto(id, "site.example", "https://site.example/x?q=1", "new_url", "query", 120_000)),
                asked
            )
            assertEquals(listOf(id), closed)
            assertEquals("the stream went on past the unknown event", listOf("f1"), files)
        }

    @Test
    fun `an answer reaches the turn, a closed question is a plain no, and anything else is the server's error`() =
        runBlocking {
            val path = "/v1/agent/turns/t4/approvals/" + "b".repeat(32)
            worker.route(path) { call ->
                when (call) {
                    1 -> 200 to """{"ok":true}"""
                    2 -> 409 to """{"error":{"code":"approval_closed","message":"That question has already closed."}}"""
                    else -> 502 to """{"error":{"code":"provider_error","message":"The assistant did not answer."}}"""
                }
            }
            assertTrue(client.answerApproval("t4", "b".repeat(32), allow = true))
            assertFalse(client.answerApproval("t4", "b".repeat(32), allow = false))
            try {
                client.answerApproval("t4", "b".repeat(32), allow = true)
                fail("expected the server's error")
            } catch (e: FatalAiException) {
                assertEquals("The assistant did not answer.", e.result.message)
            }
            assertEquals(3, worker.count(path))
        }

    @Test
    fun `a 5xx that is not the turn's own answer is polled through, not taken as the turn failing`() = runBlocking {
        // A gateway error page, then the Worker's own crash (no notCharged: it says nothing of the turn).
        worker.route("/v1/agent/turns/t4") { call ->
            when (call) {
                1 -> 503 to "<html>Service Unavailable</html>"
                2 -> 500 to """{"error":{"code":"internal","message":"Something went wrong. Try again."}}"""
                else -> 200 to """{"state":"done","text":"Done.","files":[]}"""
            }
        }
        val status = client.await("t4", 60, pollMs = 0)
        assertEquals("done", status.state)
        assertEquals(3, worker.count("/v1/agent/turns/t4"))
    }

    @Test
    fun `a failed turn surfaces the server's error and its not-charged`() = runBlocking {
        worker.route("/v1/agent/turns/t2/events") { 500 to "{}" }
        worker.route("/v1/agent/turns/t2") {
            502 to """{"error":{"code":"provider_error","message":"The assistant failed.","notCharged":true}}"""
        }
        try {
            client.follow("t2", 60, { _, _ -> }) { }
            fail("expected a failure")
        } catch (e: FatalAiException) {
            assertEquals("The assistant failed.", e.result.message)
            assertTrue(e.result.notCharged)
        }
    }

    @Test
    fun `a refused start is final and keeps the server's reason`() = runBlocking {
        worker.route("/v1/agent/turns") {
            val message = "You reached today's limit of 30 assistant messages."
            429 to """{"error":{"code":"rate_limited","message":"$message"}}"""
        }
        try {
            client.start(AgentTurnRequest("c", "hi", emptyList()), request().requestKey)
            fail("expected a refusal")
        } catch (e: Exception) {
            assertTrue(e.message.orEmpty().contains("today's limit"))
        }
    }
}
