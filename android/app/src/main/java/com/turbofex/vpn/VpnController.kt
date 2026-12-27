package com.turbofex.vpn

import android.content.Context
import android.content.Intent
import android.net.VpnService
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.BadConfigException
import com.wireguard.config.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.StringReader
import java.util.UUID

data class Profile(val id: String, val name: String, val conf: String)

enum class VpnPhase { DISCONNECTED, CONNECTING, CONNECTED, DISCONNECTING }

data class VpnUiState(
    val phase: VpnPhase = VpnPhase.DISCONNECTED,
    val profiles: List<Profile> = emptyList(),
    val selectedId: String? = null,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val connectedAt: Long? = null,
    val error: String? = null
) {
    val selectedProfile: Profile?
        get() = profiles.firstOrNull { it.id == selectedId }
}

class ProfileTunnel(private val tunnelName: String) : Tunnel {
    override fun getName(): String = tunnelName
    override fun onStateChange(newState: Tunnel.State) {}
}

class VpnController(context: Context) {
    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("turbofex", Context.MODE_PRIVATE)
    private val backend = GoBackend(appContext)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val _state = MutableStateFlow(VpnUiState())
    val state: StateFlow<VpnUiState> = _state.asStateFlow()

    private var activeTunnel: ProfileTunnel? = null
    private var pendingProfile: Profile? = null
    private var statsJob: Job? = null

    init {
        loadProfiles()
        restoreRunningTunnel()
    }

    private fun loadProfiles() {
        val profiles = mutableListOf<Profile>()
        val raw = prefs.getString(KEY_PROFILES, null)
        if (raw != null) {
            try {
                val array = JSONArray(raw)
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val id = obj.optString("id")
                    val name = obj.optString("name")
                    val conf = obj.optString("conf")
                    if (id.isNotEmpty() && name.isNotEmpty() && conf.isNotEmpty()) {
                        profiles.add(Profile(id, name, conf))
                    }
                }
            } catch (_: Exception) {
            }
        }
        val selected = prefs.getString(KEY_SELECTED, null)?.takeIf { id -> profiles.any { it.id == id } }
            ?: profiles.firstOrNull()?.id
        _state.update { it.copy(profiles = profiles, selectedId = selected) }
    }

    private fun saveProfiles(profiles: List<Profile>, selectedId: String?) {
        val array = JSONArray()
        profiles.forEach { p ->
            array.put(JSONObject().put("id", p.id).put("name", p.name).put("conf", p.conf))
        }
        prefs.edit()
            .putString(KEY_PROFILES, array.toString())
            .putString(KEY_SELECTED, selectedId)
            .apply()
    }

    private fun restoreRunningTunnel() {
        val running = try {
            backend.runningTunnelNames
        } catch (_: Exception) {
            emptySet<String>()
        }
        if (running.contains(TUNNEL_NAME)) {
            val tunnel = ProfileTunnel(TUNNEL_NAME)
            activeTunnel = tunnel
            _state.update { it.copy(phase = VpnPhase.CONNECTED, connectedAt = System.currentTimeMillis()) }
            startStats(tunnel)
        }
    }

    fun addProfile(rawName: String, confText: String): String? {
        val name = rawName.trim()
        if (name.isEmpty()) return "Enter a server name."
        if (name.length > 40) return "The server name is too long."
        val text = confText.trim()
        if (text.isEmpty()) return "The config is empty."
        val parsed = try {
            Config.parse(BufferedReader(StringReader(text)))
        } catch (e: BadConfigException) {
            return "This is not a valid WireGuard config: ${e.text}"
        } catch (e: Exception) {
            return "This is not a valid WireGuard config: ${e.message ?: "unknown error"}"
        }
        if (parsed.peers.isEmpty()) return "The config has no server (Peer) section."
        val current = _state.value
        if (current.profiles.any { it.name.equals(name, ignoreCase = true) }) {
            return "A profile with this name already exists."
        }
        val profile = Profile(UUID.randomUUID().toString(), name, text)
        val updated = current.profiles + profile
        val selected = current.selectedId ?: profile.id
        saveProfiles(updated, selected)
        _state.update { it.copy(profiles = updated, selectedId = selected) }
        return null
    }

    fun deleteProfile(id: String) {
        scope.launch {
            if (_state.value.selectedId == id && _state.value.phase != VpnPhase.DISCONNECTED) {
                stopTunnel()
            }
            val current = _state.value
            val updated = current.profiles.filterNot { it.id == id }
            val selected = if (current.selectedId == id) updated.firstOrNull()?.id else current.selectedId
            saveProfiles(updated, selected)
            _state.update { it.copy(profiles = updated, selectedId = selected) }
        }
    }

    fun selectProfile(id: String) {
        if (_state.value.selectedId == id) return
        scope.launch {
            if (_state.value.phase != VpnPhase.DISCONNECTED) {
                stopTunnel()
            }
            val current = _state.value
            if (current.profiles.none { it.id == id }) return@launch
            saveProfiles(current.profiles, id)
            _state.update { it.copy(selectedId = id) }
        }
    }

    fun toggle(onNeedConsent: (Intent) -> Unit) {
        when (_state.value.phase) {
            VpnPhase.CONNECTED -> disconnect()
            VpnPhase.CONNECTING, VpnPhase.DISCONNECTING -> Unit
            VpnPhase.DISCONNECTED -> {
                val profile = _state.value.selectedProfile
                if (profile == null) {
                    showError("Add a server profile first.")
                    return
                }
                val consent = VpnService.prepare(appContext)
                if (consent != null) {
                    pendingProfile = profile
                    onNeedConsent(consent)
                } else {
                    startTunnel(profile)
                }
            }
        }
    }

    fun onConsentResult(granted: Boolean) {
        val profile = pendingProfile
        pendingProfile = null
        if (!granted) {
            showError("VPN permission was not granted.")
            return
        }
        if (profile != null) startTunnel(profile)
    }

    private fun startTunnel(profile: Profile) {
        if (_state.value.phase == VpnPhase.CONNECTING || _state.value.phase == VpnPhase.CONNECTED) return
        _state.update { it.copy(phase = VpnPhase.CONNECTING, error = null) }
        scope.launch {
            try {
                val config = withContext(Dispatchers.IO) {
                    Config.parse(BufferedReader(StringReader(profile.conf)))
                }
                val tunnel = ProfileTunnel(TUNNEL_NAME)
                withContext(Dispatchers.IO) { backend.setState(tunnel, Tunnel.State.UP, config) }
                activeTunnel = tunnel
                _state.update {
                    it.copy(
                        phase = VpnPhase.CONNECTED,
                        connectedAt = System.currentTimeMillis(),
                        rxBytes = 0L,
                        txBytes = 0L
                    )
                }
                startStats(tunnel)
            } catch (e: Exception) {
                activeTunnel = null
                statsJob?.cancel()
                statsJob = null
                _state.update {
                    it.copy(
                        phase = VpnPhase.DISCONNECTED,
                        connectedAt = null,
                        error = e.message ?: "Could not start the VPN."
                    )
                }
            }
        }
    }

    fun disconnect() {
        val phase = _state.value.phase
        if (phase == VpnPhase.DISCONNECTED || phase == VpnPhase.DISCONNECTING) return
        scope.launch { stopTunnel() }
    }

    private suspend fun stopTunnel() {
        _state.update { it.copy(phase = VpnPhase.DISCONNECTING) }
        statsJob?.cancel()
        statsJob = null
        val tunnel = activeTunnel ?: ProfileTunnel(TUNNEL_NAME)
        try {
            withContext(Dispatchers.IO) { backend.setState(tunnel, Tunnel.State.DOWN, null) }
        } catch (_: Exception) {
        }
        activeTunnel = null
        _state.update {
            it.copy(phase = VpnPhase.DISCONNECTED, connectedAt = null, rxBytes = 0L, txBytes = 0L)
        }
    }

    private fun startStats(tunnel: ProfileTunnel) {
        statsJob?.cancel()
        statsJob = scope.launch {
            while (isActive) {
                delay(1000)
                try {
                    val stats = withContext(Dispatchers.IO) { backend.getStatistics(tunnel) }
                    val running = withContext(Dispatchers.IO) { backend.getState(tunnel) } == Tunnel.State.UP
                    if (!running) {
                        activeTunnel = null
                        _state.update {
                            it.copy(phase = VpnPhase.DISCONNECTED, connectedAt = null, rxBytes = 0L, txBytes = 0L)
                        }
                        break
                    }
                    _state.update { it.copy(rxBytes = stats.totalRx(), txBytes = stats.totalTx()) }
                } catch (_: Exception) {
                    activeTunnel = null
                    _state.update {
                        it.copy(phase = VpnPhase.DISCONNECTED, connectedAt = null, rxBytes = 0L, txBytes = 0L)
                    }
                    break
                }
            }
        }
    }

    fun showError(message: String) {
        _state.update { it.copy(error = message) }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    companion object {
        private const val KEY_PROFILES = "profiles"
        private const val KEY_SELECTED = "selected"
        private const val TUNNEL_NAME = "turbofex"
    }
}
