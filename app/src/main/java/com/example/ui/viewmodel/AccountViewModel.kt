package com.example.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.local.AccountSessionStore
import com.example.data.remote.AccountApi
import com.example.data.remote.AccountApiException
import com.example.data.remote.AccountSummary
import com.example.data.remote.PaymentInvoice
import com.example.data.repository.VpnDataRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class AccountUiState(
    val loading: Boolean = true,
    val signedIn: Boolean = false,
    val email: String = "",
    val awaitingCode: Boolean = false,
    val sendingCode: Boolean = false,
    val summary: AccountSummary? = null,
    val configCount: Int = 0,
    val invoice: PaymentInvoice? = null,
    val error: String? = null,
    val paymentError: String? = null,
)

// A user may have received an OTP even when the HTTP acknowledgment was lost.
internal fun AccountUiState.codeEntry(raw: String): AccountUiState {
    if (loading || signedIn) return this
    val email = raw.trim().lowercase()
    if (email.length !in 3..254 || !email.contains('@')) {
        return copy(error = "invalid_email")
    }
    return copy(email = email, awaitingCode = true, error = null)
}

class AccountViewModel(
    private val api: AccountApi,
    private val sessions: AccountSessionStore,
    private val repository: VpnDataRepository,
    private val stopVpn: () -> Unit,
) : ViewModel() {
    private val _state = MutableStateFlow(AccountUiState())
    val state = _state.asStateFlow()
    private var token: String? = null

    init {
        viewModelScope.launch {
            try {
                repository.prepareManagedMode()
                token = withContext(Dispatchers.IO) { sessions.read() }
                if (token == null) {
                    repository.clearManagedConfigs()
                    _state.value = AccountUiState(loading = false)
                } else {
                    _state.value = AccountUiState(loading = true, signedIn = true)
                    refreshInternal()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            } finally {
                _state.value = _state.value.copy(loading = false)
            }
        }
    }

    fun enterReceivedCode(raw: String) {
        // This only opens the input form. The server still validates the OTP and allowlist.
        _state.value = _state.value.codeEntry(raw)
    }

    fun requestCode(raw: String) {
        if (_state.value.loading || _state.value.signedIn) return
        val next = _state.value.codeEntry(raw)
        _state.value = next
        if (next.error != null || !next.awaitingCode) return
        // Switch immediately, not only after SMTP + HTTP acknowledgment succeeds.
        _state.value = next.copy(sendingCode = true)
        launchAction {
            try {
                api.requestCode(next.email)
            } catch (e: AccountApiException) {
                if (e.errorCode == "registration_closed" || e.errorCode == "invalid_email") {
                    _state.value = _state.value.copy(awaitingCode = false)
                }
                throw e
            } finally {
                _state.value = _state.value.copy(sendingCode = false)
            }
        }
    }

    fun changeEmail() {
        if (!_state.value.loading && !_state.value.signedIn) {
            _state.value = _state.value.copy(awaitingCode = false, error = null)
        }
    }

    fun verify(code: String) {
        if (_state.value.loading || _state.value.signedIn) return
        if (!_state.value.awaitingCode || !code.matches(Regex("[0-9]{6}"))) {
            _state.value = _state.value.copy(error = "invalid_code")
            return
        }
        launchAction {
            val received = api.verify(_state.value.email, code)
            repository.clearManagedConfigs()
            withContext(Dispatchers.IO) { sessions.save(received) }
            token = received
            _state.value = _state.value.copy(signedIn = true, awaitingCode = false)
            refreshInternal()
        }
    }

    fun refresh() {
        if (token != null) launchAction { refreshInternal() }
    }

    fun createInvoice(planGib: Int, asset: String) {
        if (planGib !in setOf(50, 100) || asset !in setOf("TRX", "DOGE")) return
        if (_state.value.summary?.paymentsEnabled != true) {
            _state.value = _state.value.copy(paymentError = "payments_disabled")
            return
        }
        launchAction(paymentOnly = true) {
            val current = token ?: throw AccountApiException(401, "authentication_required")
            val created = api.createInvoice(current, planGib, asset)
            _state.value = _state.value.copy(invoice = created, paymentError = null)
        }
    }

    fun refreshInvoice() {
        val current = token ?: return
        val id = _state.value.invoice?.id ?: return
        launchAction(paymentOnly = true) {
            val updated = api.invoiceStatus(current, id)
            _state.value = _state.value.copy(invoice = updated)
            if (updated.state == "credited") {
                try { refreshInternal() } catch (e: CancellationException) { throw e }
                catch (e: Exception) { fail(e) }
            }
        }
    }

    private suspend fun refreshInternal() {
        val current = token ?: return
        // Do not show cached quota/configs as fresh when the API is unreachable.
        _state.value = _state.value.copy(summary = null, configCount = 0)
        var snapshot = api.snapshot(current)
        if (snapshot.summary.status == "not_provisioned") {
            api.provision(current)
            snapshot = api.snapshot(current)
        }
        val summary = snapshot.summary
        val count = repository.replaceManagedConfigs(snapshot.configs)
        if (summary.quota != null) {
            val quotaGb = summary.quota.toDouble() / (1024.0 * 1024.0 * 1024.0)
            val label = "Avatar Ping • %.2f GB".format(java.util.Locale.ROOT, quotaGb)
            repository.updateManagedSourceLabel(label)
        }
        _state.value = _state.value.copy(signedIn = true, email = summary.email,
            summary = summary, configCount = count)
    }

    fun logout() {
        if (!_state.value.signedIn) return
        launchAction {
            val current = token
            // Block new connections and stop the current tunnel before contacting the server.
            invalidateLocal()
            _state.value = AccountUiState(loading = true)
            var remoteRevoked = true
            try {
                if (current != null) api.logout(current)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                remoteRevoked = false
            }
            _state.value = AccountUiState(loading = false,
                error = if (remoteRevoked) null else "logout_local_only")
        }
    }

    private suspend fun invalidateLocal() {
        token = null
        stopVpn()
        try {
            repository.clearManagedConfigs()
        } finally {
            withContext(Dispatchers.IO) { sessions.clear() }
        }
    }

    private suspend fun fail(e: Exception) {
        val apiError = e as? AccountApiException
        if (apiError?.status == 401) {
            invalidateLocal()
            _state.value = AccountUiState(loading = false, error = "authentication_required")
            return
        }
        if (token != null) repository.disableManagedConfigs()
        _state.value = _state.value.copy(summary = null, configCount = 0,
            error = apiError?.errorCode ?: "network_error")
    }

    private fun launchAction(paymentOnly: Boolean = false, action: suspend () -> Unit) {
        if (_state.value.loading) return
        _state.value = _state.value.copy(loading = true, error = null, paymentError = null)
        viewModelScope.launch {
            try { action() } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val apiError = e as? AccountApiException
                if (paymentOnly && apiError?.status != 401 && apiError?.status != 403) {
                    // A payment conflict or provider outage is not an account failure.
                    _state.value = _state.value.copy(
                        invoice = apiError?.activeInvoice ?: _state.value.invoice,
                        paymentError = apiError?.errorCode ?: "network_error",
                    )
                } else {
                    fail(e)
                }
            }
            finally { _state.value = _state.value.copy(loading = false) }
        }
    }

    class Factory(
        private val api: AccountApi,
        private val sessions: AccountSessionStore,
        private val repository: VpnDataRepository,
        private val stopVpn: () -> Unit,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T =
            AccountViewModel(api, sessions, repository, stopVpn) as T
    }
}
