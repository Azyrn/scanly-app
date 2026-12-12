package com.skeler.scanely.audit

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.credentials.CredentialManager
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.test.core.app.ActivityScenario
import com.skeler.scanely.auth.data.repository.FirebaseAuthRepository
import com.skeler.scanely.core.network.NetworkObserver
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialContextDeviceTest {
    @Test
    fun canceledGooglePickerReleasesActivityEvenIfTransportKeepsContext() {
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val app = activity.applicationContext
                var retained: Context? = null
                val picker = proxy<CredentialManager> { args ->
                    retained = args.filterIsInstance<Context>().single()
                    val launch = retained
                    assertTrue(launch === activity || (launch as? ContextWrapper)?.baseContext === activity)
                    throw GetCredentialCancellationException()
                }
                val repo = FirebaseAuthRepository(
                    app, { error("Unexpected Firebase call") }, picker, proxy(), proxy(), NetworkObserver(app)
                )
                runBlocking { repo.signInWithGoogle(activity) }
                assertSame(app, (retained as ContextWrapper).baseContext)
            }
        }
    }

    private inline fun <reified T> proxy(
        crossinline call: (Array<out Any?>) -> Nothing = { error("Unexpected API call") }
    ): T = Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, _, args ->
        call(args.orEmpty())
    } as T
}
