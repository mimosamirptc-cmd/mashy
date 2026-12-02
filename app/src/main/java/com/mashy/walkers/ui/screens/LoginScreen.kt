package com.mashy.walkers.ui.screens

import android.app.Activity
import android.content.Context
import android.content.res.Resources
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.auth.api.signin.GoogleSignInStatusCodes
import com.google.android.gms.common.api.ApiException
import com.google.firebase.auth.FirebaseAuthException
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.ui.ErrorText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Network-call timeout: a hung sign-in never spins forever — it ends in
 * an honest timeout error with a retry (the button re-enables). */
private const val LOGIN_TIMEOUT_MS = 30_000L

/**
 * Sign-in with two methods: Google and email/password. Session
 * persistence is FirebaseAuth's own — no second session store is built
 * here. On a successful sign-in of either method this screen pops the
 * back stack; the caller decides where to go next. Every long action
 * shows waiting / success / error state and its button re-enables for
 * a retry.
 *
 * The screen is a centered chooser: a Google button (starts the flow
 * directly) and an Email button (expands the email form in place).
 * The back arrow collapses the email form back to the chooser first
 * and only pops the screen when the chooser is showing.
 *
 * Phone sign-in was removed from this UI: Firebase phone-auth SMS
 * needs the Blaze (pay-as-you-go) plan since Sept 2024 and this
 * project is on the free Spark plan, so phone sign-in cannot work
 * right now anyway. AuthRepository's phone functions
 * (startPhoneVerification, signInWithPhoneCode,
 * signInWithPhoneCredential) are left intact for later re-enablement.
 *
 * Google sign-in needs the web client id, which the google-services
 * plugin generates as `default_web_client_id` from google-services.json.
 * It is resolved at runtime (not as a hard R reference) so that a
 * google-services.json with an empty oauth_client array does not break
 * compilation and does not crash: the Google button then shows the
 * honest "not set up yet" error instead of a fake success. The file
 * currently in the repo HAS oauth_client populated (one type-3 web
 * client, swapped in ~17:35), so Google sign-in is configured; the
 * runtime lookup is kept as a guard in case the file ever regresses.
 */
@Composable
fun LoginScreen(navController: NavController) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val authRepository = AppContainer.authRepository

    // Chooser state: false shows the two big buttons, true shows the
    // email form in place. Saveable so rotation keeps the form open
    // (and the typed email/password below) instead of dropping the
    // user back to the chooser mid-sign-in.
    var showEmailForm by rememberSaveable { mutableStateOf(false) }

    // ---- Google ------------------------------------------------------
    var googleBusy by remember { mutableStateOf(false) }
    var googleErrorRes by rememberSaveable { mutableStateOf<Int?>(null) }

    val googleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) {
            // Chooser dismissed / user backed out mid-flow: that is a
            // cancellation, not a failure — clear any error and reset
            // busy without showing an error line.
            googleErrorRes = null
            googleBusy = false
            return@rememberLauncherForActivityResult
        }
        scope.launch {
            try {
                val account = GoogleSignIn
                    .getSignedInAccountFromIntent(result.data)
                    .getResult(ApiException::class.java)
                val idToken = account?.idToken
                if (idToken.isNullOrBlank()) {
                    googleErrorRes = R.string.login_error_google_failed
                    return@launch
                }
                val authResult = withTimeoutOrNull(LOGIN_TIMEOUT_MS) {
                    authRepository.signInWithGoogle(idToken)
                }
                if (authResult == null) {
                    googleErrorRes = R.string.login_error_timeout
                } else if (authResult.isSuccess) {
                    navController.popBackStack()
                } else {
                    googleErrorRes = mapAuthError(authResult.exceptionOrNull())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiException) {
                // SIGN_IN_CANCELLED (12501): the user backed out of the
                // account chooser — not a failure, so no error line.
                // Any other ApiException keeps the failed line.
                googleErrorRes = if (e.statusCode ==
                    GoogleSignInStatusCodes.SIGN_IN_CANCELLED
                ) {
                    null
                } else {
                    R.string.login_error_google_failed
                }
            } catch (_: Exception) {
                googleErrorRes = R.string.login_error_generic
            } finally {
                googleBusy = false
            }
        }
    }

    fun startGoogleSignIn() {
        if (googleBusy) return
        googleErrorRes = null
        val webClientId = resolveWebClientId(context)
        if (webClientId.isNullOrBlank()) {
            // No web client id (google-services.json without oauth_client):
            // Google sign-in cannot work yet. Say so plainly and leave
            // email usable instead of launching a doomed flow.
            googleErrorRes = R.string.login_google_unavailable
            return
        }
        googleBusy = true
        val options = GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
            .requestIdToken(webClientId)
            .requestEmail()
            .build()
        googleLauncher.launch(GoogleSignIn.getClient(context, options).signInIntent)
    }

    // ---- Email / password --------------------------------------------
    var email by rememberSaveable { mutableStateOf("") }
    var password by rememberSaveable { mutableStateOf("") }
    var emailErrorRes by rememberSaveable { mutableStateOf<Int?>(null) }
    var emailBusy by remember { mutableStateOf(false) }

    fun submitEmail(createAccount: Boolean) {
        if (emailBusy) return
        val trimmedEmail = email.trim()
        when {
            !isValidEmail(trimmedEmail) -> {
                emailErrorRes = R.string.login_error_invalid_email
                return
            }
            password.isEmpty() -> {
                emailErrorRes = R.string.login_error_password_required
                return
            }
            createAccount && password.length < 6 -> {
                emailErrorRes = R.string.login_error_weak_password
                return
            }
        }
        emailErrorRes = null
        emailBusy = true
        scope.launch {
            try {
                val emailResult = withTimeoutOrNull(LOGIN_TIMEOUT_MS) {
                    if (createAccount) authRepository.createWithEmail(trimmedEmail, password)
                    else authRepository.signInWithEmail(trimmedEmail, password)
                }
                if (emailResult == null) {
                    emailErrorRes = R.string.login_error_timeout
                } else if (emailResult.isSuccess) {
                    navController.popBackStack()
                } else {
                    emailErrorRes = mapAuthError(emailResult.exceptionOrNull())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emailErrorRes = R.string.login_error_generic
            } finally {
                emailBusy = false
            }
        }
    }

    // Back first collapses the email form to the chooser; only when
    // the chooser is showing does it pop the screen. Applies to the
    // top back arrow and the system back gesture alike.
    fun onBack() {
        if (showEmailForm) {
            showEmailForm = false
            emailErrorRes = null
        } else {
            navController.popBackStack()
        }
    }
    BackHandler(onBack = ::onBack)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { onBack() }) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = stringResource(R.string.back)
                )
            }
            Text(
                text = stringResource(R.string.login_title),
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.login_sign_in_needed_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // The two sign-in options (or the email form) sit centered
        // vertically in the middle of the page, with generous spacing.
        // The inner column scrolls if the form ever outgrows the space
        // (small screen + open keyboard) instead of clipping.
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                if (!showEmailForm) {
                    // (1) Google — starts the sign-in flow directly.
                    Button(
                        onClick = { startGoogleSignIn() },
                        enabled = !googleBusy,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                    ) {
                        if (googleBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .size(18.dp)
                                    .padding(end = 8.dp)
                            )
                        }
                        Text(
                            text = stringResource(
                                if (googleBusy) R.string.login_signing_in else R.string.login_google
                            ),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    googleErrorRes?.let {
                        ErrorText(stringResource(it))
                    }
                    // (2) Email — expands the email form in place.
                    OutlinedButton(
                        onClick = { showEmailForm = true },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.login_email),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else {
                    // Email form, revealed in place.
                    Text(
                        text = stringResource(R.string.login_email_title),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it; emailErrorRes = null },
                        label = { Text(stringResource(R.string.login_email_label)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        enabled = !emailBusy,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it; emailErrorRes = null },
                        label = { Text(stringResource(R.string.login_password_label)) },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        enabled = !emailBusy,
                        modifier = Modifier.fillMaxWidth()
                    )
                    emailErrorRes?.let {
                        ErrorText(stringResource(it))
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Button(
                            onClick = { submitEmail(createAccount = false) },
                            enabled = !emailBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            if (emailBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .padding(end = 8.dp)
                                )
                            }
                            Text(
                                text = stringResource(
                                    if (emailBusy) R.string.login_signing_in else R.string.login_sign_in
                                ),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        OutlinedButton(
                            onClick = { submitEmail(createAccount = true) },
                            enabled = !emailBusy,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = stringResource(
                                    if (emailBusy) R.string.login_creating else R.string.login_create_account
                                ),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * Map a failed auth [Result]'s exception to an honest, specific error
 * string. Only FirebaseAuthException error codes are mapped; anything
 * else (including a repository that wraps failures in its own type)
 * falls back to the generic error rather than guessing a cause.
 */
private fun mapAuthError(e: Throwable?): Int {
    val firebase = e as? FirebaseAuthException ?: return R.string.login_error_generic
    return when (firebase.errorCode) {
        "ERROR_INVALID_EMAIL" -> R.string.login_error_invalid_email
        "ERROR_WRONG_PASSWORD" -> R.string.login_error_wrong_password
        "ERROR_USER_NOT_FOUND" -> R.string.login_error_account_not_found
        "ERROR_EMAIL_ALREADY_IN_USE" -> R.string.login_error_email_in_use
        "ERROR_WEAK_PASSWORD" -> R.string.login_error_weak_password
        "ERROR_INVALID_PHONE_NUMBER" -> R.string.login_error_invalid_phone
        "ERROR_INVALID_VERIFICATION_CODE" -> R.string.login_error_wrong_code
        "ERROR_QUOTA_EXCEEDED", "ERROR_TOO_MANY_REQUESTS" -> R.string.login_error_quota
        "ERROR_NETWORK_REQUEST_FAILED" -> R.string.login_error_no_network
        // L3: previously fell through to generic — each is a distinct,
        // documented FirebaseAuthException code with an honest meaning.
        "ERROR_USER_DISABLED" -> R.string.login_error_account_disabled
        "ERROR_OPERATION_NOT_ALLOWED" -> R.string.login_error_method_disabled
        "ERROR_ACCOUNT_EXISTS_WITH_DIFFERENT_CREDENTIAL" -> R.string.login_error_account_exists_other
        "ERROR_INVALID_CREDENTIAL" -> R.string.login_error_invalid_credential
        "ERROR_SESSION_EXPIRED" -> R.string.login_error_session_expired
        else -> R.string.login_error_generic
    }
}

/**
 * The google-services plugin generates `default_web_client_id` from
 * google-services.json. Resolved by name at runtime: 0 / missing means
 * the file has no oauth_client (not the case now — the file in the repo
 * has oauth_client populated with one type-3 web client), and the
 * caller shows the honest "not set up yet" state instead of crashing
 * on a missing resource.
 */
private fun resolveWebClientId(context: Context): String? {
    val resId = context.resources.getIdentifier(
        "default_web_client_id", "string", context.packageName
    )
    if (resId == 0) return null
    return try {
        context.getString(resId)
    } catch (_: Resources.NotFoundException) {
        null
    }
}

/** Minimal email shape check; Firebase is the real validator. */
private fun isValidEmail(email: String): Boolean {
    if (email.isBlank() || email.contains(' ') || email.contains("..")) return false
    val at = email.indexOf('@')
    if (at <= 0) return false
    val dot = email.indexOf('.', at)
    return dot > at + 1 && dot < email.length - 1
}
