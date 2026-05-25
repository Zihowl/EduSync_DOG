package dev.zihowl.dog.ui.login

import android.content.Intent
import android.os.Bundle
import android.os.CountDownTimer
import android.util.Patterns
import android.view.View
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import dev.zihowl.dog.DogApplication
import dev.zihowl.dog.R
import dev.zihowl.dog.data.backup.BackupCrypto
import dev.zihowl.dog.data.backup.BackupManager
import dev.zihowl.dog.data.remote.AuthClient
import dev.zihowl.dog.data.session.RoleMapper
import dev.zihowl.dog.data.session.SessionManager
import dev.zihowl.dog.databinding.ActivityLoginBinding
import dev.zihowl.dog.ui.common.applySystemBarsPadding
import dev.zihowl.dog.ui.main.MainActivity
import dev.zihowl.dog.ui.passwordreset.ForgotPasswordActivity
import dev.zihowl.dog.ui.register.RegisterActivity
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.Locale

class LoginActivity : AppCompatActivity() {

    private lateinit var binding: ActivityLoginBinding
    private lateinit var session: SessionManager
    private val authClient = AuthClient()
    private var lockoutTimer: CountDownTimer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarsPadding()
        session = SessionManager(this)

        val host = dev.zihowl.dog.utils.ServerUrlFormatter.displayHost(session.serverBaseUrl)
        binding.serverInfoText.text = if (host.isEmpty()) {
            getString(R.string.server_not_configured)
        } else {
            getString(R.string.nav_connected_to, host)
        }
        binding.changeServerButton.setOnClickListener {
            val intent = Intent(this, dev.zihowl.dog.ui.serverconnection.ServerConnectionActivity::class.java)
                .putExtra(dev.zihowl.dog.ui.serverconnection.ServerConnectionActivity.EXTRA_FORCE_CONFIG, true)
            intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
            startActivity(intent)
            finish()
        }

        binding.loginButton.setOnClickListener { attemptLogin() }
        binding.goToRegister.setOnClickListener {
            startActivity(Intent(this, RegisterActivity::class.java))
        }
        binding.forgotPassword.setOnClickListener {
            startActivity(Intent(this, ForgotPasswordActivity::class.java))
        }

        val now = System.currentTimeMillis()
        if (session.lockoutUntilEpochMs > now) {
            startLockoutCountdown(session.lockoutUntilEpochMs - now)
        }
    }

    override fun onDestroy() {
        lockoutTimer?.cancel()
        super.onDestroy()
    }

    private fun attemptLogin() {
        val email = binding.emailInput.text.toString().trim()
        val password = binding.passwordInput.text.toString()

        binding.errorText.visibility = View.GONE
        binding.emailInputLayout.error = null
        binding.passwordInputLayout.error = null

        var hasFieldError = false
        if (email.isEmpty()) {
            binding.emailInputLayout.error = getString(R.string.error_email_empty)
            hasFieldError = true
        } else if (!Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            binding.emailInputLayout.error = getString(R.string.error_email_invalid)
            hasFieldError = true
        }
        if (password.isEmpty()) {
            binding.passwordInputLayout.error = getString(R.string.error_password_empty)
            hasFieldError = true
        }
        if (hasFieldError) return

        val now = System.currentTimeMillis()
        if (session.lockoutUntilEpochMs > now) {
            startLockoutCountdown(session.lockoutUntilEpochMs - now)
            return
        }

        val baseUrl = session.serverBaseUrl
        if (baseUrl.isNullOrBlank()) {
            showError(getString(R.string.error_server_unreachable))
            return
        }

        setLoading(true)
        lifecycleScope.launch {
            val result = authClient.login(baseUrl, email, password)
            handleLoginResult(result, email, password)
        }
    }

    private suspend fun handleLoginResult(
        result: AuthClient.LoginResult,
        email: String,
        password: String
    ) {
        when (result) {
            is AuthClient.LoginResult.Success -> {
                val mappedRole = RoleMapper.fromServer(result.serverRole)
                if (mappedRole == SessionManager.ROLE_UNSUPPORTED) {
                    setLoading(false)
                    showError(getString(R.string.error_role_unsupported))
                    return
                }
                session.accessToken = result.accessToken
                session.tokenExpiresAt = System.currentTimeMillis() + result.expiresIn * 1000
                session.role = mappedRole
                // El alumno no tiene nombre: se identifica con su @username.
                session.username = result.fullName?.takeIf { it.isNotBlank() }
                    ?: result.username?.takeIf { it.isNotBlank() }
                    ?: email
                session.accountUsername = result.username?.takeIf { it.isNotBlank() }
                session.accountKey = email.trim().lowercase()
                session.isLoggedIn = true
                session.isGuestMode = false
                session.lockoutUntilEpochMs = 0L
                // Clave de respaldo zero-knowledge derivada de la contraseña.
                val key = BackupCrypto.deriveKey(password, email)
                session.backupKeyBase64 = BackupCrypto.encodeKey(key)
                completePostLogin()
                return
            }
            is AuthClient.LoginResult.InvalidCredentials -> {
                setLoading(false)
                showError(getString(R.string.error_invalid_credentials))
            }
            is AuthClient.LoginResult.Locked -> {
                setLoading(false)
                session.lockoutUntilEpochMs = result.unlockAtEpochMs
                val remaining = result.unlockAtEpochMs - System.currentTimeMillis()
                if (remaining > 0) startLockoutCountdown(remaining)
            }
            is AuthClient.LoginResult.InactiveAccount -> {
                setLoading(false)
                showError(getString(R.string.error_account_inactive))
            }
            is AuthClient.LoginResult.RoleNotAllowed -> {
                setLoading(false)
                showError(getString(R.string.error_admin_no_mobile))
            }
            is AuthClient.LoginResult.Error -> {
                setLoading(false)
                showError(getString(R.string.error_server_unreachable))
            }
        }
    }

    /**
     * Tras un login exitoso: ofrece migrar los datos del modo invitado y
     * recupera el respaldo del servidor antes de abrir la app.
     */
    private suspend fun completePostLogin() {
        val repository = (application as DogApplication).repository()
        val accountKey = session.currentOwner()

        // Migración invitado -> cuenta (con confirmación del usuario).
        val guestCount = repository.countRecordsForOwner(SessionManager.GUEST_KEY)
        if (guestCount > 0) {
            if (askMigrateGuestData(guestCount)) {
                repository.reassignOwner(SessionManager.GUEST_KEY, accountKey)
            } else {
                repository.deleteByOwner(SessionManager.GUEST_KEY)
            }
        }

        // Fusiona el respaldo del servidor con los datos locales (Última
        // Escritura Gana) y restaura adjuntos y perfil académico.
        BackupManager(this, repository, session).syncBackup(accountKey)

        repository.setActiveOwner(accountKey)
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private suspend fun askMigrateGuestData(count: Int): Boolean =
        suspendCancellableCoroutine { cont ->
            AlertDialog.Builder(this)
                .setTitle(R.string.guest_migration_title)
                .setMessage(getString(R.string.guest_migration_message, count))
                .setCancelable(false)
                .setPositiveButton(R.string.guest_migration_keep) { _, _ ->
                    if (cont.isActive) cont.resumeWith(Result.success(true))
                }
                .setNegativeButton(R.string.guest_migration_discard) { _, _ ->
                    if (cont.isActive) cont.resumeWith(Result.success(false))
                }
                .show()
        }

    private fun setLoading(loading: Boolean) {
        binding.loginProgress.visibility = if (loading) View.VISIBLE else View.GONE
        binding.loginButton.isEnabled = !loading
    }

    private fun showError(message: String) {
        binding.errorText.text = message
        binding.errorText.visibility = View.VISIBLE
    }

    private fun startLockoutCountdown(durationMs: Long) {
        lockoutTimer?.cancel()
        binding.loginButton.isEnabled = false
        binding.lockoutTimerText.visibility = View.VISIBLE
        lockoutTimer = object : CountDownTimer(durationMs, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                binding.lockoutTimerText.text = getString(
                    R.string.lockout_message,
                    formatMmSs(millisUntilFinished)
                )
            }

            override fun onFinish() {
                session.lockoutUntilEpochMs = 0L
                binding.lockoutTimerText.visibility = View.GONE
                binding.loginButton.isEnabled = true
            }
        }.start()
    }

    private fun formatMmSs(millis: Long): String {
        val totalSeconds = (millis / 1000).coerceAtLeast(0)
        val minutes = totalSeconds / 60
        val seconds = totalSeconds % 60
        return String.format(Locale.getDefault(), "%02d:%02d", minutes, seconds)
    }
}
