package com.stackcore.mimoguardian.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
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
import com.stackcore.mimoguardian.security.ContactPairingPayload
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
    var scannedContact by remember { mutableStateOf<ContactPairingPayload?>(null) }
    var pastedPairingData by remember { mutableStateOf("") }
    var comparedCode by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var contacts by remember { mutableStateOf<List<TrustedContact>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }

    fun refresh() {
        scope.launch { contacts = app.trustedContactRepository.trustedContacts() }
    }
    fun scanContact() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .build()
        GmsBarcodeScanning.getClient(context, options).startScan()
            .addOnSuccessListener { barcode ->
                val raw = barcode.rawValue.orEmpty().trim()
                try {
                    require(raw.isNotBlank()) { "الرمز لا يحتوي على بيانات." }
                    scannedContact = ContactPairingQrCodec.parse(raw)
                    comparedCode = false
                    message = "قارن رمز التحقق الظاهر هنا بالرمز الموجود على هاتف الشخص الآخر."
                } catch (error: Exception) {
                    scannedContact = null
                    message = error.message ?: "تعذر قراءة رمز الاقتران."
                }
            }
            .addOnFailureListener { error ->
                message = error.localizedMessage ?: "تعذر فتح ماسح QR. تأكد من تحديث خدمات Google Play."
            }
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
                Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium) {
                    Text(
                        "مهم: شبكة الأجهزة القريبة لا تحتاج QR. شغّل الشبكة على الهاتفين وسيكتشف كل هاتف الآخر تلقائيًا. رمز QR اختياري لإضافة هوية موثوقة فقط.",
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }

                Text("1. اعرض رمز هذا الهاتف", style = MaterialTheme.typography.titleSmall)
                OutlinedTextField(
                    value = displayName,
                    onValueChange = { displayName = it.take(48) },
                    label = { Text("اسم الهاتف") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    enabled = !busy && displayName.isNotBlank(),
                    onClick = {
                        busy = true
                        scope.launch {
                            try {
                                myQr = ContactPairingQrCodec.create(displayName, GuardianCrypto().signingPublicKey())
                                message = "اعرض الرمز على هاتفك ليتمكن الهاتف الآخر من مسحه."
                            } catch (error: Exception) {
                                message = error.localizedMessage ?: "تعذر إنشاء رمز الاقتران."
                            } finally {
                                busy = false
                            }
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("إنشاء رمز هويتي") }

                myQr?.let { raw ->
                    val bitmap = remember(raw) { makeQrBitmap(raw) }
                    bitmap?.let {
                        Image(
                            bitmap = it.asImageBitmap(),
                            contentDescription = "رمز هوية MIMO Guardian",
                            modifier = Modifier.fillMaxWidth().height(240.dp)
                        )
                    }
                    Text("رمز التحقق: ${shortVerificationCode(ContactPairingQrCodec.parse(raw).fingerprint)}",
                        style = MaterialTheme.typography.titleMedium)
                    OutlinedButton(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            clipboard.setPrimaryClip(ClipData.newPlainText("MIMO Guardian pairing", raw))
                            message = "تم نسخ بيانات الاقتران. يمكنك مشاركتها إذا تعذر المسح."
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("نسخ بيانات الاقتران") }
                    OutlinedButton(
                        onClick = {
                            val send = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, raw)
                            }
                            context.startActivity(Intent.createChooser(send, "مشاركة هوية MIMO Guardian"))
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("مشاركة بيانات الاقتران") }
                }

                HorizontalDivider()
                Text("2. أضف هاتفًا آخر", style = MaterialTheme.typography.titleSmall)
                Button(
                    enabled = !busy,
                    onClick = { scanContact() },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("مسح رمز الهاتف الآخر بالكاميرا") }

                OutlinedTextField(
                    value = pastedPairingData,
                    onValueChange = { pastedPairingData = it.take(12_000) },
                    label = { Text("أو الصق بيانات الهوية هنا") },
                    placeholder = { Text("انسخ البيانات من الهاتف الآخر ثم الصقها") },
                    modifier = Modifier.fillMaxWidth(),
                    minLines = 2,
                    maxLines = 4
                )
                OutlinedButton(
                    enabled = !busy && pastedPairingData.isNotBlank(),
                    onClick = {
                        try {
                            scannedContact = ContactPairingQrCodec.parse(pastedPairingData.trim())
                            comparedCode = false
                            message = "قارن رمز التحقق مع الهاتف الآخر قبل إضافة الهوية."
                        } catch (error: Exception) {
                            scannedContact = null
                            message = error.localizedMessage ?: "بيانات الاقتران غير صحيحة."
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("تحقق من البيانات المُلصقة") }

                scannedContact?.let { payload ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("اسم الهاتف: ${payload.displayName}", style = MaterialTheme.typography.titleSmall)
                            Text("رمز التحقق: ${shortVerificationCode(payload.fingerprint)}",
                                style = MaterialTheme.typography.titleMedium)
                            Text(
                                "تأكد أن الرمز المكوّن من 5 مجموعات متطابق على الهاتفين قبل الاعتماد.",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Checkbox(checked = comparedCode, onCheckedChange = { comparedCode = it })
                                Text("قارنت الرمز على الهاتفين وهو متطابق", style = MaterialTheme.typography.bodySmall)
                            }
                            Button(
                                enabled = comparedCode && !busy,
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        try {
                                            when (val result = app.trustedContactRepository.trustFromPairing(
                                                payload,
                                                payload.fingerprint,
                                                System.currentTimeMillis()
                                            )) {
                                                is TrustContactResult.Added -> message = "تمت إضافة ${payload.displayName} كجهة موثوقة."
                                                is TrustContactResult.AlreadyTrusted -> message = "هذا الهاتف موثوق بالفعل."
                                                is TrustContactResult.Rejected -> message = result.reason
                                            }
                                            scannedContact = null
                                            comparedCode = false
                                            refresh()
                                        } catch (error: Exception) {
                                            message = error.localizedMessage ?: "تعذرت إضافة الهاتف."
                                        } finally {
                                            busy = false
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text("تأكيد وإضافة الهاتف") }
                        }
                    }
                }

                message?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                HorizontalDivider()
                Text("الهواتف الموثوقة", style = MaterialTheme.typography.titleSmall)
                if (contacts.isEmpty()) Text("لا توجد هواتف موثوقة حتى الآن.", style = MaterialTheme.typography.bodySmall)
                contacts.forEach { contact ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(contact.displayName, style = MaterialTheme.typography.titleSmall)
                            Text("رمز التحقق: ${shortVerificationCode(contact.fingerprint)}", style = MaterialTheme.typography.bodySmall)
                            TextButton(onClick = {
                                scope.launch {
                                    app.trustedContactRepository.revoke(contact.fingerprint, System.currentTimeMillis())
                                    refresh()
                                    message = "تم إلغاء الثقة بهذا الهاتف."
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

private fun shortVerificationCode(fingerprint: String): String =
    fingerprint.take(20).uppercase().chunked(4).joinToString(" ")

private fun makeQrBitmap(value: String): Bitmap? = try {
    val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, 900, 900)
    Bitmap.createBitmap(900, 900, Bitmap.Config.ARGB_8888).also { bitmap ->
        for (x in 0 until 900) for (y in 0 until 900) {
            bitmap.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        }
    }
} catch (_: Exception) {
    null
}
