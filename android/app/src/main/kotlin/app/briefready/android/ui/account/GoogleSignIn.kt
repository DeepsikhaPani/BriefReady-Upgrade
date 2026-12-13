package app.briefready.android.ui.account

import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.NoCredentialException
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential

/** Gets a Google ID token through Android's Credential Manager (the "Sign in with Google" sheet). */
internal object GoogleSignIn {
    /** The ID token, or null if the person closed the sheet. */
    suspend fun idToken(context: Context, webClientId: String): String? {
        val request = GetCredentialRequest.Builder()
            .addCredentialOption(GetSignInWithGoogleOption.Builder(webClientId).build())
            .build()
        return try {
            val credential = CredentialManager.create(context).getCredential(context, request).credential
            if (credential is CustomCredential && credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                GoogleIdTokenCredential.createFrom(credential.data).idToken
            } else {
                throw IllegalStateException("Google didn't return an account. Try again.")
            }
        } catch (_: GetCredentialCancellationException) {
            null
        } catch (_: NoCredentialException) {
            throw IllegalStateException("No Google account is set up on this phone. Add one in Settings, then try again.")
        }
    }
}
