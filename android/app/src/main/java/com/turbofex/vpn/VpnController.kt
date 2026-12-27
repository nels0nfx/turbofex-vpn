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

data class Profile(
    val id: String,
    val name: String,
    val conf: String,
    val builtin: Boolean = false
)

data class BuiltinLocation(
    val id: String,
    val country: String,
    val countryCode: String,
    val city: String,
    val conf: String
)

/**
 * Servers that are inside the app. No config file is needed for these.
 * The config text comes from the TURBOFEX_BUILTIN_CONF build secret, so it
 * is never stored in the public source code.
 *
 * The secret can hold one server or many:
 *  1. One WireGuard config (default: Johannesburg, South Africa).
 *  2. A JSON list: [{"city":"London","country":"United Kingdom",
 *     "countryCode":"GB","conf":"[Interface]..."}, ...]
 *  3. Configs one after the other, each with a header line:
 *     ### City, Country, CC
 */
object BuiltinServers {
    val all: List<BuiltinLocation> by lazy { parse(BuildConfig.BUILTIN_CONF) }

    fun find(id: String?): BuiltinLocation? = all.firstOrNull { it.id == id }

    private fun parse(rawConf: String): List<BuiltinLocation> {
        val raw = rawConf.trim()
        if (raw.isEmpty()) return emptyList()

        if (raw.startsWith("[")) {
            val fromJson = parseJson(raw)
            if (fromJson.isNotEmpty()) return fromJson
        }

        val fromBlocks = parseBlocks(raw)
        if (fromBlocks.isNotEmpty()) return fromBlocks

        return listOf(
            BuiltinLocation(
                id = "builtin-za-jnb",
                country = "South Africa",
                countryCode = "ZA",
                city = "Johannesburg",
                conf = raw
            )
        )
    }

    private fun parseJson(raw: String): List<BuiltinLocation> {
        val out = mutableListOf<BuiltinLocation>()
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val conf = obj.optString("conf").trim()
                val city = obj.optString("city").trim()
                val code = obj.optString("countryCode").trim().uppercase()
                val country = obj.optString("country").trim().ifEmpty { code }
                if (conf.isEmpty() || city.isEmpty()) continue
                val id = obj.optString("id").trim().ifEmpty { idOf(code, city) }
                out.add(BuiltinLocation(id, country, code, city, conf))
            }
        } catch (_: Exception) {
        }
        return out
    }

    private fun parseBlocks(raw: String): List<BuiltinLocation> {
        val out = mutableListOf<BuiltinLocation>()
        var header: String? = null
        val confLines = mutableListOf<String>()

        fun flush() {
            val h = header ?: return
            val conf = confLines.joinToString("\n").trim()
            confLines.clear()
            if (conf.isEmpty()) return
            val parts = h.split('|', ',').map { it.trim() }.filter { it.isNotEmpty() }
            if (parts.isEmpty()) return
            val city = parts[0]
            var code = ""
            var country = ""
            for (part in parts.drop(1)) {
                if (code.isEmpty() && part.length == 2 && part.all { it.isLetter() } && part == part.uppercase()) {
                    code = part
                } else if (country.isEmpty()) {
                    country = part
                }
            }
            if (country.isEmpty()) country = code
            out.add(BuiltinLocation(idOf(code, city), country, code, city, conf))
        }

        for (line in raw.lines()) {
            val trimmed = line.trim()
            if (trimmed.startsWith("###")) {
                flush()
                header = trimmed.removePrefix("###").trim()
            } else if (header != null) {
                confLines.add(line)
            }
        }
        flush()
        return out
    }

    private fun idOf(countryCode: String, city: String): String {
        val slug = city.lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("")
            .replace(Regex("-+"), "-").trim('-')
        val prefix = countryCode.lowercase().ifEmpty { "xx" }
        return "builtin-$prefix-$slug"
    }
}

data class AppSettings(
    val adBlock: Boolean = true,
    val autoConnect: Boolean = false
)

enum class VpnPhase { DISCONNECTED, CONNECTING, CONNECTED, DISCONNECTING }

data class VpnUiState(
    val phase: VpnPhase = VpnPhase.DISCONNECTED,
    val profiles: List<Profile> = emptyList(),
    val selectedId: String? = null,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val connectedAt: Long? = null,
    val error: String? = null,
    val settings: AppSettings = AppSettings()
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
        val stored = mutableListOf<Profile>()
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
                        stored.add(Profile(id, name, conf, obj.optBoolean("builtin", false)))
                    }
                }
            } catch (_: Exception) {
            }
        }

        val builtinIds = BuiltinServers.all.map { it.id }.toSet()
        val custom = stored.filter { !it.builtin && it.id !in builtinIds }
        val builtinProfiles = BuiltinServers.all.map {
            Profile(it.id, "${it.city}, ${it.country}", it.conf, builtin = true)
        }
        val profiles = builtinProfiles + custom

        val savedSelected = prefs.getString(KEY_SELECTED, null)
        val selected = profiles.firstOrNull { it.id == savedSelected }?.id
            ?: profiles.firstOrNull()?.id

        saveProfiles(profiles, selected)
        _state.update {
            it.copy(profiles = profiles, selectedId = selected, settings = loadSettings())
        }
    }

    private fun loadSettings(): AppSettings = AppSettings(
        adBlock = prefs.getBoolean(KEY_AD_BLOCK, true),
        autoConnect = prefs.getBoolean(KEY_AUTO_CONNECT, false)
    )

    private fun saveProfiles(profiles: List<Profile>, selectedId: String?) {
        val array = JSONArray()
        profiles.forEach { p ->
            array.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("conf", p.conf)
                    .put("builtin", p.builtin)
            )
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
            val updated = current.profiles.filterNot { it.id == id || it.builtin }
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

    fun setAdBlock(enabled: Boolean) {
        if (_state.value.settings.adBlock == enabled) return
        prefs.edit().putBoolean(KEY_AD_BLOCK, enabled).apply()
        _state.update { it.copy(settings = it.settings.copy(adBlock = enabled)) }
        scope.launch {
            if (_state.value.phase == VpnPhase.CONNECTED) {
                val profile = _state.value.selectedProfile
                stopTunnel()
                if (profile != null) startTunnel(profile)
            }
        }
    }

    fun setAutoConnect(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_CONNECT, enabled).apply()
        _state.update { it.copy(settings = it.settings.copy(autoConnect = enabled)) }
    }

    fun autoConnect(onNeedConsent: (Intent) -> Unit) {
        val current = _state.value
        if (!current.settings.autoConnect) return
        if (current.phase != VpnPhase.DISCONNECTED) return
        if (current.selectedProfile == null) return
        toggle(onNeedConsent)
    }

    fun toggle(onNeedConsent: (Intent) -> Unit) {
        when (_state.value.phase) {
            VpnPhase.CONNECTED -> disconnect()
            VpnPhase.CONNECTING, VpnPhase.DISCONNECTING -> Unit
            VpnPhase.DISCONNECTED -> {
                val profile = _state.value.selectedProfile
                if (profile == null) {
                    showError("No server yet. Open Servers to pick a location.")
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
                val confText = applyAdBlock(profile.conf, _state.value.settings.adBlock)
                val config = withContext(Dispatchers.IO) {
                    Config.parse(BufferedReader(StringReader(confText)))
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

    /**
     * When ad blocking is on, point DNS at AdGuard DNS. That resolver drops
     * known ad and tracker domains for every app on the phone.
     */
    private fun applyAdBlock(conf: String, enabled: Boolean): String {
        if (!enabled) return conf
        val lines = conf.lines().toMutableList()
        val dnsLine = "DNS = $ADGUARD_DNS_1, $ADGUARD_DNS_2"
        val index = lines.indexOfFirst { line ->
            val trimmed = line.trim()
            trimmed.startsWith("DNS", ignoreCase = true) && trimmed.contains("=")
        }
        if (index >= 0) {
            lines[index] = dnsLine
        } else {
            val iface = lines.indexOfFirst { it.trim().equals("[Interface]", ignoreCase = true) }
            if (iface < 0) return conf
            lines.add(iface + 1, dnsLine)
        }
        return lines.joinToString("\n")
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
        private const val KEY_AD_BLOCK = "ad_block"
        private const val KEY_AUTO_CONNECT = "auto_connect"
        private const val TUNNEL_NAME = "turbofex"
        private const val ADGUARD_DNS_1 = "94.140.14.14"
        private const val ADGUARD_DNS_2 = "94.140.15.15"
    }
}
