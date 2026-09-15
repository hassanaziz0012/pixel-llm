package com.example.litertserver

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.litertserver.ui.theme.*
import kotlinx.coroutines.launch
import java.io.File
import java.net.Inet4Address
import java.net.NetworkInterface

class MainActivity : ComponentActivity() {

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        if (!isGranted) {
            Toast.makeText(this, "Notification permission is required for background server", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        checkAndRequestPermissions()

        setContent {
            LiteRTServerTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    ServerDashboardScreen(
                        onRequestStoragePermission = { requestStoragePermission() },
                        onRequestNotificationPermission = { checkAndRequestPermissions() }
                    )
                }
            }
        }
    }

    private fun checkAndRequestPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun requestStoragePermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val intent = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                    data = Uri.parse("package:$packageName")
                }
                startActivity(intent)
            } catch (e: Exception) {
                val intent = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                startActivity(intent)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerDashboardScreen(
    onRequestStoragePermission: () -> Unit,
    onRequestNotificationPermission: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    val isRunning by InferenceService.isRunning.collectAsState()
    val isEngineReady by InferenceService.isEngineReady.collectAsState()
    val statusMessage by InferenceService.statusMessage.collectAsState()
    val activeBackend by InferenceService.activeBackend.collectAsState()
    val activeModelPath by InferenceService.activeModelPath.collectAsState()
    val serverPort by InferenceService.serverPort.collectAsState()
    val logs by LogManager.logs.collectAsState()

    var availableModels by remember { mutableStateOf<List<ModelItem>>(emptyList()) }
    var selectedModelPath by remember { mutableStateOf("") }
    var selectedBackend by remember { mutableStateOf("GPU") }
    var selectedPortText by remember { mutableStateOf("8080") }
    var modelDropdownExpanded by remember { mutableStateOf(false) }
    var backendDropdownExpanded by remember { mutableStateOf(false) }

    val hasStoragePermission = remember {
        derivedStateOf {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Environment.isExternalStorageManager()
            } else {
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
            }
        }
    }

    fun scanModels() {
        coroutineScope.launch {
            val models = ModelScanner.scanAvailableModels(context)
            availableModels = models
            if (selectedModelPath.isBlank() && models.isNotEmpty()) {
                selectedModelPath = models.first().path
            }
        }
    }

    LaunchedEffect(Unit) {
        scanModels()
    }

    val deviceIp = remember { getDeviceIpAddress(context) }
    val listState = rememberLazyListState()

    LaunchedEffect(logs.size) {
        if (logs.isNotEmpty()) {
            listState.animateScrollToItem(logs.size - 1)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "LiteRT-LM Server",
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        // Status badge
                        val badgeColor = if (isRunning && isEngineReady) AccentGreen else if (isRunning) AccentYellow else AccentRed
                        Box(
                            modifier = Modifier
                                .size(10.dp)
                                .clip(CircleShape)
                                .background(badgeColor)
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { scanModels() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Rescan Models", tint = TextPrimary)
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = DarkSurface)
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Storage Permission Warning Banner if missing
            if (!hasStoragePermission.value) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = AccentRed.copy(alpha = 0.15f)),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Warning, contentDescription = null, tint = AccentRed)
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Storage Access Needed", fontWeight = FontWeight.Bold, color = AccentRed, fontSize = 13.sp)
                            Text("Required to access Gemma models from AI Edge Gallery", color = TextSecondary, fontSize = 11.sp)
                        }
                        Button(
                            onClick = onRequestStoragePermission,
                            colors = ButtonDefaults.buttonColors(containerColor = AccentRed),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                        ) {
                            Text("Grant", fontSize = 12.sp, color = DarkBackground)
                        }
                    }
                }
            }

            // Server Status & Control Card
            Card(
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = if (isRunning) "Server Active" else "Server Stopped",
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = if (isRunning) AccentGreen else TextSecondary
                            )
                            Text(
                                text = "Status: $statusMessage",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                        }

                        Button(
                            onClick = {
                                if (isRunning) {
                                    InferenceService.stopService(context)
                                } else {
                                    val port = selectedPortText.toIntOrNull() ?: 8080
                                    InferenceService.startService(
                                        context = context,
                                        modelPath = selectedModelPath.ifBlank { null },
                                        backend = selectedBackend,
                                        port = port
                                    )
                                }
                            },
                            colors = ButtonDefaults.buttonColors(
                                containerColor = if (isRunning) AccentRed else AccentBlue
                            ),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Icon(
                                imageVector = if (isRunning) Icons.Default.Stop else Icons.Default.PlayArrow,
                                contentDescription = null,
                                tint = DarkBackground
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = if (isRunning) "STOP" else "START",
                                fontWeight = FontWeight.Bold,
                                color = DarkBackground
                            )
                        }
                    }

                    HorizontalDivider(color = DarkCard)

                    // Endpoints Info
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("Local Address:", fontSize = 11.sp, color = TextSecondary)
                            Text("http://$deviceIp:$serverPort", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentBlue)
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("ADB Forward:", fontSize = 11.sp, color = TextSecondary)
                            Text("http://localhost:$serverPort", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = AccentPurple)
                        }
                    }
                }
            }

            // Model & Hardware Configuration Card
            Card(
                colors = CardDefaults.cardColors(containerColor = DarkSurface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Model & Hardware Config", fontWeight = FontWeight.Bold, fontSize = 14.sp, color = TextPrimary)

                    // Model Picker
                    Box(modifier = Modifier.fillMaxWidth()) {
                        OutlinedTextField(
                            value = availableModels.find { it.path == selectedModelPath }?.name ?: selectedModelPath.ifBlank { "Select Model (.litertlm)" },
                            onValueChange = {},
                            readOnly = true,
                            label = { Text("Model File") },
                            trailingIcon = {
                                IconButton(onClick = { modelDropdownExpanded = true }) {
                                    Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = AccentBlue)
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { modelDropdownExpanded = true },
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentBlue,
                                unfocusedBorderColor = DarkCard,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                        DropdownMenu(
                            expanded = modelDropdownExpanded,
                            onDismissRequest = { modelDropdownExpanded = false },
                            modifier = Modifier.background(DarkSurface)
                        ) {
                            if (availableModels.isEmpty()) {
                                DropdownMenuItem(
                                    text = { Text("No models found. Tap rescan.", color = TextSecondary) },
                                    onClick = { modelDropdownExpanded = false }
                                )
                            } else {
                                availableModels.forEach { model ->
                                    DropdownMenuItem(
                                        text = {
                                            Column {
                                                Text(model.name, fontWeight = FontWeight.SemiBold, color = TextPrimary)
                                                Text(model.path, fontSize = 10.sp, color = TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                        },
                                        onClick = {
                                            selectedModelPath = model.path
                                            modelDropdownExpanded = false
                                        }
                                    )
                                }
                            }
                        }
                    }

                    // Backend & Port Row
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        // Backend Picker
                        Box(modifier = Modifier.weight(1f)) {
                            OutlinedTextField(
                                value = selectedBackend,
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Backend") },
                                trailingIcon = {
                                    IconButton(onClick = { backendDropdownExpanded = true }) {
                                        Icon(Icons.Default.ArrowDropDown, contentDescription = null, tint = AccentPurple)
                                    }
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { backendDropdownExpanded = true },
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = AccentPurple,
                                    unfocusedBorderColor = DarkCard,
                                    focusedTextColor = TextPrimary,
                                    unfocusedTextColor = TextPrimary
                                )
                            )
                            DropdownMenu(
                                expanded = backendDropdownExpanded,
                                onDismissRequest = { backendDropdownExpanded = false },
                                modifier = Modifier.background(DarkSurface)
                            ) {
                                listOf("NPU (Pixel EdgeTPU)", "GPU (Mali Accelerated)", "CPU (Fallback)").forEach { option ->
                                    val code = option.substringBefore(" ")
                                    DropdownMenuItem(
                                        text = { Text(option, color = TextPrimary) },
                                        onClick = {
                                            selectedBackend = code
                                            backendDropdownExpanded = false
                                        }
                                    )
                                }
                            }
                        }

                        // Port
                        OutlinedTextField(
                            value = selectedPortText,
                            onValueChange = { if (it.length <= 5) selectedPortText = it },
                            label = { Text("Port") },
                            modifier = Modifier.weight(0.7f),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = AccentBlue,
                                unfocusedBorderColor = DarkCard,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            )
                        )
                    }
                }
            }

            // Quick Copy Helper Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        val cmd = "adb forward tcp:$serverPort tcp:$serverPort"
                        copyToClipboard(context, cmd, "ADB forward command copied!")
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentBlue)
                ) {
                    Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Copy ADB", fontSize = 11.sp)
                }

                OutlinedButton(
                    onClick = {
                        val sample = "curl -X POST http://localhost:$serverPort/generate -H 'Content-Type: application/json' -d '{\"prompt\": \"Hello Gemma!\"}'"
                        copyToClipboard(context, sample, "cURL command copied!")
                    },
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = AccentPurple)
                ) {
                    Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Copy cURL", fontSize = 11.sp)
                }

                IconButton(
                    onClick = { LogManager.clear() },
                    modifier = Modifier
                        .border(1.dp, DarkCard, RoundedCornerShape(8.dp))
                        .size(40.dp)
                ) {
                    Icon(Icons.Default.DeleteOutline, contentDescription = "Clear Logs", tint = TextSecondary)
                }
            }

            // Live Log Console Card
            Card(
                colors = CardDefaults.cardColors(containerColor = CodeBackground),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "LIVE SERVER LOGS",
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            color = TextSecondary,
                            letterSpacing = 1.sp
                        )
                        Text(
                            text = "${logs.size} entries",
                            fontSize = 10.sp,
                            color = TextSecondary
                        )
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    HorizontalDivider(color = DarkCard)
                    Spacer(modifier = Modifier.height(6.dp))

                    if (logs.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text("Ready. Start server to stream logs...", color = TextSecondary.copy(alpha = 0.5f), fontSize = 12.sp)
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            items(logs, key = { it.id }) { log ->
                                LogItemRow(log)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun LogItemRow(entry: LogEntry) {
    val levelColor = when (entry.level) {
        "ERROR" -> AccentRed
        "WARN" -> AccentYellow
        "REQ" -> AccentGreen
        else -> AccentBlue
    }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = entry.timestamp,
            fontSize = 10.sp,
            fontFamily = FontFamily.Monospace,
            color = TextSecondary,
            modifier = Modifier.width(72.dp)
        )
        Text(
            text = "[${entry.level}]",
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
            fontFamily = FontFamily.Monospace,
            color = levelColor,
            modifier = Modifier.width(52.dp)
        )
        Text(
            text = entry.message,
            fontSize = 11.sp,
            fontFamily = FontFamily.Monospace,
            color = TextPrimary,
            modifier = Modifier.weight(1f)
        )
    }
}

fun copyToClipboard(context: Context, text: String, toastMsg: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText("LiteRT Server", text)
    clipboard.setPrimaryClip(clip)
    Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
}

fun getDeviceIpAddress(context: Context): String {
    try {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val ipInt = wifiManager?.connectionInfo?.ipAddress ?: 0
        if (ipInt != 0) {
            return String.format(
                "%d.%d.%d.%d",
                ipInt and 0xff,
                ipInt shr 8 and 0xff,
                ipInt shr 16 and 0xff,
                ipInt shr 24 and 0xff
            )
        }

        val interfaces = NetworkInterface.getNetworkInterfaces()
        for (netInterface in interfaces) {
            val addresses = netInterface.inetAddresses
            for (addr in addresses) {
                if (!addr.isLoopbackAddress && addr is Inet4Address) {
                    return addr.hostAddress ?: "127.0.0.1"
                }
            }
        }
    } catch (_: Exception) {}
    return "127.0.0.1"
}
