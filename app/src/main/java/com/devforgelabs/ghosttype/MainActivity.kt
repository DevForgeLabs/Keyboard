package com.devforgelabs.ghosttype

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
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
import com.devforgelabs.ghosttype.updater.GitHubUpdater
import com.devforgelabs.ghosttype.updater.ReleaseInfo
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val context = LocalContext.current
            val scope = rememberCoroutineScope()
            var repo by remember { mutableStateOf("DevForgeLabs/GhostType") }
            var statusText by remember { mutableStateOf("Installed: v7.1.0") }
            var pendingRelease by remember { mutableStateOf<ReleaseInfo?>(null) }

            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black)
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("GHOSTTYPE", color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = 3.sp)
                Spacer(Modifier.height(6.dp))
                Text("Offline Predictive & Autocorrect IME", color = Color(0xFF999999), fontSize = 13.sp)
                Spacer(Modifier.height(28.dp))

                Button(
                    onClick = { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) },
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD9D9D9)),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("1. Enable GhostType in Settings", color = Color.Black, fontWeight = FontWeight.Bold)
                }

                Spacer(Modifier.height(12.dp))

                OutlinedButton(
                    onClick = {
                        val imm = getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
                        imm.showInputMethodPicker()
                    },
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().height(48.dp)
                ) {
                    Text("2. Set GhostType as Default Keyboard", color = Color.White)
                }

                Spacer(Modifier.height(28.dp))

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
