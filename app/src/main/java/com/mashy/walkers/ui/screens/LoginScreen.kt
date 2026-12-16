package com.mashy.walkers.ui.screens

import android.app.Activity
import android.content.Context
import android.content.res.Resources
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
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
import androidx.compose.material3.Surface
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigation.NavController
import com.google.android.gms.auth.api.signin.GoogleSignIn
import com.google.android.gms.auth.api.signin.GoogleSignInOptions
import com.google.android.gms.auth.api.signin.GoogleSignInStatusCodes
import com.google.android.gms.common.api.ApiException
import com.google.firebase.auth.FirebaseAuthException
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.navigation.Routes
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Network-call timeout: a hung sign-in never spins forever — it ends in
 * an honest timeout error with a retry (the button re-enables). */
private const val LOGIN_TIMEOUT_MS = 30_000L

/**
 * FINAL-3: after a sign-in timeout, FirebaseAuth may already
 * hold a signed-in user (the request landed, only the reply was
 * slow) — showing "request took too long" then is wrong. The
 * timeout branches re-check the current uid and treat a
 * non-blank one as success (navigate) instead of an error.
 */
internal fun loginTimeoutActuallySignedIn(currentUid: String?): Boolean =
    !currentUid.isNullOrBlank()
private const val TAG = "LoginScreen"

/**
 * Sign-in / sign-up with two methods: Google and email/password.
 * Session persistence is FirebaseAuth's own — no second session store
 * is built here. Every long action shows waiting / success / error
 * state and its button re-enables for a retry.
 *
 * The screen leads with SIGN-UP, like a normal auth landing: a Google
 * sign-up button (starts the flow directly) and an Email sign-up
 * button (expands the email form in create mode), with a quieter
 * "Already have an account? Sign in" line underneath that opens the
 * same email form in sign-in mode. There is no way past this screen
 * without an account: first launch continues to onboarding only after
 * a successful sign-in or sign-up.
 *
 * The [mode] argument ([Routes.LOGIN_MODE_SIGNUP] / [Routes.LOGIN_MODE_SIGNIN],
 * default signup) decides the opening state. SIGNIN mode — reached
 * from a button labelled "Sign in" (Profile → Account, the Buddy /
 * chat sign-in gates) — opens on the sign-in form directly: the
 * Google sign-in button above the email sign-in form, with a "New to
 * Mashy? Sign up" link below to flip to sign-up. There is no
 * sign-up chooser: Back from the sign-up form returns to the sign-in
 * form, Back from the sign-in form leaves the screen.
 *
 * Where a successful sign-in goes depends on the local profile:
 * already completed (opened from Profile / a sign-in gate) → pop back
 * to the caller, as before; not set up yet (first launch) → continue
 * to the existing onboarding, popping the login off the stack so Back
 * from onboarding exits instead of returning to it.
 *
 * The back arrow collapses the email form back to the chooser first
 * and only leaves the screen when the chooser is showing. On the
 * start destination there is nothing to pop, so Back finishes the
 * activity — the standard first-screen behaviour. The arrow itself is
 * hidden on the start destination (no back target).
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
 *
 * R6: offline shows a banner (internet is needed to create an
 * account / sign in) with Try again re-checking connectivity;
 * a cancelled Google flow shows nothing; a Google error wraps
 * over as many lines as it needs; the email field is always LTR.
 * Rendering lives in stateless [LoginContent].
 */
@Composable
fun LoginScreen(navController: NavController, mode: String = Routes.LOGIN_MODE_SIGNUP) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val authRepository = AppContainer.authRepository

    // Opening mode, from the route's ?mode= argument (default signup):
    // SIGNUP leads with the create-account options (first launch);
    // SIGNIN opens the sign-in form directly (Profile / sign-in
    // gates). Fixed per back-stack entry, so a plain val is enough —
    // no remember needed.
    val isSignInMode = mode == Routes.LOGIN_MODE_SIGNIN

    // First-run gate state: the profile row always exists after
    // seeding; onboardingDone tells whether the local profile was
    // ever completed. False means this screen is the start destination
    // (fresh install): a successful sign-in continues to onboarding.
    // True means it was opened from Profile / a sign-in gate: success
    // pops back to the caller.
    val profile by AppContainer.repository.profileFlow().collectAsState(initial = null)
    val onboardingDone = profile?.onboardingDone == true

    // R6 offline banner: checked on entry, on resume and on the
    // banner's Try again. No VALIDATED claim — an internet-capable
    // network is enough to hide the banner; a real failure still
    // reports through the mapped auth errors below.
    var offline by remember { mutableStateOf(!isOnlineLogin(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        offline = !isOnlineLogin(context)
    }

    // Chooser state: false shows the sign-up options, true shows the
    // email form in place. Saveable so rotation keeps the form open
    // (and the typed email/password below) instead of dropping the
    // user back to the chooser mid-sign-in. Sign-in mode opens on the
    // form directly, so it starts true there.
    var showEmailForm by rememberSaveable { mutableStateOf(isSignInMode) }

    // Email form mode: true = create account (sign-up), false = sign
    // in. The chooser sets it explicitly for each entry point (Email
    // sign-up button vs "Already have an account?" line), and the
    // in-form switch link flips it. Sign-in mode starts in sign-in
    // flavour.
    var emailIsSignUp by rememberSaveable { mutableStateOf(!isSignInMode) }

    // Where a successful sign-in goes (see the KDoc): profile done →
    // back to the caller; profile not set up (first launch) → the
    // existing onboarding, with the login popped off the stack.
    // Declared before the Google/email flows below: local functions
    // must be declared before use.
    fun onSignedIn() {
        if (onboardingDone) {
            navController.popBackStack()
        } else {
            navController.navigate(Routes.ONBOARDING) {
                // The login route now carries an optional ?mode=
                // query argument, so the bare "login" string no
                // longer identifies this destination for
                // popUpTo(route) — pop by destination id instead,
                // which is exact. (The id is this screen's own
                // destination: these callbacks only run while the
                // login screen is displayed.)
                navController.currentDestination?.id?.let { popUpTo(it) { inclusive = true } }
            }
        }
    }

    // ---- Google ------------------------------------------------------
    var googleBusy by remember { mutableStateOf(false) }
    var googleErrorRes by rememberSaveable { mutableStateOf<Int?>(null) }

    val googleLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK && result.data == null) {
            // Chooser dismissed with no result: the user backed out
            // mid-flow. That is a cancellation, not a failure — clear
            // any error and reset busy without showing an error line.
            // (A cancelled attempt must not show "failed".)
            // NOTE: a non-OK result that DOES carry data is not a plain
            // back-out — it is a sign-in that died after account
            // selection, so it falls through below and its failure is
            // extracted from the intent and shown instead of swallowed.
            Log.w(TAG, "Google sign-in cancelled (resultCode=${result.resultCode}, no data)")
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
                    // FINAL-3: re-check before claiming a timeout —
                    // sign-in may have landed while we waited.
                    if (loginTimeoutActuallySignedIn(
                            authRepository.currentUid()
                        )
                    ) {
                        googleErrorRes = null
                        onSignedIn()
                    } else {
                        googleErrorRes = R.string.login_error_timeout
                    }
                } else if (authResult.isSuccess) {
                    onSignedIn()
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
    var resetSent by rememberSaveable { mutableStateOf(false) }
    var resetBusy by remember { mutableStateOf(false) }

    fun sendPasswordReset() {
        if (resetBusy || emailBusy) return
        val trimmedEmail = email.trim()
        if (!isValidEmail(trimmedEmail)) {
            emailErrorRes = R.string.login_error_invalid_email
            return
        }
        emailErrorRes = null
        resetSent = false
        resetBusy = true
        scope.launch {
            try {
                val result = withTimeoutOrNull(LOGIN_TIMEOUT_MS) {
                    authRepository.sendPasswordResetEmail(trimmedEmail)
                }
                val code = (result?.exceptionOrNull() as?
                    FirebaseAuthException)?.errorCode
                if (result == null) {
                    emailErrorRes = R.string.login_error_timeout
                } else if (result.isSuccess ||
                    code == "ERROR_USER_NOT_FOUND"
                ) {
                    // Generic either way: never reveal whether
                    // the email is registered.
                    resetSent = true
                } else {
                    emailErrorRes = mapAuthError(
                        result.exceptionOrNull()
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emailErrorRes = R.string.login_error_generic
            } finally {
                resetBusy = false
            }
        }
    }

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
                    // FINAL-3: same re-check as the Google path.
                    if (loginTimeoutActuallySignedIn(
                            authRepository.currentUid()
                        )
                    ) {
                        emailErrorRes = null
                        onSignedIn()
                    } else {
                        emailErrorRes = R.string.login_error_timeout
                    }
                } else if (emailResult.isSuccess) {
                    onSignedIn()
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

    // Back is mode-aware. Sign-up mode: back first collapses the
    // email form to the chooser (resetting it to the sign-up mode the
    // chooser leads with); only when the chooser is showing does it
    // leave the screen. Sign-in mode has no chooser — the form opens
    // directly — so back from the sign-up form returns to the sign-in
    // form, and back from the sign-in form leaves the screen. From a
    // caller that pops back to it; on the start destination there is
    // nothing to pop, so the activity finishes — the standard
    // first-screen back behaviour. Applies to the top back arrow and
    // the system back gesture alike.
    fun onBack() {
        if (showEmailForm && !isSignInMode) {
            showEmailForm = false
            emailIsSignUp = true
            emailErrorRes = null
        } else if (showEmailForm && isSignInMode && emailIsSignUp) {
            emailIsSignUp = false
            emailErrorRes = null
        } else if (!navController.popBackStack()) {
            generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()?.finish()
        }
    }
    BackHandler(onBack = ::onBack)

    // R6.1 language toggle at the top of the create-account
    // screen (moved off onboarding step 1; Settings keeps its
    // own). Same mechanism as before: persist the profile
    // language at once and MainActivity applies the locale, so
    // this screen itself switches. Guarded against rapid taps;
    // a persist failure surfaces instead of silently reverting.
    var languageSaving by remember { mutableStateOf(false) }
    var languageErrorRes by rememberSaveable { mutableStateOf<Int?>(null) }
    val language = profile?.language
        ?.let { if (it == "en" || it == "ar") it else "en" } ?: "en"
    fun pickLanguage(picked: String) {
        // M2 (Claude ed04673): on the first-run screen the
        // English chip was dead after switching to Arabic. The
        // old equality guard could swallow the tap whenever the
        // collected profile lagged the applied locale, and the
        // write ran on the composition scope that the locale
        // recreate cancels. Always write the pick (idempotent),
        // and write it NonCancellable so the recreate that the
        // switch itself triggers cannot cancel it half-way.
        if (languageSaving) return
        languageSaving = true
        languageErrorRes = null
        scope.launch {
            try {
                withContext(NonCancellable) {
                    AppContainer.repository.updateProfileAtomically {
                        it.copy(language = picked)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                languageErrorRes = R.string.dt2_ob_save_error
            } finally {
                languageSaving = false
            }
        }
    }

    LoginContent(
        state = LoginState(
            isSignInMode = isSignInMode,
            showEmailForm = showEmailForm,
            emailIsSignUp = emailIsSignUp,
            isRoot = navController.previousBackStackEntry == null,
            offline = offline,
            googleBusy = googleBusy,
            googleErrorRes = googleErrorRes,
            email = email,
            password = password,
            emailErrorRes = emailErrorRes,
            emailBusy = emailBusy,
            resetSent = resetSent,
            resetBusy = resetBusy,
            language = language,
            languageSaving = languageSaving,
            languageErrorRes = languageErrorRes
        ),
        callbacks = LoginCallbacks(
            onBack = ::onBack,
            onGoogle = ::startGoogleSignIn,
            onEmailSignUp = { emailIsSignUp = true; showEmailForm = true },
            onHaveAccount = { emailIsSignUp = false; showEmailForm = true },
            onEmailChange = { email = it; emailErrorRes = null },
            onPasswordChange = { password = it; emailErrorRes = null },
            onSubmit = { submitEmail(createAccount = emailIsSignUp) },
            onForgotPassword = ::sendPasswordReset,
            onSwitchMode = {
                emailIsSignUp = !emailIsSignUp
                emailErrorRes = null
            },
            onRetryOffline = { offline = !isOnlineLogin(context) },
            onLanguage = ::pickLanguage
        )
    )
}

data class LoginState(
    val isSignInMode: Boolean = false,
    val showEmailForm: Boolean = false,
    val emailIsSignUp: Boolean = true,
    val isRoot: Boolean = true,
    val offline: Boolean = false,
    val googleBusy: Boolean = false,
    val googleErrorRes: Int? = null,
    val email: String = "",
    val password: String = "",
    val emailErrorRes: Int? = null,
    val emailBusy: Boolean = false,
    val resetSent: Boolean = false,
    val resetBusy: Boolean = false,
    /** Stored profile language ("en" / "ar") for the toggle. */
    val language: String = "en",
    val languageSaving: Boolean = false,
    val languageErrorRes: Int? = null,
    val isSample: Boolean = false
) {
    /** The header follows the mode: sign-up framing on the chooser
     * and the create-account form, sign-in on the sign-in form. */
    val isSignInForm: Boolean get() = showEmailForm && !emailIsSignUp
}

data class LoginCallbacks(
    val onBack: () -> Unit = {},
    val onGoogle: () -> Unit = {},
    val onEmailSignUp: () -> Unit = {},
    val onHaveAccount: () -> Unit = {},
    val onEmailChange: (String) -> Unit = {},
    val onPasswordChange: (String) -> Unit = {},
    val onSubmit: () -> Unit = {},
    val onForgotPassword: () -> Unit = {},
    val onSwitchMode: () -> Unit = {},
    val onRetryOffline: () -> Unit = {},
    val onLanguage: (String) -> Unit = {}
)

/**
 * Language toggle chip (M2): a plain clickable Surface instead
 * of Material FilterChip, whose selected/unselected click was
 * dead for English on the first-run Arabic screen. Not
 * focusable, so a hardware/IME Enter meant for the form can
 * never activate a chip and flip the language mid-sign-up.
 */
@Composable
private fun LanguageChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = LocalMashyColors.current
    Surface(
        shape = RoundedCornerShape(50),
        color = if (selected) colors.primaryContainer
        else colors.surface,
        border = BorderStroke(
            1.dp,
            if (selected) colors.primary else colors.outlineVariant
        ),
        modifier = Modifier
            .focusProperties { canFocus = false }
            .semantics { this.selected = selected }
            .clickable(enabled = enabled, onClick = onClick)
    ) {
        FitText(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) colors.onPrimaryContainer
            else colors.onSurface,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
        )
    }
}

/**
 * Stateless login rendering (R6): create-account chooser with
 * "Already have an account? Sign in" underneath, the email form
 * (always LTR), the offline banner with Try again, and honest
 * busy/error states. Labels shrink to one line (D12); errors
 * wrap over as many lines as they need.
 */
@Composable
fun LoginContent(
    state: LoginState,
    callbacks: LoginCallbacks = LoginCallbacks()
) {
    val colors = LocalMashyColors.current
    val focusManager = LocalFocusManager.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            // B02: keyboard shrinks the form area below (which
            // scrolls) instead of covering the fields / button.
            .imePadding()
            .padding(horizontal = MashyScreenSidePadding, vertical = 24.dp)
    ) {
        // R6.1: small language toggle at the very top, so the
        // first screen is usable in Arabic at once.
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            LanguageChip(
                label = stringResource(R.string.ob_lang_ar),
                selected = state.language == "ar",
                enabled = !state.languageSaving,
                onClick = { callbacks.onLanguage("ar") }
            )
            Spacer(Modifier.size(8.dp))
            LanguageChip(
                label = stringResource(R.string.ob_lang_en),
                selected = state.language == "en",
                enabled = !state.languageSaving,
                onClick = { callbacks.onLanguage("en") }
            )
        }
        state.languageErrorRes?.let {
            Spacer(Modifier.height(8.dp))
            ErrorText(stringResource(it))
        }
        Spacer(Modifier.height(8.dp))
        // F13: app identity — logo + name, not a bare form.
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Image(
                painter = painterResource(R.drawable.ic_splash_logo),
                contentDescription = null,
                modifier = Modifier.size(width = 150.dp, height = 104.dp)
            )
            FitText(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge.copy(
                    fontWeight = FontWeight.Bold
                ),
                color = colors.onSurface
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            // B03: no 48dp placeholder on the root screen — the
            // title starts at the same edge as the note and the
            // buttons below it.
            if (!state.isRoot) {
                IconButton(onClick = callbacks.onBack) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.back)
                    )
                }
            }
            FitText(
                text = stringResource(
                    if (state.isSignInForm) R.string.login_title
                    else R.string.login_signup_title
                ),
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontWeight = FontWeight.Bold
                ),
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            if (state.isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(
                if (state.isSignInForm) {
                    R.string.login_sign_in_needed_note
                } else {
                    R.string.login_signup_note
                }
            ),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant
        )
        if (state.offline) {
            Spacer(Modifier.height(MashySpacing.m))
            DesignCard {
                FitText(
                    text = stringResource(
                        if (state.isSignInForm) {
                            R.string.r6_login_offline_signin
                        } else {
                            R.string.r6_login_offline_signup
                        }
                    ),
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontWeight = FontWeight.Bold
                    ),
                    color = colors.onSurface
                )
                Spacer(Modifier.height(MashySpacing.s))
                Text(
                    text = stringResource(R.string.r6_login_offline_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant
                )
                Spacer(Modifier.height(MashySpacing.m))
                PrimaryButton(
                    text = stringResource(R.string.common_retry),
                    onClick = callbacks.onRetryOffline
                )
            }
        }

        // B03: options/form follow the header with a normal gap
        // (they used to be vertically centred, leaving a huge
        // empty band under the title). The inner column scrolls
        // if the form outgrows the space (small screen + open
        // keyboard, B02) instead of clipping.
        Spacer(Modifier.height(24.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            contentAlignment = Alignment.TopCenter
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                // Sign-up mode only: in sign-in mode the form opens
                // directly (showEmailForm starts true and Back never
                // collapses it), so this chooser never renders there.
                if (!state.showEmailForm) {
                    // (1) Google sign-up — starts the flow directly.
                    LoginGoogleButton(
                        busy = state.googleBusy,
                        signUp = true,
                        onClick = callbacks.onGoogle
                    )
                    state.googleErrorRes?.let {
                        ErrorText(stringResource(it))
                    }
                    // (2) Email sign-up — expands the email form in
                    // create mode.
                    OutlinedButton(
                        onClick = callbacks.onEmailSignUp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(56.dp)
                    ) {
                        FitText(
                            text = stringResource(R.string.login_signup_email),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                    // (3) Returning user — a quieter line under the
                    // sign-up options; opens the same email form in
                    // sign-in mode.
                    TextButton(onClick = callbacks.onHaveAccount) {
                        FitText(
                            text = stringResource(R.string.login_have_account),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                } else {
                    // The Google button sits above the email form
                    // whenever the form is in sign-in flavour — in
                    // sign-in mode, and in sign-up mode after tapping
                    // "Already have an account?". Its label follows
                    // the form's current flavour (the switch link
                    // below flips the whole screen between sign-in
                    // and sign-up). In the create-account form the
                    // chooser's Google button is the only one.
                    if (state.isSignInMode || !state.emailIsSignUp) {
                        LoginGoogleButton(
                            busy = state.googleBusy,
                            signUp = state.emailIsSignUp,
                            onClick = callbacks.onGoogle
                        )
                        state.googleErrorRes?.let {
                            ErrorText(stringResource(it))
                        }
                    }
                    // Email form, revealed in place. Its title and
                    // primary button follow the mode: create account
                    // for sign-up, sign in for the returning user.
                    FitText(
                        text = stringResource(
                            if (state.emailIsSignUp) {
                                R.string.login_create_account
                            } else {
                                R.string.login_sign_in
                            }
                        ),
                        style = MaterialTheme.typography.titleLarge.copy(
                            fontWeight = FontWeight.Bold
                        ),
                        color = colors.onSurface,
                        modifier = Modifier.fillMaxWidth()
                    )
                    // Email and password are always LTR, even in
                    // the Arabic UI (design section 1).
                    CompositionLocalProvider(
                        LocalLayoutDirection provides LayoutDirection.Ltr
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            OutlinedTextField(
                                value = state.email,
                                onValueChange = callbacks.onEmailChange,
                                label = {
                                    Text(
                                        stringResource(
                                            R.string.login_email_label
                                        )
                                    )
                                },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Email,
                                    imeAction = ImeAction.Next
                                ),
                                keyboardActions = KeyboardActions(
                                    onNext = {
                                        focusManager.moveFocus(
                                            FocusDirection.Down
                                        )
                                    }
                                ),
                                enabled = !state.emailBusy,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = state.password,
                                onValueChange = callbacks.onPasswordChange,
                                label = {
                                    Text(
                                        stringResource(
                                            R.string.login_password_label
                                        )
                                    )
                                },
                                singleLine = true,
                                visualTransformation =
                                    PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(
                                    keyboardType = KeyboardType.Password,
                                    imeAction = ImeAction.Done
                                ),
                                // B02: Done on the last field submits
                                // (same validation/busy guard as the
                                // button; submitEmail ignores re-entry).
                                keyboardActions = KeyboardActions(
                                    onDone = {
                                        if (!state.emailBusy) {
                                            callbacks.onSubmit()
                                        }
                                    }
                                ),
                                enabled = !state.emailBusy,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                    }
                    state.emailErrorRes?.let {
                        ErrorText(stringResource(it))
                    }
                    // One primary button for the current mode — the
                    // other mode is one quiet tap away below it.
                    // 56dp like the Google / Email buttons above, so
                    // all primary actions match.
                    Button(
                        onClick = callbacks.onSubmit,
                        enabled = !state.emailBusy,
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        if (state.emailBusy) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .size(18.dp)
                                    .padding(end = 8.dp)
                            )
                        }
                        FitText(
                            text = stringResource(
                                when {
                                    state.emailBusy && state.emailIsSignUp ->
                                        R.string.login_creating
                                    state.emailBusy ->
                                        R.string.login_signing_in
                                    state.emailIsSignUp ->
                                        R.string.login_create_account
                                    else -> R.string.login_sign_in
                                }
                            ),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                    if (!state.emailIsSignUp) {
                        TextButton(
                            onClick = callbacks.onForgotPassword,
                            enabled = !state.emailBusy &&
                                !state.resetBusy
                        ) {
                            FitText(
                                text = stringResource(
                                    if (state.resetBusy) {
                                        R.string.login_reset_sending
                                    } else {
                                        R.string.login_forgot_password
                                    }
                                ),
                                style = MaterialTheme.typography
                                    .labelLarge
                            )
                        }
                        if (state.resetSent) {
                            Text(
                                text = stringResource(
                                    R.string.login_reset_sent
                                ),
                                style = MaterialTheme.typography
                                    .bodyMedium,
                                color = colors.onSurfaceVariant
                            )
                        }
                    }
                    // Switch modes without leaving the form; the typed
                    // email/password stay, the error clears.
                    TextButton(onClick = callbacks.onSwitchMode) {
                        FitText(
                            text = stringResource(
                                if (state.emailIsSignUp) {
                                    R.string.login_have_account
                                } else {
                                    R.string.login_new_to_mashy
                                }
                            ),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LoginGoogleButton(
    busy: Boolean,
    signUp: Boolean,
    onClick: () -> Unit
) {
    Button(
        onClick = onClick,
        enabled = !busy,
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp)
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier
                    .size(18.dp)
                    .padding(end = 8.dp)
            )
        }
        FitText(
            text = stringResource(
                when {
                    busy -> R.string.login_signing_in
                    signUp -> R.string.login_signup_google
                    else -> R.string.login_signin_google
                }
            ),
            style = MaterialTheme.typography.labelLarge
        )
    }
}

/** Screenshot sample states, clearly labelled مثال/Example. */
internal fun loginSampleState(
    kind: String,
    arabic: Boolean = false
): LoginState = when (kind) {
    "signin" -> LoginState(
        isSignInMode = true,
        showEmailForm = true,
        emailIsSignUp = false,
        isRoot = false,
        language = if (arabic) "ar" else "en",
        isSample = true
    )
    "offline" -> LoginState(
        offline = true,
        language = if (arabic) "ar" else "en",
        isSample = true
    )
    else -> LoginState(
        language = if (arabic) "ar" else "en",
        isSample = true
    )
}

/** Connectivity for the offline banner (no VALIDATED claim). */
private fun isOnlineLogin(context: Context): Boolean = try {
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE)
        as? ConnectivityManager
    val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
    caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
} catch (_: Exception) {
    true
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
