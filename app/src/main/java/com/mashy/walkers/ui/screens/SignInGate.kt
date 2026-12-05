package com.mashy.walkers.ui.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.People
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mashy.walkers.R
import com.mashy.walkers.ui.MashyScreenSidePadding

/**
 * Honest empty state for screens that need a real signed-in user
 * (Walking Buddy, chat, walk requests). It never invents people or
 * content — it says login is needed and offers one button that calls
 * [onSignIn]. The Buddy/Chat agent wires it into those screens and
 * passes a navigation to Routes.LOGIN; this file only builds the
 * component. D12 standing rule: every label is one line, no-wrap,
 * Ellipsis — text never wraps and breaks apart.
 */
@Composable
fun SignInGate(
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MashyScreenSidePadding, vertical = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Icon(
            Icons.Filled.People,
            contentDescription = null,
            modifier = Modifier.size(48.dp),
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.gate_title),
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.gate_body),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
        Spacer(Modifier.height(16.dp))
        // Defect 8: a full-width 56dp primary action, like the other
        // screens' primary buttons.
        Button(
            onClick = onSignIn,
            modifier = Modifier.fillMaxWidth().height(56.dp)
        ) {
            Text(
                text = stringResource(R.string.login_sign_in),
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** Full-screen centred variant of [SignInGate] for screens whose whole
 * content is gated (e.g. the Buddy list while signed out). */
@Composable
fun SignInGateBox(
    onSignIn: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        SignInGate(onSignIn = onSignIn)
    }
}
