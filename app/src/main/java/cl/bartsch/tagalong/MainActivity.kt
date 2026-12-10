package cl.bartsch.tagalong

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    @SuppressLint("MissingPermission")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { TagalongTheme { App() } }
    }
}

@SuppressLint("MissingPermission")
@Composable
fun App() {
    val ctx = LocalContextSafe()
    val scope = rememberCoroutineScope()
    val logLines = remember { mutableStateListOf("ready") }
    fun stamp(s: String) = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date()) + "  " + s
    fun log(s: String) { android.util.Log.i("Tagalong", s); logLines.add(stamp(s)) }

    val perms = buildList {
        add(Manifest.permission.ACCESS_FINE_LOCATION)
        if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        if (Build.VERSION.SDK_INT >= 31) { add(Manifest.permission.BLUETOOTH_SCAN); add(Manifest.permission.BLUETOOTH_CONNECT) }
    }.toTypedArray()
    // Is the camera's MAC already BT-bonded? Drives whether "Pair camera (BT)" is promoted to the
    // main screen (not bonded yet) or tucked away in the overflow menu (already paired).
    var bonded by remember { mutableStateOf(true) }
    fun refreshBonded() { bonded = runCatching { TagalongScanner(ctx).isBonded() }.getOrDefault(false) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()) { refreshBonded() }
    LaunchedEffect(Unit) {
        if (perms.any { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED })
            permLauncher.launch(perms)
        else refreshBonded()
    }

    // Periodic time+GPS refresh over one held BLE link. Interval is persisted.
    val prefs = remember { ctx.getSharedPreferences("settings", Context.MODE_PRIVATE) }
    var intervalSec by remember { mutableStateOf(prefs.getInt("sync_interval_s", 10)) }
    val autoRunning by SyncService.running.collectAsState()
    LaunchedEffect(Unit) { SyncService.logs.collect { logLines.add(stamp(it)) } }

    var profiles by remember { mutableStateOf(Profiles.list(ctx)) }
    var activeId by remember { mutableStateOf(Profiles.active(ctx).id) }
    var identityHex by remember { mutableStateOf(Identity.clientIdHex(ctx)) }
    var session by remember { mutableStateOf<CameraSession?>(null) }   // live photo-browsing connection
    var opening by remember { mutableStateOf(false) }
    fun reloadProfiles() {
        profiles = Profiles.list(ctx); activeId = Profiles.active(ctx).id
        identityHex = Identity.clientIdHex(ctx); refreshBonded()
    }
    /** Photos over Wi-Fi: creds decrypted over BLE, or [manual] SSID/PSK typed by the user. */
    fun openPhotos(manual: Pair<String, String>?) {
        if (opening) return
        opening = true   // set before launch: a double tap must see it
        scope.launch {
            val s = CameraSession(ctx) { log(it) }
            try { s.open(manual); session = s }
            catch (e: Exception) { log("ERR ${e.javaClass.simpleName}: ${e.message}"); s.close() }
            finally { opening = false }
        }
    }
    fun cameraInfo(): String {
        val p = Profiles.active(ctx)
        val bd = runCatching { TagalongScanner(ctx).bondedDevice() }.getOrNull()
        return listOf(
            "Build" to buildStamp(ctx),
            "Profile" to p.name,
            "Bluetooth name" to p.btName.ifBlank { "(learned on first scan)" },
            "Camera MAC" to p.mac.ifBlank { "(not set)" },
            "Last BLE address" to p.lastAddr.ifBlank { "(not seen yet)" },
            "Bonded (classic BT)" to (bd?.let { "yes, ${it.address}" } ?: "no"),
            "Client ID" to p.clientIdHex,
            "Client name" to TagalongBle.CLIENT_NAME_STR,
        ).joinToString("\n") { (k, v) -> "$k: $v" }
    }
    var ssid by remember { mutableStateOf("") }
    var psk by remember { mutableStateOf("") }

    val photos = session
    if (photos != null) {
        PhotosScreen(photos, onClose = { session = null; scope.launch { photos.close() } }, log = { log(it) })
        return
    }

    ScreenContent(
        ssid = ssid,
        psk = psk,
        logLines = logLines,
        onSsidChange = { ssid = it },
        onPskChange = { psk = it },
        onNewIdentity = {
            identityHex = Identity.newClientId(ctx).joinToString("") { "%02x".format(it) }
            log("new identity $identityHex — put camera in pairing mode, then Connect & Sync to register")
        },
        onForgetBonds = {
            scope.launch {
                val n = withContext(Dispatchers.IO) { TagalongScanner(ctx) { log(it) }.removeStaleBonds() }
                log("removed $n stale bond(s); now put camera in pairing mode and Connect & Sync")
                refreshBonded()
            }
        },
        onPairClassic = {
            scope.launch {
                // First-time flow: BLE connect + auth (registers this identity on the camera) and
                // sync time/location, THEN the classic-BT bond.
                val ble = TagalongBle(ctx, Identity.clientId(ctx)) { log(it) }
                val scanner = TagalongScanner(ctx) { log(it) }
                try {
                    val loc = lastKnownLocation(ctx) { log(it) }
                    if (loc == null) log("registering without location sync")
                    withContext(Dispatchers.IO) {
                        val dev = scanner.scan()
                        ble.connect(dev)
                        ble.authenticate()
                        if (loc != null) ble.syncTimeAndLocation(loc.first, loc.second, loc.third)
                        ble.close()
                        scanner.pairClassic()
                    }
                } catch (e: Exception) { log("ERR ${e.message}") } finally { ble.close() }
                refreshBonded()
            }
        },
        onConnectSync = {
            scope.launch {
                val ble = TagalongBle(ctx, Identity.clientId(ctx)) { log(it) }
                val scanner = TagalongScanner(ctx) { log(it) }
                try {
                    val loc = lastKnownLocation(ctx) { log(it) } ?: return@launch
                    log("fix ${loc.first}, ${loc.second}, ${loc.third} m")
                    withContext(Dispatchers.IO) {
                        // Scan first: this both confirms the camera is actually advertising and
                        // gives us a device object that is connectable right now. If the scan
                        // times out, the camera is not discoverable (asleep / not in pairing mode
                        // / still registered to this phone on the camera side).
                        val dev = scanner.scan()
                        ble.connect(dev)
                        ble.authenticate()
                        ble.syncTimeAndLocation(loc.first, loc.second, loc.third)
                    }
                } catch (e: Exception) { log("ERR ${e.message}") } finally { ble.close() }
            }
        },
        onAutoWifi = { openPhotos(null) },
        onJoinWifi = { openPhotos(ssid to psk) },
        onClearLog = { logLines.clear() },
        pairOnMain = !bonded,
        photosBusy = opening,
        profiles = profiles,
        activeId = activeId,
        infoProvider = { cameraInfo() },
        onSelectProfile = { Profiles.setActive(ctx, it); reloadProfiles(); log("camera: ${Profiles.active(ctx).name}") },
        onAddProfile = { n, bt, mac ->
            val np = Profiles.add(ctx, n, bt, mac); Profiles.setActive(ctx, np.id); reloadProfiles()
            log("added camera ${np.name} — put it in pairing mode and tap Pair camera")
        },
        onDeleteProfile = { id ->
            if (Profiles.remove(ctx, id)) { reloadProfiles(); log("camera profile removed") }
            else log("cannot remove the only camera profile")
        },
        intervalSec = intervalSec,
        autoRunning = autoRunning,
        onSetInterval = { intervalSec = it; prefs.edit().putInt("sync_interval_s", it).apply(); log("auto-sync interval ${fmtInterval(it)}") },
        onToggleAutoSync = {
            when {
                autoRunning -> SyncService.stop(ctx)
                // Android 14 refuses a location foreground service without the permission (crash).
                // Stopping before startForeground still crashes, so every permission must be granted up front.
                perms.filter { it != "android.permission.POST_NOTIFICATIONS" }.any { ContextCompat.checkSelfPermission(ctx, it) != PackageManager.PERMISSION_GRANTED } ->
                    { log("auto-sync needs Location + Nearby devices permission"); permLauncher.launch(perms) }
                else -> SyncService.start(ctx)
            }
        },
    )
}

/**
 * Stateless main screen — all state and actions are passed in, so it is @Preview-able.
 * Layout, top to bottom: active camera card → pairing prompt (only if not paired) → time & GPS
 * → photos → activity log. Disabled actions always carry a one-line reason underneath.
 */
@Composable
fun ScreenContent(
    ssid: String,
    psk: String,
    logLines: List<String>,
    onSsidChange: (String) -> Unit,
    onPskChange: (String) -> Unit,
    onNewIdentity: () -> Unit,
    onForgetBonds: () -> Unit,
    onPairClassic: () -> Unit,
    onConnectSync: () -> Unit,
    onAutoWifi: () -> Unit,
    onJoinWifi: () -> Unit,
    onClearLog: () -> Unit = {},
    pairOnMain: Boolean = false,
    photosBusy: Boolean = false,
    intervalSec: Int = 10,
    autoRunning: Boolean = false,
    onSetInterval: (Int) -> Unit = {},
    onToggleAutoSync: () -> Unit = {},
    profiles: List<Profile> = emptyList(),
    activeId: String = "",
    infoProvider: () -> String = { "" },
    onSelectProfile: (String) -> Unit = {},
    onAddProfile: (String, String, String) -> Unit = { _, _, _ -> },
    onDeleteProfile: (String) -> Unit = {},
) {
    var showInterval by remember { mutableStateOf(false) }
    var showInfo by remember { mutableStateOf(false) }
    var showCameras by remember { mutableStateOf(false) }
    var showAdd by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    var showCreds by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Profile?>(null) }

    val active = profiles.firstOrNull { it.id == activeId }
    val syncBlocked = when {
        pairOnMain -> "Pair the camera first"
        autoRunning -> "Stop auto-sync to sync manually"
        else -> null
    }
    val photosBlocked = when {
        pairOnMain -> "Pair the camera first"
        autoRunning -> "Stop auto-sync first"
        else -> null
    }
    val cameraStatus = when {
        active == null -> "Add a camera to get started"
        pairOnMain -> "Not paired yet"
        autoRunning -> "Auto-sync on · every ${fmtInterval(intervalSec)}"
        else -> "Paired · ready"
    }

    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 12.dp).fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Tagalong", style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text("Camera info") },
                        onClick = { menuOpen = false; showInfo = true })
                    DropdownMenuItem(text = { Text("Cameras") },
                        onClick = { menuOpen = false; showCameras = true })
                    DropdownMenuItem(text = { Text("Manual Wi-Fi credentials") },
                        onClick = { menuOpen = false; showCreds = true })
                    DropdownMenuItem(text = { Text("Clear activity log") },
                        onClick = { menuOpen = false; onClearLog() })
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text("New identity") },
                        onClick = { menuOpen = false; onNewIdentity() })
                    DropdownMenuItem(text = { Text("Forget pairings") },
                        onClick = { menuOpen = false; onForgetBonds() })
                }
            }
        }

        // Active camera
        Card(
            Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Row(
                Modifier.padding(start = 16.dp, end = 4.dp, top = 10.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Camera", style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(active?.name ?: "None selected", style = MaterialTheme.typography.titleMedium)
                    Text(cameraStatus, style = MaterialTheme.typography.bodySmall,
                        color = if (pairOnMain || active == null) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.tertiary)
                }
                TextButton(onClick = { showCameras = true }) { Text("Switch") }
            }
        }

        // Pairing prompt: only until the camera is BT-bonded.
        if (pairOnMain) {
            Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer),
            ) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Pair the camera first", style = MaterialTheme.typography.titleSmall)
                    Text("On the camera, open SETUP ▸ Connect to smart device, then tap Pair.",
                        style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = onPairClassic, Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                        Text("Pair camera (Bluetooth)")
                    }
                }
            }
        }

        SectionCard("Time & location") {
            Button(onClick = onConnectSync, enabled = syncBlocked == null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text("Connect & sync now")
            }
            Text(syncBlocked ?: "Sends this phone's time and GPS fix to the camera once.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            HorizontalDivider()
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .toggleable(value = autoRunning, enabled = !pairOnMain,
                        role = Role.Switch, onValueChange = { onToggleAutoSync() }),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Auto-sync", style = MaterialTheme.typography.bodyLarge)
                    Text(if (autoRunning) "Running in the background" else "Keeps the camera's clock and GPS current",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = autoRunning, onCheckedChange = null, enabled = !pairOnMain)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Auto-sync interval", style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f))
                TextButton(onClick = { showInterval = true }) { Text(fmtInterval(intervalSec)) }
            }
        }

        SectionCard("Photos") {
            Button(onClick = onAutoWifi,
                enabled = photosBlocked == null && !photosBusy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                if (photosBusy) {
                    CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary)
                    Spacer(Modifier.width(10.dp))
                    Text("Connecting to camera…")
                } else {
                    Text("Browse photos")
                }
            }
            Text(photosBlocked ?: "Joins the camera's Wi-Fi and lists the memory card.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        // Activity log: newest first, fills the remaining height.
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Activity", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onClearLog) { Text("Clear") }
        }
        Card(
            Modifier.fillMaxWidth().weight(1f),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            if (logLines.isEmpty()) {
                Text("No activity yet.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp))
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(12.dp)) {
                    items(logLines.reversed()) { line ->
                        Text(line, style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.padding(vertical = 2.dp))
                    }
                }
            }
        }
    }

    if (showInfo) CameraInfoDialog(infoProvider(), onClose = { showInfo = false })
    if (showCameras) CamerasDialog(profiles, activeId, locked = autoRunning,
        onSelect = { onSelectProfile(it); showCameras = false }, onDelete = { id -> deleting = profiles.firstOrNull { it.id == id } },
        onAdd = { showCameras = false; showAdd = true }, onClose = { showCameras = false })
    deleting?.let { d -> ConfirmDeleteCameraDialog(d.name,
        onConfirm = { deleting = null; onDeleteProfile(d.id) }, onCancel = { deleting = null }) }
    if (showAdd) AddCameraDialog(onAdd = { n, bt, mac -> showAdd = false; onAddProfile(n, bt, mac) },
        onCancel = { showAdd = false })
    if (showInterval) IntervalDialog(intervalSec, onSet = { onSetInterval(it); showInterval = false },
        onClose = { showInterval = false })
    if (showCreds) ManualWifiDialog(ssid, psk, onSsidChange, onPskChange,
        onJoin = { showCreds = false; onJoinWifi() }, onCancel = { showCreds = false })
}

/** Titled grouping card used for the Time & location and Photos sections. */
@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

@Preview(showBackground = true, showSystemUi = true)
@Composable
private fun ScreenContentPreview() {
    TagalongTheme {
        ScreenContent(
            ssid = "D780_0000000", psk = "",
            logLines = listOf("ready", "scanning for camera ...", "found AAAA_0000000", "authenticated (idx=3)"),
            onSsidChange = {}, onPskChange = {}, onNewIdentity = {}, onForgetBonds = {},
            onPairClassic = {}, onConnectSync = {}, onAutoWifi = {}, onJoinWifi = {}, onClearLog = {},
            profiles = previewProfiles, activeId = "1",
        )
    }
}

internal val SYNC_INTERVALS = listOf(1, 5, 10, 30, 60, 120, 300)

internal fun fmtInterval(s: Int) = if (s >= 60) "${s / 60} min" else "$s s"

private val previewProfiles = listOf(
    Profile("1", "D780", "AAAA_0000000", "AA:BB:CC:DD:EE:FF", "a1b2c3d4e5f60718"),
    Profile("2", "Z6 II", "", "", "0011223344556677"),
)

/** First run: camera not bonded -> Pair is promoted, the other actions are greyed out with reasons. */
@Preview(showBackground = true, showSystemUi = true, name = "Not paired")
@Composable
private fun ScreenContentNotPairedPreview() {
    TagalongTheme {
        ScreenContent(
            ssid = "", psk = "",
            logLines = listOf("14:30:01  ready"),
            onSsidChange = {}, onPskChange = {}, onNewIdentity = {}, onForgetBonds = {},
            onPairClassic = {}, onConnectSync = {}, onAutoWifi = {}, onJoinWifi = {},
            pairOnMain = true, profiles = previewProfiles, activeId = "1",
        )
    }
}

/** Background auto-sync running: sync/Wi-Fi buttons disabled, switch is on. */
@Preview(showBackground = true, showSystemUi = true, name = "Auto-sync running")
@Composable
private fun ScreenContentAutoSyncPreview() {
    TagalongTheme {
        ScreenContent(
            ssid = "", psk = "",
            logLines = listOf("14:41:40  synced 41.71646, 2.74215", "14:41:30  auto-sync running, every 10 s"),
            onSsidChange = {}, onPskChange = {}, onNewIdentity = {}, onForgetBonds = {},
            onPairClassic = {}, onConnectSync = {}, onAutoWifi = {}, onJoinWifi = {},
            autoRunning = true, intervalSec = 10, profiles = previewProfiles, activeId = "1",
        )
    }
}

/** APK install time, so the camera info dialog shows which build is actually running. */
private fun buildStamp(ctx: Context): String {
    val t = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime
    }.getOrDefault(0L)
    return java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", java.util.Locale.US)
        .format(java.util.Date(t))
}

/** Ask for a live fix (up to 15 s) with the same freshness rule as auto-sync; the OS cache alone is usually stale. */
private suspend fun lastKnownLocation(ctx: Context, log: (String) -> Unit): Triple<Double, Double, Double>? {
    val lm = ctx.getSystemService(android.location.LocationManager::class.java)
    if (!lm.isLocationEnabled) { log("Location is off — turn it on to sync GPS"); return null }
    log("getting GPS fix ...")
    val t = FixTracker(ctx)
    t.start(1000)
    try {
        repeat(30) { t.best()?.let { return it }; kotlinx.coroutines.delay(500) }
        log("no GPS fix within 15 s; move near a window and retry")
        return null
    } finally { t.stop() }
}

@Composable
private fun LocalContextSafe(): Context = androidx.compose.ui.platform.LocalContext.current
