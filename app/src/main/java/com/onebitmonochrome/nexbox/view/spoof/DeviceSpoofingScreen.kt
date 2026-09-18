package com.onebitmonochrome.nexbox.view.spoof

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
import androidx.compose.material.icons.filled.Casino
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.onebitmonochrome.nexbox.R
import top.niunaijun.blackbox.fake.device.DeviceSpoofManager

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DeviceSpoofingScreen(
    userId: Int = 0
) {
    val context = LocalContext.current
    val initialProfile = remember(userId) { DeviceSpoofManager.getProfile(userId) }

    var manufacturer by remember { mutableStateOf(initialProfile.manufacturer) }
    var model by remember { mutableStateOf(initialProfile.model) }
    var androidId by remember { mutableStateOf(initialProfile.androidId) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(text = stringResource(id = R.string.device_spoofing), fontWeight = FontWeight.Bold) }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState())
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = stringResource(id = R.string.device_spoofing_summary),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // One-Click Randomize Device Button
            FilledTonalButton(
                onClick = {
                    val randomProfile = DeviceSpoofManager.generateRandomProfile()
                    manufacturer = randomProfile.manufacturer
                    model = randomProfile.model
                    androidId = randomProfile.androidId
                    DeviceSpoofManager.saveUserProfile(userId, manufacturer, model, androidId)
                    Toast.makeText(context, context.getString(R.string.device_spoofing_saved) + " (" + manufacturer + " " + model + ")", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(imageVector = Icons.Default.Casino, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text(text = stringResource(id = R.string.device_spoofing_random), fontWeight = FontWeight.Bold)
            }

            Spacer(modifier = Modifier.height(16.dp))

            OutlinedTextField(
                value = manufacturer,
                onValueChange = { manufacturer = it },
                label = { Text(text = stringResource(id = R.string.device_spoofing_manufacturer)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = model,
                onValueChange = { model = it },
                label = { Text(text = stringResource(id = R.string.device_spoofing_model)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(12.dp))

            OutlinedTextField(
                value = androidId,
                onValueChange = { androidId = it },
                label = { Text(text = stringResource(id = R.string.device_spoofing_android_id)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(modifier = Modifier.height(24.dp))

            Button(
                onClick = {
                    if (manufacturer.isBlank() || model.isBlank()) {
                        Toast.makeText(context, context.getString(R.string.device_spoofing_fill_required), Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    if (!DeviceSpoofManager.isValidAndroidId(androidId)) {
                        Toast.makeText(context, context.getString(R.string.device_spoofing_invalid_android_id), Toast.LENGTH_SHORT).show()
                        return@Button
                    }
                    DeviceSpoofManager.saveUserProfile(userId, manufacturer, model, androidId)
                    Toast.makeText(context, context.getString(R.string.device_spoofing_saved), Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(text = stringResource(id = R.string.device_spoofing_accept_change))
            }

            Spacer(modifier = Modifier.height(12.dp))

            Row(modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = {
                        val preset = DeviceSpoofManager.getSamsungPreset(userId)
                        manufacturer = preset.manufacturer
                        model = preset.model
                        androidId = preset.androidId
                        Toast.makeText(context, context.getString(R.string.device_spoofing_samsung_loaded), Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(text = stringResource(id = R.string.device_spoofing_samsung_preset))
                }

                Spacer(modifier = Modifier.width(12.dp))

                OutlinedButton(
                    onClick = {
                        DeviceSpoofManager.resetToDefaults(userId)
                        val resetProfile = DeviceSpoofManager.getProfile(userId)
                        manufacturer = resetProfile.manufacturer
                        model = resetProfile.model
                        androidId = resetProfile.androidId
                        Toast.makeText(context, context.getString(R.string.device_spoofing_reset), Toast.LENGTH_SHORT).show()
                    },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(text = stringResource(id = R.string.device_spoofing_reset_to_default))
                }
            }
        }
    }
}
