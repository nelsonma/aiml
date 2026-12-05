package pt.tut.app

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/**
 * A app arranca? Estes testes existem porque a 2.10 foi publicada sem abrir: os testes do `core` não apanham erros
 * no arranque (ViewModel, Activity). Correm numa JVM com o Robolectric, sem telemóvel.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = StartupTest.TestApp::class)
class StartupTest {
    /** Nos testes o WorkManager não arranca sozinho: inicia-se aqui, antes do resto (como a TutApplication, agenda as sugestões). */
    class TestApp : Application() {
        override fun onCreate() {
            super.onCreate()
            WorkManagerTestInitHelper.initializeTestWorkManager(this, Configuration.Builder().setExecutor(SynchronousExecutor()).build())
            SuggestionWorker.schedule(this)
        }
    }

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    // Um erro numa corrotina não faz falhar o teste por si só (num telemóvel fecha a app): apanha-se aqui.
    private val crashes = java.util.Collections.synchronizedList(ArrayList<Throwable>())
    private var oldHandler: Thread.UncaughtExceptionHandler? = null
    @Before fun watchCrashes() {
        oldHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> crashes += e }
    }
    @After fun noCrashes() {
        Thread.setDefaultUncaughtExceptionHandler(oldHandler)
        crashes.firstOrNull()?.let { throw AssertionError("A app teria fechado com: $it", it) }
    }

    private fun idle(seconds: Long = 0) {
        if (seconds > 0) shadowOf(Looper.getMainLooper()).idleFor(seconds, TimeUnit.SECONDS)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test fun viewModelStarts() {
        val vm = TutViewModel(app)
        idle()
        Thread.sleep(1500)          // leitura dos horários noutra thread
        idle(2)
        assertNotNull("os horários foram lidos", vm.transit.value)
        vm.onForeground(true)
        idle(90)                    // passa pelos ciclos de 30 s e de 60 s
        assertNotNull(vm.live.value)
    }

    @Test fun mainActivityOpens() {
        ActivityScenario.launch(MainActivity::class.java).use { sc ->
            idle()
            Thread.sleep(1500)
            idle(5)
            sc.onActivity { assertNotNull(it) }
        }
    }

    /** Ida e volta pelo ViewModel: planear a ida para amanhã às 9h, ver as opções de volta e guardar a volta. */
    @Test fun roundTripIsPlannedAndSaved() {
        val vm = TutViewModel(app)
        idle(); Thread.sleep(1500); idle(2)
        val data = vm.transit.value!!
        val home = data.stops.getValue("HILAR"); val arena = data.stops.getValue("ARENA")
        LocationBus.location.value = android.location.Location("test").apply { latitude = home.lat; longitude = home.lon; accuracy = 5f; time = System.currentTimeMillis() }
        val go = vm.planTrip(arena.lat, arena.lon, "ARENA", null, 1, departAt = 9 * 60)!!
        val out = go.options.first { !it.isWalk }
        org.junit.Assert.assertTrue(out.leaveAt >= 9 * 60)
        val backAt = pt.tut.core.MapTrip.defaultReturn(out.arriveAt)
        val back = vm.planReturn(arena.lat, arena.lon, backAt, 1)!!
        org.junit.Assert.assertTrue(back.message, back.options.isNotEmpty() && back.options.all { it.leaveAt >= backAt })
        vm.savePlannedReturn("Arena Shopping", backAt, 1)
        val pr = vm.plannedReturn.value!!
        org.junit.Assert.assertEquals(java.time.LocalDate.now().toEpochDay() + 1, pr.epochDay)
        org.junit.Assert.assertEquals(backAt, pr.departAt)
        org.junit.Assert.assertEquals(home.lat, pr.toLat, 1e-9)
        // fica guardada no telemóvel
        org.junit.Assert.assertEquals(pr, UserStore.get(app).plannedReturn.value)
        vm.clearPlannedReturn()
        org.junit.Assert.assertNull(vm.plannedReturn.value)
    }
}
