package com.devforgelabs.ghosttype

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.Manifest
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.foundation.background
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.devforgelabs.ghosttype.ime.GhostTypeService
import com.devforgelabs.ghosttype.updater.GitHubUpdater
import com.devforgelabs.ghosttype.updater.ReleaseInfo
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val imeRegisteredState = mutableStateOf(false)
    private val imeEnabledState = mutableStateOf(false)
    private val imeDefaultState = mutableStateOf(false)

    private fun refreshInputMethodStatus() {
        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
        val componentId = ComponentName(this, GhostTypeService::class.java).flattenToString()
        imeRegisteredState.value = imm.inputMethodList.any { it.id == componentId }
        imeEnabledState.value = imm.enabledInputMethodList.any { it.id == componentId }
        val selectedIme = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
        imeDefaultState.value = selectedIme == componentId || selectedIme?.startsWith("$componentId;") == true
    }

    override fun onResume() {
        super.onResume()
        refreshInputMethodStatus()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        refreshInputMethodStatus()
        setContent {
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            val imeRegistered by imeRegisteredState
            val imeEnabled by imeEnabledState
            val imeIsDefault by imeDefaultState
            var microphoneGranted by remember {
                mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            }
            val microphonePermissionLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.RequestPermission()
            ) { granted -> microphoneGranted = granted }
            var repo by remember { mutableStateOf("DevForgeLabs/GhostType") }
            var statusText by remember { mutableStateOf("Installed: v7.1.0") }
            var pendingRelease by remember { mutableStateOf<ReleaseInfo?>(null) }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .verticalScroll(rememberScrollState())
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("GHOSTTYPE", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                Spacer(Modifier.height(6.dp))
                Text("Offline Predictive & Autocorrect IME", color = Color(0xFF999999), fontSize = 13.sp)
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { context.startActivity(Intent(context, PrototypeActivity::class.java)) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF66C5F)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("OPEN KEYBOARD PROTOTYPE", color = Color.Black, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(12.dp))

                Button(
                    onClick = { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD9D9D9)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(
                        when {
                            !imeRegistered -> "1. Android hasn't registered GhostType"
                            imeEnabled -> "1. GhostType is Enabled ✓"
                            else -> "1. Enable GhostType in Settings"
                        },
                        color = Color.Black,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(Modifier.height(12.dp))

                OutlinedButton(
                    onClick = {
                        if (!imeEnabled) {
                            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                        } else {
                            val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                            imm.showInputMethodPicker()
                        }
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text(
                        if (imeIsDefault) "2. GhostType is the Default ✓" else "2. Set GhostType as Default Keyboard",
                        color = Color.White
                    )
                }

                Spacer(Modifier.height(8.dp))
                Text(
                    when {
                        !imeRegistered -> "Android cannot see GhostType's keyboard service. If it stays this way after reinstalling and restarting, send us your phone model and Android version."
                        !imeEnabled -> "In Android settings, open On-screen keyboard or Manage keyboards, turn on GhostType, then return here."
                        !imeIsDefault -> "GhostType is enabled. Tap the second button, then choose GhostType in the system keyboard picker."
                        else -> "Ready. Open any text field to type with GhostType."
                    },
                    color = if (imeRegistered) Color(0xFF888888) else Color(0xFFFF7777),
                    fontSize = 12.sp
                )

                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = {
                        if (!microphoneGranted) microphonePermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = if (microphoneGranted) Color(0xFF1E3A2A) else Color(0xFF2A2A2A)),
                    modifier = Modifier.fillMaxWidth().height(44.dp)
                ) {
                    Text(if (microphoneGranted) "VOICE TYPING · MICROPHONE ALLOWED" else "ALLOW MICROPHONE FOR VOICE TYPING", color = Color.White, fontSize = 12.sp)
                }
                Text(
                    "Microphone is used only when you tap VOICE on the keyboard. Android's speech service may process audio; on-device recognition is preferred when available.",
                    color = Color(0xFF777777),
                    fontSize = 11.sp
                )

                Spacer(Modifier.height(20.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(Color(0xFF0E0E0E), RoundedCornerShape(12.dp))
                        .border(1.dp, Color(0xFF262626), RoundedCornerShape(12.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("GITHUB SELF-UPDATER", color = Color(0xFFAAAAAA), fontSize = 11.sp, fontWeight = FontWeight.Bold)
                    OutlinedTextField(
                        value = repo,
                        onValueChange = { repo = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(statusText, color = Color(0xFF888888), fontSize = 12.sp)

                    Button(
                        onClick = {
                            statusText = "Checking GitHub Releases..."
                            scope.launch {
                                val release = GitHubUpdater.checkLatestRelease(repo.trim(), "7.1.0")
                                if (release != null) {
                                    pendingRelease = release
                                    statusText = "Update found: ${release.tagName}"
                                } else {
                                    statusText = "You are on the latest version."
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2A2A2A)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Check for Updates", color = Color.White)
                    }

                    pendingRelease?.let { rel ->
                        Button(
                            onClick = {
                                statusText = "Downloading ${rel.tagName}..."
                                scope.launch { GitHubUpdater.downloadAndPromptInstall(context, rel.downloadUrl) }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD9D9D9)),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Allow & Install ${rel.tagName}", color = Color.Black, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
