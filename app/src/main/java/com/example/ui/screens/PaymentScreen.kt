package com.example.ui.screens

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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.example.data.local.AppLanguage
import com.example.data.remote.PaymentApiException
import com.example.data.remote.PaymentClient
import com.example.data.remote.PaymentInvoice
import com.example.ui.i18n.LocalAppStrings
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
fun PaymentScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val client = remember(context) { PaymentClient(context) }
    val persian = LocalAppStrings.current.language == AppLanguage.PERSIAN

    var email by remember { mutableStateOf("") }
    var code by remember { mutableStateOf("") }
    var codeSent by remember { mutableStateOf(false) }
    var signedIn by remember { mutableStateOf(client.hasSession()) }
    var account by remember { mutableStateOf<JSONObject?>(null) }
    var invoice by remember { mutableStateOf<PaymentInvoice?>(null) }
    var plan by remember { mutableStateOf(50) }
    var asset by remember { mutableStateOf("TRX") }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }

    fun errorText(error: Throwable): String {
        val codeValue = (error as? PaymentApiException)?.code
        return when (codeValue) {
            "registration_closed" -> if (persian) "این ایمیل برای دوره آزمایشی مجاز نیست." else "This email is not allowlisted for the preview."
            "mail_unavailable" -> if (persian) "ارسال ایمیل ناموفق بود؛ تنظیمات ایمیل سرور را بررسی کنید." else "Email delivery failed; check server mail settings."
            "invalid_code" -> if (persian) "کد تأیید نامعتبر یا منقضی شده است." else "The verification code is invalid or expired."
            "try_later" -> if (persian) "درخواست‌های زیادی ارسال شده؛ کمی بعد دوباره تلاش کنید." else "Too many requests; try again later."
            "panel_unavailable" -> if (persian) "پنل 3x-ui موقتاً در دسترس نیست." else "The 3x-ui panel is temporarily unavailable."
            "authentication_required" -> if (persian) "نشست ورود منقضی شده است؛ دوباره وارد شوید." else "Your session expired; sign in again."
            else -> if (persian) "ارتباط با سرویس پرداخت ناموفق بود (" + (codeValue ?: "network_error") + ")."
                else "Payment service request failed (" + (codeValue ?: "network_error") + ")."
        }
    }

    fun runRequest(block: suspend () -> Unit) {
        if (busy) return
        scope.launch {
            busy = true
            message = ""
            try {
                block()
            } catch (error: Exception) {
                message = errorText(error)
            } finally {
                busy = false
            }
        }
    }

    fun refreshAccount() = runRequest {
        account = client.account()
        signedIn = true
    }

    LaunchedEffect(client) {
        if (signedIn) {
            runCatching { account = client.account() }
                .onFailure { message = errorText(it) }
        }
    }

    Column(
        modifier = modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(if (persian) "حساب و پرداخت" else "Account & Payments", style = MaterialTheme.typography.headlineSmall)
        Text(
            if (persian) "ورود با کد یک‌بارمصرف ایمیل؛ هیچ رمز کیف پولی در برنامه ذخیره نمی‌شود."
            else "Sign in with an email one-time code. Wallet secrets are never stored in the app.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (!signedIn) {
            OutlinedTextField(
                value = email,
                onValueChange = { email = it },
                label = { Text(if (persian) "ایمیل مجاز آزمایشی" else "Allowlisted test email") },
                singleLine = true,
                enabled = !busy,
                modifier = Modifier.fillMaxWidth(),
            )
            if (codeSent) {
                OutlinedTextField(
                    value = code,
                    onValueChange = { code = it.filter(Char::isDigit).take(6) },
                    label = { Text(if (persian) "کد ۶ رقمی ایمیل" else "6-digit email code") },
                    singleLine = true,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Button(
                onClick = {
                    if (codeSent) {
                        runRequest {
                            client.verify(email, code)
                            signedIn = true
                            account = client.account()
                            codeSent = false
                            code = ""
                        }
                    } else {
                        runRequest {
                            client.requestCode(email)
                            codeSent = true
                            message = if (persian) "کد ورود ارسال شد؛ صندوق ورودی ایمیل را بررسی کنید." else "Code sent. Check your email inbox."
                        }
                    }
                },
                enabled = !busy && email.contains("@") && (!codeSent || code.length == 6),
            ) {
                Text(if (codeSent) { if (persian) "تأیید و ورود" else "Verify & sign in" }
                    else { if (persian) "ارسال کد ورود" else "Send sign-in code" })
            }
        } else {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (persian) "وضعیت حساب" else "Account status", style = MaterialTheme.typography.titleMedium)
                    Text(account?.optString("email").orEmpty())
                    Text(
                        if (account == null) (if (persian) "در حال دریافت وضعیت…" else "Loading account status…")
                        else if (account?.optString("status") == "active") {
                            if (persian) "فعال" else "Active"
                        } else account?.optString("status").orEmpty(),
                    )
                    if (account != null && account?.has("quota_bytes") == true) {
                        val quota = account?.optLong("quota_bytes") ?: 0L
                        val used = account?.optLong("used_bytes") ?: 0L
                        Text(if (persian) "سهمیه: " + (quota / (1024L * 1024 * 1024)) + " گیگابایت"
                            else "Quota: " + (quota / (1024L * 1024 * 1024)) + " GiB")
                        Text(if (persian) "مصرف‌شده: " + (used / (1024L * 1024 * 1024)) + " گیگابایت"
                            else "Used: " + (used / (1024L * 1024 * 1024)) + " GiB")
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = ::refreshAccount, enabled = !busy) {
                            Text(if (persian) "بروزرسانی" else "Refresh")
                        }
                        OutlinedButton(onClick = {
                            runRequest {
                                client.logout()
                                signedIn = false
                                account = null
                                invoice = null
                                codeSent = false
                                message = if (persian) "خارج شدید." else "Signed out."
                            }
                        }, enabled = !busy) {
                            Text(if (persian) "خروج" else "Sign out")
                        }
                    }
                }
            }

            if (account?.optBoolean("payments_enabled", false) != true) {
                Text(
                    if (persian) "درگاه پرداخت هنوز روی سرور فعال نشده است. پس از استقرار و آزمایش سرور، این بخش در دسترس قرار می‌گیرد."
                    else "Payments are not enabled on the server yet. This section becomes available after server deployment and testing.",
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (persian) "انتخاب بسته" else "Choose a plan", style = MaterialTheme.typography.titleMedium)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = plan == 50, onClick = { plan = 50 })
                            Text(if (persian) "۵۰ گیگابایت – ۱ دلار" else "50 GiB – $1")
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = plan == 100, onClick = { plan = 100 })
                            Text(if (persian) "۱۰۰ گیگابایت – ۲ دلار" else "100 GiB – $2")
                        }
                        Text(if (persian) "شبکه پرداخت" else "Payment network", style = MaterialTheme.typography.titleSmall)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = asset == "TRX", onClick = { asset = "TRX" })
                            Text("TRX · TRON")
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = asset == "DOGE", onClick = { asset = "DOGE" })
                            Text("DOGE · Dogecoin")
                        }
                        Button(onClick = {
                            runRequest { invoice = client.createInvoice(plan, asset) }
                        }, enabled = !busy) {
                            Text(if (persian) "ایجاد فاکتور پرداخت" else "Create payment invoice")
                        }
                    }
                }
            }

            invoice?.let { current ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(if (persian) "فاکتور پرداخت" else "Payment invoice", style = MaterialTheme.typography.titleMedium)
                        Text(current.amount + " " + current.asset, style = MaterialTheme.typography.headlineSmall)
                        Text(if (persian) "مبلغ دلاری: $" + current.priceUsd else "USD value: $" + current.priceUsd)
                        Text(if (persian) "بسته: " + current.planGib + " گیگابایت" else "Plan: " + current.planGib + " GiB")
                        Text(if (persian) "شبکه: " + current.network else "Network: " + current.network)
                        Text(current.destination, style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(onClick = {
                            clipboard.setText(AnnotatedString(current.destination))
                            message = if (persian) "آدرس کپی شد." else "Address copied."
                        }) { Text(if (persian) "کپی آدرس کیف پول" else "Copy wallet address") }
                        Text(
                            when (current.state) {
                                "credited" -> if (persian) "پرداخت تأیید و سهمیه شارژ شد." else "Payment verified and quota credited."
                                "verified" -> if (persian) "پرداخت تأیید شد؛ شارژ در انتظار است." else "Payment verified; quota credit is pending."
                                "review" -> if (persian) "پرداخت نیازمند بررسی پشتیبانی است." else "Payment requires operator review."
                                "expired" -> if (persian) "فاکتور منقضی شده است." else "Invoice expired."
                                else -> if (persian) "در انتظار پرداخت" else "Awaiting payment"
                            },
                            color = MaterialTheme.colorScheme.primary,
                        )
                        OutlinedButton(onClick = {
                            runRequest { invoice = client.invoiceStatus(current.id) }
                        }, enabled = !busy) {
                            Text(if (persian) "بررسی وضعیت پرداخت" else "Check payment status")
                        }
                        Text(
                            if (persian) "فقط مبلغ دقیق و شبکه نمایش‌داده‌شده را ارسال کنید. انتقال اشتباه یا دیرهنگام ممکن است نیازمند بررسی دستی باشد."
                            else "Send the exact amount on the displayed network only. Incorrect or late transfers may require manual review.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }

        if (busy) CircularProgressIndicator()
        if (message.isNotBlank()) Text(message, color = MaterialTheme.colorScheme.primary)
    }
}
