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
    }
}

private enum class Tab(val label: String, val icon: ImageVector) {
    NEARBY("Perto", Icons.Filled.NearMe),
    ASK("Perguntar", Icons.Filled.QuestionAnswer),
    FAVORITES("Favoritos", Icons.Filled.Star),
    LINES("Linhas", Icons.Filled.DirectionsBus),
}

@OptIn(ExperimentalMaterial3Api::class)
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
    // Pedido de "pergunta" vindo de outro ecrã (ex.: botão de um habitual)
    var pendingQuestion by remember { mutableStateOf<String?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("TUT Torres Vedras") },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    titleContentColor = MaterialTheme.colorScheme.onPrimary,
                ),
            )
        },
        bottomBar = {
            NavigationBar {
                Tab.entries.forEach { t ->
                    NavigationBarItem(
                        selected = tab == t, onClick = { tab = t },
                        icon = { Icon(t.icon, contentDescription = t.label) },
                        label = { Text(t.label) },
                    )
                }
            }
        },
    ) { padding ->
        val mod = Modifier.padding(padding)
        when (tab) {
            Tab.NEARBY -> NearbyScreen(vm, requestLocation, mod)
            Tab.ASK -> AskScreen(vm, pendingQuestion, { pendingQuestion = null }, mod)
            Tab.FAVORITES -> FavoritesScreen(vm, requestLocation, onAsk = { pendingQuestion = it; tab = Tab.ASK }, modifier = mod)
            Tab.LINES -> LinesScreen(vm, mod)
        }
    }
}
