package com.nexbox.app.view.spoof

import com.nexbox.app.util.NexLog

import android.widget.Toast
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SimCard
import com.nexbox.app.ui.components.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import com.nexbox.app.ui.components.OutlinedButton
import com.nexbox.app.ui.components.OutlinedTextField
import com.nexbox.app.ui.components.Scaffold
import com.nexbox.app.ui.components.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.nexbox.app.R
import com.nexbox.app.ui.components.NexBoxCard
import com.nexbox.app.ui.components.NexBoxNavRow
import com.nexbox.app.ui.components.NexBoxTopAppBar
import com.nexbox.app.ui.components.Switch
import com.nexbox.app.ui.theme.NexBoxSpacing
import top.niunaijun.blackbox.fake.device.DeviceSpoofManager
import com.nexbox.app.util.DeviceSpoofProfileSaver

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceSpoofingScreen(
    userId: Int = 0,
    onBack: () -> Unit = {}
) {
    val context = LocalContext.current
    val initialProfile = remember(userId) { DeviceSpoofManager.getProfile(userId) }

    var draftProfile by rememberSaveable(userId, stateSaver = DeviceSpoofProfileSaver) { mutableStateOf(initialProfile) }
    var manufacturer by rememberSaveable(userId) { mutableStateOf(initialProfile.manufacturer) }
    var model by rememberSaveable(userId) { mutableStateOf(initialProfile.model) }
    var androidId by rememberSaveable(userId) { mutableStateOf(initialProfile.androidId) }
    var esimEnabled by rememberSaveable(userId) { mutableStateOf(DeviceSpoofManager.isEsimSpoofEnabled(userId)) }

    Scaffold(
        topBar = {
            NexBoxTopAppBar(
                title = stringResource(id = R.string.device_spoofing),
                onBack = onBack
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(innerPadding)
                .padding(NexBoxSpacing.screenPadding)
        ) {
            NexBoxCard {
                Text(
                    text = stringResource(id = R.string.device_spoofing_summary),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(NexBoxSpacing.cardPadding)
                )
            }

            Spacer(modifier = Modifier.height(NexBoxSpacing.lg))

            DeviceModelControls(draftProfile) { selected ->
                draftProfile = selected
                manufacturer = selected.manufacturer
                model = selected.model
            }
            Text(stringResource(R.string.device_identity_independent), style = MaterialTheme.typography.bodySmall)

            OutlinedTextField(
                value = manufacturer,
                onValueChange = { manufacturer = it },
                label = { Text(text = stringResource(id = R.string.device_spoofing_manufacturer)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(NexBoxSpacing.md))

            OutlinedTextField(
                value = model,
                onValueChange = { model = it },
                label = { Text(text = stringResource(id = R.string.device_spoofing_model)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(NexBoxSpacing.md))

            OutlinedTextField(
                value = androidId,
                onValueChange = { androidId = it },
                label = { Text(text = stringResource(id = R.string.device_spoofing_android_id)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(NexBoxSpacing.lg))

            val esimLabel = stringResource(R.string.device_spoofing_esim)
            NexBoxCard {
                NexBoxNavRow(
                    icon = Icons.Default.SimCard,
                    title = esimLabel,
                    subtitle = stringResource(R.string.device_spoofing_esim_summary),
                    showDivider = false,
                    trailing = {
                        Switch(checked = esimEnabled, onCheckedChange = { esimEnabled = it },
                            modifier = Modifier.semantics { contentDescription = esimLabel })
                    }
                )
            }

            SimProfileEditor(draftProfile.simProfile) { sim -> draftProfile = draftProfile.withSimProfile(sim) }

            Spacer(modifier = Modifier.height(NexBoxSpacing.xxl))

            Button(
                onClick = {
                    if (manufacturer.isBlank() || model.isBlank()) {
                        NexLog.w("DeviceProfile", "action=save rejected=missing_fields userId=$userId")
                        Toast.makeText(context, context.getString(R.string.device_spoofing_fill_required), Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    if (!DeviceSpoofManager.isValidAndroidId(androidId)) {
                        NexLog.w("DeviceProfile", "action=save rejected=invalid_identifier userId=$userId")
                        Toast.makeText(context, context.getString(R.string.device_spoofing_invalid_android_id), Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    if (draftProfile.simProfile.validationError() != null) {
                        NexLog.w("DeviceProfile", "action=save rejected=invalid_sim_profile userId=$userId")
                        Toast.makeText(context, R.string.sim_profile_invalid, Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    val edited = DeviceSpoofManager.editProfile(userId, draftProfile, manufacturer, model, androidId)
                    DeviceSpoofManager.saveUserProfile(userId, edited, esimEnabled)
                    draftProfile = edited
                    Toast.makeText(context, context.getString(R.string.device_spoofing_saved), Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = stringResource(id = R.string.device_spoofing_accept_change))
            }

            Spacer(modifier = Modifier.height(NexBoxSpacing.md))

            Row(modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        val randomProfile = DeviceSpoofManager.randomizeIdentifiers(draftProfile)
                        NexLog.i("DeviceProfile", "action=randomizeIdentifiers userId=$userId draftOnly=true")
                        draftProfile = randomProfile
                        androidId = randomProfile.androidId
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(text = stringResource(id = R.string.device_randomize_ids))
                }

                Spacer(modifier = Modifier.width(NexBoxSpacing.md))

                OutlinedButton(
                    onClick = {
                        DeviceSpoofManager.resetToDefaults(userId)
                        val resetProfile = DeviceSpoofManager.getProfile(userId)
                        draftProfile = resetProfile
                        manufacturer = resetProfile.manufacturer
                        model = resetProfile.model
                        androidId = resetProfile.androidId
                        esimEnabled = DeviceSpoofManager.isEsimSpoofEnabled(userId)
                        Toast.makeText(context, context.getString(R.string.device_spoofing_reset), Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(text = stringResource(id = R.string.device_spoofing_reset_to_default))
                }
            }

            Spacer(modifier = Modifier.height(NexBoxSpacing.sectionGap))
        }
    }
}
