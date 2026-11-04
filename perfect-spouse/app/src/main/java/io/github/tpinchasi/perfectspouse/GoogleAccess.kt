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
 * The user's permission, from their Google account, for the app to use
 * Drive's per-file scope ([DRIVE_FILE]): the files the app made itself (a
 * sharing group's sheet, Sharing), and the files the user picked for it on
 * Google's own screen ([pick]: a sign-up sheet that came as a link, SignUps;
 * a group's sheet they were invited to). Nothing else in Drive. Asked on
 * Google's screens; held by Google Play services on the phone, which gives a
 * fresh token each time. Nothing goes to us. Until 23.10.2026 the app asked
 * for all the user's sheets (`spreadsheets`, a sensitive scope); Google's
 * review asked for this narrower one instead (PLAY.md: "Google sign-in").
 * Which account gave it is kept, to show in Settings with "לנתק".
 */
object GoogleAccess {
    private fun prefs(context: Context) = context.getSharedPreferences("google", Context.MODE_PRIVATE)

    /** Drive's per-file scope: the files the app makes, and those the user picks for it. */
    const val DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
    val SHARING = listOf(DRIVE_FILE)

    /** The account that gave it, if it was given. */
    fun account(context: Context): String? = prefs(context).getString("account", null)

    /** Google's answer: a token, or `pendingIntent` for its screens, to show (then `fromIntent`).
     *  `consent`: its consent screen even if it was given before (connecting Gmail: the user sees what they give). */
    suspend fun authorize(context: Context, wanted: List<String> = SHARING, consent: Boolean = false): AuthorizationResult =
        Identity.getAuthorizationClient(context).authorize(
            AuthorizationRequest.builder().setRequestedScopes(wanted.map { Scope(it) })
                .apply { if (consent) setPrompt(AuthorizationRequest.Prompt.CONSENT) }.build(),
        ).await()

    /**
     * Google's file picker, for one file: its screen asks for [DRIVE_FILE]
     * and shows `fileId` (a sheet the user has access to) for the user to
     * pick; picked, the token covers that file from then on. Always its
     * screens (`pendingIntent`), then [fromIntent] and [picked]. A file the
     * user can't open isn't shown: nothing picked, nothing granted.
     */
    suspend fun pick(context: Context, fileId: String): AuthorizationResult =
        Identity.getAuthorizationClient(context).authorize(
            AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(DRIVE_FILE)))
                .setOptOutIncludingGrantedScopes(true)
                .setPrompt(AuthorizationRequest.Prompt.CONSENT)
                .addResourceParameter(AuthorizationRequest.ResourceParameter.PICKER_OAUTH_TRIGGER, "true")
                .addResourceParameter(AuthorizationRequest.ResourceParameter.PICKER_FILE_IDS, fileId)
                .build(),
        ).await()

    /** The files the user picked on Google's screen ([pick]), as Google reports them. */
    fun picked(result: AuthorizationResult): List<String> =
        result.tokenResponseParams?.getString("picked_file_ids").orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }

    /** Whether `fileId` is covered: the user picked it, or the app made it. */
    fun granted(context: Context, fileId: String): Boolean = fileId in prefs(context).getStringSet("files", emptySet())!!

    fun grant(context: Context, fileId: String) = files(context) { it + fileId }

    /** Google refused it: the next time, its screen again. */
    fun ungrant(context: Context, fileId: String) = files(context) { it - fileId }

    private fun files(context: Context, change: (Set<String>) -> Set<String>) {
        val p = prefs(context)
        p.edit().putStringSet("files", change(p.getStringSet("files", emptySet())!!)).apply()
    }

    /** After Google's screens: their answer (throws if the user said no or backed out). */
    fun fromIntent(context: Context, data: Intent?): AuthorizationResult =
        Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)

    /** A token given: which account it's from is kept. */
    fun given(context: Context, result: AuthorizationResult) {
        result.toGoogleSignInAccount()?.email?.let { prefs(context).edit().putString("account", it).apply() }
    }

    /** A token that came back expired: Google forgets it, and gives a new one next time. Older Play
     *  services can't do it this way (the emulator's, 2024: never answers): then the older call. */
    suspend fun forget(context: Context, token: String) {
        val cleared = runCatching {
            kotlinx.coroutines.withTimeoutOrNull(5_000) {
                Identity.getAuthorizationClient(context).clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
                true
            }
        }.getOrNull() == true
        if (!cleared) runCatching {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.google.android.gms.auth.GoogleAuthUtil.clearToken(context, token) }
        }
    }

    /** "לנתק": the permission is taken back from Google too. */
    suspend fun disconnect(context: Context) {
        account(context)?.let { revoke(context, it, SHARING) }
        prefs(context).edit().clear().apply()
    }

    /** `scopes`, given by `email`'s account, taken back from Google (Drive's for sharing, Gmail's for reading mail: each on its own). */
    suspend fun revoke(context: Context, email: String, scopes: List<String>) {
        // Older Play services may never answer: not waited for past 10 seconds.
        runCatching {
            kotlinx.coroutines.withTimeoutOrNull(10_000) {
                Identity.getAuthorizationClient(context)
                    .revokeAccess(RevokeAccessRequest.builder().setAccount(Account(email, "com.google")).setScopes(scopes.map { Scope(it) }).build()).await()
            }
        }
    }

    private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
        addOnSuccessListener { c.resume(it) }
        addOnFailureListener { c.resumeWithException(it) }
        addOnCanceledListener { c.cancel() }
    }
}
