package io.github.tpinchasi.perfectspouse

import android.accounts.Account
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The user's permission, from their Google account, for the app to edit
 * their sheets (GoogleSheets.SCOPE), asked the first time they sign up for
 * a turn (SignUps), on Google's own screens; held by Google Play services on
 * the phone, which gives a fresh token each time. Nothing goes to us. Until
 * Google has reviewed the app, only the Gmail accounts listed as its testers
 * can give it, and only for 7 days at a time (PLAY.md: "Google sign-in").
 * Which account gave it is kept, to show in Settings with "לנתק".
 */
object GoogleAccess {
    private fun prefs(context: Context) = context.getSharedPreferences("google", Context.MODE_PRIVATE)

    /** For sharing (Sharing): the sheets, and the Drive files the app makes
     *  itself (to create a group's sheet and share it), nothing else in Drive. */
    const val DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
    val SHARING = listOf(GoogleSheets.SCOPE, DRIVE_FILE)

    /** The account that gave it, if it was given. */
    fun account(context: Context): String? = prefs(context).getString("account", null)

    /** Google's answer: a token, or `pendingIntent` for its screens, to show (then `fromIntent`). */
    suspend fun authorize(context: Context, wanted: List<String> = listOf(GoogleSheets.SCOPE)): AuthorizationResult =
        Identity.getAuthorizationClient(context).authorize(AuthorizationRequest.builder().setRequestedScopes(wanted.map { Scope(it) }).build()).await()

    /** After Google's screens: their answer (throws if the user said no or backed out). */
    fun fromIntent(context: Context, data: Intent?): AuthorizationResult =
        Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)

    /** A token given: which account it's from is kept. */
    fun given(context: Context, result: AuthorizationResult) {
        result.toGoogleSignInAccount()?.email?.let { prefs(context).edit().putString("account", it).apply() }
    }

    /** A token that came back expired: Google forgets it, and gives a new one next time. */
    suspend fun forget(context: Context, token: String) {
        runCatching { Identity.getAuthorizationClient(context).clearToken(ClearTokenRequest.builder().setToken(token).build()).await() }
    }

    /** "לנתק": the permission is taken back from Google too. */
    suspend fun disconnect(context: Context) {
        val email = account(context)
        if (email != null) runCatching {
            Identity.getAuthorizationClient(context)
                .revokeAccess(RevokeAccessRequest.builder().setAccount(Account(email, "com.google")).setScopes(SHARING.map { Scope(it) }).build()).await()
        }
        prefs(context).edit().clear().apply()
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
        addOnSuccessListener { c.resume(it) }
        addOnFailureListener { c.resumeWithException(it) }
        addOnCanceledListener { c.cancel() }
    }
}
