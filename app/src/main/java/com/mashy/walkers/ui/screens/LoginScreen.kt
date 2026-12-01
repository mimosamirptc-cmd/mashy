package com.mashy.walkers.ui.screens

import android.app.Activity
import android.content.Context
import android.content.res.Resources
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.runtime.LaunchedEffect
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
import com.google.android.gms.common.api.ApiException
import com.google.firebase.FirebaseException
import com.google.firebase.auth.FirebaseAuthException
import com.google.firebase.auth.PhoneAuthCredential
import com.google.firebase.auth.PhoneAuthProvider
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.SuccessText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Network-call timeout: a hung sign-in never spins forever — it ends in
 * an honest timeout error with a retry (the button re-enables). */
private const val LOGIN_TIMEOUT_MS = 30_000L

/**
 * Sign-in with all three methods: Google, phone (Egypt +20, SMS code)
 * and email/password. Session persistence is FirebaseAuth's own — no
 * second session store is built here. On a successful sign-in of any
 * method this screen pops the back stack; the caller decides where to
 * go next. Every long action shows waiting / success / error state and
 * its button re-enables for a retry.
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

    // ---- Google ------------------------------------------------------
    var googleBusy by remember { mutableStateOf(false) }
    var googleErrorRes by remember { mutableStateOf<Int?>(null) }

    val googleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) {
            // Chooser dismissed / cancelled: an honest failure line, not
            // a fake success and not a silent no-op.
            googleErrorRes = R.string.login_error_google_failed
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
            } catch (_: ApiException) {
                googleErrorRes = R.string.login_error_google_failed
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
            // email / phone usable instead of launching a doomed flow.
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

    // ---- Phone -------------------------------------------------------
    // AuthRepository.startPhoneVerification is callback-based (not a
    // suspend Result): the callbacks below are the whole result channel.
    var phone by rememberSaveable { mutableStateOf("") }
    var phoneErrorRes by rememberSaveable { mutableStateOf<Int?>(null) }
    // M3: phoneBusy / verifyBusy stay plain remember on purpose —
    // a restored `true` after rotation would wedge the button, because
    // the watchdog coroutine that clears it does not survive rotation;
    // resetting to idle is the safe state and every in-flight action
    // still has its own 30 s timeout. verificationId MUST survive
    // rotation (rememberSaveable): codeSent is saveable, so after a
    // rotation codeSent=true would otherwise pair with a null id and
    // Verify would silently no-op.
    var phoneBusy by remember { mutableStateOf(false) }
    var codeSent by rememberSaveable { mutableStateOf(false) }
    var verificationId by rememberSaveable { mutableStateOf<String?>(null) }
    var code by rememberSaveable { mutableStateOf("") }
    var verifyBusy by remember { mutableStateOf(false) }
    // Generation guard for the send-timeout watchdog: a late watchdog
    // from an earlier send must not clear a newer send's spinner.
    var phoneSendGen by remember { mutableStateOf(0) }
    // M4 (see above): true once the current send reached a terminal
    // callback; reset to false by sendPhoneCode() for each new send.
    var phoneSendDone by remember { mutableStateOf(false) }
    // M4: per-send completion flag. codeSent is set once and never
    // reset, so gating the watchdog on it would let it fire only for
    // the first send ever; this flag is reset in sendPhoneCode() and
    // set by every terminal callback of that send (onCodeSent,
    // onVerificationCompleted, onVerificationFailed).

    fun verifyPhoneCode(vid: String, codeToVerify: String) {
        if (verifyBusy) return
        val digits = normaliseDigits(codeToVerify).filter { it in '0'..'9' }
        if (digits.length != 6) {
            phoneErrorRes = R.string.login_error_wrong_code
            return
        }
        phoneErrorRes = null
        verifyBusy = true
        scope.launch {
            try {
                val verifyResult = withTimeoutOrNull(LOGIN_TIMEOUT_MS) {
                    authRepository.signInWithPhoneCode(vid, digits)
                }
                if (verifyResult == null) {
                    phoneErrorRes = R.string.login_error_timeout
                } else if (verifyResult.isSuccess) {
                    navController.popBackStack()
                } else {
                    phoneErrorRes = mapAuthError(verifyResult.exceptionOrNull())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                phoneErrorRes = R.string.login_error_generic
            } finally {
                verifyBusy = false
            }
        }
    }

    val phoneCallbacks = remember {
        object : PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
            override fun onVerificationCompleted(credential: PhoneAuthCredential) {
                // M4: this send reached a terminal state, whatever the
                // branch below does — the watchdog must not fire for it.
                phoneSendDone = true
                val smsCode = credential.smsCode
                val vid = verificationId
                when {
                    smsCode != null && vid != null -> {
                        // Auto-retrieved code: verify without another tap.
                        verifyPhoneCode(vid, smsCode)
                    }
                    smsCode != null -> {
                        // Code retrieved before onCodeSent delivered the
                        // id: pre-fill it; Verify runs once the id
                        // arrives and the user taps Verify.
                        code = smsCode
                    }
                    else -> {
                        // Instant verification, no SMS code: the device
                        // already proved the number — complete the
                        // sign-in with the credential itself instead of
                        // asking for an SMS that will never come.
                        // m5: bump the generation so the pending send
                        // watchdog (30 s) cannot fire mid-sign-in and
                        // clear phoneBusy / show a timeout error while
                        // this sign-in (own 30 s timeout) is in flight.
                        phoneSendGen += 1
                        phoneErrorRes = null
                        phoneBusy = true
                        scope.launch {
                            try {
                                val result = withTimeoutOrNull(LOGIN_TIMEOUT_MS) {
                                    authRepository.signInWithPhoneCredential(credential)
                                }
                                if (result == null) {
                                    phoneErrorRes = R.string.login_error_timeout
                                } else if (result.isSuccess) {
                                    navController.popBackStack()
                                } else {
                                    phoneErrorRes = mapAuthError(result.exceptionOrNull())
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                phoneErrorRes = R.string.login_error_generic
                            } finally {
                                phoneBusy = false
                            }
                        }
                    }
                }
            }

            override fun onVerificationFailed(e: FirebaseException) {
                // M4: terminal for this send — the watchdog must not
                // fire for it (and a later re-send gets a fresh flag).
                phoneSendDone = true
                phoneBusy = false
                phoneErrorRes = mapAuthError(e)
            }

            override fun onCodeSent(
                sentVerificationId: String,
                token: PhoneAuthProvider.ForceResendingToken
            ) {
                verificationId = sentVerificationId
                codeSent = true
                // M4: terminal for this send.
                phoneSendDone = true
                phoneBusy = false
            }
        }
    }

    fun sendPhoneCode() {
        if (phoneBusy || verifyBusy) return
        val normalized = normaliseEgyptianPhone(phone)
        if (normalized == null) {
            phoneErrorRes = R.string.login_error_invalid_phone
            return
        }
        val activity = context as? Activity
        if (activity == null) {
            phoneErrorRes = R.string.login_error_generic
            return
        }
        phoneErrorRes = null
        phoneBusy = true
        phoneSendGen += 1
        val gen = phoneSendGen
        // M4: a fresh send has not completed yet — without this reset
        // the watchdog below could never fire on any re-send.
        phoneSendDone = false
        // Callback-based start: no Result to await. The 60 s Firebase
        // timeout lives in PhoneAuthOptions; this watchdog covers the
        // case where no callback fires at all (still spinning at 30 s).
        // M4: gated on the per-send flag, not on codeSent (which is
        // never reset and would disable the watchdog after the first
        // send ever completed).
        scope.launch {
            delay(LOGIN_TIMEOUT_MS)
            if (gen == phoneSendGen && phoneBusy && !phoneSendDone) {
                phoneBusy = false
                phoneErrorRes = R.string.login_error_timeout
            }
        }
        try {
            authRepository.startPhoneVerification(normalized, activity, phoneCallbacks)
        } catch (_: Exception) {
            phoneBusy = false
            phoneErrorRes = R.string.login_error_generic
        }
    }

    // M3 (restore guard): verificationId is rememberSaveable now, so
    // this fires only if the id was somehow lost while codeSent
    // survived (e.g. process death on an older state): instead of a
    // Verify button that silently does nothing, show the honest
    // re-send prompt — the user taps "Send code" for a fresh code.
    LaunchedEffect(codeSent, verificationId) {
        if (codeSent && verificationId == null) {
            phoneErrorRes = R.string.login_error_code_resend
        }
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { navController.popBackStack() }) {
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
        Spacer(Modifier.height(24.dp))

        // (a) Google
        Text(
            text = stringResource(R.string.login_method_google),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { startGoogleSignIn() },
            enabled = !googleBusy,
            modifier = Modifier.fillMaxWidth()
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
            Spacer(Modifier.height(8.dp))
            ErrorText(stringResource(it))
        }
        Spacer(Modifier.height(24.dp))

        // (b) Phone
        Text(
            text = stringResource(R.string.login_phone_title),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = phone,
            onValueChange = {
                phone = it.filter { c -> isNormalisableDigit(c) || c == '+' || c == ' ' || c == '-' }
                phoneErrorRes = null
            },
            label = { Text(stringResource(R.string.login_phone_label)) },
            placeholder = { Text(stringResource(R.string.login_phone_hint)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            enabled = !phoneBusy && !verifyBusy,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = { sendPhoneCode() },
            // No !codeSent guard: if the SMS never arrives the user can
            // tap again to re-send a fresh code.
            enabled = !phoneBusy && !verifyBusy,
            modifier = Modifier.fillMaxWidth()
        ) {
            if (phoneBusy) {
                CircularProgressIndicator(
                    modifier = Modifier
                        .size(18.dp)
                        .padding(end = 8.dp)
                )
            }
            Text(
                text = stringResource(
                    if (phoneBusy) R.string.login_sending else R.string.login_send_code
                ),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (codeSent) {
            Spacer(Modifier.height(8.dp))
            SuccessText(stringResource(R.string.login_code_sent))
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = code,
                onValueChange = {
                    code = normaliseDigits(it).filter { c -> c in '0'..'9' }.take(6)
                    phoneErrorRes = null
                },
                label = { Text(stringResource(R.string.login_code_label)) },
                placeholder = { Text(stringResource(R.string.login_code_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                enabled = !verifyBusy,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(
                // M3: a null verificationId must show the re-send
                // prompt, never silently no-op (the old `?.let` did).
                onClick = {
                    val vid = verificationId
                    if (vid != null) verifyPhoneCode(vid, code)
                    else phoneErrorRes = R.string.login_error_code_resend
                },
                enabled = !verifyBusy,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (verifyBusy) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(18.dp)
                            .padding(end = 8.dp)
                    )
                }
                Text(
                    text = stringResource(
                        if (verifyBusy) R.string.login_verifying else R.string.login_verify
                    ),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        phoneErrorRes?.let {
            Spacer(Modifier.height(8.dp))
            ErrorText(stringResource(it))
        }
        Spacer(Modifier.height(24.dp))

        // (c) Email / password
        Text(
            text = stringResource(R.string.login_email_title),
            style = MaterialTheme.typography.titleMedium
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = email,
            onValueChange = { email = it; emailErrorRes = null },
            label = { Text(stringResource(R.string.login_email_label)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            enabled = !emailBusy,
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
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
            Spacer(Modifier.height(8.dp))
            ErrorText(stringResource(it))
        }
        Spacer(Modifier.height(12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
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

/**
 * Normalise an Egyptian mobile to E.164 (+20…). Accepts 01xxxxxxxxx,
 * 1xxxxxxxxx, 201xxxxxxxxx and +201xxxxxxxxx (Arabic-Indic digits
 * included); anything else returns null and the caller shows the
 * invalid-phone error. Firebase is the final validator.
 */
private fun normaliseEgyptianPhone(raw: String): String? {
    val digits = normaliseDigits(raw).filter { it in '0'..'9' }
    val national = when {
        digits.startsWith("20") && digits.length == 12 -> digits.substring(2)
        digits.startsWith("0") && digits.length == 11 -> digits.substring(1)
        digits.length == 10 && digits.startsWith("1") -> digits
        else -> return null
    }
    if (national.length != 10 || !national.startsWith("1")) return null
    return "+20$national"
}

/** Digits normaliseDigits actually converts: ASCII, Arabic-Indic and
 * Extended Arabic-Indic. Same helper as OnboardingScreen/ProfileScreen
 * (their copies are file-private). */
private fun isNormalisableDigit(c: Char): Boolean =
    c in '0'..'9' || c in '٠'..'٩' || c in '۰'..'۹'

/** Convert Arabic-Indic / Extended Arabic-Indic digits to Latin digits. */
private fun normaliseDigits(text: String): String {
    val sb = StringBuilder()
    for (c in text) {
        when (c) {
            in '٠'..'٩' -> sb.append('0' + (c - '٠'))
            in '۰'..'۹' -> sb.append('0' + (c - '۰'))
            else -> sb.append(c)
        }
    }
    return sb.toString()
}
