package com.mashy.walkers.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.AuthMethod
import kotlinx.coroutines.launch

/**
 * Login options: Google, Phone, Email.
 *
 * Google: Credential Manager is not a dependency, so there is no real Google
 * sign-in in this build. The Google button says so honestly and offers
 * Email / Phone instead. Google sign-in is never faked.
 *
 * Phone / Email: a simple local account form (name + phone/email) that stores
 * authMethod + authId in the profile and navigates to "onboarding"
 * (or "home" when onboarding is already done). No account data is invented.
 */
@Composable
fun LoginScreen(navController: NavController) {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val scope = rememberCoroutineScope()

    var method by remember { mutableStateOf<String?>(null) } // "phone" | "email"
    var showGoogleNote by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var credential by remember { mutableStateOf("") }
    var errorRes by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp)
    ) {
        Text(
            text = stringResource(R.string.login_title),
            style = MaterialTheme.typography.headlineMedium
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.login_sub),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))

        OutlinedButton(
            onClick = { showGoogleNote = true; method = null },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.login_google))
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            onClick = { method = "phone"; showGoogleNote = false; errorRes = null },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.login_phone))
        }
        Spacer(Modifier.height(12.dp))
        OutlinedButton(
            onClick = { method = "email"; showGoogleNote = false; errorRes = null },
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(stringResource(R.string.login_email))
        }

        if (showGoogleNote) {
            Spacer(Modifier.height(16.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(R.string.login_google_title),
                        style = MaterialTheme.typography.titleMedium
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.login_google_body),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }

        if (method != null) {
            Spacer(Modifier.height(24.dp))
            Text(
                text = if (method == "phone") stringResource(R.string.login_phone)
                else stringResource(R.string.login_email),
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = name,
                onValueChange = { name = it; errorRes = null },
                label = { Text(stringResource(R.string.login_name_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = credential,
                onValueChange = { credential = it; errorRes = null },
                label = {
                    Text(
                        if (method == "phone") stringResource(R.string.login_phone_label)
                        else stringResource(R.string.login_email_label)
                    )
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(
                    keyboardType = if (method == "phone") KeyboardType.Phone else KeyboardType.Email
                ),
                modifier = Modifier.fillMaxWidth()
            )
            errorRes?.let {
                Spacer(Modifier.height(12.dp))
                Text(stringResource(it), color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.height(16.dp))
            Button(
                enabled = !saving,
                onClick = {
                    val trimmed = credential.trim()
                    when {
                        name.isBlank() || trimmed.isEmpty() -> {
                            errorRes = R.string.login_error_empty
                            return@Button
                        }
                        method == "phone" &&
                            features.normalisePhone(trimmed).length !in 7..15 -> {
                            errorRes = R.string.login_error_phone
                            return@Button
                        }
                        method == "email" &&
                            !Regex("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$").matches(trimmed) -> {
                            errorRes = R.string.login_error_email
                            return@Button
                        }
                        else -> {
                            saving = true
                            scope.launch {
                                try {
                                    val p = repository.getProfile()
                                    val authId = if (method == "phone") {
                                        features.normalisePhone(trimmed)
                                    } else {
                                        trimmed
                                    }
                                    repository.updateProfile(
                                        p.copy(
                                            name = name.trim(),
                                            authMethod = if (method == "phone") {
                                                AuthMethod.PHONE.name
                                            } else {
                                                AuthMethod.EMAIL.name
                                            },
                                            authId = authId
                                        )
                                    )
                                    val done = repository.getProfile().onboardingDone
                                    navController.navigate(if (done) "home" else "onboarding") {
                                        popUpTo("login") { inclusive = true }
                                    }
                                } catch (e: Exception) {
                                    errorRes = R.string.dt2_login_save_error
                                } finally {
                                    saving = false
                                }
                            }
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                if (saving) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(18.dp)
                            .padding(end = 8.dp)
                    )
                    Text(stringResource(R.string.login_saving))
                } else {
                    Text(stringResource(R.string.login_continue))
                }
            }
        }
    }
}
