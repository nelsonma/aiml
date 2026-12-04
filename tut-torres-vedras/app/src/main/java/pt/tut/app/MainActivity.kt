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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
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

    override fun onStop() {
        vm.onBackground()
        super.onStop()
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    MAP("Mapa", Icons.Filled.Map),
    MISSIONS("Missões", Icons.Filled.EmojiEvents),
    MORE("Mais", Icons.Filled.Menu),
}

/** Ecrãs secundários dentro de "Mais". */
private enum class More(val label: String, val icon: ImageVector) {
    NEARBY("Paragens perto (lista)", Icons.Filled.NearMe),
    FAVORITES("Favoritos e habituais", Icons.Filled.Star),
    LINES("Linhas e definições", Icons.Filled.DirectionsBus),
}

@Composable
fun TutApp(vm: TutViewModel) {
    var tab by rememberSaveable { mutableStateOf(Tab.MAP) }
    var more by rememberSaveable { mutableStateOf<More?>(null) }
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

    val profile by vm.profile.collectAsState()
    val outcome by vm.outcome.collectAsState()
    val toast by vm.toast.collectAsState()
    val now by vm.now.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(toast) { toast?.let { snackbar.showSnackbar(it); vm.consumeToast() } }
    var showBirthday by remember { mutableStateOf(false) }
    LaunchedEffect(profile, now.toLocalDate()) { if (vm.shouldShowBirthday()) showBirthday = true }

    CompositionLocalProvider(
        LocalStartMission provides { j, dest, deadline -> vm.startMission(j, dest, deadline); tab = Tab.MAP },
        LocalShowOnMap provides { j -> vm.showOnMap(j); tab = Tab.MAP },
    ) {
        Scaffold(
            topBar = { if (tab != Tab.MAP) GameHeader(vm) },
            snackbarHost = { SnackbarHost(snackbar) },
            bottomBar = {
                NavigationBar(containerColor = Neon.Surface) {
                    Tab.entries.forEach { t ->
                        NavigationBarItem(
                            selected = tab == t, onClick = { if (t == Tab.MORE && tab == Tab.MORE) more = null; tab = t },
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
            val data by vm.transit.collectAsState()
            when (tab) {
                Tab.MAP -> data?.let { d ->
                    MapHome(vm, d, requestLocation, onOpenMissions = { tab = Tab.MISSIONS },
                        modifier = Modifier.padding(bottom = padding.calculateBottomPadding()))
                } ?: Box(mod.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                Tab.MISSIONS -> MissionsScreen(vm, mod)
                Tab.MORE -> when (more) {
                    null -> MoreMenu(mod) { more = it }
                    else -> Column(mod) {
                        TextButton(onClick = { more = null }, modifier = Modifier.padding(start = 4.dp)) { Text("‹ ${more!!.label}") }
                        val m = Modifier.weight(1f)
                        when (more!!) {
                            More.NEARBY -> NearbyScreen(vm, requestLocation, m)
                            More.FAVORITES -> FavoritesScreen(vm, requestLocation, onGoTo = { p -> vm.requestMapTarget(p); tab = Tab.MAP }, modifier = m)
                            More.LINES -> LinesScreen(vm, m)
                        }
                    }
                }
            }
        }
    }

    val update by vm.update.collectAsState()
    val upState by vm.appUpdate.collectAsState()
    update?.let { u ->
        AlertDialog(
            onDismissRequest = vm::dismissUpdate,
            title = { Text("Nova versão ${u.versionName}") },
            text = {
                Column {
                    Text(u.notes.ifBlank { "Há uma versão nova da app." })
                    Spacer(Modifier.height(8.dp))
                    when (val st = upState) {
                        is AppUpdater.State.Downloading -> {
                            Text("A descarregar… ${(st.progress * 100).toInt()}%")
                            LinearProgressIndicator(progress = { st.progress }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp))
                        }
                        is AppUpdater.State.Ready -> Text("Pronta a instalar. O teu XP e conquistas mantêm-se." +
                            if (AppUpdater.canUpdateSilently(ctx)) "\nSe escolheres mais tarde, instala-se sozinha quando saíres da app." else "")
                        is AppUpdater.State.Installing -> Text("A instalar… a app vai fechar e atualizar.")
                        is AppUpdater.State.Failed -> Text(st.message, color = MaterialTheme.colorScheme.error)
                        AppUpdater.State.Idle -> Text("O teu XP e conquistas mantêm-se.")
                    }
                    Text("Cernio Labs", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                }
            },
            confirmButton = {
                TextButton(
                    enabled = upState !is AppUpdater.State.Downloading && upState !is AppUpdater.State.Installing,
                    onClick = { vm.installUpdate() },
                ) { Text("Instalar agora") }
            },
            dismissButton = { TextButton(onClick = vm::dismissUpdate) { Text("Mais tarde") } },
        )
    }

    if (!profile.onboarded) ProfileDialog(profile, onSave = { vm.saveProfile(it) }, onDismiss = null)
    outcome?.let { MissionCompleteDialog(it, vm::dismissOutcome) }
    if (showBirthday) BirthdayDialog(profile, now.toLocalDate()) { showBirthday = false; vm.birthdayShown() }
}

@Composable
private fun MoreMenu(modifier: Modifier, onOpen: (More) -> Unit) {
    Column(modifier.fillMaxSize().padding(12.dp)) {
        More.entries.forEach { m ->
            Card(Modifier.fillMaxWidth().padding(vertical = 5.dp).clickable { onOpen(m) }) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(m.icon, contentDescription = null, tint = Neon.Cyan)
                    Spacer(Modifier.width(14.dp))
                    Text(m.label, style = MaterialTheme.typography.titleMedium)
                }
            }
        }
    }
}
