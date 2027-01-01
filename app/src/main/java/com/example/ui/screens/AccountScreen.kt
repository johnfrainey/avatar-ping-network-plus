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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.example.data.local.AppLanguage
import com.example.ui.i18n.LocalAppStrings
import com.example.ui.viewmodel.AccountUiState
import java.util.Locale

@Composable
fun AccountScreen(
    state: AccountUiState,
    onRequestCode: (String) -> Unit,
    onVerify: (String) -> Unit,
    onChangeEmail: () -> Unit,
    onRefresh: () -> Unit,
    onLogout: () -> Unit,
    onOpenServers: () -> Unit,
) {
    val fa = LocalAppStrings.current.language == AppLanguage.PERSIAN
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
                } else {
                    Text(tr("کد شش‌رقمی ارسال‌شده را وارد کنید", "Enter the six-digit code sent to your email"))
                    Text(state.email, style = MaterialTheme.typography.bodyMedium.copy(textDirection = TextDirection.Ltr))
                    OutlinedTextField(value = code, onValueChange = { code = it.mapNotNull { ch -> ch.digitToIntOrNull()?.toString() }.joinToString("").take(6) },
                        modifier = Modifier.fillMaxWidth().testTag("account_code"), singleLine = true,
                        enabled = !state.loading, label = { Text(tr("کد تأیید", "Verification code")) },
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
                Text(tr("خرید و شارژ حجم هنوز فعال نیست.", "Payments and top-ups are not available yet."),
                    style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onLogout, enabled = !state.loading, modifier = Modifier.testTag("account_logout")) {
                    Text(tr("خروج از حساب", "Sign out"))
                }
            }
            state.error?.let { error ->
                Text(when (error) {
                    "invalid_email" -> tr("ایمیل معتبر نیست.", "Invalid email.")
                    "invalid_code" -> tr("کد نامعتبر یا منقضی شده است.", "Invalid or expired code.")
                    "try_later" -> tr("لطفاً کمی صبر کنید و دوباره تلاش کنید.", "Please wait before trying again.")
                    "mail_unavailable" -> tr("ارسال ایمیل در دسترس نیست.", "Email delivery is unavailable.")
                    "authentication_required" -> tr("لطفاً دوباره وارد شوید.", "Please sign in again.")
                    "panel_unavailable" -> tr("پنل موقتاً در دسترس نیست. دوباره امتحان کنید.", "Panel temporarily unavailable. Please retry.")
                    "logout_local_only" -> tr("خروج محلی انجام شد؛ لغو نشست سرور تأیید نشد.", "Signed out locally; server session revocation not confirmed.")
                    else -> tr("برقراری ارتباط ممکن نشد. در صورت اتصال VPN، آن را قطع و دوباره تلاش کنید.", "Unable to complete request. Disconnect VPN if necessary and retry.")
                }, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

private fun formatQuota(bytes: Long): String = String.format(Locale.ROOT, "%.2f GB", bytes.toDouble() / (1024L * 1024L * 1024L))
