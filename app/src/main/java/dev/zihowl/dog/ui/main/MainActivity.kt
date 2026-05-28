package dev.zihowl.dog.ui.main

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.Spannable
import android.text.SpannableString
import android.text.style.StyleSpan
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.ActionBarDrawerToggle
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.Toolbar
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.fragment.app.FragmentManager
import dev.zihowl.dog.ui.common.applySystemBarsPadding
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.viewpager2.widget.ViewPager2
import com.google.android.material.badge.BadgeDrawable
import com.google.android.material.badge.BadgeUtils
import com.google.android.material.navigation.NavigationView
import com.google.android.material.tabs.TabLayout
import com.google.android.material.tabs.TabLayoutMediator
import dev.zihowl.dog.R
import dev.zihowl.dog.data.remote.AuthClient
import dev.zihowl.dog.data.remote.RealtimeClient
import dev.zihowl.dog.data.session.RoleMapper
import dev.zihowl.dog.data.session.SessionManager
import dev.zihowl.dog.data.sync.SyncStatusManager
import kotlinx.coroutines.launch
import dev.zihowl.dog.ui.ViewModelFactory
import dev.zihowl.dog.ui.notes.AddNoteDialogFragment
import dev.zihowl.dog.ui.notes.NotesViewModel
import dev.zihowl.dog.ui.subjects.AddSubjectDialogFragment
import dev.zihowl.dog.ui.subjects.SubjectsViewModel
import dev.zihowl.dog.ui.subjects.detail.SubjectDetailFragment
import dev.zihowl.dog.ui.schedule.ScheduleViewModel
import dev.zihowl.dog.ui.schedule.setup.ScheduleSetupFragment
import dev.zihowl.dog.ui.performance.PerformanceFragment
import dev.zihowl.dog.ui.tasks.AddTaskDialogFragment
import dev.zihowl.dog.ui.tasks.TasksViewModel

class MainActivity : AppCompatActivity(),
    NavigationView.OnNavigationItemSelectedListener,
    FragmentManager.OnBackStackChangedListener {

    private lateinit var drawerLayout: DrawerLayout
    private lateinit var viewPager: ViewPager2
    private lateinit var toolbar: Toolbar
    private lateinit var toggle: ActionBarDrawerToggle
    private var hamburgerBadge: BadgeDrawable? = null
    private lateinit var tabLayout: TabLayout
    private lateinit var contentMainView: View
    private lateinit var fragmentContainer: View

    private lateinit var repository: dev.zihowl.dog.data.repository.DogRepository
    private lateinit var subjectsViewModel: SubjectsViewModel
    private lateinit var tasksViewModel: TasksViewModel
    private lateinit var notesViewModel: NotesViewModel
    private lateinit var scheduleViewModel: ScheduleViewModel
    private lateinit var sessionManager: SessionManager
    private lateinit var syncStatusManager: SyncStatusManager
    private lateinit var pagerAdapter: ViewPagerAdapter

    private val authClient = AuthClient()
    private var realtimeClient: RealtimeClient? = null
    @Volatile
    private var isRefreshingRole = false
    /** Evita mostrar el diálogo de sesión inválida más de una vez. */
    private var sessionInvalidHandled = false

    /** Clase del fragmento actualmente mostrado en `fragment_container`, o null si está oculto. */
    private var currentContainerFragmentClass: Class<out androidx.fragment.app.Fragment>? = null

    /**
     * Callback central de back para Android 13+ (predictive back). Reemplaza el
     * override deprecated de `onBackPressed()` y queda habilitado solo cuando hay
     * algo que cerrar (drawer abierto, contenedor de pantalla completa visible o
     * back-stack con detalles). Los fragmentos pueden registrar sus propios
     * callbacks (modo selección) y tomarán prioridad por su orden de registro.
     */
    private var lastBackPressMillis: Long = 0L
    private val EXIT_CONFIRM_WINDOW_MS = 2000L

    private val exitConfirmCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            val now = System.currentTimeMillis()
            if (now - lastBackPressMillis < EXIT_CONFIRM_WINDOW_MS) {
                finish()
                return
            }
            lastBackPressMillis = now
            showExitConfirmSnackbar()
        }
    }

    private fun showExitConfirmSnackbar() {
        val snackbar = com.google.android.material.snackbar.Snackbar.make(
            contentMainView,
            R.string.exit_confirm_snackbar,
            com.google.android.material.snackbar.Snackbar.LENGTH_SHORT
        )
        if (::tabLayout.isInitialized) {
            snackbar.anchorView = tabLayout
        }
        val view = snackbar.view
        view.background = androidx.core.content.ContextCompat.getDrawable(
            this, R.drawable.bg_exit_snackbar
        )
        val horizontalMargin = resources.getDimensionPixelSize(R.dimen.space_md)
        val verticalMargin = resources.getDimensionPixelSize(R.dimen.space_sm)
        (view.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.let { lp ->
            lp.leftMargin = horizontalMargin
            lp.rightMargin = horizontalMargin
            lp.bottomMargin = verticalMargin
            view.layoutParams = lp
        }
        view.elevation = resources.displayMetrics.density * 6f
        val foreground = androidx.core.content.ContextCompat.getColor(this, R.color.exit_snackbar_foreground)
        val textView = view.findViewById<TextView>(
            com.google.android.material.R.id.snackbar_text
        )
        textView.setTextColor(foreground)
        textView.gravity = android.view.Gravity.CENTER_VERTICAL
        textView.setCompoundDrawablesRelativeWithIntrinsicBounds(
            R.drawable.ic_arrow_back, 0, 0, 0
        )
        textView.compoundDrawablePadding = resources.getDimensionPixelSize(R.dimen.space_sm)
        androidx.core.widget.TextViewCompat.setCompoundDrawableTintList(
            textView, android.content.res.ColorStateList.valueOf(foreground)
        )
        snackbar.show()
    }

    private val mainBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            when {
                drawerLayout.isDrawerOpen(GravityCompat.START) -> {
                    drawerLayout.closeDrawer(GravityCompat.START)
                }
                fragmentContainer.visibility == View.VISIBLE -> {
                    if (supportFragmentManager.backStackEntryCount > 0) {
                        supportFragmentManager.popBackStack()
                    } else {
                        returnToHome()
                    }
                }
                supportFragmentManager.backStackEntryCount > 0 -> {
                    supportFragmentManager.popBackStack()
                }
            }
        }
    }

    private fun updateMainBackCallback() {
        mainBackCallback.isEnabled = if (!::drawerLayout.isInitialized) {
            false
        } else {
            drawerLayout.isDrawerOpen(GravityCompat.START) ||
                fragmentContainer.visibility == View.VISIBLE ||
                supportFragmentManager.backStackEntryCount > 0
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        toolbar = findViewById(R.id.toolbar)
        setSupportActionBar(toolbar)
        drawerLayout = findViewById(R.id.drawer_layout)
        viewPager = findViewById(R.id.viewPager)
        tabLayout = findViewById(R.id.tabLayout)
        contentMainView = findViewById(R.id.contentMainLayout)
        fragmentContainer = findViewById(R.id.fragment_container)

        applySystemBarInsets()

        onBackPressedDispatcher.addCallback(this, exitConfirmCallback)
        onBackPressedDispatcher.addCallback(this, mainBackCallback)
        drawerLayout.addDrawerListener(object : DrawerLayout.SimpleDrawerListener() {
            override fun onDrawerOpened(drawerView: View) { updateMainBackCallback() }
            override fun onDrawerClosed(drawerView: View) { updateMainBackCallback() }
        })

        sessionManager = SessionManager(this)

        val initialTabRequest = intent?.getIntExtra(EXTRA_OPEN_TAB, -1) ?: -1
        intent?.removeExtra(EXTRA_OPEN_TAB)

        lifecycleScope.launch {
            val repo = (application as dev.zihowl.dog.DogApplication).repository()
            repository = repo
            repository.setActiveOwner(sessionManager.currentOwner())
            
            val factory = ViewModelFactory(repo)
            subjectsViewModel = ViewModelProvider(this@MainActivity, factory)[SubjectsViewModel::class.java]
            tasksViewModel = ViewModelProvider(this@MainActivity, factory)[TasksViewModel::class.java]
            notesViewModel = ViewModelProvider(this@MainActivity, factory)[NotesViewModel::class.java]
            scheduleViewModel = ViewModelProvider(this@MainActivity, factory)[ScheduleViewModel::class.java]

            subjectsViewModel.isSelectionMode.observe(this@MainActivity) { updateUiLockState() }
            tasksViewModel.isSelectionMode.observe(this@MainActivity) { updateUiLockState() }
            notesViewModel.isSelectionMode.observe(this@MainActivity) { updateUiLockState() }

            wireDrawerBadges()

            findViewById<android.widget.ProgressBar>(R.id.loadingProgressBar)?.visibility = View.GONE
            viewPager.visibility = View.VISIBLE

            // syncStatusManager es singleton de proceso; setupAuthButtons lo
            // referencia para pintar el estado en el header del drawer, así que
            // hay que asignarlo antes de la fase visible (el resto del wiring
            // del observer vive en setupSyncStatus, que se difiere).
            syncStatusManager = (application as dev.zihowl.dog.DogApplication).syncStatusManager

            setupToolbarAndDrawer()
            applyRoleVisibility()
            setupAuthButtons()
            setupViewPagerAndTabs(resolveLegacyTabIndex(initialTabRequest))
            supportFragmentManager.addOnBackStackChangedListener(this@MainActivity)

            // publishAcademicProfile() lo dispara onResume() inmediatamente
            // después, no hace falta una llamada aquí — eliminaba la red del
            // camino crítico de arranque. El resto del trabajo (sync, FCM,
            // permisos, intents) se difiere a después del primer frame para
            // que la UI aparezca antes.
            viewPager.post {
                lifecycleScope.launch {
                    setupSyncStatus()
                    setupNetworkReconnectSync()
                    startRealtimeRoleSync()
                    syncOfficialSchedule()
                    requestNotificationPermissionIfNeeded()
                    maybeShowDbRecoveryNotice()

                    if (intent?.getBooleanExtra(EXTRA_OPEN_NOTIFICATIONS, false) == true) {
                        intent?.removeExtra(EXTRA_OPEN_NOTIFICATIONS)
                        showNotificationsFragment()
                    }
                    if (intent?.getBooleanExtra(EXTRA_OPEN_SHARED_TASKS, false) == true) {
                        intent?.removeExtra(EXTRA_OPEN_SHARED_TASKS)
                        showNotificationsFragment(
                            dev.zihowl.dog.ui.notifications.NotificationsFragment.TAB_SHARED_TASKS
                        )
                    }
                    consumeScheduleHighlight(intent)
                    registerFcmTokenIfPossible()
                    refreshNotificationEventsFromServer()
                    refreshSharedTaskInboxFromServer()
                }
            }
        }
    }

    /**
     * Pide el token FCM al SDK y lo registra contra el backend si hay sesión
     * activa. Garantiza que cualquier dispositivo recibe tareas compartidas y
     * toques. Se ejecuta al entrar a MainActivity y en cada `onResume` (cubre
     * cambios de cuenta y rotaciones de token).
     */
    private fun registerFcmTokenIfPossible() {
        if (sessionManager.isGuestMode) return
        val baseUrl = sessionManager.serverBaseUrl ?: return
        val accessToken = sessionManager.accessToken ?: return
        if (baseUrl.isBlank() || accessToken.isBlank()) return

        try {
            com.google.firebase.messaging.FirebaseMessaging.getInstance().token
                .addOnSuccessListener { token ->
                    if (token.isNullOrBlank()) return@addOnSuccessListener
                    if (token == sessionManager.registeredFcmToken) return@addOnSuccessListener
                    lifecycleScope.launch {
                        val ok = dev.zihowl.dog.data.remote.CollaborationClient()
                            .registerDeviceToken(baseUrl, accessToken, token)
                        if (ok) {
                            sessionManager.registeredFcmToken = token
                            sessionManager.pendingFcmToken = null
                        }
                    }
                }
        } catch (e: Exception) {
            android.util.Log.w("MainActivity", "FCM no disponible: ${e.message}")
        }
    }

    /**
     * Refresca los eventos durables del servidor y los materializa como
     * notificaciones in-app cuando FCM no entregó el push (túnel caído, etc.).
     */
    private fun refreshNotificationEventsFromServer() {
        if (!::repository.isInitialized) return
        if (sessionManager.isGuestMode) return
        val baseUrl = sessionManager.serverBaseUrl ?: return
        val accessToken = sessionManager.accessToken ?: return
        if (baseUrl.isBlank() || accessToken.isBlank()) return

        lifecycleScope.launch {
            val client = dev.zihowl.dog.data.remote.CollaborationClient()
            val events = client.myNotificationEvents(
                baseUrl, accessToken, sessionManager.lastNotificationEventAt
            )
            if (events.isEmpty()) return@launch
            val ackIds = mutableListOf<String>()
            val owner = sessionManager.currentOwner()
            var latest = sessionManager.lastNotificationEventAt
            var needsSharedReconcile = false
            events.forEach { e ->
                if (!e.acked) {
                    val (title, body, type) = mapEventToInApp(e)
                    if (title != null) {
                        repository.addNotification(
                            dev.zihowl.dog.data.model.Notification(
                                owner = owner,
                                title = title,
                                body = body,
                                type = type,
                                subjectName = e.titlePreview.orEmpty(),
                                newValue = e.sharedTaskId.orEmpty()
                            )
                        )
                    }
                    val sid = e.sharedTaskId
                    if (sid != null) {
                        when (e.eventType) {
                            dev.zihowl.dog.data.remote.CollaborationClient
                                .NotificationEvent.TYPE_SHARED_TASK_ORPHANED ->
                                repository.clearSharedLinkage(owner, sid)
                            dev.zihowl.dog.data.remote.CollaborationClient
                                .NotificationEvent.TYPE_INVITATION_CANCELED ->
                                repository.deleteSharedTask(sid)
                        }
                    }
                    if (e.eventType in SHARED_RECONCILE_EVENTS) needsSharedReconcile = true
                    ackIds.add(e.id)
                }
                if (latest == null || e.createdAt > (latest ?: "")) latest = e.createdAt
            }
            if (ackIds.isNotEmpty()) client.ackNotificationEvents(baseUrl, accessToken, ackIds)
            sessionManager.lastNotificationEventAt = latest
            // Red de seguridad sin FCM: si en el lote drenado había algún
            // evento que cambia el estado "compartido", reconciliamos con el
            // servidor para que el badge y el outbox queden frescos sin abrir
            // la pestaña de Compartidas.
            if (needsSharedReconcile) {
                repository.refreshSharedActiveSet(baseUrl, accessToken, owner)
            }
        }
    }


    private fun mapEventToInApp(
        e: dev.zihowl.dog.data.remote.CollaborationClient.NotificationEvent
    ): Triple<String?, String, String> {
        val identity = dev.zihowl.dog.data.remote.displayIdentity(
            e.actorFullName.orEmpty(), e.actorUsername.orEmpty()
        )
        val titlePreview = e.titlePreview.orEmpty().ifBlank { "Tarea compartida" }
        return when (e.eventType) {
            dev.zihowl.dog.data.remote.CollaborationClient.NotificationEvent.TYPE_TASK_SHARED ->
                Triple("Nueva tarea compartida", "$identity te compartió: $titlePreview",
                    dev.zihowl.dog.data.model.Notification.TYPE_TASK_SHARED)
            dev.zihowl.dog.data.remote.CollaborationClient.NotificationEvent.TYPE_TASK_ACCEPTED ->
                Triple("Tarea aceptada", "$identity aceptó: $titlePreview",
                    dev.zihowl.dog.data.model.Notification.TYPE_TASK_RESPONSE)
            dev.zihowl.dog.data.remote.CollaborationClient.NotificationEvent.TYPE_TASK_REJECTED ->
                Triple("Tarea rechazada", "$identity rechazó: $titlePreview",
                    dev.zihowl.dog.data.model.Notification.TYPE_TASK_RESPONSE)
            dev.zihowl.dog.data.remote.CollaborationClient.NotificationEvent.TYPE_TASK_REMINDER ->
                Triple("Recordatorio de $identity", "Te recordó: $titlePreview",
                    dev.zihowl.dog.data.model.Notification.TYPE_REMINDER)
            dev.zihowl.dog.data.remote.CollaborationClient.NotificationEvent.TYPE_TASK_COMPLETED ->
                Triple("Tarea completada", "$identity completó: $titlePreview",
                    dev.zihowl.dog.data.model.Notification.TYPE_TASK_RESPONSE)
            dev.zihowl.dog.data.remote.CollaborationClient.NotificationEvent.TYPE_SHARED_TASK_ORPHANED ->
                Triple("Tarea compartida sin compañeros",
                    "Ya nadie más conserva una copia de: $titlePreview",
                    dev.zihowl.dog.data.model.Notification.TYPE_TASK_RESPONSE)
            else -> Triple(null, "", "")
        }
    }

    /**
     * Si el Intent trae un hint de bloque (proveniente de una notificación de
     * cambio de salón/horario/docente/reemplazo), muestra un toast con el
     * cuerpo del aviso para que el alumno identifique el bloque exacto al
     * mirar el horario. El highlight visual fino requiere reescribir
     * ScheduleFragment y queda fuera de alcance; el toast resuelve el
     * problema de "no sé cuál bloque cambió" con cambio mínimo.
     */
    private fun consumeScheduleHighlight(intent: android.content.Intent?) {
        intent ?: return
        val label = intent.getStringExtra(EXTRA_HIGHLIGHT_BLOCK_LABEL) ?: return
        intent.removeExtra(EXTRA_HIGHLIGHT_BLOCK_KEY)
        intent.removeExtra(EXTRA_HIGHLIGHT_BLOCK_LABEL)
        android.widget.Toast.makeText(this, label, android.widget.Toast.LENGTH_LONG).show()
    }

    /**
     * Permiso de notificaciones en runtime (Android 13+). Necesario para que
     * lleguen los avisos de cambios de horario (RQF-APP-27/28/29).
     */
    private val notificationPermissionLauncher =
        registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) { isGranted -> 
            if (!isGranted) {
                // RQF-APP-27/28/29: Warn the user that refusing permissions breaks schedule alerts
                android.widget.Toast.makeText(
                    this,
                    "Notificaciones desactivadas. No recibirás alertas de cambios de horario.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
        }

    private fun requestNotificationPermissionIfNeeded() {
        if (sessionManager.isGuestMode) return
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
            // Below Android 13, permission is granted at install time, but the user could disable it.
            if (!androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()) {
                android.widget.Toast.makeText(
                    this,
                    "Tus notificaciones están deshabilitadas desde ajustes. No recibirás alertas.",
                    android.widget.Toast.LENGTH_LONG
                ).show()
            }
            return
        }
        val granted = androidx.core.content.ContextCompat.checkSelfPermission(
            this, android.Manifest.permission.POST_NOTIFICATIONS
        ) == android.content.pm.PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        } else if (!androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            android.widget.Toast.makeText(
                this,
                "Tus notificaciones están bloqueadas a nivel sistema. No recibirás alertas.",
                android.widget.Toast.LENGTH_LONG
            ).show()
        }
    }

    /**
     * Importa/actualiza las materias oficiales (solo lectura). El docente
     * recibe automáticamente las materias que imparte; el alumno, las de su
     * grupo/subgrupo configurado. No hace nada en modo invitado o sin sesión.
     */
    private fun syncOfficialSchedule() {
        if (sessionManager.isGuestMode || !sessionManager.isLoggedIn) return
        if (!::repository.isInitialized) return
        // Asegura que el sync periódico de background siga activo y dispara
        // un sync expedited inmediato para que los cambios publicados desde
        // que se cerró la app aparezcan tan pronto haya red.
        dev.zihowl.dog.data.sync.ScheduleSyncWorker.enqueuePeriodic(applicationContext)
        dev.zihowl.dog.data.sync.ScheduleSyncWorker.enqueueNow(applicationContext)
        val weekDays = resources.getStringArray(R.array.week_days).toList()
        val syncer = dev.zihowl.dog.data.repository.OfficialScheduleSyncer(
            repository, sessionManager, weekDays,
            appContext = applicationContext
        )
        lifecycleScope.launch {
            val result = if (sessionManager.role == SessionManager.ROLE_DOCENTE) {
                syncer.syncForTeacher()
            } else {
                syncer.syncForStudent()
            }
            if (result is dev.zihowl.dog.data.repository.OfficialScheduleSyncer.Result.SessionInvalid) {
                handleSessionInvalid()
            }
        }
    }

    /**
     * El servidor rechazó la sesión: la cuenta ya no existe o el token es
     * inválido. Avisa al usuario una sola vez y, al confirmar, limpia las
     * materias oficiales "fantasma" y lo lleva a iniciar sesión de nuevo.
     */
    private fun handleSessionInvalid() {
        if (sessionInvalidHandled || isFinishing) return
        sessionInvalidHandled = true
        val owner = sessionManager.currentOwner()
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.session_invalid_title)
            .setMessage(R.string.session_invalid_message)
            .setCancelable(false)
            .setPositiveButton(R.string.session_invalid_action) { _, _ ->
                finalizeSessionInvalid(owner)
            }
            .show()
    }

    /**
     * Limpieza al invalidar la sesión: borra solo las materias oficiales y los
     * datos de sesión (conserva materias manuales, tareas y notas del owner).
     * No respalda en el servidor porque la cuenta ya no es válida.
     */
    private fun finalizeSessionInvalid(owner: String) {
        lifecycleScope.launch {
            repository.clearOfficialSubjects(owner)
            sessionManager.clearScheduleSyncedFor(owner)
            sessionManager.isLoggedIn = false
            sessionManager.accessToken = null
            sessionManager.tokenExpiresAt = 0L
            navigateToServerConnection()
        }
    }

    /**
     * Escucha cambios en el servidor (RealtimeEvents) y refresca el rol del
     * usuario al instante si el catálogo de docentes lo modificó.
     */
    private fun startRealtimeRoleSync() {
        if (sessionManager.isGuestMode || !sessionManager.isLoggedIn) return
        val baseUrl = sessionManager.serverBaseUrl ?: return
        realtimeClient = RealtimeClient().also { client ->
            client.start(baseUrl) { scopes ->
                val rolesMayHaveChanged = scopes.any {
                    it.equals("USERS", ignoreCase = true) ||
                        it.equals("TEACHERS", ignoreCase = true)
                }
                if (rolesMayHaveChanged) {
                    runOnUiThread { refreshRoleFromServer(baseUrl) }
                }
                val schedulesChanged = scopes.any { it.equals("SCHEDULES", ignoreCase = true) }
                if (schedulesChanged) {
                    runOnUiThread { syncOfficialSchedule() }
                }
            }
        }
    }

    private fun refreshRoleFromServer(baseUrl: String) {
        if (isRefreshingRole) return
        val token = sessionManager.accessToken ?: return
        isRefreshingRole = true
        lifecycleScope.launch {
            val result = authClient.refreshSession(baseUrl, token)
            isRefreshingRole = false
            if (result is AuthClient.LoginResult.Success) {
                val newRole = RoleMapper.fromServer(result.serverRole)
                if (newRole != SessionManager.ROLE_UNSUPPORTED && newRole != sessionManager.role) {
                    sessionManager.accessToken = result.accessToken
                    sessionManager.tokenExpiresAt =
                        System.currentTimeMillis() + result.expiresIn * 1000
                    sessionManager.role = newRole
                    recreate()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_OPEN_NOTIFICATIONS, false)) {
            intent.removeExtra(EXTRA_OPEN_NOTIFICATIONS)
            showNotificationsFragment()
            return
        }
        val tab = resolveLegacyTabIndex(intent.getIntExtra(EXTRA_OPEN_TAB, -1))
        if (tab >= 0) {
            viewPager.setCurrentItem(tab, false)
            updateTitleBasedOnPage(tab)
            intent.removeExtra(EXTRA_OPEN_TAB)
        }
        consumeScheduleHighlight(intent)
    }

    companion object {
        const val EXTRA_OPEN_TAB = "dev.zihowl.dog.extra.OPEN_TAB"
        const val EXTRA_OPEN_NOTIFICATIONS = "dev.zihowl.dog.extra.OPEN_NOTIFICATIONS"
        /** slotKey del bloque a resaltar (sourceGroupId|day|HH:MM). */
        const val EXTRA_HIGHLIGHT_BLOCK_KEY = "dev.zihowl.dog.extra.HIGHLIGHT_BLOCK_KEY"
        /** Texto descriptivo del bloque a mostrar como toast al abrir Horario. */
        const val EXTRA_HIGHLIGHT_BLOCK_LABEL = "dev.zihowl.dog.extra.HIGHLIGHT_BLOCK_LABEL"
        /** Abre la pantalla de Tareas compartidas al recibir una notificación. */
        const val EXTRA_OPEN_SHARED_TASKS = "dev.zihowl.dog.extra.OPEN_SHARED_TASKS"
        /** Resalta la tarea local enlazada a un sharedTaskId al venir de un toque. */
        const val EXTRA_HIGHLIGHT_SHARED_TASK_ID = "dev.zihowl.dog.extra.HIGHLIGHT_SHARED_TASK_ID"
        const val TAB_TASKS = 1
        const val TAB_NOTES = 2
        const val TAB_SCHEDULE = 3
        private const val BACK_STACK_REMINDER_SETTINGS = "reminder_settings"

        private val SHARED_RECONCILE_EVENTS = setOf(
            dev.zihowl.dog.data.remote.CollaborationClient.NotificationEvent.TYPE_TASK_ACCEPTED,
            dev.zihowl.dog.data.remote.CollaborationClient.NotificationEvent.TYPE_TASK_REJECTED,
            dev.zihowl.dog.data.remote.CollaborationClient.NotificationEvent.TYPE_TASK_COMPLETED,
            dev.zihowl.dog.data.remote.CollaborationClient.NotificationEvent.TYPE_SHARED_TASK_ORPHANED,
            dev.zihowl.dog.data.remote.CollaborationClient.NotificationEvent.TYPE_INVITATION_CANCELED,
            dev.zihowl.dog.data.remote.CollaborationClient.NotificationEvent.TYPE_TASK_INVITATION_RESPONDED,
            dev.zihowl.dog.data.remote.CollaborationClient.NotificationEvent.TYPE_TASK_SHARED,
        )
    }

    private fun setupSyncStatus() {
        syncStatusManager.syncStatus.observe(this) { status ->
            if (!sessionManager.isGuestMode) {
                val headerView = findViewById<NavigationView>(R.id.nav_view).getHeaderView(0)
                val headerSyncStatus = headerView.findViewById<TextView>(R.id.header_sync_status)
                headerSyncStatus.text = status
            }
            // Al recuperar el acceso al servidor se re-sincroniza el horario:
            // garantiza la entrega diferida de las notificaciones de cambios
            // ocurridos mientras el dispositivo estuvo sin conexión.
            val reconnected = status == dev.zihowl.dog.data.sync.SyncStatusManager.STATUS_SYNCED &&
                lastSyncStatus != null &&
                lastSyncStatus != dev.zihowl.dog.data.sync.SyncStatusManager.STATUS_SYNCED
            lastSyncStatus = status
            if (reconnected) {
                syncOfficialSchedule()
            }
        }
    }

    /** Último estado de sincronización observado (para detectar reconexión). */
    private var lastSyncStatus: String? = null

    /**
     * Listener registrado en [SyncStatusManager]: en cuanto Android reporta una
     * interfaz de red disponible se sincroniza el horario oficial de inmediato
     * (la petición GraphQL refresca el estado a "Sincronizado" al tener éxito)
     * y se fuerza la reconexión del WebSocket, sin esperar su ciclo de 5 s.
     */
    private val onNetworkAvailable: () -> Unit = {
        syncOfficialSchedule()
        realtimeClient?.reconnectNow()
    }

    private fun setupNetworkReconnectSync() {
        if (sessionManager.isGuestMode) return
        syncStatusManager.addOnNetworkAvailableListener(onNetworkAvailable)
    }

    /**
     * Contadores reactivos en el drawer y el toolbar. La bandeja unificada de
     * "Notificaciones" incluye tareas compartidas pendientes, así que el dot
     * sobre la campanita y el dot del hamburger usan la suma de ambos.
     */
    private fun wireDrawerBadges() {
        val nav = findViewById<NavigationView>(R.id.nav_view)
        val update = {
            val pending = (repository.pendingSharedTaskCount.value ?: 0) +
                (repository.unreadNotificationCount.value ?: 0)
            setDrawerItemDot(nav, R.id.nav_notifications, pending > 0)
            updateHamburgerBadge()
        }
        repository.pendingSharedTaskCount.observe(this) { update() }
        repository.unreadNotificationCount.observe(this) { update() }
    }

    /** Cache de los iconos originales del menú para poder restaurarlos al apagar el dot. */
    private val drawerBaseIcons = mutableMapOf<Int, android.graphics.drawable.Drawable>()

    /**
     * Dibuja (o quita) un círculo rojo pequeño sobre el icono del item del
     * drawer. Se usa para señalizar pendientes sin contar números.
     *
     * Nota: `NavigationMenuPresenter` cachea ViewHolders y suele reusar el
     * icono original. Al sustituir `item.icon` el presenter rebind-ea con el
     * nuevo drawable; no hace falta `actionView` (que producía la "burbuja
     * con número" después del texto, no es lo que queremos).
     */
    private fun setDrawerItemDot(nav: NavigationView, itemId: Int, hasPending: Boolean) {
        val item = nav.menu.findItem(itemId) ?: return
        val baseIcon = drawerBaseIcons.getOrPut(itemId) {
            (item.icon ?: return).constantState?.newDrawable()?.mutate() ?: item.icon!!
        }
        item.icon = if (!hasPending) {
            baseIcon.constantState?.newDrawable()?.mutate() ?: baseIcon
        } else {
            buildIconWithDot(baseIcon)
        }
    }

    /**
     * Compose un `LayerDrawable` con el icono base (24dp) y un punto rojo en la
     * esquina superior derecha. El punto se dimensiona en píxeles según la
     * densidad para verse uniforme en todas las pantallas.
     */
    private fun buildIconWithDot(base: android.graphics.drawable.Drawable): android.graphics.drawable.Drawable {
        val density = resources.displayMetrics.density
        val iconSize = (24 * density).toInt()
        val dotSize = (8 * density).toInt()
        val dot = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(androidx.core.content.ContextCompat.getColor(this@MainActivity, R.color.dog_red_dot))
            setSize(dotSize, dotSize)
        }
        val baseCopy = base.constantState?.newDrawable()?.mutate() ?: base
        val layer = android.graphics.drawable.LayerDrawable(arrayOf(baseCopy, dot))
        layer.setLayerSize(0, iconSize, iconSize)
        layer.setLayerSize(1, dotSize, dotSize)
        // Ubica el punto pegado a la esquina superior derecha del icono.
        layer.setLayerGravity(1, android.view.Gravity.TOP or android.view.Gravity.END)
        return layer
    }

    /**
     * Dot rojo sobre el icono del hamburger del toolbar. El offset negativo lo
     * "pega" a la esquina superior derecha del icono real; sin offset el
     * BadgeDrawable lo posiciona contra el bounding box del ImageButton (que
     * tiene padding interno) y se ve alejado.
     */
    private fun updateHamburgerBadge() {
        val pending = (repository.pendingSharedTaskCount.value ?: 0) +
            (repository.unreadNotificationCount.value ?: 0)
        toolbar.post {
            val anchor = findToolbarNavigationView() ?: return@post
            val badge = hamburgerBadge ?: BadgeDrawable.create(this).also {
                it.backgroundColor = androidx.core.content.ContextCompat
                    .getColor(this, R.color.dog_red_dot)
                it.badgeGravity = BadgeDrawable.TOP_END
                val d = resources.displayMetrics.density
                it.horizontalOffset = (10 * d).toInt()
                it.verticalOffset = (10 * d).toInt()
                BadgeUtils.attachBadgeDrawable(it, anchor)
                hamburgerBadge = it
            }
            // Dot sin número: simplemente visible cuando hay pendientes.
            badge.isVisible = pending > 0
        }
    }

    /**
     * El ícono de navegación del Toolbar es un `ImageButton` interno sin id
     * público. Lo localizamos por su content description (la misma que usa
     * `ActionBarDrawerToggle` al crearlo).
     */
    private fun findToolbarNavigationView(): View? {
        val descOpen = getString(R.string.navigation_drawer_open)
        val descClose = getString(R.string.navigation_drawer_close)
        for (i in 0 until toolbar.childCount) {
            val child = toolbar.getChildAt(i)
            val cd = child.contentDescription?.toString() ?: continue
            if (cd == descOpen || cd == descClose) return child
        }
        return null
    }

    private fun setupToolbarAndDrawer() {
        val navigationView = findViewById<NavigationView>(R.id.nav_view)
        toggle = ActionBarDrawerToggle(
            this, drawerLayout, toolbar,
            R.string.navigation_drawer_open, R.string.navigation_drawer_close
        )
        drawerLayout.addDrawerListener(toggle)
        toggle.syncState()
        navigationView.setNavigationItemSelectedListener(this)
        navigationView.setCheckedItem(R.id.nav_home)
    }

    private fun setupViewPagerAndTabs(initialTab: Int = 0) {
        pagerAdapter = ViewPagerAdapter(this, sessionManager.role)
        viewPager.adapter = pagerAdapter
        viewPager.offscreenPageLimit = 1

        TabLayoutMediator(tabLayout, viewPager) { tab, position ->
            tab.text = pagerAdapter.tabs.getOrNull(position)?.title ?: ""
        }.attach()

        fun setTabBold(tab: TabLayout.Tab?, bold: Boolean) {
            val label = tab?.text?.toString() ?: return
            val spannable = SpannableString(label)
            if (bold) {
                spannable.setSpan(StyleSpan(Typeface.BOLD), 0, label.length, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            tab.text = spannable
        }

        tabLayout.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab?) = setTabBold(tab, true)
            override fun onTabUnselected(tab: TabLayout.Tab?) = setTabBold(tab, false)
            override fun onTabReselected(tab: TabLayout.Tab?) {}
        })

        tabLayout.post {
            for (i in 0 until tabLayout.tabCount) {
                val tab = tabLayout.getTabAt(i) ?: continue
                setTabBold(tab, i == tabLayout.selectedTabPosition)
            }
        }

        viewPager.registerOnPageChangeCallback(object : ViewPager2.OnPageChangeCallback() {
            override fun onPageSelected(position: Int) {
                super.onPageSelected(position)
                updateTitleBasedOnPage(position)
                invalidateOptionsMenu()
            }
        })
        viewPager.setCurrentItem(initialTab, false)
        updateTitleBasedOnPage(initialTab)
    }

    fun showSubjectDetail(subjectName: String) {
        val fragment = SubjectDetailFragment.newInstance(subjectName)
        supportFragmentManager.beginTransaction()
            .setReorderingAllowed(true)
            .add(R.id.detail_fragment_container, fragment)
            .addToBackStack(null)
            .commit()
    }

    fun isCurrentTab(tabIndex: Int): Boolean = viewPager.currentItem == resolveLegacyTabIndex(tabIndex)

    fun isPerformanceVisible(): Boolean = fragmentContainer.visibility == View.VISIBLE

    private fun resolveLegacyTabIndex(legacy: Int): Int {
        val targetTitle = when (legacy) {
            0 -> "Materias"
            TAB_TASKS -> "Tareas"
            TAB_NOTES -> "Notas"
            TAB_SCHEDULE -> "Horario"
            else -> return if (::pagerAdapter.isInitialized) 0 else 0
        }
        if (!::pagerAdapter.isInitialized) {
            return legacy.coerceAtLeast(0)
        }
        val idx = pagerAdapter.tabs.indexOfFirst { it.title == targetTitle }
        return if (idx >= 0) idx else 0
    }

    private fun updateTitleBasedOnPage(position: Int) {
        val newTitle = if (::pagerAdapter.isInitialized) {
            pagerAdapter.tabs.getOrNull(position)?.title ?: getString(R.string.app_name)
        } else getString(R.string.app_name)
        supportActionBar?.title = newTitle
    }

    /**
     * Aplica los insets de las system bars a los controles del bottom. El inset
     * superior lo maneja la AppBarLayout vía `fitsSystemWindows="true"` (su
     * background `?colorSurface` se extiende bajo la status bar). Aquí solo
     * cubrimos el inset inferior y los laterales para que TabLayout, contenedores
     * de fragmentos y el footer del NavigationView no queden tapados por la
     * navigation bar / barra de gestos / display cutout en landscape.
     *
     * Usar listeners por vista (en lugar de uno solo en el root DrawerLayout)
     * permite que AppBarLayout y NavigationView reciban su propio dispatch
     * nativo de insets, sin el cual la status bar quedaba sin pintar.
     */
    private fun applySystemBarInsets() {
        tabLayout.applySystemBarsPadding(top = false, bottom = true, left = false, right = false)
        fragmentContainer.applySystemBarsPadding(top = false, bottom = true, left = false, right = false)
        findViewById<View>(R.id.detail_fragment_container)
            ?.applySystemBarsPadding(top = false, bottom = true, left = false, right = false)
        findViewById<View>(R.id.nav_footer_container)
            ?.applySystemBarsPadding(top = false, bottom = true, left = false, right = false)
    }

    override fun onBackStackChanged() {
        updateMainBackCallback()
        // Si el contenedor de pantalla completa está activo (Notificaciones / Ajustes /
        // Rendimiento / etc.), no debemos restaurar la vista principal de pestañas: el
        // back-stack aquí se usa para navegar entre fragmentos del contenedor.
        if (fragmentContainer.visibility == View.VISIBLE) {
            invalidateOptionsMenu()
            return
        }
        val isDetailVisible = supportFragmentManager.backStackEntryCount > 0
        contentMainView.visibility = if (isDetailVisible) View.GONE else View.VISIBLE
        setUiNavigationLock(isDetailVisible)
        invalidateOptionsMenu()
        if (!isDetailVisible) {
            updateTitleBasedOnPage(viewPager.currentItem)
        }
    }

    private fun updateUiLockState() {
        val isAnyFragmentInEditMode =
            subjectsViewModel.isSelectionMode.value == true ||
                tasksViewModel.isSelectionMode.value == true ||
                notesViewModel.isSelectionMode.value == true

        if (supportFragmentManager.backStackEntryCount == 0) {
            setUiNavigationLock(isAnyFragmentInEditMode)
        }
    }

    fun setUiNavigationLock(lock: Boolean) {
        viewPager.isUserInputEnabled = !lock
        val tabLayoutHeight = tabLayout.height
        val animationDuration = 0L

        tabLayout.animate()
            .translationY(if (lock) tabLayoutHeight.toFloat() else 0f)
            .setDuration(animationDuration)
            .start()

        if (lock) {
            if (::drawerLayout.isInitialized) {
                drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_LOCKED_CLOSED)
            }
            if (::toggle.isInitialized) {
                toggle.isDrawerIndicatorEnabled = false
                toggle.setToolbarNavigationClickListener { onBackPressedDispatcher.onBackPressed() }
            }
            supportActionBar?.setDisplayHomeAsUpEnabled(true)
        } else {
            if (::drawerLayout.isInitialized) {
                drawerLayout.setDrawerLockMode(DrawerLayout.LOCK_MODE_UNLOCKED)
            }
            supportActionBar?.setDisplayHomeAsUpEnabled(false)
            if (::toggle.isInitialized) {
                toggle.isDrawerIndicatorEnabled = true
                toggle.setToolbarNavigationClickListener(null)
                toggle.syncState()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Reintenta publicar el perfil académico: cubre el caso del usuario
        // que ya tenía la selección guardada localmente pero nunca llegó al
        // servidor (offline, error transitorio, o versión previa que no
        // publicaba). El servidor hace upsert, así que es idempotente.
        publishAcademicProfile()
        // Refresco best-effort: si FCM falló (túnel caído, sin Service Account)
        // los eventos durables del servidor se materializan al volver a la app.
        registerFcmTokenIfPossible()
        refreshNotificationEventsFromServer()
        // Refresca la bandeja de tareas compartidas para que aparezcan
        // incluso sin abrir la pestaña de Notificaciones.
        refreshSharedTaskInboxFromServer()
    }

    override fun onCreateOptionsMenu(menu: Menu?): Boolean {
        menuInflater.inflate(R.menu.main_menu, menu)
        return true
    }

    override fun onPrepareOptionsMenu(menu: Menu?): Boolean {
        val performanceVisible = fragmentContainer.visibility == View.VISIBLE
        menu?.findItem(R.id.action_add)?.isVisible =
            !performanceVisible && supportFragmentManager.backStackEntryCount == 0
        if (performanceVisible) {
            menu?.findItem(R.id.action_edit)?.isVisible = false
            menu?.findItem(R.id.action_delete)?.isVisible = false
            menu?.findItem(R.id.action_toggle_view)?.isVisible = false
            menu?.findItem(R.id.action_mark_not_completed)?.isVisible = false
        }
        menu?.findItem(R.id.action_reminder_settings)?.isVisible =
            fragmentContainer.visibility == View.VISIBLE &&
                currentContainerFragmentClass == dev.zihowl.dog.ui.notifications.NotificationsFragment::class.java
        return super.onPrepareOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        return when (item.itemId) {
            R.id.action_add -> {
                when (pagerAdapter.tabs.getOrNull(viewPager.currentItem)?.title) {
                    "Materias" -> AddSubjectDialogFragment().show(supportFragmentManager, "AddSubjectDialog")
                    "Tareas" -> AddTaskDialogFragment.newInstance().show(supportFragmentManager, "AddTaskDialog")
                    "Notas" -> AddNoteDialogFragment().show(supportFragmentManager, "AddNoteDialog")
                    "Horario" -> dev.zihowl.dog.ui.schedule.AddManualEventDialogFragment().show(supportFragmentManager, "AddManualEventDialog")
                }
                true
            }
            R.id.action_reminder_settings -> {
                openReminderSettings()
                true
            }
            else -> super.onOptionsItemSelected(item)
        }
    }

    override fun onNavigationItemSelected(item: MenuItem): Boolean {
        drawerLayout.closeDrawer(GravityCompat.START)
        when (item.itemId) {
            R.id.nav_home -> {
                returnToHome()
                return true
            }
            R.id.nav_performance -> {
                showPerformanceFragment()
                return true
            }
            R.id.nav_my_group -> {
                showScheduleSetupFragment()
                return true
            }
            R.id.nav_teacher_schedules -> {
                showTeacherSchedulesFragment()
                return true
            }
            R.id.nav_notifications -> {
                showNotificationsFragment()
                return true
            }
        }
        return true
    }

    private fun showTeacherSchedulesFragment() {
        findViewById<NavigationView>(R.id.nav_view).setCheckedItem(R.id.nav_teacher_schedules)
        showContainerFragment(
            "Horarios de profesores",
            dev.zihowl.dog.ui.teacherschedules.TeacherSchedulesFragment::class.java
        )
    }

    /**
     * Abre la pantalla de horario diario de un docente (un día por página con
     * swipe horizontal). Se apila sobre [TeacherSchedulesFragment] para que el
     * botón "atrás" regrese al listado de profesores.
     */
    fun showTeacherDayScheduleFragment(teacherKey: String, teacherName: String) {
        contentMainView.visibility = View.GONE
        tabLayout.visibility = View.GONE
        fragmentContainer.visibility = View.VISIBLE
        val fragmentClass = dev.zihowl.dog.ui.teacherschedules.TeacherDayScheduleFragment::class.java
        currentContainerFragmentClass = fragmentClass
        supportActionBar?.title = teacherName

        val fragment = dev.zihowl.dog.ui.teacherschedules.TeacherDayScheduleFragment
            .newInstance(teacherKey)
        val backStackTag = "teacher_day_schedule"
        supportFragmentManager.beginTransaction()
            .replace(R.id.fragment_container, fragment)
            .addToBackStack(backStackTag)
            .commit()

        val previousTitle = "Horarios de profesores"
        val previousFragmentClass = dev.zihowl.dog.ui.teacherschedules.TeacherSchedulesFragment::class.java
        val listener = object : FragmentManager.OnBackStackChangedListener {
            override fun onBackStackChanged() {
                val stillThere = supportFragmentManager.backStackEntryCount > 0 &&
                    (0 until supportFragmentManager.backStackEntryCount).any {
                        supportFragmentManager.getBackStackEntryAt(it).name == backStackTag
                    }
                if (!stillThere) {
                    if (fragmentContainer.visibility == View.VISIBLE) {
                        supportActionBar?.title = previousTitle
                        currentContainerFragmentClass = previousFragmentClass
                        invalidateOptionsMenu()
                    }
                    supportFragmentManager.removeOnBackStackChangedListener(this)
                }
            }
        }
        supportFragmentManager.addOnBackStackChangedListener(listener)
        invalidateOptionsMenu()
        updateMainBackCallback()
    }

    private fun showNotificationsFragment(
        initialTab: Int = dev.zihowl.dog.ui.notifications.NotificationsFragment.TAB_NOTIFICATIONS
    ) {
        findViewById<NavigationView>(R.id.nav_view).setCheckedItem(R.id.nav_notifications)
        showContainerFragment(
            "Notificaciones",
            dev.zihowl.dog.ui.notifications.NotificationsFragment::class.java,
            fragmentInstance = dev.zihowl.dog.ui.notifications.NotificationsFragment.newInstance(initialTab)
        )
    }

    fun openReminderSettings() {
        showContainerFragment(
            "Ajustes de recordatorios",
            dev.zihowl.dog.ui.notifications.ReminderSettingsFragment::class.java,
            addToBackStack = true,
            backStackTag = BACK_STACK_REMINDER_SETTINGS,
            previousTitle = "Notificaciones",
            previousFragmentClass = dev.zihowl.dog.ui.notifications.NotificationsFragment::class.java
        )
    }

    /**
     * Muestra un fragmento de pantalla completa en el contenedor compartido
     * (mismo mecanismo que Rendimiento y "Mi grupo y materias").
     */
    private fun showContainerFragment(
        title: String,
        fragmentClass: Class<out androidx.fragment.app.Fragment>,
        addToBackStack: Boolean = false,
        backStackTag: String? = null,
        previousTitle: String? = null,
        previousFragmentClass: Class<out androidx.fragment.app.Fragment>? = null,
        /**
         * Permite a quien llama pasar una instancia ya configurada (p. ej. con
         * argumentos). Si se omite, se construye con el constructor sin args
         * usando reflexión, como antes.
         */
        fragmentInstance: androidx.fragment.app.Fragment? = null
    ) {
        contentMainView.visibility = View.GONE
        tabLayout.visibility = View.GONE
        fragmentContainer.visibility = View.VISIBLE
        currentContainerFragmentClass = fragmentClass
        supportActionBar?.title = title

        val existing = supportFragmentManager.findFragmentById(R.id.fragment_container)
        if (existing == null || existing::class.java != fragmentClass) {
            val tx = supportFragmentManager.beginTransaction()
                .replace(
                    R.id.fragment_container,
                    fragmentInstance ?: fragmentClass.getDeclaredConstructor().newInstance()
                )
            if (addToBackStack) {
                tx.addToBackStack(backStackTag)
                if (previousTitle != null && previousFragmentClass != null) {
                    val listener = object : FragmentManager.OnBackStackChangedListener {
                        override fun onBackStackChanged() {
                            // Cuando se hace pop de esta entrada, restauramos título y clase actual.
                            val stillThere = supportFragmentManager.backStackEntryCount > 0 &&
                                (0 until supportFragmentManager.backStackEntryCount).any {
                                    supportFragmentManager.getBackStackEntryAt(it).name == backStackTag
                                }
                            if (!stillThere) {
                                if (fragmentContainer.visibility == View.VISIBLE) {
                                    supportActionBar?.title = previousTitle
                                    currentContainerFragmentClass = previousFragmentClass
                                    invalidateOptionsMenu()
                                }
                                supportFragmentManager.removeOnBackStackChangedListener(this)
                            }
                        }
                    }
                    supportFragmentManager.addOnBackStackChangedListener(listener)
                }
            }
            tx.commit()
        }
        invalidateOptionsMenu()
        updateMainBackCallback()
    }


    private fun showScheduleSetupFragment() {
        findViewById<NavigationView>(R.id.nav_view).setCheckedItem(R.id.nav_my_group)
        contentMainView.visibility = View.GONE
        tabLayout.visibility = View.GONE
        fragmentContainer.visibility = View.VISIBLE
        currentContainerFragmentClass = ScheduleSetupFragment::class.java
        invalidateOptionsMenu()
        updateMainBackCallback()
        supportActionBar?.title = "Mi grupo y materias"

        val existing = supportFragmentManager.findFragmentById(R.id.fragment_container)
        if (existing !is ScheduleSetupFragment) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, ScheduleSetupFragment())
                .commit()
        }
    }

    private fun showPerformanceFragment() {
        findViewById<NavigationView>(R.id.nav_view).setCheckedItem(R.id.nav_performance)
        contentMainView.visibility = View.GONE
        tabLayout.visibility = View.GONE
        fragmentContainer.visibility = View.VISIBLE
        currentContainerFragmentClass = PerformanceFragment::class.java
        invalidateOptionsMenu()
        updateMainBackCallback()
        supportActionBar?.title = "Rendimiento Académico"

        val existing = supportFragmentManager.findFragmentById(R.id.fragment_container) as? PerformanceFragment
        if (existing == null) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.fragment_container, PerformanceFragment())
                .commit()
        }
    }

    private fun returnToHome() {
        contentMainView.visibility = View.VISIBLE
        tabLayout.visibility = View.VISIBLE
        fragmentContainer.visibility = View.GONE
        currentContainerFragmentClass = null
        
        findViewById<NavigationView>(R.id.nav_view).setCheckedItem(R.id.nav_home)
        
        invalidateOptionsMenu()
        updateMainBackCallback()
        updateTitleBasedOnPage(viewPager.currentItem)

        val existing = supportFragmentManager.findFragmentById(R.id.fragment_container)
        existing?.let {
            supportFragmentManager.beginTransaction()
                .remove(it)
                .commit()
        }
    }

    /**
     * Refresca la bandeja de tareas compartidas desde el servidor,
     * poblando la tabla SharedTaskInbox con tareas recibidas. Esta
     * llamada es necesaria en onResume() para que las tareas aparezcan
     * en la bandeja incluso si el usuario nunca abre la pestaña de Notificaciones.
     */
    private fun refreshSharedTaskInboxFromServer() {
        if (!::repository.isInitialized) return
        if (sessionManager.isGuestMode) return
        val baseUrl = sessionManager.serverBaseUrl ?: return
        val token = sessionManager.accessToken ?: return
        if (baseUrl.isBlank() || token.isBlank()) return

        lifecycleScope.launch {
            val client = dev.zihowl.dog.data.remote.CollaborationClient()
            val remoteInbox = runCatching { client.inbox(baseUrl, token) }
                .getOrNull() ?: return@launch
            val owner = sessionManager.currentOwner()
            val known = repository.knownSharedTaskIds(owner)
            for (item in remoteInbox) {
                repository.upsertSharedTask(
                    dev.zihowl.dog.data.model.SharedTaskInbox(
                        sharedTaskId = item.sharedTaskId,
                        owner = owner,
                        titlePreview = item.titlePreview,
                        scope = item.scope,
                        status = item.status,
                        ownerUserId = item.ownerUserId,
                        ownerUsername = item.ownerUsername,
                        ownerFullName = item.ownerFullName,
                        ciphertext = item.ciphertext,
                        encKey = item.encKey
                    )
                )
                if (item.sharedTaskId !in known && item.status == "PENDING") {
                    repository.addNotification(
                        dev.zihowl.dog.data.model.Notification(
                            owner = owner,
                            title = "Nueva tarea compartida",
                            body = "${dev.zihowl.dog.data.remote.displayIdentity(item.ownerFullName, item.ownerUsername)} te compartió: ${item.titlePreview}",
                            type = dev.zihowl.dog.data.model.Notification.TYPE_TASK_SHARED,
                            subjectName = item.titlePreview,
                            newValue = item.sharedTaskId
                        )
                    )
                }
            }
        }
    }

    /**
     * Publica el grupo/subgrupo del alumno en el servidor para que la
     * colaboración pueda derivar quiénes son sus compañeros (RQNF-APP-43).
     */
    private fun publishAcademicProfile() {
        if (sessionManager.isGuestMode) return
        val groupId = sessionManager.selectedGroupId
        val subgroupId = sessionManager.selectedSubgroupId
        // Sin selección no publicamos: una mutación vacía sobrescribiría el
        // perfil existente con NULL en el servidor (ver upsert con COALESCE).
        if (groupId <= 0 || subgroupId <= 0) return
        val baseUrl = sessionManager.serverBaseUrl ?: return
        val token = sessionManager.accessToken ?: return
        if (token.isBlank()) return
        lifecycleScope.launch {
            dev.zihowl.dog.data.remote.CollaborationClient().setAcademicProfile(
                baseUrl,
                token,
                groupId,
                subgroupId
            )
        }
    }

    private fun applyRoleVisibility() {
        val navigationView = findViewById<NavigationView>(R.id.nav_view)
        // Rendimiento Académico visible para todos los roles (RQNF-APP-58).
        val perf = navigationView.menu.findItem(R.id.nav_performance)
        perf?.isVisible = true

        // El docente no elige grupo: la app le importa su horario automáticamente.
        // En modo invitado se oculta por completo (depende del servidor).
        navigationView.menu.findItem(R.id.nav_my_group)?.let {
            it.isVisible = !sessionManager.isGuestMode &&
                sessionManager.role != SessionManager.ROLE_DOCENTE
            it.isEnabled = !sessionManager.isGuestMode
        }

        if (sessionManager.isGuestMode) {
            navigationView.menu.findItem(R.id.nav_teacher_schedules)?.let {
                it.isVisible = false; it.isEnabled = false
            }
            // Recordatorios locales: la bandeja de notificaciones sí funciona offline.
            navigationView.menu.findItem(R.id.nav_notifications)?.let {
                it.isVisible = true; it.isEnabled = true
            }
        } else {
            // Consulta de horarios de profesores: solo alumnos (RQF-APP-54/55).
            navigationView.menu.findItem(R.id.nav_teacher_schedules)?.let {
                it.isVisible = sessionManager.role != SessionManager.ROLE_DOCENTE
                it.isEnabled = true
            }
            // Notificaciones de cambios de horario y bandeja de tareas
            // compartidas (en una pestaña): visible para todos los roles.
            navigationView.menu.findItem(R.id.nav_notifications)?.let {
                it.isVisible = true
                it.isEnabled = true
            }
        }
    }

    private fun setupAuthButtons() {
        val navigationView = findViewById<NavigationView>(R.id.nav_view)
        val headerView = navigationView.getHeaderView(0)
        val headerUser = headerView.findViewById<TextView>(R.id.header_user)
        val headerUsername = headerView.findViewById<TextView>(R.id.header_username)
        val headerSyncStatus = headerView.findViewById<TextView>(R.id.header_sync_status)
        val headerServer = headerView.findViewById<TextView>(R.id.header_server)
        val headerAppIcon = headerView.findViewById<View>(R.id.header_app_icon)
        headerAppIcon.setOnClickListener {
            startActivity(android.content.Intent(this, dev.zihowl.dog.ui.about.AboutActivity::class.java))
        }

        headerUser.text = sessionManager.username
        val handle = sessionManager.accountUsername
        if (!sessionManager.isGuestMode && !handle.isNullOrBlank()) {
            headerUsername.text = "@$handle"
            headerUsername.visibility = View.VISIBLE
        } else {
            headerUsername.visibility = View.GONE
        }
        // Los alumnos no tienen nombre: el username se duplicaría como "nombre".
        // En ese caso ocultamos la línea de nombre y dejamos solo el @username.
        headerUser.visibility = if (
            !sessionManager.isGuestMode && !handle.isNullOrBlank() &&
            sessionManager.username == handle
        ) View.GONE else View.VISIBLE

        val host = dev.zihowl.dog.utils.ServerUrlFormatter.displayHost(sessionManager.serverBaseUrl)
        if (sessionManager.isGuestMode || host.isEmpty()) {
            headerServer.text = getString(R.string.server_not_configured)
        } else {
            headerServer.text = getString(R.string.nav_connected_to, host)
        }

        val loginButton = navigationView.findViewById<View?>(R.id.nav_login_button)
        val logoutButton = navigationView.findViewById<View?>(R.id.nav_logout_button)

        if (sessionManager.isGuestMode) {
            headerSyncStatus.text = getString(R.string.sync_offline)
            headerSyncStatus.visibility = View.VISIBLE
            loginButton?.let { (it.parent as? View)?.visibility = View.VISIBLE }
            logoutButton?.let { (it.parent as? View)?.visibility = View.GONE }
        } else {
            headerSyncStatus.text = syncStatusManager.syncStatus.value ?: getString(R.string.sync_connected)
            updateAuthButtonVisibility()
        }

        loginButton?.setOnClickListener {
            // En modo invitado la sesión "existente" haría que
            // ServerConnectionActivity rebote de vuelta a MainActivity; se fuerza
            // mostrar la pantalla de configuración/login.
            navigateToServerConnection(forceConfig = true)
        }

        logoutButton?.setOnClickListener {
            performLogout()
        }
    }

    /**
     * Cierra sesión respaldando primero la información en el servidor. Los datos
     * locales solo se borran si el respaldo se confirmó; si falla, se avisa al
     * usuario y se le deja decidir.
     */
    private fun performLogout() {
        drawerLayout.closeDrawer(GravityCompat.START)
        val owner = sessionManager.currentOwner()
        val progress = androidx.appcompat.app.AlertDialog.Builder(this)
            .setMessage(R.string.backup_in_progress)
            .setCancelable(false)
            .create()
        progress.show()
        lifecycleScope.launch {
            val result = dev.zihowl.dog.data.backup.BackupManager(this@MainActivity, repository, sessionManager)
                .uploadBackup(owner)
            progress.dismiss()
            when (result) {
                is dev.zihowl.dog.data.backup.BackupManager.Result.Success,
                is dev.zihowl.dog.data.backup.BackupManager.Result.Empty ->
                    finalizeLogout(owner)
                is dev.zihowl.dog.data.backup.BackupManager.Result.Error ->
                    showBackupFailedDialog(owner)
            }
        }
    }

    private fun showBackupFailedDialog(owner: String) {
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(R.string.logout_backup_failed_title)
            .setMessage(R.string.logout_backup_failed_message)
            .setCancelable(false)
            .setPositiveButton(R.string.logout_retry) { _, _ -> performLogout() }
            .setNegativeButton(R.string.logout_force) { _, _ -> finalizeLogout(owner) }
            .setNeutralButton(R.string.cancel, null)
            .show()
    }

    private fun finalizeLogout(owner: String) {
        lifecycleScope.launch {
            // Da de baja el token FCM ANTES de borrar el accessToken, para que
            // este dispositivo no siga recibiendo pushes de la cuenta saliente.
            unregisterFcmTokenForLogout()

            repository.deleteByOwner(owner)
            // Como `deleteByOwner` borra `official_blocks`, hay que limpiar la
            // flag de bootstrap del syncer: si no, al volver a iniciar sesión
            // con la misma cuenta el snapshot previo sería vacío con la flag
            // puesta y todas las materias del servidor se anunciarían como
            // "Materia añadida".
            sessionManager.clearScheduleSyncedFor(owner)
            // Limpia la sesión conservando el servidor configurado.
            sessionManager.isLoggedIn = false
            sessionManager.accessToken = null
            sessionManager.tokenExpiresAt = 0L
            sessionManager.accountKey = null
            sessionManager.backupKeyBase64 = null
            sessionManager.username = "Alumno"
            sessionManager.accountUsername = null
            sessionManager.selectedGroupId = -1
            sessionManager.selectedSubgroupId = -1
            sessionManager.scheduleConfigJson = null
            sessionManager.lastBackupAt = 0L
            sessionManager.registeredFcmToken = null
            sessionManager.pendingFcmToken = null
            navigateToServerConnection()
        }
    }

    /**
     * Da de baja en el backend el token FCM actual y fuerza la rotación local,
     * para que la siguiente sesión (misma u otra cuenta) reciba un token limpio
     * y se registre como tal. Sin esto, el dispositivo sigue ligado a la cuenta
     * anterior en `device_tokens` y los pushes siguen llegando.
     */
    private suspend fun unregisterFcmTokenForLogout() {
        val baseUrl = sessionManager.serverBaseUrl
        val accessToken = sessionManager.accessToken
        val token = sessionManager.registeredFcmToken ?: sessionManager.pendingFcmToken
        if (!baseUrl.isNullOrBlank() && !accessToken.isNullOrBlank() && !token.isNullOrBlank()) {
            runCatching {
                dev.zihowl.dog.data.remote.CollaborationClient()
                    .unregisterDeviceToken(baseUrl, accessToken, token)
            }
        }
        runCatching {
            com.google.firebase.messaging.FirebaseMessaging.getInstance().deleteToken()
        }
    }

    private fun navigateToServerConnection(forceConfig: Boolean = false) {
        val intent = Intent(this, dev.zihowl.dog.ui.serverconnection.ServerConnectionActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        if (forceConfig) {
            intent.putExtra(
                dev.zihowl.dog.ui.serverconnection.ServerConnectionActivity.EXTRA_FORCE_CONFIG,
                true
            )
        }
        startActivity(intent)
        finish()
    }

    private fun updateAuthButtonVisibility() {
        if (sessionManager.isGuestMode) return
        val navigationView = findViewById<NavigationView>(R.id.nav_view)
        val loginButton = navigationView.findViewById<View?>(R.id.nav_login_button)
        val logoutButton = navigationView.findViewById<View?>(R.id.nav_logout_button)

        loginButton?.let { (it.parent as? View)?.visibility = if (sessionManager.isLoggedIn) View.GONE else View.VISIBLE }
        logoutButton?.let { (it.parent as? View)?.visibility = if (sessionManager.isLoggedIn) View.VISIBLE else View.GONE }
    }

    override fun onDestroy() {
        super.onDestroy()
        // syncStatusManager es un singleton de proceso: su NetworkCallback no
        // se desregistra aquí, vive mientras viva el proceso. El listener de
        // esta Activity sí se quita para no fugar la referencia.
        if (::syncStatusManager.isInitialized) {
            syncStatusManager.removeOnNetworkAvailableListener(onNetworkAvailable)
        }
        realtimeClient?.stop()
        realtimeClient = null
    }

    /**
     * Si el arranque detectó una BD local corrupta, muestra una Snackbar
     * explicativa una sola vez. Los datos no se pierden: el archivo original
     * queda en cuarentena y, con sesión iniciada, BackupManager restaura
     * automáticamente desde la nube en el próximo sync.
     */
    private fun maybeShowDbRecoveryNotice() {
        val ts = sessionManager.lastCorruptionAt
        if (ts <= 0L) return
        sessionManager.lastCorruptionAt = 0L
        val message = if (sessionManager.currentOwner() == SessionManager.GUEST_KEY) {
            "Detectamos un problema con tu base de datos local. Se hizo una copia de seguridad antes de reconstruirla. Puedes importar un respaldo desde Ajustes."
        } else {
            "Detectamos un problema con tu base de datos local. Se hizo una copia de seguridad y tus datos se restaurarán automáticamente desde la nube."
        }
        com.google.android.material.snackbar.Snackbar.make(
            contentMainView,
            message,
            com.google.android.material.snackbar.Snackbar.LENGTH_INDEFINITE
        ).setAction("Entendido") { /* dismiss */ }.show()
    }
}
