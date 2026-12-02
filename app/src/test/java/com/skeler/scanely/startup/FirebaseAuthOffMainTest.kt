package com.skeler.scanely.startup

import androidx.credentials.CredentialManager
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.skeler.scanely.auth.data.repository.FirebaseAuthRepository
import com.skeler.scanely.core.network.NetworkObserver
import com.skeler.scanely.core.network.ScanlyApi
import com.skeler.scanely.core.network.ScanlyPublicApi
import com.skeler.scanely.testing.EnglishStrings
import dagger.Lazy
import org.junit.Assert.assertEquals
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`

/**
 * Building FirebaseAuth decrypts the stored session through the Keystore. MainActivity injects the auth
 * repository before the first frame, so injecting it must not build FirebaseAuth; the first reader does.
 */
class FirebaseAuthOffMainTest {

    @Test
    fun `injecting the repository does not build FirebaseAuth, and the first read sees the stored user`() {
        var built = 0
        val user = mock(FirebaseUser::class.java)
        `when`(user.uid).thenReturn("uid-1")
        val auth = mock(FirebaseAuth::class.java)
        `when`(auth.currentUser).thenReturn(user)
        val repository = FirebaseAuthRepository(
            EnglishStrings.context(),
            Lazy { auth.also { built++ } },
            mock(CredentialManager::class.java),
            mock(ScanlyPublicApi::class.java),
            mock(ScanlyApi::class.java),
            mock(NetworkObserver::class.java)
        )
        assertEquals("FirebaseAuth built at injection", 0, built)
        assertEquals("uid-1", repository.currentUser.value?.uid)
    }
}
