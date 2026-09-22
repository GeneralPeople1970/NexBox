package com.nexbox.app.view.spoof

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SimCard
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import com.nexbox.app.R
import com.nexbox.app.ui.components.*
import com.nexbox.app.ui.theme.NexBoxSpacing
import top.niunaijun.blackbox.fake.device.SimCarrier
import top.niunaijun.blackbox.fake.device.SimProfile

@Composable
fun SimProfileEditor(value: SimProfile, onChange: (SimProfile) -> Unit) {
    Spacer(Modifier.height(NexBoxSpacing.lg))
    Row(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.sim_profile_title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Switch(checked = value.enabled, onCheckedChange = { onChange(value.withEnabled(it)) })
    }
    Text(stringResource(R.string.sim_profile_hint), style = MaterialTheme.typography.bodySmall)
    if (!value.enabled) return
    val countOptions = listOf(stringResource(R.string.sim_none), stringResource(R.string.sim_single), stringResource(R.string.sim_dual))
    NexBoxPickerRow(Icons.Default.SimCard, stringResource(R.string.sim_card_count), countOptions[value.cards.size],
        countOptions, value.cards.size, { onChange(value.withCount(it)) }, showDivider = false)
    value.cards.forEach { card ->
        Spacer(Modifier.height(NexBoxSpacing.md))
        Text(stringResource(R.string.sim_slot_title, card.slotIndex + 1, card.subscriptionId), style = MaterialTheme.typography.titleSmall)
        CarrierPicker(stringResource(R.string.sim_home_carrier), card.home) { onChange(value.withCard(card.withHome(it))) }
        OutlinedTextField(value = card.phoneNumber, onValueChange = { onChange(value.withCard(card.withPhoneNumber(it))) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
            singleLine = true, label = { Text(stringResource(R.string.sim_phone)) }, modifier = Modifier.fillMaxWidth())
        Text(stringResource(R.string.sim_phone_hint, "+" + card.home.dialCode), style = MaterialTheme.typography.bodySmall)
        Row(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.sim_roaming), modifier = Modifier.weight(1f))
            Switch(checked = card.roaming, onCheckedChange = { onChange(value.withCard(card.withRoaming(it))) })
        }
        if (card.roaming) CarrierPicker(stringResource(R.string.sim_network_carrier), card.network) {
            onChange(value.withCard(card.withNetwork(it)))
        }
        Text("IMSI: " + card.imsi + "\nICCID: " + card.iccid, style = MaterialTheme.typography.bodySmall)
        TextButton(onClick = { onChange(value.withCard(card.randomized())) }) { Text(stringResource(R.string.sim_randomize_ids)) }
    }
    if (value.cards.isNotEmpty()) {
        val options = value.cards.map { stringResource(R.string.sim_default_option, it.slotIndex + 1, it.home.name) }
        DefaultPicker(stringResource(R.string.sim_default_voice), options, value.cards.indexOfFirst { it.subscriptionId == value.defaultVoiceSubId }) {
            onChange(value.withDefaults(value.cards[it].subscriptionId, value.defaultDataSubId, value.defaultSmsSubId))
        }
        DefaultPicker(stringResource(R.string.sim_default_data), options, value.cards.indexOfFirst { it.subscriptionId == value.defaultDataSubId }) {
            onChange(value.withDefaults(value.defaultVoiceSubId, value.cards[it].subscriptionId, value.defaultSmsSubId))
        }
        DefaultPicker(stringResource(R.string.sim_default_sms), options, value.cards.indexOfFirst { it.subscriptionId == value.defaultSmsSubId }) {
            onChange(value.withDefaults(value.defaultVoiceSubId, value.defaultDataSubId, value.cards[it].subscriptionId))
        }
    }
    if (value.validationError() != null) Text(stringResource(R.string.sim_profile_invalid), color = MaterialTheme.colorScheme.error)
}

@Composable
private fun CarrierPicker(title: String, current: SimCarrier, onChange: (SimCarrier) -> Unit) {
    val choices = SimCarrier.PRESETS
    NexBoxPickerRow(Icons.Default.SimCard, title, current.label(), choices.map { it.label() },
        choices.indexOfFirst { it.numeric() == current.numeric() }, { onChange(choices[it]) }, showDivider = false)
}

@Composable
private fun DefaultPicker(title: String, options: List<String>, index: Int, onChange: (Int) -> Unit) {
    val safeIndex = index.coerceIn(options.indices)
    NexBoxPickerRow(Icons.Default.SimCard, title, options[safeIndex], options, safeIndex, onChange, showDivider = false)
}
