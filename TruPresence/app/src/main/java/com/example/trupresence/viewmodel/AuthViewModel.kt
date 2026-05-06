package com.example.trupresence.viewmodel

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.trupresence.data.local.TokenStore
import com.example.trupresence.data.remote.BindDeviceRequest
import com.example.trupresence.data.remote.LoginRequest
import com.example.trupresence.data.remote.RetrofitClient
import com.example.trupresence.security.SecurityManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// =============================================================================
// viewmodel/AuthViewModel.kt — Authentication & Device Binding
// =============================================================================
// Manages:
//   1. Login (POST /api/auth/login)
//   2. Device key generation (Android Keystore)
//   3. Device binding (POST /api/auth/bind-device)
//
// Uses AndroidViewModel to access the Application Context for DataStore.
// =============================================================================

// ── UI State ──────────────────────────────────────────────────────────────────

data class AuthUiState(
    val isLoading: Boolean     = false,
    val step: AuthStep         = AuthStep.IDLE,
    val errorMessage: String?  = null,
    val isLoggedIn: Boolean    = false,
    val userName: String?      = null
)

enum class AuthStep {
    IDLE,
    LOGGING_IN,          // Calling /api/auth/login
    GENERATING_KEY,      // Android Keystore key generation
    BINDING_DEVICE,      // Calling /api/auth/bind-device
    DONE
}

// ── ViewModel ─────────────────────────────────────────────────────────────────

class AuthViewModel(application: Application) : AndroidViewModel(application) {

    private val ctx = application.applicationContext
    private val api = RetrofitClient.apiService

    private val _uiState = MutableStateFlow(AuthUiState())
    val uiState: StateFlow<AuthUiState> = _uiState.asStateFlow()

    // Observe persisted session — drives automatic navigation after app restart.
    val sessionFlow = TokenStore.sessionFlow(ctx)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    // ── Actions ───────────────────────────────────────────────────────────────

    /**
     * Full login + device binding flow:
     *   Step 1 → Login with email/password
     *   Step 2 → Generate (or re-use) RSA key pair in Android Keystore
     *   Step 3 → POST public key to backend
     */
    fun loginAndBind(email: String, password: String, checkInSecret: String) {
        if (email.isBlank() || password.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Email and password cannot be empty.") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, errorMessage = null, step = AuthStep.LOGGING_IN) }

            // ── Step 1: Login ─────────────────────────────────────────────
            val loginResponse = try {
                api.login(LoginRequest(email.trim(), password))
            } catch (e: Exception) {
                Log.e("AuthViewModel", "Login network error", e)
                _uiState.update {
                    it.copy(isLoading = false, step = AuthStep.IDLE,
                        errorMessage = "Network error: ${e.localizedMessage}")
                }
                return@launch
            }

            if (!loginResponse.isSuccessful || loginResponse.body()?.success != true) {
                _uiState.update {
                    it.copy(isLoading = false, step = AuthStep.IDLE,
                        errorMessage = loginResponse.body()?.message ?: "Login failed.")
                }
                return@launch
            }

            val loginBody = loginResponse.body()!!
            val token  = loginBody.token!!
            val user   = loginBody.user!!

            // Persist session to DataStore.
            TokenStore.saveSession(ctx, token, user.userId, user.name, user.role)

            // ── Step 2: Generate Hardware Key ─────────────────────────────
            _uiState.update { it.copy(step = AuthStep.GENERATING_KEY) }

            val publicKeyPem = try {
                SecurityManager.generateOrGetKeyPair()
            } catch (e: Exception) {
                Log.e("AuthViewModel", "Key generation failed", e)
                // Key generation failed (no hardware Keystore support on this device/emulator).
                // Log in without device binding — allow soft degradation.
                _uiState.update {
                    it.copy(isLoading = false, isLoggedIn = true, userName = user.name,
                        step = AuthStep.DONE,
                        errorMessage = "Device binding skipped: ${e.localizedMessage}")
                }
                return@launch
            }

            // ── Step 3: Bind Device ────────────────────────────────────────
            _uiState.update { it.copy(step = AuthStep.BINDING_DEVICE) }

            try {
                val bindResponse = api.bindDevice(
                    bearer = "Bearer $token",
                    body   = BindDeviceRequest(user.userId, publicKeyPem)
                )

                if (!bindResponse.isSuccessful) {
                    Log.w("AuthViewModel", "Device binding failed: ${bindResponse.code()}")
                    // Non-fatal — user is still logged in.
                }
            } catch (e: Exception) {
                Log.w("AuthViewModel", "Device binding network error", e)
                // Non-fatal.
            }

            _uiState.update {
                it.copy(
                    isLoading = false,
                    isLoggedIn = true,
                    userName = user.name,
                    step = AuthStep.DONE
                )
            }
            // Trigger offline sync in case there were queued payloads blocked by an expired session
            com.example.trupresence.service.OfflineSyncWorker.schedule(ctx)
        }
    }

    fun clearError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun logout() {
        viewModelScope.launch {
            TokenStore.clearSession(ctx)
            _uiState.update { AuthUiState() }
        }
    }
}
