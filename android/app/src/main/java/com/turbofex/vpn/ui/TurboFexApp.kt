package com.turbofex.vpn.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Block
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.turbofex.vpn.BuildConfig
import com.turbofex.vpn.BuiltinServers
import com.turbofex.vpn.Profile
import com.turbofex.vpn.VpnController
import com.turbofex.vpn.VpnPhase
import com.turbofex.vpn.VpnUiState
import com.turbofex.vpn.VpnViewModel
import com.wireguard.config.Config
import kotlinx.coroutines.delay
import java.io.BufferedReader
import java.io.StringReader
import java.util.Locale

@Composable
fun TurboFexApp(viewModel: VpnViewModel, onNeedConsent: (Intent) -> Unit) {
    val controller = viewModel.controller
    val state by controller.state.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(0) }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(TurboBackgroundBrush)
    ) {
        Scaffold(
            containerColor = Color.Transparent,
            bottomBar = {
                NavigationBar(containerColor = NavBg, tonalElevation = 0.dp) {
                    NavigationBarItem(
                        selected = tab == 0,
                        onClick = { tab = 0 },
                        icon = { Icon(Icons.Rounded.Shield, contentDescription = "Home") },
                        label = { Text("Home") },
                        colors = navColors()
                    )
                    NavigationBarItem(
                        selected = tab == 1,
                        onClick = { tab = 1 },
                        icon = { Icon(Icons.Rounded.Public, contentDescription = "Servers") },
                        label = { Text("Servers") },
                        colors = navColors()
                    )
                    NavigationBarItem(
                        selected = tab == 2,
                        onClick = { tab = 2 },
                        icon = { Icon(Icons.Rounded.Settings, contentDescription = "Settings") },
                        label = { Text("Settings") },
                        colors = navColors()
                    )
                }
            }
        ) { innerPadding ->
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                when (tab) {
                    0 -> DashboardScreen(
                        state = state,
                        onToggle = { controller.toggle(onNeedConsent) },
                        onOpenServers = { tab = 1 }
                    )
                    1 -> ServersScreen(state = state, controller = controller)
                    else -> SettingsScreen(state = state, controller = controller)
                }
            }
        }

        state.error?.let { message ->
            AlertDialog(
                onDismissRequest = { controller.clearError() },
                containerColor = CardBg,
                titleContentColor = TextMain,
                textContentColor = TextMuted,
                title = { Text("TurboFex VPN") },
                text = { Text(message) },
                confirmButton = {
                    TextButton(onClick = { controller.clearError() }) {
                        Text("OK", color = TurboCyan)
                    }
                }
            )
        }
    }
}

@Composable
private fun navColors() = NavigationBarItemDefaults.colors(
    selectedIconColor = TurboCyan,
    selectedTextColor = TurboCyan,
    indicatorColor = TurboCyan.copy(alpha = 0.15f),
    unselectedIconColor = TextMuted,
    unselectedTextColor = TextMuted
)

@Composable
private fun DashboardScreen(state: VpnUiState, onToggle: () -> Unit, onOpenServers: () -> Unit) {
    val profile = state.selectedProfile
    val location = BuiltinServers.find(profile?.id)
    val endpoint = remember(profile?.conf) { endpointOf(profile) }
    val title = location?.city ?: profile?.name ?: "No server yet"
    val subtitle = when {
        location != null && endpoint != null -> "${location.country} • $endpoint"
        location != null -> location.country
        endpoint != null -> endpoint
        else -> "Tap to pick a location"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(TurboCyan.copy(alpha = 0.15f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Rounded.Shield, contentDescription = null, tint = TurboCyan, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text("TurboFex VPN", color = TextMain, fontSize = 19.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (state.settings.adBlock) "Ad blocking on • WireGuard" else "Private WireGuard tunnel",
                    color = TextMuted,
                    fontSize = 12.sp
                )
            }
        }

        Spacer(Modifier.height(18.dp))
        StatusPill(state.phase)
        Spacer(Modifier.height(6.dp))

        PowerButton(phase = state.phase, onToggle = onToggle)

        val connected = state.phase == VpnPhase.CONNECTED && state.connectedAt != null
        val timer by produceState(initialValue = 0L, key1 = state.connectedAt, key2 = state.phase) {
            while (state.phase == VpnPhase.CONNECTED && state.connectedAt != null) {
                value = ((System.currentTimeMillis() - state.connectedAt) / 1000L).coerceAtLeast(0L)
                delay(1000)
            }
        }
        Text(
            text = when (state.phase) {
                VpnPhase.CONNECTED -> "Connected  ${formatDuration(timer)}"
                VpnPhase.CONNECTING -> "Connecting to $title..."
                VpnPhase.DISCONNECTING -> "Disconnecting..."
                VpnPhase.DISCONNECTED -> "Tap the button to connect"
            },
            color = if (connected) TurboGreen else TextMuted,
            fontSize = 14.sp,
            fontWeight = if (connected) FontWeight.SemiBold else FontWeight.Normal
        )

        Spacer(Modifier.height(22.dp))

        Card(
            colors = CardDefaults.cardColors(containerColor = CardBg.copy(alpha = 0.9f)),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .clickable(onClick = onOpenServers)
        ) {
            Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(46.dp)
                        .clip(CircleShape)
                        .background(TurboCyan.copy(alpha = 0.15f)),
                    contentAlignment = Alignment.Center
                ) {
                    if (location != null) {
                        Text(flagOf(location.countryCode), fontSize = 22.sp)
                    } else {
                        Icon(Icons.Rounded.Public, contentDescription = null, tint = TurboCyan, modifier = Modifier.size(24.dp))
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("LOCATION", color = TextMuted, fontSize = 11.sp, letterSpacing = 1.4.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = title,
                        color = TextMain,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = subtitle,
                        color = TextMuted,
                        fontSize = 13.sp
                    )
                }
                Text("Change", color = TurboCyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(14.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            StatCard("DOWNLOAD", formatBytes(state.rxBytes), Modifier.weight(1f))
            StatCard("UPLOAD", formatBytes(state.txBytes), Modifier.weight(1f))
            StatCard("PROTOCOL", "WireGuard", Modifier.weight(1f))
        }

        Spacer(Modifier.height(18.dp))

        Text(
            text = when {
                state.phase == VpnPhase.CONNECTED -> "All traffic from this phone goes through your TurboFex server."
                profile == null -> "No server yet. Open Servers to pick a location."
                else -> "Your phone is not protected. Tap the power button to connect."
            },
            color = TextMuted,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp)
        )

        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun StatusPill(phase: VpnPhase) {
    val (label, color) = when (phase) {
        VpnPhase.CONNECTED -> "PROTECTED" to TurboGreen
        VpnPhase.CONNECTING -> "CONNECTING" to TurboAmber
        VpnPhase.DISCONNECTING -> "DISCONNECTING" to TurboAmber
        VpnPhase.DISCONNECTED -> "UNPROTECTED" to TextMuted
    }
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(color.copy(alpha = 0.14f))
            .border(1.dp, color.copy(alpha = 0.45f), RoundedCornerShape(50))
            .padding(horizontal = 14.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(color)
        )
        Spacer(Modifier.width(8.dp))
        Text(label, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
    }
}

@Composable
private fun PowerButton(phase: VpnPhase, onToggle: () -> Unit) {
    val active = phase == VpnPhase.CONNECTED
    val busy = phase == VpnPhase.CONNECTING || phase == VpnPhase.DISCONNECTING
    val accent = when (phase) {
        VpnPhase.CONNECTED -> TurboGreen
        VpnPhase.CONNECTING, VpnPhase.DISCONNECTING -> TurboAmber
        VpnPhase.DISCONNECTED -> TextMuted
    }

    val transition = rememberInfiniteTransition(label = "pulse")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Restart),
        label = "pulse"
    )
    val ringAlpha = if (active || busy) (1f - pulse) * 0.45f else 0f
    val ringScale = 0.82f + pulse * 0.36f

    Box(
        modifier = Modifier.size(250.dp),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val radius = size.minDimension / 2f
            if (ringAlpha > 0f) {
                drawCircle(color = accent.copy(alpha = ringAlpha), radius = radius * ringScale, style = Stroke(width = 2.dp.toPx()))
            }
            drawCircle(color = accent.copy(alpha = if (active) 0.16f else 0.07f), radius = radius * 0.90f)
            drawCircle(color = accent.copy(alpha = 0.20f), radius = radius * 0.76f)
            drawCircle(color = accent.copy(alpha = 0.85f), radius = radius * 0.63f, style = Stroke(width = 3.dp.toPx()))
        }
        Box(
            modifier = Modifier
                .size(150.dp)
                .clip(CircleShape)
                .background(
                    Brush.radialGradient(
                        listOf(accent.copy(alpha = if (active) 0.38f else 0.20f), Color(0xFF0C2A44))
                    )
                )
                .clickable(enabled = !busy, onClick = onToggle),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.PowerSettingsNew,
                contentDescription = "Connect or disconnect",
                tint = if (active) TurboGreen else TextMain,
                modifier = Modifier.size(62.dp)
            )
        }
    }
}

@Composable
private fun StatCard(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg.copy(alpha = 0.75f)),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)) {
            Text(label, color = TextMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
            Spacer(Modifier.height(4.dp))
            Text(value, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
private fun ServersScreen(state: VpnUiState, controller: VpnController) {
    val context = LocalContext.current
    var showPaste by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<Profile?>(null) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
            if (text == null) {
                controller.showError("Could not read the file.")
            } else {
                val error = controller.addProfile(fileNameFromUri(context, uri), text)
                if (error != null) controller.showError(error)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(18.dp))
        Text("Servers", color = TextMain, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Text("Pick a location. The app already has your TurboFex server.", color = TextMuted, fontSize = 13.sp)
        Spacer(Modifier.height(16.dp))

        val builtinLocations = BuiltinServers.all
        if (builtinLocations.isEmpty()) {
            Card(
                colors = CardDefaults.cardColors(containerColor = CardBg.copy(alpha = 0.85f)),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Rounded.Public, contentDescription = null, tint = TurboCyan, modifier = Modifier.size(38.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("No built-in location in this build", color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Import or paste a WireGuard config below to add a server.",
                        color = TextMuted,
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
            Spacer(Modifier.height(16.dp))
        } else {
            Text("LOCATIONS", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
            Spacer(Modifier.height(8.dp))
            builtinLocations.groupBy { it.countryCode }.forEach { (code, locations) ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = CardBg.copy(alpha = 0.9f)),
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(flagOf(code), fontSize = 24.sp)
                            Spacer(Modifier.width(12.dp))
                            Column {
                                Text(locations.first().country, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    if (locations.size == 1) "1 city" else "${locations.size} cities",
                                    color = TextMuted,
                                    fontSize = 12.sp
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        locations.forEach { loc ->
                            val profile = state.profiles.firstOrNull { it.id == loc.id }
                            if (profile != null) {
                                val selected = profile.id == state.selectedId
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(if (selected) TurboCyan.copy(alpha = 0.12f) else Color.Transparent)
                                        .clickable { controller.selectProfile(profile.id) }
                                        .padding(horizontal = 8.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Icon(
                                        Icons.Rounded.LocationOn,
                                        contentDescription = null,
                                        tint = if (selected) TurboCyan else TextMuted,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    Spacer(Modifier.width(10.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(loc.city, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                        Text(
                                            endpointOf(profile) ?: "Your TurboFex server",
                                            color = TextMuted,
                                            fontSize = 11.sp
                                        )
                                    }
                                    if (selected) {
                                        Icon(Icons.Rounded.CheckCircle, contentDescription = "Selected", tint = TurboCyan, modifier = Modifier.size(20.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            Spacer(Modifier.height(8.dp))
        }

        Text("YOUR OWN SERVERS", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
        Spacer(Modifier.height(4.dp))
        Text("Optional. Add another WireGuard server with a file or pasted text.", color = TextMuted, fontSize = 12.sp)
        Spacer(Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedButton(
                onClick = { filePicker.launch(arrayOf("*/*")) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = TurboCyan),
                border = BorderStroke(1.dp, TurboCyan.copy(alpha = 0.5f))
            ) {
                Icon(Icons.Rounded.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Import .conf", fontWeight = FontWeight.SemiBold)
            }
            OutlinedButton(
                onClick = { showPaste = true },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = TurboCyan),
                border = BorderStroke(1.dp, TurboCyan.copy(alpha = 0.5f))
            ) {
                Icon(Icons.Rounded.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Paste config", fontWeight = FontWeight.SemiBold)
            }
        }

        Spacer(Modifier.height(12.dp))

        state.profiles.filter { !it.builtin }.forEach { profile ->
            val selected = profile.id == state.selectedId
            Card(
                colors = CardDefaults.cardColors(containerColor = CardBg.copy(alpha = if (selected) 0.95f else 0.7f)),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, if (selected) TurboCyan else Color.Transparent),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .clickable { controller.selectProfile(profile.id) }
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(
                        selected = selected,
                        onClick = { controller.selectProfile(profile.id) },
                        colors = RadioButtonDefaults.colors(selectedColor = TurboCyan, unselectedColor = TextMuted)
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(profile.name, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(endpointOf(profile) ?: "WireGuard config", color = TextMuted, fontSize = 12.sp)
                        if (selected) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = TurboCyan, modifier = Modifier.size(13.dp))
                                Spacer(Modifier.width(4.dp))
                                Text("Selected server", color = TurboCyan, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    IconButton(onClick = { pendingDelete = profile }) {
                        Icon(Icons.Rounded.Delete, contentDescription = "Delete profile", tint = TextMuted)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
        }

        Spacer(Modifier.height(24.dp))
    }

    if (showPaste) {
        PasteDialog(onDismiss = { showPaste = false }, onAdd = { name, conf -> controller.addProfile(name, conf) })
    }

    pendingDelete?.let { profile ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = CardBg,
            titleContentColor = TextMain,
            textContentColor = TextMuted,
            title = { Text("Delete server") },
            text = { Text("Remove \"${profile.name}\" from TurboFex VPN?") },
            confirmButton = {
                TextButton(onClick = {
                    controller.deleteProfile(profile.id)
                    pendingDelete = null
                }) { Text("Delete", color = TurboRed) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel", color = TextMuted) }
            }
        )
    }
}

@Composable
private fun PasteDialog(onDismiss: () -> Unit, onAdd: (String, String) -> String?) {
    var name by remember { mutableStateOf("") }
    var conf by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = CardBg,
        titleContentColor = TextMain,
        textContentColor = TextMuted,
        title = { Text("Add server") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Server name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = dialogFieldColors()
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = conf,
                    onValueChange = {
                        conf = it
                        error = null
                    },
                    label = { Text("[Interface] ... config") },
                    minLines = 5,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth(),
                    colors = dialogFieldColors()
                )
                error?.let {
                    Text(it, color = TurboRed, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val err = onAdd(name, conf)
                if (err == null) onDismiss() else error = err
            }) { Text("Add", color = TurboCyan, fontWeight = FontWeight.Bold) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel", color = TextMuted) }
        }
    )
}

@Composable
private fun dialogFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = TurboCyan,
    unfocusedBorderColor = TextMuted.copy(alpha = 0.5f),
    focusedLabelColor = TurboCyan,
    unfocusedLabelColor = TextMuted,
    cursorColor = TurboCyan,
    focusedTextColor = TextMain,
    unfocusedTextColor = TextMain
)

@Composable
private fun SettingsScreen(state: VpnUiState, controller: VpnController) {
    val context = LocalContext.current
    val profile = state.selectedProfile
    val location = BuiltinServers.find(profile?.id)
    val openVpnSettings = {
        runCatching { context.startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
        Unit
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
    ) {
        Spacer(Modifier.height(18.dp))
        Text("Settings", color = TextMain, fontSize = 26.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(16.dp))

        Text("FEATURES", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
        Spacer(Modifier.height(8.dp))

        ToggleCard(
            icon = Icons.Rounded.Block,
            title = "Ad blocking",
            subtitle = "Block ads and trackers with AdGuard DNS.",
            checked = state.settings.adBlock,
            onCheckedChange = { controller.setAdBlock(it) }
        )
        Spacer(Modifier.height(10.dp))
        ToggleCard(
            icon = Icons.Rounded.Bolt,
            title = "Auto-connect",
            subtitle = "Connect when the app opens.",
            checked = state.settings.autoConnect,
            onCheckedChange = { controller.setAutoConnect(it) }
        )
        Spacer(Modifier.height(10.dp))
        ActionCard(
            icon = Icons.Rounded.Lock,
            title = "Kill switch",
            subtitle = "Open Android VPN settings and turn on Always-on VPN. Android then blocks traffic when TurboFex is off.",
            onClick = openVpnSettings
        )

        Spacer(Modifier.height(18.dp))
        Text("CONNECTION", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.4.sp)
        Spacer(Modifier.height(8.dp))
        InfoCard("Protocol", "WireGuard", "Fast, modern, open-source VPN tunnel")
        Spacer(Modifier.height(10.dp))
        InfoCard(
            "Server",
            location?.let { "${it.city}, ${it.country}" } ?: profile?.name ?: "None selected",
            endpointOf(profile) ?: "Pick a location on the Servers tab"
        )
        Spacer(Modifier.height(10.dp))
        InfoCard("App", "TurboFex VPN", "Version ${BuildConfig.VERSION_NAME}")

        Spacer(Modifier.height(16.dp))
        Button(
            onClick = openVpnSettings,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = ButtonDefaults.buttonColors(containerColor = TurboCyan.copy(alpha = 0.16f), contentColor = TurboCyan)
        ) {
            Text("Open Android VPN settings", fontWeight = FontWeight.SemiBold)
        }

        Spacer(Modifier.height(16.dp))
        Text(
            "TurboFex VPN sends all your phone traffic through your TurboFex server. Your key stays on this phone.",
            color = TextMuted,
            fontSize = 12.sp
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun ToggleCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg.copy(alpha = 0.8f)),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = TurboCyan, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = TextMuted, fontSize = 12.sp)
            }
            Spacer(Modifier.width(8.dp))
            Switch(
                checked = checked,
                onCheckedChange = onCheckedChange,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = Color(0xFF04202B),
                    checkedTrackColor = TurboCyan,
                    uncheckedThumbColor = TextMuted,
                    uncheckedTrackColor = CardBg,
                    uncheckedBorderColor = TextMuted.copy(alpha = 0.5f)
                )
            )
        }
    }
}

@Composable
private fun ActionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg.copy(alpha = 0.8f)),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(icon, contentDescription = null, tint = TurboCyan, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, color = TextMain, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(subtitle, color = TextMuted, fontSize = 12.sp)
            }
            Spacer(Modifier.width(8.dp))
            Text("Open", color = TurboCyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun InfoCard(label: String, title: String, subtitle: String) {
    Card(
        colors = CardDefaults.cardColors(containerColor = CardBg.copy(alpha = 0.8f)),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(label.uppercase(Locale.US), color = TextMuted, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp)
            Spacer(Modifier.height(4.dp))
            Text(title, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(subtitle, color = TextMuted, fontSize = 13.sp)
        }
    }
}

private fun flagOf(countryCode: String): String {
    val code = countryCode.uppercase(Locale.US)
    if (code.length != 2) return ""
    return code.map { c ->
        String(Character.toChars(0x1F1E6 + (c.code - 'A'.code)))
    }.joinToString("")
}

private fun endpointOf(profile: Profile?): String? {
    if (profile == null) return null
    return runCatching {
        val config = Config.parse(BufferedReader(StringReader(profile.conf)))
        config.peers.firstOrNull()?.endpoint?.orElse(null)?.toString()
    }.getOrNull()
}

private fun fileNameFromUri(context: Context, uri: Uri): String {
    var name = "TurboFex Server"
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (index >= 0) {
                    cursor.getString(index)?.let { name = it }
                }
            }
        }
    }
    return name.substringBeforeLast('.').ifBlank { "TurboFex Server" }
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble() / 1024.0
    var index = 0
    while (value >= 1024.0 && index < units.lastIndex) {
        value /= 1024.0
        index++
    }
    return if (value >= 100.0) {
        String.format(Locale.US, "%.0f %s", value, units[index])
    } else {
        String.format(Locale.US, "%.1f %s", value, units[index])
    }
}

private fun formatDuration(totalSeconds: Long): String {
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
}
