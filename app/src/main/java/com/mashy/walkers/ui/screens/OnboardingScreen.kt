package com.mashy.walkers.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.ui.formatNum
import kotlinx.coroutines.launch

/**
 * Welcome / onboarding: language chooser, then profile setup asking for
 * CITY ONLY (name + city), goal presets, optional weight.
 * On finish the profile is saved with onboardingDone = true and we go "home".
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OnboardingScreen(navController: NavController) {
    val repository = AppContainer.repository
    val profile by repository.profileFlow().collectAsState(initial = null)
    val scope = rememberCoroutineScope()

    var step by remember { mutableIntStateOf(0) }
    var language by remember { mutableStateOf("en") }
    var name by remember { mutableStateOf("") }
    var city by remember { mutableStateOf("") }
    var goal by remember { mutableIntStateOf(Constants.DEFAULT_GOAL) }
    var weightText by remember { mutableStateOf("") }
    var errorRes by remember { mutableStateOf<Int?>(null) }
    var saving by remember { mutableStateOf(false) }
    var seeded by remember { mutableStateOf(false) }

    val arabic = language == "ar"

    // Seed the form from any existing profile values once.
    val existing = profile
    if (existing != null && !seeded) {
        seeded = true
        name = existing.name
        city = existing.city
        goal = existing.goal
        language = existing.language
        if (existing.weightKg != Constants.DEFAULT_WEIGHT_KG) {
            weightText = existing.weightKg.toString()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp)
    ) {
        Text(
            text = stringResource(R.string.ob_app_name),
            style = MaterialTheme.typography.headlineMedium
        )
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.ob_step_of, step + 1, 3),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))

        when (step) {
            0 -> {
                Text(
                    text = stringResource(R.string.ob_welcome_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.ob_welcome_sub),
                    style = MaterialTheme.typography.bodyMedium
                )
                Spacer(Modifier.height(24.dp))
                Text(
                    text = stringResource(R.string.ob_lang_title),
                    style = MaterialTheme.typography.titleMedium
                )
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    FilterChip(
                        selected = language == "ar",
                        onClick = {
                            language = "ar"
                            scope.launch {
                                repository.updateProfile(repository.getProfile().copy(language = "ar"))
                            }
                        },
                        label = { Text(stringResource(R.string.ob_lang_ar)) }
                    )
                    FilterChip(
                        selected = language == "en",
                        onClick = {
                            language = "en"
                            scope.launch {
                                repository.updateProfile(repository.getProfile().copy(language = "en"))
                            }
                        },
                        label = { Text(stringResource(R.string.ob_lang_en)) }
                    )
                }
            }
            1 -> {
                Text(
                    text = stringResource(R.string.ob_profile_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.ob_city_only_note),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it; errorRes = null },
                    label = { Text(stringResource(R.string.ob_name_label)) },
                    placeholder = { Text(stringResource(R.string.ob_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = city,
                    onValueChange = { city = it; errorRes = null },
                    label = { Text(stringResource(R.string.ob_city_label)) },
                    placeholder = { Text(stringResource(R.string.ob_city_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            else -> {
                Text(
                    text = stringResource(R.string.ob_goal_title),
                    style = MaterialTheme.typography.titleLarge
                )
                Spacer(Modifier.height(16.dp))
                // 5 preset chips do not fit in one Row on a 360dp phone
                // (~400dp needed vs ~312dp available) — wrap to a second row.
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    for (preset in Constants.GOAL_PRESETS) {
                        FilterChip(
                            selected = goal == preset,
                            onClick = { goal = preset },
                            label = { Text(formatNum(preset.toLong(), arabic)) }
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                // Custom goal: presets alone can't pick e.g. 12,000.
                Text(
                    text = formatNum(goal.toLong(), arabic) + " " +
                        stringResource(R.string.common_steps),
                    style = MaterialTheme.typography.titleMedium
                )
                Slider(
                    value = goal.toFloat(),
                    onValueChange = { goal = (it / 1000).toInt() * 1000 },
                    valueRange = 3000f..20000f,
                    steps = 16,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(24.dp))
                OutlinedTextField(
                    value = weightText,
                    onValueChange = {
                        weightText = it.filter { c -> c.isDigit() }
                        errorRes = null
                    },
                    label = {
                        Text(
                            stringResource(R.string.ob_weight_label) +
                                " — " + stringResource(R.string.common_optional)
                        )
                    },
                    placeholder = { Text(stringResource(R.string.ob_weight_hint)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }

        errorRes?.let {
            Spacer(Modifier.height(12.dp))
            Text(stringResource(it), color = MaterialTheme.colorScheme.error)
        }

        Spacer(Modifier.height(32.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (step > 0) {
                OutlinedButton(onClick = { step -= 1; errorRes = null }) {
                    Text(stringResource(R.string.common_back))
                }
            }
            Button(
                enabled = !saving,
                onClick = {
                    when (step) {
                        0 -> {
                            step = 1
                        }
                        1 -> {
                            when {
                                name.isBlank() -> errorRes = R.string.ob_name_required
                                city.isBlank() -> errorRes = R.string.ob_city_required
                                else -> {
                                    errorRes = null
                                    step = 2
                                }
                            }
                        }
                        else -> {
                            val weight = weightText.toIntOrNull()
                            if (weightText.isNotBlank() && (weight == null || weight !in 30..300)) {
                                errorRes = R.string.ob_weight_invalid
                                return@Button
                            }
                            saving = true
                            scope.launch {
                                try {
                                    val p = repository.getProfile()
                                    repository.updateProfile(
                                        p.copy(
                                            name = name.trim(),
                                            city = city.trim(),
                                            goal = goal,
                                            weightKg = weight ?: p.weightKg,
                                            language = language,
                                            onboardingDone = true
                                        )
                                    )
                                    navController.navigate("home") {
                                        popUpTo("onboarding") { inclusive = true }
                                    }
                                } catch (e: Exception) {
                                    errorRes = R.string.dt2_ob_save_error
                                } finally {
                                    saving = false
                                }
                            }
                        }
                    }
                }
            ) {
                if (saving) {
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(18.dp)
                            .padding(end = 8.dp)
                    )
                    Text(stringResource(R.string.ob_saving))
                } else if (step == 2) {
                    Text(stringResource(R.string.ob_finish))
                } else {
                    Text(stringResource(R.string.ob_continue))
                }
            }
        }
    }
}
