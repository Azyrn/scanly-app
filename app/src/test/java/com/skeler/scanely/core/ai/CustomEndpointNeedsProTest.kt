package com.skeler.scanely.core.ai

import com.skeler.scanely.core.ai.custom.CustomProviderResolver
import com.skeler.scanely.core.ai.custom.EndpointSettings
import com.skeler.scanely.core.ai.custom.EndpointSnapshot
import com.skeler.scanely.core.ai.custom.ProviderCredentials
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
    private var stored = EndpointSnapshot(
        ProviderCredentials("https://llm.example.com/v1", "sk-test", "model-1"),
        true,
        true
    )
    private val settings = mock(EndpointSettings::class.java) { call: InvocationOnMock ->
        when {
            call.method.name.startsWith("getSnapshot") -> flowOf(stored)
            call.method.name == "getEnabled" -> flowOf(stored.enabled)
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
        stored = stored.copy(credentials = ProviderCredentials())
        val result = service.translateText("Bonjour", "English")
        assertEquals(0, scanlyCalls)
        assertTrue(result is AiResult.Error)
    }
}
