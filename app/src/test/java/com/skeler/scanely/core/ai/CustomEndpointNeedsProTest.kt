package com.skeler.scanely.core.ai

import com.skeler.scanely.core.ai.custom.CustomProviderResolver
import com.skeler.scanely.core.ai.custom.EndpointSettings
import com.skeler.scanely.core.ai.custom.KeyCapabilities
import com.skeler.scanely.core.ai.custom.OwnKeys
import com.skeler.scanely.core.ai.custom.ProviderCredentials
import com.skeler.scanely.core.ai.custom.SavedKey
import com.skeler.scanely.core.billing.EntitlementRepository
import com.skeler.scanely.core.billing.ProEntitlementGate
import com.skeler.scanely.core.network.NetworkObserver
import com.skeler.scanely.testing.EnglishStrings
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.invocation.InvocationOnMock

/**
 * N6: a user who switched their own AI endpoint on chose to pay their provider, not Scanly. When
 * Pro (which the endpoint needs) could not be confirmed within the gate's wait — a slow /v1/me on a
 * cold start, say — the request silently went to Scanly and spent the user's credits. It is now
 * refused with a message that says why and how to choose Scanly instead.
 */
class CustomEndpointNeedsProTest {
    private var scanlyCalls = 0

    private var pro = false
    private var key = SavedKey(
        credentials = ProviderCredentials("https://llm.example.com/v1", "sk-test", "model-1"),
        capabilities = KeyCapabilities(scan = true)
    )
    private val stored get() = OwnKeys().put(key)
    private val settings = mock(EndpointSettings::class.java) { call: InvocationOnMock ->
        when (call.method.name) {
            "getKeys" -> flowOf(stored)
            "getEnabled" -> flowOf(true)
            else -> null
        }
    }

    private val gate = mock(ProEntitlementGate::class.java) { call: InvocationOnMock ->
        if (call.method.name == "awaitPro") pro else null
    }

    private val executor = mock(BackendExecutor::class.java) { call: InvocationOnMock ->
        if (call.method.name != "run") return@mock null
        scanlyCalls++
        AiOutcome.Success("translated by Scanly, on the user's credits")
    }

    private val service = GenerativeAiService(
        EnglishStrings.context(),
        mock(PayloadFactory::class.java),
        mock(BackendClient::class.java),
        executor,
        mock(NetworkObserver::class.java) { true },
        CustomProviderResolver(settings, gate),
        mock(com.skeler.scanely.core.ai.custom.CustomScanner::class.java),
        mock(ExtractionCatalog::class.java),
        mock(DesignStore::class.java),
        mock(EntitlementRepository::class.java)
    )

    @Test fun `an enabled endpoint with unconfirmed Pro refuses the request`() = runBlocking {
        val result = service.translateText("Bonjour", "English")
        assertEquals("no Scanly request", 0, scanlyCalls)
        assertTrue("refused with a reason: $result", result is AiResult.Error)
        val message = (result as AiResult.Error).message
        assertTrue(message, message.contains("Pro") && message.contains("Settings"))
    }

    @Test fun `an enabled endpoint with lost credentials refuses the request`() = runBlocking {
        pro = true
        key = key.copy(credentials = ProviderCredentials())
        val result = service.translateText("Bonjour", "English")
        assertEquals(0, scanlyCalls)
        assertTrue(result is AiResult.Error)
    }

    @Test fun `a key that cannot transcribe is refused for audio, never sent to Scanly's provider instead`() = runBlocking {
        pro = true
        // Stored as able to transcribe, but "Other" has no speech-to-text Scanly reads.
        key = key.copy(capabilities = KeyCapabilities(scan = true, audio = true))
        val result = service.transcribe(
            java.io.File("unused.m4a"),
            "audio/mp4",
            com.skeler.scanely.core.transcribe.TranscribeOptions(
                language = "en",
                keyTerms = emptyList(),
                speakerLabels = true,
                formatNumbers = true,
                keepFillerWords = false
            ),
            "key-1",
            onUploadProgress = {},
            emit = {}
        )
        assertEquals("no Scanly request", 0, scanlyCalls)
        assertTrue(result is TranscriptionResult.Failure)
    }

    @Test fun `a key switched off leaves translation on Scanly, as Settings says`() = runBlocking {
        pro = true
        key = key.copy(enabled = false)
        val result = service.translateText("Bonjour", "English")
        assertEquals("Scanly answers", 1, scanlyCalls)
        assertTrue(result is AiResult.Success)
    }
}
