package dev.zihowl.dog.ui.notifications

import android.os.Bundle
import android.text.format.DateUtils
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt
import androidx.fragment.app.Fragment
import androidx.lifecycle.ViewModelProvider
import dev.zihowl.dog.R
import dev.zihowl.dog.data.model.Notification
import dev.zihowl.dog.data.model.SharedTaskInbox
import dev.zihowl.dog.data.remote.CollaborationClient
import dev.zihowl.dog.ui.sharedtasks.SharedTasksViewModel
import kotlinx.coroutines.launch

/**
 * Bandeja unificada de "notificaciones" en dos pestañas:
 *
 * 1. **Notificaciones**: avisos persistidos de cambios de horario/salón/docente
 *    y eventos colaborativos (RQF-APP-27/28/29). Solo lectura + descartar.
 * 2. **Tareas compartidas**: bandeja accionable de tareas compartidas
 *    (RQF-APP-45/46/47) con recibidas (aceptar/rechazar/descartar) y enviadas
 *    (recordar/descartar).
 *
 * El acceso desde una notificación push de tipo `TASK_SHARED` debe llegar a la
 * pestaña 2 directamente; el resto a la 1.
 */
class NotificationsFragment : Fragment() {

    private val notificationsHolder = mutableStateOf<List<Notification>>(emptyList())
    private val inboxHolder = mutableStateOf<List<SharedTaskInbox>>(emptyList())
    private val outboxHolder = mutableStateOf<List<CollaborationClient.OutboxItem>>(emptyList())
    private val previewsHolder =
        mutableStateOf<Map<String, SharedTasksViewModel.TaskPreview>>(emptyMap())
    private val loadingHolder = mutableStateOf(false)
    private var sharedVmRef: SharedTasksViewModel? = null

    override fun onResume() {
        super.onResume()
        sharedVmRef?.refresh()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val notificationsVm = ViewModelProvider(this)[NotificationsViewModel::class.java]
        val sharedVm = ViewModelProvider(this)[SharedTasksViewModel::class.java]
        sharedVmRef = sharedVm

        notificationsVm.notifications.observe(viewLifecycleOwner) { list ->
            notificationsHolder.value = list ?: emptyList()
        }
        notificationsVm.markAllRead()

        sharedVm.inbox.observe(viewLifecycleOwner) { inboxHolder.value = it ?: emptyList() }
        sharedVm.outbox.observe(viewLifecycleOwner) { outboxHolder.value = it ?: emptyList() }
        sharedVm.previews.observe(viewLifecycleOwner) {
            previewsHolder.value = it ?: emptyMap()
        }
        sharedVm.loading.observe(viewLifecycleOwner) { loadingHolder.value = it ?: false }
        sharedVm.message.observe(viewLifecycleOwner) { msg ->
            if (!msg.isNullOrBlank()) {
                Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
                sharedVm.consumeMessage()
            }
        }
        sharedVm.refresh()

        val initialTab = arguments?.getInt(ARG_INITIAL_TAB, 0)?.coerceIn(0, 1) ?: 0

        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                val isDark = (resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                androidx.compose.material3.MaterialTheme(
                    colorScheme = if (isDark) darkColorScheme() else lightColorScheme()
                ) {
                    InboxTabsScreen(
                        initialTab = initialTab,
                        notifications = notificationsHolder.value,
                        sharedInbox = inboxHolder.value,
                        sharedOutbox = outboxHolder.value,
                        previews = previewsHolder.value,
                        unreadCount = notificationsHolder.value.count { !it.isRead },
                        pendingSharedCount = inboxHolder.value.count {
                            it.status == SharedTaskInbox.STATUS_PENDING
                        },
                        onDismissNotification = notificationsVm::dismiss,
                        onRestoreNotification = notificationsVm::restore,
                        onClearAllNotifications = notificationsVm::clearAll,
                        onRespond = sharedVm::respond,
                        onRemind = sharedVm::sendReminder,
                        onDismissShared = sharedVm::dismiss
                    )
                }
            }
        }
    }

    companion object {
        const val ARG_INITIAL_TAB = "initial_tab"
        const val TAB_NOTIFICATIONS = 0
        const val TAB_SHARED_TASKS = 1

        fun newInstance(initialTab: Int = TAB_NOTIFICATIONS): NotificationsFragment =
            NotificationsFragment().apply {
                arguments = Bundle().apply { putInt(ARG_INITIAL_TAB, initialTab) }
            }
    }
}

@Composable
private fun InboxTabsScreen(
    initialTab: Int,
    notifications: List<Notification>,
    sharedInbox: List<SharedTaskInbox>,
    sharedOutbox: List<CollaborationClient.OutboxItem>,
    previews: Map<String, SharedTasksViewModel.TaskPreview>,
    unreadCount: Int,
    pendingSharedCount: Int,
    onDismissNotification: (Notification) -> Unit,
    onRestoreNotification: (Notification) -> Unit,
    onClearAllNotifications: () -> Unit,
    onRespond: (SharedTaskInbox, Boolean) -> Unit,
    onRemind: (String, CollaborationClient.RecipientStatus) -> Unit,
    onDismissShared: (String) -> Unit
) {
    val pagerState = rememberPagerState(initialPage = initialTab) { 2 }
    val scope = rememberCoroutineScope()

    Column(modifier = Modifier.fillMaxSize()) {
        TabRow(selectedTabIndex = pagerState.currentPage) {
            Tab(
                selected = pagerState.currentPage == 0,
                onClick = { scope.launch { pagerState.animateScrollToPage(0) } },
                text = { TabLabel("Notificaciones", showDot = unreadCount > 0) }
            )
            Tab(
                selected = pagerState.currentPage == 1,
                onClick = { scope.launch { pagerState.animateScrollToPage(1) } },
                text = { TabLabel("Tareas compartidas", showDot = pendingSharedCount > 0) }
            )
        }
        HorizontalPager(
            state = pagerState,
            modifier = Modifier.fillMaxSize()
        ) { page ->
            when (page) {
                0 -> NotificationsScreen(
                    items = notifications,
                    onDismiss = onDismissNotification,
                    onRestore = onRestoreNotification,
                    onClearAll = onClearAllNotifications
                )
                1 -> SharedTasksScreen(
                    inbox = sharedInbox,
                    outbox = sharedOutbox,
                    previews = previews,
                    onRespond = onRespond,
                    onRemind = onRemind,
                    onDismiss = onDismissShared
                )
            }
        }
    }
}

@Composable
private fun TabLabel(text: String, showDot: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = text)
        if (showDot) {
            Spacer(Modifier.size(6.dp))
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .offset(y = (-6).dp)
                    .background(Color(0xFFE53935), CircleShape)
            )
        }
    }
}

@Composable
private fun NotificationsScreen(
    items: List<Notification>,
    onDismiss: (Notification) -> Unit,
    onRestore: (Notification) -> Unit,
    onClearAll: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val dismissWithUndo: (Notification) -> Unit = { notification ->
        onDismiss(notification)
        scope.launch {
            val result = snackbarHostState.showSnackbar(
                message = "Notificación descartada",
                actionLabel = "Deshacer",
                duration = SnackbarDuration.Short
            )
            if (result == SnackbarResult.ActionPerformed) onRestore(notification)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = Color.Transparent
    ) { padding ->
        if (items.isEmpty()) {
            Box(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No tienes notificaciones.\nTe avisaremos cuando cambie el salón, " +
                        "horario o docente de tus materias.",
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(32.dp)
                )
            }
            return@Scaffold
        }
        Column(modifier = Modifier.fillMaxSize().padding(padding)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onClearAll) { Text("Borrar todas") }
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(items, key = { it.id }) { notification ->
                    SwipeableNotification(notification, dismissWithUndo)
                }
            }
        }
    }
}

@Composable
private fun SwipeableNotification(
    notification: Notification,
    onDismiss: (Notification) -> Unit
) {
    val scope = rememberCoroutineScope()
    val offsetX = remember { Animatable(0f) }
    var width by remember { mutableStateOf(1) }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .onSizeChanged { width = it.width.coerceAtLeast(1) }
            .pointerInput(notification.id) {
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var totalDx = 0f
                    var totalDy = 0f
                    var claimed = false
                    var rejected = false
                    while (!rejected) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            if (claimed) {
                                scope.launch {
                                    if (offsetX.value >= width * 0.5f) {
                                        offsetX.animateTo(width.toFloat())
                                        onDismiss(notification)
                                    } else {
                                        offsetX.animateTo(0f)
                                    }
                                }
                            }
                            break
                        }
                        val delta = change.positionChange()
                        if (!claimed) {
                            totalDx += delta.x
                            totalDy += delta.y
                            if (abs(totalDy) > touchSlop && abs(totalDy) > abs(totalDx)) {
                                rejected = true
                                break
                            }
                            if (totalDx > touchSlop && abs(totalDx) > abs(totalDy)) {
                                claimed = true
                                change.consume()
                                scope.launch { offsetX.snapTo(totalDx) }
                            } else if (totalDx < -touchSlop) {
                                rejected = true
                                break
                            }
                        } else {
                            val newValue = (offsetX.value + delta.x).coerceAtLeast(0f)
                            scope.launch { offsetX.snapTo(newValue) }
                            change.consume()
                        }
                    }
                }
            }
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .background(Color(0xFFB00020), RoundedCornerShape(14.dp))
                .padding(horizontal = 20.dp),
            contentAlignment = Alignment.CenterStart
        ) {
            Text(
                text = "Descartar",
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        }
        Box(
            modifier = Modifier.offset { IntOffset(offsetX.value.roundToInt(), 0) }
        ) {
            NotificationCard(notification)
        }
    }
}

@Composable
private fun NotificationCard(notification: Notification) {
    val accent = when (notification.type) {
        Notification.TYPE_ROOM -> Color(0xFF1E88E5)
        Notification.TYPE_TEACHER -> Color(0xFF8E24AA)
        Notification.TYPE_ADDED -> Color(0xFF43A047)
        Notification.TYPE_REMOVED -> Color(0xFFE53935)
        else -> Color(0xFFFB8C00)
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Row(modifier = Modifier.padding(dimensionResource(R.dimen.card_padding))) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .background(accent, CircleShape)
            )
            Spacer(Modifier.size(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = notification.title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (notification.isRead) FontWeight.Normal
                        else FontWeight.Bold
                    )
                    if (!notification.isRead) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(accent, CircleShape)
                        )
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(
                    text = notification.body,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = DateUtils.getRelativeTimeSpanString(
                        notification.timestamp,
                        System.currentTimeMillis(),
                        DateUtils.MINUTE_IN_MILLIS
                    ).toString(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
