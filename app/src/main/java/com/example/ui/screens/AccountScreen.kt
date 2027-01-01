package com.example.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.example.data.local.AppLanguage
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.viewmodel.AccountUiState
import java.util.Locale
import java.util.Date
import java.text.DateFormat

@Composable
fun AccountScreen(
    state: AccountUiState,
    onRequestCode: (String) -> Unit,
    onEnterReceivedCode: (String) -> Unit,
    onVerify: (String) -> Unit,
    onChangeEmail: () -> Unit,
    onRefresh: () -> Unit,
    onLogout: () -> Unit,
    onOpenServers: () -> Unit,
    onCreateInvoice: (Int, String) -> Unit,
    onRefreshInvoice: () -> Unit,
) {
    val fa = LocalAppStrings.current.language == AppLanguage.PERSIAN
    val clipboard = LocalClipboardManager.current
    var selectedPlan by remember { mutableStateOf(50) }
    var selectedAsset by remember { mutableStateOf("TRX") }
    fun tr(farsi: String, english: String) = if (fa) farsi else english
    var email by remember(state.email) { mutableStateOf(state.email) }
    var code by remember(state.awaitingCode) { mutableStateOf("") }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(Modifier.fillMaxWidth().widthIn(max = 640.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(tr("حساب کاربری", "Account"), style = MaterialTheme.typography.headlineSmall)
            if (state.loading) CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally))
            if (!state.signedIn) {
                Text(tr("ورود یا ثبت‌نام با ایمیل", "Sign in or register with email"),
                    style = MaterialTheme.typography.titleMedium)
                if (!state.awaitingCode) {
                    OutlinedTextField(value = email, onValueChange = { email = it.take(254) },
                        modifier = Modifier.fillMaxWidth().testTag("account_email"),
                        label = { Text(tr("ایمیل", "Email")) }, enabled = !state.loading, singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr))
                    Button(onClick = { onRequestCode(email) }, enabled = !state.loading && email.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().testTag("account_send_code")) {
                        Text(tr("ارسال کد تأیید", "Send verification code"))
                    }
                    TextButton(onClick = { onEnterReceivedCode(email) },
                        enabled = !state.loading && email.isNotBlank(),
                        modifier = Modifier.fillMaxWidth().testTag("account_have_code")) {
                        Text(tr("کد تأیید را دریافت کرده‌ام", "I already have a verification code"))
                    }
                } else {
                    Text(if (state.sendingCode) tr(
                        "در حال درخواست کد؛ اگر ایمیل رسید، کد را همین‌جا وارد کنید.",
                        "Requesting a code. Enter it here when your email arrives.")
                    else tr("کد شش‌رقمی دریافتی را وارد کنید.", "Enter the six-digit code you received."))
                    Text(state.email, style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr))
                    OutlinedTextField(value = code, onValueChange = { code = it.mapNotNull { ch -> ch.digitToIntOrNull()?.toString() }.joinToString("").take(6) },
                        modifier = Modifier.fillMaxWidth().testTag("account_code"), singleLine = true,
                        enabled = !state.loading || state.sendingCode, label = { Text(tr("کد تأیید", "Verification code")) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        visualTransformation = PasswordVisualTransformation(),
                        textStyle = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr))
                    Button(onClick = { val submitted = code; code = ""; onVerify(submitted) },
                        enabled = !state.loading && code.length == 6,
                        modifier = Modifier.fillMaxWidth().testTag("account_verify")) {
                        Text(tr("تأیید و ورود", "Verify and sign in"))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { onRequestCode(state.email) }, enabled = !state.loading) {
                            Text(tr("ارسال دوباره", "Resend"))
                        }
                        TextButton(onClick = onChangeEmail, enabled = !state.loading) {
                            Text(tr("تغییر ایمیل", "Change email"))
                        }
                    }
                }
            } else {
                state.summary?.let { summary ->
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(summary.email, style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Ltr))
                            Text(tr("اعتبار باقی‌مانده", "Remaining quota"), style = MaterialTheme.typography.labelLarge)
                            Text(summary.remaining?.let(::formatQuota) ?: "—", style = MaterialTheme.typography.headlineMedium,
                                color = MaterialTheme.colorScheme.primary)
                            if (summary.quota != null && summary.used != null) {
                                LinearProgressIndicator(progress = { (summary.used.toDouble() / summary.quota).toFloat().coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth())
                                Text(tr("مصرف‌شده", "Used") + ": " + formatQuota(summary.used))
                                Text(tr("اعتبار کل", "Total quota") + ": " + formatQuota(summary.quota))
                            }
                            Text(if (summary.status == "active") tr("فعال", "Active") else tr("غیرفعال", "Inactive"))
                        }
                    }
                    Text(tr("کانفیگ‌های اختصاصی دریافت‌شده", "Personal configurations") + ": " + state.configCount)
                    Button(onClick = onOpenServers, enabled = !state.loading && state.configCount > 0,
                        modifier = Modifier.fillMaxWidth().testTag("account_open_servers")) {
                        Text(tr("مشاهده سرورها", "View servers"))
                    }
                } ?: Text(tr("اعتبار حساب هنوز تأیید نشده است.", "Account quota is not verified yet."))
                OutlinedButton(onClick = onRefresh, enabled = !state.loading, modifier = Modifier.fillMaxWidth()) {
                    Text(tr("به‌روزرسانی اعتبار و کانفیگ‌ها", "Refresh quota and configurations"))
                }
                if (state.summary?.paymentsEnabled == true) {
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer,
                        modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(tr("خرید و شارژ حجم", "Buy data"), style = MaterialTheme.typography.titleMedium)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = selectedPlan == 50, onClick = { selectedPlan = 50 })
                                Text(tr("۵۰ گیگابایت — ۱ دلار", "50 GiB — USD 1"))
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = selectedPlan == 100, onClick = { selectedPlan = 100 })
                                Text(tr("۱۰۰ گیگابایت — ۲ دلار", "100 GiB — USD 2"))
                            }
                            Text(tr("شبکه پرداخت", "Payment network"), style = MaterialTheme.typography.labelLarge)
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = selectedAsset == "TRX", onClick = { selectedAsset = "TRX" })
                                Text("TRX · TRON")
                            }
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = selectedAsset == "DOGE", onClick = { selectedAsset = "DOGE" })
                                Text("DOGE · Dogecoin")
                            }
                            Button(onClick = { onCreateInvoice(selectedPlan, selectedAsset) },
                                enabled = !state.loading, modifier = Modifier.fillMaxWidth().testTag("payment_create_invoice")) {
                                Text(tr("ایجاد فاکتور", "Create invoice"))
                            }
                            state.paymentError?.let { error ->
                                Text(when (error) {
                                    "invoice_already_open" -> tr(
                                        "یک فاکتور باز دارید. برای تغییر شبکه یا بسته تا انقضای آن صبر کنید.",
                                        "An invoice is already open. Wait for it to expire before changing the network or plan.")
                                    "quote_unavailable" -> tr("نرخ ارز موقتاً در دسترس نیست. دوباره تلاش کنید.",
                                        "The coin price is temporarily unavailable. Please retry.")
                                    "try_later" -> tr("تعداد درخواست‌ها بیش از حد مجاز است. کمی صبر کنید.",
                                        "Too many requests. Please try again later.")
                                    else -> tr("درخواست پرداخت انجام نشد. دوباره تلاش کنید.", "Payment request failed. Please retry.")
                                }, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                            }
                            state.invoice?.let { invoice ->
                                Text(tr("فاکتور پرداخت", "Payment invoice"), style = MaterialTheme.typography.titleSmall)
                                Text(invoice.amount + " " + invoice.asset,
                                    style = MaterialTheme.typography.headlineSmall.copy(textDirection = TextDirection.Ltr))
                                Text(tr("ارزش دلاری", "USD value") + ": " + invoice.priceUsd)
                                Text(tr("بسته: ", "Plan: ") + invoice.planGib + if (fa) " گیگابایت" else " GiB")
                                Text(tr("شبکه: ", "Network: ") + invoice.network)
                                Text(tr("مهلت پرداخت: ", "Payment expires: ") +
                                    DateFormat.getDateTimeInstance().format(Date(invoice.expiresAt * 1000L)))
                                Text(invoice.destination, style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr))
                                OutlinedButton(onClick = {
                                    clipboard.setText(AnnotatedString(invoice.destination))
                                }, modifier = Modifier.fillMaxWidth()) {
                                    Text(tr("کپی آدرس کیف پول", "Copy wallet address"))
                                }
                                Text(when (invoice.state) {
                                    "credited" -> tr("پرداخت تأیید و سهمیه شارژ شد.", "Payment confirmed and quota credited.")
                                    "verified" -> tr("پرداخت تأیید شد؛ شارژ در انتظار است.", "Payment confirmed; quota credit pending.")
                                    "review" -> tr("پرداخت نیازمند بررسی پشتیبانی است.", "Payment needs operator review.")
                                    "expired" -> tr("فاکتور منقضی شده است.", "Invoice expired.")
                                    else -> tr("در انتظار پرداخت", "Awaiting payment")
                                }, color = MaterialTheme.colorScheme.primary)
                                OutlinedButton(onClick = onRefreshInvoice, enabled = !state.loading,
                                    modifier = Modifier.fillMaxWidth().testTag("payment_refresh_invoice")) {
                                    Text(tr("بررسی وضعیت پرداخت", "Check payment status"))
                                }
                                Text(tr("فقط مبلغ دقیق را در شبکه انتخاب‌شده ارسال کنید. انتقال اشتباه یا دیرهنگام ممکن است نیازمند بررسی دستی باشد.",
                                    "Send the exact amount on the selected network. Incorrect or late transfers may require manual review."),
                                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                } else {
                    Text(tr("پرداخت و شارژ هنوز روی سرور فعال نشده است.", "Payments are not enabled on the server yet."),
                        style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = onLogout, enabled = !state.loading, modifier = Modifier.testTag("account_logout")) {
                    Text(tr("خروج از حساب", "Sign out"))
                }
            }
            state.error?.let { error ->
                Text(when (error) {
                    "invalid_email" -> tr("ایمیل معتبر نیست.", "Invalid email.")
                    "registration_closed" -> tr("این ایمیل در نسخه آزمایشی مجاز نیست.", "This email is not allowed in the closed preview.")
                    "invalid_code" -> tr("کد نامعتبر یا منقضی شده است.", "Invalid or expired code.")
                    "try_later" -> tr("لطفاً کمی صبر کنید و دوباره تلاش کنید.", "Please wait before trying again.")
                    "mail_unavailable" -> tr("ارسال ایمیل در دسترس نیست.", "Email delivery is unavailable.")
                    "authentication_required" -> tr("لطفاً دوباره وارد شوید.", "Please sign in again.")
                    "panel_unavailable" -> tr("پنل موقتاً در دسترس نیست. دوباره امتحان کنید.", "Panel temporarily unavailable. Please retry.")
                    "logout_local_only" -> tr("خروج محلی انجام شد؛ لغو نشست سرور تأیید نشد.", "Signed out locally; server session revocation not confirmed.")
                    else -> if (!state.signedIn && state.awaitingCode) tr(
                        "پاسخ سرور دریافت نشد. اگر کد به ایمیلتان رسیده آن را وارد کنید، وگرنه دوباره تلاش کنید.",
                        "No server acknowledgment. Enter the code if it arrived, or try again.")
                    else tr("برقراری ارتباط ممکن نشد. در صورت اتصال VPN، آن را قطع و دوباره تلاش کنید.", "Unable to complete request. Disconnect VPN if necessary and retry.")
                }, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

private fun formatQuota(bytes: Long): String = String.format(Locale.ROOT, "%.2f GB", bytes.toDouble() / (1024L * 1024L * 1024L))
