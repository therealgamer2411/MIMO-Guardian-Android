package com.stackcore.mimoguardian.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import com.stackcore.mimoguardian.GuardianApplication
import com.stackcore.mimoguardian.data.TrustedContact
import com.stackcore.mimoguardian.data.TrustContactResult
import com.stackcore.mimoguardian.security.ContactPairingQrCodec
import com.stackcore.mimoguardian.security.GuardianCrypto
import kotlinx.coroutines.launch

@Composable
fun TrustedContactsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext as GuardianApplication
    val scope = rememberCoroutineScope()
    var displayName by remember { mutableStateOf("MIMO Guardian") }
    var myQr by remember { mutableStateOf<String?>(null) }
    var importText by remember { mutableStateOf("") }
    var confirmFingerprint by remember { mutableStateOf("") }
    var parsedName by remember { mutableStateOf<String?>(null) }
    var parsedFingerprint by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    var contacts by remember { mutableStateOf<List<TrustedContact>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }

    fun refresh() {
        scope.launch { contacts = app.trustedContactRepository.trustedContacts() }
    }
    LaunchedEffect(Unit) { refresh() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("جهات الاتصال الموثوقة") },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text("هوية هذا الهاتف")
                OutlinedTextField(
                    value = displayName, onValueChange = { displayName = it.take(48) },
                    label = { Text("اسم الجهاز") }, singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    enabled = !busy && displayName.isNotBlank(),
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                val key = GuardianCrypto().signingPublicKey()
                                myQr = ContactPairingQrCodec.create(displayName, key)
                                message = "اعرض رمز QR للطرف الآخر، ثم قارنا بصمة المفتاح عبر وسيلة مستقلة."
                            } catch (e: Exception) {
                                message = e.message ?: "تعذر إنشاء رمز الهوية"
                            } finally { busy = false }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("إنشاء رمز QR الخاص بي") }

                myQr?.let { raw ->
                    val bitmap = remember(raw) { makeQrBitmap(raw) }
                    bitmap?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxWidth().height(220.dp)) }
                    Text("بصمة هذا الهاتف: " + GuardianCryptoFingerprint(raw), style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = {
                        val clipboard = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("MIMO Guardian pairing", raw))
                        message = "تم نسخ بيانات الاقتران."
                    }, modifier = Modifier.fillMaxWidth()) { Text("نسخ بيانات QR") }
                }

                HorizontalDivider()
                Text("إضافة جهة اتصال")
                Text("امسح رمز الطرف الآخر بأي قارئ QR وانسخ النص الناتج هنا. المسح وحده لا يمنح الثقة.")
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        val options = GmsBarcodeScannerOptions.Builder()
                            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                            .build()
                        GmsBarcodeScanning.getClient(context, options).startScan()
                            .addOnSuccessListener { barcode ->
                                val scanned = barcode.rawValue.orEmpty()
                                if (scanned.isNotBlank()) {
                                    importText = scanned
                                    try {
                                        val payload = ContactPairingQrCodec.parse(scanned.trim())
                                        parsedName = payload.displayName
                                        parsedFingerprint = payload.fingerprint
                                        message = "تمت قراءة الرمز والتحقق من المفتاح. طابق البصمة مستقلًا قبل الاعتماد."
                                    } catch (e: Exception) {
                                        parsedName = null
                                        parsedFingerprint = null
                                        message = e.message ?: "الرمز المقروء غير صالح"
                                    }
                                } else {
                                    message = "لم يحتوِ الرمز على بيانات قابلة للقراءة."
                                }
                            }
                            .addOnFailureListener { error ->
                                message = error.message ?: "تعذر تشغيل ماسح QR."
                            }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("مسح QR بالكاميرا") }
                OutlinedTextField(
                    value = importText, onValueChange = {
                        importText = it
                        parsedName = null
                        parsedFingerprint = null
                    },
                    label = { Text("بيانات QR") }, minLines = 2, modifier = Modifier.fillMaxWidth()
                )
                OutlinedButton(
                    enabled = importText.isNotBlank(),
                    onClick = {
                        try {
                            val payload = ContactPairingQrCodec.parse(importText.trim())
                            parsedName = payload.displayName
                            parsedFingerprint = payload.fingerprint
                            message = "تم التحقق من سلامة المفتاح. يجب مطابقة البصمة مع الطرف الآخر قبل الاعتماد."
                        } catch (e: Exception) {
                            parsedName = null
                            parsedFingerprint = null
                            message = e.message ?: "رمز QR غير صالح"
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("فحص بيانات QR") }

                parsedFingerprint?.let { fingerprint ->
                    Text("الاسم: ${parsedName.orEmpty()}")
                    Text("البصمة الكاملة:", style = MaterialTheme.typography.labelMedium)
                    Text(fingerprint, style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = confirmFingerprint, onValueChange = { confirmFingerprint = it },
                        label = { Text("أعد كتابة البصمة بعد مطابقتها مستقلًا") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        enabled = !busy && confirmFingerprint.isNotBlank(),
                        onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    val payload = ContactPairingQrCodec.parse(importText.trim())
                                    when (val result = app.trustedContactRepository.trustFromPairing(
                                        payload, confirmFingerprint, System.currentTimeMillis()
                                    )) {
                                        is TrustContactResult.Added -> message = "تم اعتماد جهة الاتصال."
                                        is TrustContactResult.AlreadyTrusted -> message = "جهة الاتصال موثوقة بالفعل."
                                        is TrustContactResult.Rejected -> message = result.reason
                                    }
                                    refresh()
                                } catch (e: Exception) {
                                    message = e.message ?: "تعذر اعتماد جهة الاتصال"
                                } finally { busy = false }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("تأكيد البصمة واعتماد") }
                }

                message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                HorizontalDivider()
                Text("الأجهزة الموثوقة")
                if (contacts.isEmpty()) Text("لا توجد جهات اتصال موثوقة حتى الآن.")
                contacts.forEach { contact ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(contact.displayName, style = MaterialTheme.typography.titleSmall)
                            Text(contact.fingerprint, style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = {
                                scope.launch {
                                    app.trustedContactRepository.revoke(contact.fingerprint, System.currentTimeMillis())
                                    refresh()
                                    message = "تم إلغاء الثقة بهذا المفتاح."
                                }
                            }) { Text("إلغاء الثقة") }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("إغلاق") } }
    )
}

private fun makeQrBitmap(value: String): Bitmap? = try {
    val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 720, 720)
    Bitmap.createBitmap(720, 720, Bitmap.Config.ARGB_8888).also { bitmap ->
        for (x in 0 until 720) for (y in 0 until 720) {
            bitmap.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }
    }
} catch (_: Exception) { null }

private fun GuardianCryptoFingerprint(qr: String): String = try {
    ContactPairingQrCodec.parse(qr).fingerprint
} catch (_: Exception) { "غير متاحة" }
