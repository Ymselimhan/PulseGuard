package com.yms.pulseguard

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.ContactsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Person
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.google.android.gms.wearable.Wearable
import kotlinx.coroutines.tasks.await

class MainActivity : ComponentActivity() {

    private var permissionsRefreshTrigger by mutableStateOf(0)
    private var contactsRefreshTrigger by mutableStateOf(0)
    private var lastPickerMessage by mutableStateOf("")

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        permissionsRefreshTrigger++
    }

    private val contactPickerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val uri = result.data?.data ?: return@registerForActivityResult
            try {
                val projection = arrayOf(
                    ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                    ContactsContract.CommonDataKinds.Phone.NUMBER
                )
                contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val rawName = cursor.getString(0)?.trim().orEmpty()
                        val rawPhone = cursor.getString(1)?.trim().orEmpty()
                        val cleanedPhone = rawPhone.replace(Regex("[\\s\\-()]"), "")
                        if (cleanedPhone.isNotEmpty()) {
                            val current = ContactStorage.getContacts(this)
                            val alreadyExists = current.any {
                                it.phone.replace(Regex("[\\s\\-()]"), "") == cleanedPhone
                            }
                            if (!alreadyExists) {
                                val updated = current + EmergencyContact(
                                    name = rawName.ifBlank { "Acil Kişi" },
                                    phone = cleanedPhone
                                )
                                ContactStorage.saveContacts(this, updated)
                                lastPickerMessage = "Rehberden eklendi: ${rawName.ifBlank { cleanedPhone }}"
                            } else {
                                lastPickerMessage = "Bu numara zaten listede: $cleanedPhone"
                            }
                            contactsRefreshTrigger++
                        }
                    }
                }
            } catch (e: Exception) {
                lastPickerMessage = "Kişi okunamadı: ${e.message}"
                contactsRefreshTrigger++
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                PhoneCompanionScreen(
                    refreshKey = permissionsRefreshTrigger,
                    contactsRefreshKey = contactsRefreshTrigger,
                    pickerMessage = lastPickerMessage,
                    hasAllPermissions = { hasRequiredPermissions() },
                    onRequestPermissions = { requestRequiredPermissions() },
                    onPickFromContacts = {
                        val intent = Intent(
                            Intent.ACTION_PICK,
                            ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                        )
                        contactPickerLauncher.launch(intent)
                    },
                    onCheckWatch = {
                        try {
                            val nodes = Wearable.getNodeClient(this).connectedNodes.await()
                            nodes.firstOrNull()?.displayName
                        } catch (_: Exception) {
                            null
                        }
                    },
                    onSendTestSms = {
                        EmergencySmsDispatcher.dispatch(this, isTest = true).summary
                    },
                    loadOwnerName = { ContactStorage.getOwnerName(this) },
                    saveOwnerName = { ContactStorage.setOwnerName(this, it) },
                    loadContacts = { ContactStorage.getContacts(this) },
                    saveContacts = { ContactStorage.saveContacts(this, it) },
                    loadLogs = { ContactStorage.getLogs(this) },
                    loadDomainUrl = { ContactStorage.getDomainUrl(this) },
                    saveDomainUrl = { ContactStorage.setDomainUrl(this, it) },
                    loadApiToken = { ContactStorage.getApiToken(this) },
                    saveApiToken = { ContactStorage.setApiToken(this, it) },
                    loadDomainVerified = { ContactStorage.isDomainVerified(this) },
                    onVerifyDomain = { url, token ->
                        val normalized = DomainTelemetryClient.normalizeUrl(url)
                        ContactStorage.setDomainUrl(this, normalized)
                        ContactStorage.setApiToken(this, token)
                        val (ok, msg) = DomainTelemetryClient.verifyDomain(normalized, token)
                        ContactStorage.setDomainVerified(this, ok)
                        if (ok) ContactStorage.appendLog(this, "Domain doğrulandı: $normalized")
                        ok to msg
                    },
                    onSendTestTelemetry = {
                        val (ok, msg) = DomainTelemetryClient.sendTelemetry(
                            context = this,
                            bpm = 72,
                            onBody = true,
                            reason = "test"
                        )
                        if (ok) ContactStorage.appendLog(this, "Test nabız verisi gönderildi (72 BPM)")
                        msg
                    }
                )
            }
        }
    }

    private fun requiredPermissions(): List<String> {
        val list = mutableListOf(
            Manifest.permission.SEND_SMS,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            list.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        return list
    }

    private fun hasRequiredPermissions(): Boolean =
        requiredPermissions().all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }

    private fun requestRequiredPermissions() {
        permissionLauncher.launch(requiredPermissions().toTypedArray())
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PhoneCompanionScreen(
    refreshKey: Int,
    contactsRefreshKey: Int,
    pickerMessage: String,
    hasAllPermissions: () -> Boolean,
    onRequestPermissions: () -> Unit,
    onPickFromContacts: () -> Unit,
    onCheckWatch: suspend () -> String?,
    onSendTestSms: () -> String,
    loadOwnerName: () -> String,
    saveOwnerName: (String) -> Unit,
    loadContacts: () -> List<EmergencyContact>,
    saveContacts: (List<EmergencyContact>) -> Unit,
    loadLogs: () -> List<String>,
    loadDomainUrl: () -> String,
    saveDomainUrl: (String) -> Unit,
    loadApiToken: () -> String,
    saveApiToken: (String) -> Unit,
    loadDomainVerified: () -> Boolean,
    onVerifyDomain: (String, String) -> Pair<Boolean, String>,
    onSendTestTelemetry: () -> String
) {
    var watchName by remember { mutableStateOf<String?>(null) }
    var ownerName by remember { mutableStateOf(loadOwnerName()) }
    var contacts by remember { mutableStateOf(loadContacts()) }
    var logs by remember { mutableStateOf(loadLogs()) }
    var newName by remember { mutableStateOf("") }
    var newPhone by remember { mutableStateOf("") }
    var domainUrl by remember { mutableStateOf(loadDomainUrl()) }
    var apiToken by remember { mutableStateOf(loadApiToken()) }
    var domainVerified by remember { mutableStateOf(loadDomainVerified()) }
    var domainStatus by remember { mutableStateOf("") }
    var isVerifyingDomain by remember { mutableStateOf(false) }
    var statusToast by remember { mutableStateOf("") }
    var isSendingTest by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val permsOk = remember(refreshKey) { hasAllPermissions() }

    LaunchedEffect(refreshKey) {
        watchName = onCheckWatch()
        logs = loadLogs()
    }

    LaunchedEffect(contactsRefreshKey) {
        if (contactsRefreshKey > 0) {
            contacts = loadContacts()
            if (pickerMessage.isNotBlank()) statusToast = pickerMessage
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("PulseGuard — Oto SMS", fontWeight = FontWeight.Bold) })
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Watch & Permission Status
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E24))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = if (watchName != null) "Saat Bağlı: $watchName" else "Saat Bağlı Değil (Bluetooth kontrol et)",
                            color = if (watchName != null) Color(0xFF81C784) else Color(0xFFFFB74D),
                            fontWeight = FontWeight.SemiBold
                        )
                        if (!permsOk) {
                            Text(
                                text = "Otomatik SMS ve GPS konumu için izinleri verin.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFFEF9A9A)
                            )
                            Button(onClick = onRequestPermissions) {
                                Text("SMS ve Konum İzinlerini Ver")
                            }
                        } else {
                            Text(
                                text = "SMS ve Konum izinleri hazır.",
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF81C784)
                            )
                        }
                    }
                }
            }

            // Owner Name
            item {
                OutlinedTextField(
                    value = ownerName,
                    onValueChange = {
                        ownerName = it
                        saveOwnerName(it)
                    },
                    label = { Text("Adınız (SMS içinde görünür)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }

            // Pi 5 / Domain Verification
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF1E1E24))
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Pi 5 Domain Doğrulaması", fontWeight = FontWeight.Bold)
                            Text(
                                text = if (domainVerified) "Doğrulandı ✓" else "Doğrulanmadı",
                                style = MaterialTheme.typography.bodySmall,
                                color = if (domainVerified) Color(0xFF81C784) else Color(0xFFFFB74D),
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        OutlinedTextField(
                            value = domainUrl,
                            onValueChange = {
                                domainUrl = it
                                domainVerified = false
                                saveDomainUrl(it)
                            },
                            label = { Text("Subdomain (ör. https://pulse.alanadin.com)") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = apiToken,
                            onValueChange = {
                                apiToken = it
                                domainVerified = false
                                saveApiToken(it)
                            },
                            label = { Text("API Token") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !isVerifyingDomain,
                                onClick = {
                                    isVerifyingDomain = true
                                    domainStatus = "Domain doğrulanıyor..."
                                    scope.launch {
                                        val (ok, msg) = withContext(Dispatchers.IO) {
                                            onVerifyDomain(domainUrl, apiToken)
                                        }
                                        domainVerified = ok
                                        domainStatus = msg
                                        logs = loadLogs()
                                        isVerifyingDomain = false
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(if (isVerifyingDomain) "Kontrol..." else "Domaini Doğrula")
                            }
                            OutlinedButton(
                                enabled = domainVerified && !isVerifyingDomain,
                                onClick = {
                                    scope.launch {
                                        val msg = withContext(Dispatchers.IO) { onSendTestTelemetry() }
                                        domainStatus = msg
                                        logs = loadLogs()
                                    }
                                },
                                modifier = Modifier.weight(0.9f)
                            ) {
                                Text("Test Gönder")
                            }
                        }
                        if (domainStatus.isNotBlank()) {
                            Text(
                                text = domainStatus,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (domainVerified) Color(0xFF81C784) else Color(0xFFFFD54F)
                            )
                        }
                    }
                }
            }

            // Add Emergency Contact
            item {
                Text("Acil Durum Kişileri", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Spacer(modifier = Modifier.height(6.dp))
                Button(
                    onClick = onPickFromContacts,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.Person, contentDescription = null)
                    Spacer(modifier = Modifier.padding(horizontal = 4.dp))
                    Text("Rehberden Kişi Ekle")
                }
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("İsim") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = newPhone,
                        onValueChange = { newPhone = it },
                        label = { Text("05xx...") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        modifier = Modifier.weight(1.2f)
                    )
                    IconButton(onClick = {
                        val cleaned = newPhone.trim()
                        if (cleaned.isNotEmpty()) {
                            val updated = contacts + EmergencyContact(
                                name = newName.trim().ifBlank { "Acil Kişi" },
                                phone = cleaned
                            )
                            contacts = updated
                            saveContacts(updated)
                            newName = ""
                            newPhone = ""
                        }
                    }) {
                        Icon(Icons.Default.Add, contentDescription = "Ekle")
                    }
                }
            }

            // Contact List
            items(contacts) { contact ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(contact.name, fontWeight = FontWeight.SemiBold)
                            Text(contact.phone, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = {
                            val updated = contacts.filterNot { it == contact }
                            contacts = updated
                            saveContacts(updated)
                        }) {
                            Icon(Icons.Default.Delete, contentDescription = "Sil", tint = Color(0xFFEF5350))
                        }
                    }
                }
            }

            // Test SMS Button
            item {
                Spacer(modifier = Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        enabled = !isSendingTest,
                        onClick = {
                            isSendingTest = true
                            statusToast = "GPS konumu alınıp SMS gönderiliyor..."
                            scope.launch {
                                val res = withContext(Dispatchers.IO) { onSendTestSms() }
                                statusToast = res
                                logs = loadLogs()
                                isSendingTest = false
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFC62828)),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(if (isSendingTest) "Gönderiliyor..." else "Test SMS Gönder")
                    }
                    OutlinedButton(
                        onClick = { logs = loadLogs() },
                        modifier = Modifier.weight(0.6f)
                    ) {
                        Text("Yenile")
                    }
                }
                if (statusToast.isNotBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(statusToast, style = MaterialTheme.typography.bodySmall, color = Color(0xFFFFD54F))
                }
            }

            // Recent Logs
            if (logs.isNotEmpty()) {
                item {
                    Text("Son Olaylar", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
                items(logs) { log ->
                    Text(log, style = MaterialTheme.typography.bodySmall, color = Color.LightGray)
                }
            }
        }
    }
}
