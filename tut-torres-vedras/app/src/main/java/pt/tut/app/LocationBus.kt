package pt.tut.app

import android.location.Location
import kotlinx.coroutines.flow.MutableStateFlow
import pt.tut.core.MissionOutcome

/** Localização e eventos partilhados entre a app e o serviço de seguimento GPS. */
object LocationBus {
    val location = MutableStateFlow<Location?>(null)
    /** Missão concluída automaticamente pelo serviço (a app mostra o "Missão cumprida"). */
    val outcome = MutableStateFlow<MissionOutcome?>(null)
    val trackingActive = MutableStateFlow(false)

    /** Aceita uma posição nova se for melhor ou mais recente do que a atual. */
    fun offer(l: Location) {
        val cur = location.value
        if (cur == null || l.time - cur.time > 15_000 || l.accuracy <= cur.accuracy + 10 || l.provider == cur.provider) {
            location.value = l
        }
    }
}
