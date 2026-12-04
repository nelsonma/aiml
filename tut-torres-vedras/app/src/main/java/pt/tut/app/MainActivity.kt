package pt.tut.app

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import pt.tut.app.ui.*

class MainActivity : ComponentActivity() {
    private val vm: TutViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { TutTheme { TutApp(vm) } }
    }

    override fun onResume() {
        super.onResume()
        vm.refreshLocation()
        vm.onForeground(true)
    }

    override fun onPause() {
        vm.onForeground(false)
        super.onPause()
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    NEARBY("Perto", Icons.Filled.NearMe),
    ASK("Perguntar", Icons.Filled.QuestionAnswer),
    MISSIONS("Missões", Icons.Filled.EmojiEvents),
    FAVORITES("Favoritos", Icons.Filled.Star),
    LINES("Linhas", Icons.Filled.DirectionsBus),
}

@Composable
fun TutApp(vm: TutViewModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.NEARBY) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        vm.refreshLocation()
    }
    val requestLocation = {
        permLauncher.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }
    // Pede autorização para notificações (Android 13+) uma vez, se os avisos estiverem ligados
    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    val notifEnabled by vm.notificationsEnabled.collectAsState()
    val ctx = LocalContext.current
    LaunchedEffect(notifEnabled) {
        if (notifEnabled && Build.VERSION.SDK_INT >= 33 && !Notifier.canNotify(ctx)) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
    // Pedido de "pergunta" vindo de outro ecrã (ex.: botão de um sítio)
    var pendingQuestion by remember { mutableStateOf<String?>(null) }

    val profile by vm.profile.collectAsState()
    val outcome by vm.outcome.collectAsState()
    val toast by vm.toast.collectAsState()
    val now by vm.now.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(toast) { toast?.let { snackbar.showSnackbar(it); vm.consumeToast() } }
    var showBirthday by remember { mutableStateOf(false) }
    LaunchedEffect(profile, now.toLocalDate()) { if (vm.shouldShowBirthday()) showBirthday = true }

    CompositionLocalProvider(
        LocalStartMission provides { j, dest, deadline -> vm.startMission(j, dest, deadline); tab = Tab.MISSIONS },
        LocalShowOnMap provides { j -> vm.showOnMap(j); tab = Tab.NEARBY },
    ) {
        Scaffold(
            topBar = { GameHeader(vm) },
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                NavigationBar(containerColor = Neon.Surface) {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t, onClick = { tab = t },
                            icon = { Icon(t.icon, contentDescription = t.label) },
                            label = { Text(t.label, maxLines = 1) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = Neon.Night, indicatorColor = Neon.Cyan,
                                selectedTextColor = Neon.Cyan,
                            ),
                        )
                    }
                }
            },
        ) { padding ->
            val mod = Modifier.padding(padding)
            when (tab) {
                Tab.NEARBY -> NearbyScreen(vm, requestLocation, mod)
                Tab.ASK -> AskScreen(vm, pendingQuestion, { pendingQuestion = null }, mod)
                Tab.MISSIONS -> MissionsScreen(vm, mod)
                Tab.FAVORITES -> FavoritesScreen(vm, requestLocation, onAsk = { pendingQuestion = it; tab = Tab.ASK }, modifier = mod)
                Tab.LINES -> LinesScreen(vm, mod)
            }
        }
    }

    val update by vm.update.collectAsState()
    update?.let { u ->
        AlertDialog(
            onDismissRequest = vm::dismissUpdate,
            title = { Text("Nova versão ${u.versionName}") },
            text = { Text((u.notes.ifBlank { "Há uma versão nova da app." }) +
                "\n\nInstala por cima: o teu XP e conquistas mantêm-se.") },
            confirmButton = {
                TextButton(onClick = {
                    vm.dismissUpdate()
                    runCatching { ctx.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u.apkUrl))) }
                }) { Text("Atualizar") }
            },
            dismissButton = { TextButton(onClick = vm::dismissUpdate) { Text("Mais tarde") } },
        )
    }

    if (!profile.onboarded) ProfileDialog(profile, onSave = { vm.saveProfile(it) }, onDismiss = null)
    outcome?.let { MissionCompleteDialog(it, vm::dismissOutcome) }
    if (showBirthday) BirthdayDialog(profile, now.toLocalDate()) { showBirthday = false; vm.birthdayShown() }
}
