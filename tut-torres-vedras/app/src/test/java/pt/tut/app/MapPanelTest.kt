package pt.tut.app

import android.Manifest
import android.app.Application
import android.location.Location
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import pt.tut.core.Geo
import pt.tut.core.SavedPlace
import java.util.concurrent.TimeUnit

/**
 * O painel de viagem do mapa abre e a "Ida e volta" funciona, no ecrã a sério (JVM com o Robolectric).
 * Lê e toca diretamente na árvore de semântica do Compose: as regras de teste habituais ficam à espera para sempre,
 * porque o mapa está sempre a pedir imagens (sem rede, nos testes).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = StartupTest.TestApp::class, qualifiers = "w411dp-h891dp-xxhdpi")
class MapPanelTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var root: View

    private fun step(ms: Long = 200) { shadowOf(Looper.getMainLooper()).idleFor(ms, TimeUnit.MILLISECONDS) }
    private fun composeRoots(v: View, out: MutableList<ViewRootForTest> = ArrayList()): List<ViewRootForTest> {
        if (v is ViewRootForTest) out += v
        if (v is ViewGroup) for (i in 0 until v.childCount) composeRoots(v.getChildAt(i), out)
        return out
    }
    private fun nodes(): List<SemanticsNode> = composeRoots(root).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
    private fun SemanticsNode.texts() = config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
    private fun allTexts() = nodes().flatMap { it.texts() }
    private fun has(text: String) = allTexts().any { text in it }
    private fun click(text: String) {
        val n = nodes().first { n -> n.texts().any { text in it } && n.config.getOrNull(SemanticsActions.OnClick) != null }
        n.config[SemanticsActions.OnClick].action!!.invoke()
        step()
    }
    private fun until(what: String, cond: () -> Boolean) {
        repeat(150) { if (cond()) return; step(); Thread.sleep(10) }
        throw AssertionError("Não aconteceu: $what. No ecrã: ${allTexts()}")
    }

    @Test fun roundTripInTheTripPanel() {
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        val crashes = java.util.Collections.synchronizedList(ArrayList<Throwable>())
        val old = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crashes += e }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { sc ->
                lateinit var vm: TutViewModel
                sc.onActivity { root = it.window.decorView; vm = ViewModelProvider(it)[TutViewModel::class.java] }
                until("ler os horários") { vm.transit.value != null }
                val data = vm.transit.value!!
                val term = data.stops.getValue("TERM")
                LocationBus.location.value = Location("test").apply { latitude = term.lat; longitude = term.lon; accuracy = 5f; time = System.currentTimeMillis() }
                // um destino a 10–20 min a pé do Terminal: há sempre pelo menos a opção de ir a pé, a qualquer hora
                val dest = data.stops.values.filter { Geo.distanceMeters(term.lat, term.lon, it.lat, it.lon) in 700.0..1100.0 }.minByOrNull { it.id }!!
                vm.requestMapTarget(SavedPlace("t", "Destino de teste", dest.id))
                until("abrir o painel com a ida e volta") { has("↩ Ida e volta") }
                assertTrue(has("⏰ Sair às…") && has("⏰ Chegar às…") && has("Sair agora"))
                click("↩ Ida e volta")
                until("mostrar a hora da volta") { has("Voltar às") }
                until("mostrar as opções de volta") { has("Volta: sair de Destino de teste") }
                println("=== PAINEL ===\n" + allTexts().joinToString("\n") { "   | $it" } + "\n=== FIM ===")
                click("✓ OK")   // conforme a hora, começa a missão ou só fixa o percurso a pé; em ambos guarda a volta
                until("guardar a volta") { vm.plannedReturn.value != null }
                val pr = vm.plannedReturn.value!!
                assertTrue(pr.fromName == "Destino de teste" && pr.toLat == term.lat)
                // a volta é para hoje: sem missão nem painel aberto, o mapa mostra a barra da volta, que abre as opções de regresso
                vm.cancelMission(); step()
                if (has("Terminar")) click("Terminar")
                until("mostrar a barra da volta") { has("↩ Volta de Destino de teste") }
                click("Ver opções")
                until("abrir o painel da volta") { has("📍 Volta") }
                assertTrue("no painel da volta não se oferece outra ida e volta", !has("↩ Ida e volta"))
                assertTrue("a volta sai à hora guardada: ${allTexts()}", has("Sair às ${pt.tut.core.formatTime(pr.departAt)}"))
                println("=== VOLTA ===\n" + allTexts().joinToString("\n") { "   | $it" } + "\n=== FIM2 ===")
                click("✕"); step()
                vm.clearPlannedReturn(); step()
                assertTrue(!has("↩ Volta de"))
            }
        } finally { Thread.setDefaultUncaughtExceptionHandler(old) }
        crashes.firstOrNull()?.let { throw AssertionError("A app teria fechado com: $it", it) }
    }
}
