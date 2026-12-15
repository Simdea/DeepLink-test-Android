package com.simdea.deeplinktester.sync

import android.app.Activity
import android.content.Context
import androidx.credentials.CredentialManager
import androidx.credentials.CustomCredential
import androidx.credentials.GetCredentialRequest
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.GoogleAuthProvider
import com.google.firebase.auth.OAuthProvider
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.SetOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.tasks.await
import java.security.MessageDigest

data class AuthUser(
    val uid: String,
    val email: String?,
    val displayName: String?,
    val photoUrl: String?,
    val providerIds: List<String>
)

interface AuthSessionProvider {
    val currentUser: StateFlow<AuthUser?>
    val currentUserId: String?
    suspend fun refreshIdToken(forceRefresh: Boolean = true): String?
}

class AuthRepository(
    private val context: Context
) : AuthSessionProvider {

    private val appContext = context.applicationContext

    private val firebaseAuth: FirebaseAuth? by lazy {
        runCatching { FirebaseAuth.getInstance() }.getOrNull()
    }

    private val firestore: FirebaseFirestore? by lazy {
        runCatching { FirebaseFirestore.getInstance() }.getOrNull()
    }

    private val _currentUser = MutableStateFlow(firebaseAuth?.currentUser?.toAuthUser())
    override val currentUser: StateFlow<AuthUser?> = _currentUser.asStateFlow()

    override val currentUserId: String?
        get() = _currentUser.value?.uid ?: firebaseAuth?.currentUser?.uid

    private val authStateListener = FirebaseAuth.AuthStateListener { auth ->
        _currentUser.value = auth.currentUser?.toAuthUser()
    }

    init {
        firebaseAuth?.addAuthStateListener(authStateListener)
    }

    suspend fun signInWithGoogle(activity: Activity): Result<AuthUser> {
        val auth = firebaseAuth ?: return Result.failure(
            IllegalStateException("Firebase Auth is not initialized.")
        )
        val serverClientId = resolveWebClientId()
            ?: return Result.failure(
                IllegalStateException(
                    "Google Sign-In requires a Web OAuth client ID (default_web_client_id) in google-services.json."
                )
            )

        return runCatching {
            val credentialManager = CredentialManager.create(activity)
            val googleIdOption = GetGoogleIdOption.Builder()
                .setFilterByAuthorizedAccounts(false)
                .setServerClientId(serverClientId)
                .setAutoSelectEnabled(true)
                .build()

            val request = GetCredentialRequest.Builder()
                .addCredentialOption(googleIdOption)
                .build()

            val response = credentialManager.getCredential(activity, request)
            val credential = response.credential
            val idToken = when (credential) {
                is GoogleIdTokenCredential -> credential.idToken
                is CustomCredential -> {
                    if (credential.type == GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL) {
                        GoogleIdTokenCredential.createFrom(credential.data).idToken
                    } else {
                        error("Unsupported credential type: ${credential.type}")
                    }
                }
                else -> error("Unexpected credential type: ${credential::class.java.simpleName}")
            }

            val firebaseCredential = GoogleAuthProvider.getCredential(idToken, null)
            val result = auth.signInWithCredential(firebaseCredential).await()
            val user = result.user?.toAuthUser()
                ?: error("Firebase sign-in returned no user")
            _currentUser.value = user
            registerFcmTokenIfSignedIn()
            user
        }
    }

    suspend fun signInWithGitHub(activity: Activity): Result<AuthUser> {
        val auth = firebaseAuth ?: return Result.failure(
            IllegalStateException("Firebase Auth is not initialized.")
        )
        return runCatching {
            val provider = OAuthProvider.newBuilder("github.com")
                .addCustomParameter("allow_signup", "true")
                .build()
            val pending = auth.pendingAuthResult
            val result = if (pending != null) {
                pending.await()
            } else {
                auth.startActivityForSignInWithProvider(activity, provider).await()
            }
            val user = result.user?.toAuthUser()
                ?: error("GitHub sign-in returned no user")
            _currentUser.value = user
            registerFcmTokenIfSignedIn()
            user
        }
    }

    override suspend fun refreshIdToken(forceRefresh: Boolean): String? {
        val user = firebaseAuth?.currentUser ?: return null
        return runCatching { user.getIdToken(forceRefresh).await().token }.getOrNull()
    }

    suspend fun registerFcmTokenIfSignedIn(explicitToken: String? = null) {
        val uid = currentUserId ?: return
        val db = firestore ?: return
        val token = explicitToken ?: runCatching {
            FirebaseMessaging.getInstance().token.await()
        }.getOrNull() ?: return
        if (token.isBlank()) return

        val tokenHash = sha256Hex(token).take(32)
        runCatching {
            db.collection("users")
                .document(uid)
                .collection("devices")
                .document(tokenHash)
                .set(
                    mapOf(
                        "fcmToken" to token,
                        "platform" to "android",
                        "updatedAt" to FieldValue.serverTimestamp()
                    ),
                    SetOptions.merge()
                )
                .await()
        }
    }

    fun signOut() {
        firebaseAuth?.signOut()
        _currentUser.value = null
    }

    private fun resolveWebClientId(): String? {
        val resId = appContext.resources.getIdentifier(
            "default_web_client_id",
            "string",
            appContext.packageName
        )
        if (resId == 0) return null
        return runCatching { appContext.getString(resId) }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
    }

    private fun FirebaseUser.toAuthUser(): AuthUser = AuthUser(
        uid = uid,
        email = email,
        displayName = displayName,
        photoUrl = photoUrl?.toString(),
        providerIds = providerData.mapNotNull { it.providerId.takeIf(String::isNotBlank) }.distinct()
    )

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
