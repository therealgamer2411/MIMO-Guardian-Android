package com.stackcore.mimoguardian

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.stackcore.mimoguardian.mesh.GuardianMeshService
import com.stackcore.mimoguardian.dispatch.GuardianProfileStore
import com.stackcore.mimoguardian.platform.GuardianPermissionPolicy
import com.stackcore.mimoguardian.ui.TrustedContactsDialog

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { GuardianHome() }
    }
}

@Composable
private fun GuardianHome() {
    val context = LocalContext.current
    var relayEnabled by remember { mutableStateOf(false) }
    var showTrustedContacts by remember { mutableStateOf(false) }
    var fallEnabled by remember { mutableStateOf(false) }
    var enableFallAfterPermission by remember { mutableStateOf(false) }
    var showEmergencyProfile by remember { mutableStateOf(false) }
    var showDemoDialog by remember { mutableStateOf(false) }
    val profileStore = remember { GuardianProfileStore(context) }
    var profileName by remember { mutableStateOf(profileStore.read().displayName) }
    var profileEmail by remember { mutableStateOf(profileStore.read().email) }
    val manualSosLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        ContextCompat.startForegroundService(context, Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_MANUAL_SOS))
    }

    fun startRelay() {
        val intent = Intent(context, GuardianMeshService::class.java)
            .setAction(GuardianMeshService.ACTION_START)
        ContextCompat.startForegroundService(context, intent)
        relayEnabled = true
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val allGranted = grants.values.all { it }
        if (allGranted) {
            if (enableFallAfterPermission) {
                ContextCompat.startForegroundService(
                    context,
                    Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_ENABLE_FALL)
                )
                relayEnabled = true
                fallEnabled = true
                enableFallAfterPermission = false
            } else startRelay()
        }
    }

    if (showTrustedContacts) {
        TrustedContactsDialog(onDismiss = { showTrustedContacts = false })
    }

    if (showDemoDialog) {
        AlertDialog(
            onDismissRequest = { showDemoDialog = false },
            title = { Text("محاكاة توضيحية لشبكة MIMO Mesh") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("هذا عرض توضيحي ببيانات افتراضية فقط. لا ينشئ استغاثة ولا يرسل أي بيانات إلى الإنترنت أو إلى جهات الطوارئ.")
                    Text("1. الجهاز A ينشئ البلاغ ويحفظه محليًا.")
                    Text("2. الجهاز B يستقبل الرسالة ويتحقق من سلامتها ثم يحتفظ بها.")
                    Text("3. الجهاز C يستقبل الرسالة بعد إعادة تمريرها من B.")
                    Text("4. عند انقطاع الاتصال، يحتفظ الجهاز الوسيط بالرسالة لإعادة المحاولة عند عودة الاتصال.")
                    Text("ملاحظة: هذه محاكاة لشرح المبدأ وليست اختبار اتصال فعلي بين ثلاثة هواتف.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = { showDemoDialog = false }) { Text("إغلاق") }
            }
        )
    }

    if (showEmergencyProfile) {
        AlertDialog(
            onDismissRequest = { showEmergencyProfile = false },
            title = { Text("بيانات تقرير الطوارئ") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = profileName, onValueChange = { profileName = it }, label = { Text("الاسم") }, singleLine = true)
                    OutlinedTextField(value = profileEmail, onValueChange = { profileEmail = it }, label = { Text("البريد الإلكتروني لاستقبال البلاغ") }, singleLine = true)
                    Text("تُستخدم هذه البيانات عند إرسال تقرير الطوارئ عبر الإنترنت. تظل الاستغاثة المحلية عبر Mesh متاحة عند انقطاع الإنترنت.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    profileStore.save(profileName, profileEmail)
                    showEmergencyProfile = false
                }) { Text("حفظ") }
            },
            dismissButton = {
                TextButton(onClick = { showEmergencyProfile = false }) { Text("إغلاق") }
            }
        )
    }

    MaterialTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier.padding(20.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text("MIMO GUARDIAN", style = MaterialTheme.typography.headlineMedium)
                Text("Personal safety • Offline-capable emergency network")
                StatusCard("Guardian Sensor Intelligence", "Fusion engine ready", "Accelerometer + gyroscope fusion when available; free-fall, impact, rotation and post-impact stillness analysis")
                StatusCard("MIMO Mesh", if (relayEnabled) "Starting" else "Not connected",
                    "Nearby relay works without mobile internet when supported radios and permissions are available")
                StatusCard("Emergency relay", "Standby", "Incoming signed alerts are stored and forwarded automatically")

                StatusCard(
                    "Fall detection",
                    if (fallEnabled) "Enabled" else "Disabled",
                     "Multi-sensor fall analysis; suspected events start a 20-second cancellation window before SOS publication"
                )

                OutlinedButton(onClick = { showDemoDialog = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("عرض محاكاة آمنة لمسار A → B → C")
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = {
                        val required = (GuardianPermissionPolicy.relayPermissions().toList() + GuardianPermissionPolicy.locationPermissions().toList()).distinct()
                        val missingLocation = GuardianPermissionPolicy.missing(context, required.toTypedArray())
                        if (missingLocation.isEmpty()) {
                            ContextCompat.startForegroundService(
                                context,
                                Intent(context, GuardianMeshService::class.java).setAction(GuardianMeshService.ACTION_MANUAL_SOS)
                            )
                        } else {
                            manualSosLauncher.launch(missingLocation.toTypedArray())
                        }
                    }) {
                        Text("إرسال استغاثة فعلية")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(onClick = {
                        ContextCompat.startForegroundService(
                            context,
                            Intent(context, GuardianMeshService::class.java)
                                .setAction(GuardianMeshService.ACTION_RESOLVE_INCIDENT)
                        )
                    }) {
                        Text("إنهاء الاستغاثة النشطة")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = {
                        val required = GuardianPermissionPolicy.relayPermissions()
                        val missing = GuardianPermissionPolicy.missing(context, required)
                        if (missing.isEmpty()) startRelay()
                        else permissionLauncher.launch(missing.toTypedArray())
                    }) {
                        Text("تشغيل مشاركة الشبكة")
                    }
                    OutlinedButton(onClick = {
                        context.startService(
                            Intent(context, GuardianMeshService::class.java)
                                .setAction(GuardianMeshService.ACTION_STOP)
                        )
                        relayEnabled = false
                        fallEnabled = false
                    }) {
                        Text("إيقاف")
                    }
                }

                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        enabled = !fallEnabled,
                        onClick = {
                            val required = (GuardianPermissionPolicy.relayPermissions().toList() + GuardianPermissionPolicy.locationPermissions().toList()).distinct()
                            val missing = GuardianPermissionPolicy.missing(context, required.toTypedArray())
                            if (missing.isEmpty()) {
                                ContextCompat.startForegroundService(
                                    context,
                                    Intent(context, GuardianMeshService::class.java)
                                        .setAction(GuardianMeshService.ACTION_ENABLE_FALL)
                                )
                                relayEnabled = true
                                fallEnabled = true
                            } else {
                                enableFallAfterPermission = true
                                permissionLauncher.launch(missing.toTypedArray())
                            }
                        }
                    ) {
                        Text("تفعيل اكتشاف السقوط")
                    }
                    OutlinedButton(
                        enabled = fallEnabled,
                        onClick = {
                            context.startService(
                                Intent(context, GuardianMeshService::class.java)
                                    .setAction(GuardianMeshService.ACTION_DISABLE_FALL)
                            )
                            fallEnabled = false
                        }
                    ) {
                        Text("إيقاف اكتشاف السقوط")
                    }
                }

                OutlinedButton(onClick = { showTrustedContacts = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("إدارة جهات الاتصال الموثوقة")
                }
                OutlinedButton(onClick = { showEmergencyProfile = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("بيانات تقرير الطوارئ: الاسم والبريد")
                }

                Text(
                    "عند تشغيل المشاركة، قد يستقبل هاتفك رسائل الاستغاثة ويمررها تلقائيًا. لن يُطلب منك قبول كل رسالة أو الضغط على زر لمواصلة التمرير. يمكنك إيقاف المشاركة في أي وقت.",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "اكتشاف السقوط تجريبي وغير طبي. عند الاشتباه يظهر تنبيه لمدة 20 ثانية لإلغائه قبل إنشاء استغاثة.",
                    style = MaterialTheme.typography.bodySmall
                )
                Text(
                    "This development build is not an emergency service and has not been validated for real-world rescue use.",
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun StatusCard(title: String, state: String, detail: String) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(state, style = MaterialTheme.typography.labelLarge)
            }
            Text(detail, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
