package pl.sp8mb.owrx.ui.vm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import pl.sp8mb.owrx.cell.CellRepository
import pl.sp8mb.owrx.cell.CellTech
import pl.sp8mb.owrx.session.OwrxSession
import pl.sp8mb.owrx.session.RadioConfig
import javax.inject.Inject

@HiltViewModel
class CellViewModel @Inject constructor(
    val repo: CellRepository,
    private val session: OwrxSession,
) : ViewModel() {

    val modes = session.modes
    val message = MutableStateFlow<String?>(null)
    private var tuneJob: Job? = null

    val currentMod: StateFlow<String?> = combine(session.radioConfig, session.desired) { cfg, des ->
        des.mod ?: cfg.startMod
    }.stateIn(viewModelScope, SharingStarted.Eagerly, session.desired.value.mod ?: session.radioConfig.value.startMod)

    fun enable(tech: CellTech) = apply(tech, null)

    /** Dostrój do komórki z historii; poza bieżącym pasmem przełącz na znany profil, który ją obejmuje. */
    fun tune(tech: CellTech, freqHz: Long) {
        message.value = null
        tuneJob?.cancel()
        if (session.radioConfig.value.covers(freqHz)) {
            apply(tech, freqHz)
            return
        }
        val profile = session.profileRanges.value.entries.firstOrNull { (_, r) ->
            freqHz in (r.first - r.second / 2)..(r.first + r.second / 2)
        }?.key
        if (profile == null) {
            message.value = "Częstotliwość poza bieżącym pasmem — wybierz odpowiedni profil"
            return
        }
        session.selectProfile(profile)
        tuneJob = viewModelScope.launch {
            val cfg = withTimeoutOrNull(15_000) { session.radioConfig.first { it.covers(freqHz) } }
            if (cfg != null) apply(tech, freqHz) else message.value = "Nie udało się przełączyć profilu"
        }
    }

    private fun apply(tech: CellTech, freqHz: Long?) {
        val info = session.modes.value.firstOrNull { it.modulation == tech.mod }
        if (info == null) {
            message.value = "Ten serwer nie ma trybu ${tech.name}"
            return
        }
        val center = session.radioConfig.value.centerFreq
        session.setDsp(
            offsetFreq = if (freqHz != null && center != null) (freqHz - center).toInt() else null,
            mod = tech.mod, lowCut = info.lowCut, highCut = info.highCut,
        )
    }

    private fun RadioConfig.covers(freqHz: Long): Boolean {
        val c = centerFreq ?: return false
        val half = (sampRate ?: return false) / 2
        return freqHz in (c - half)..(c + half)
    }
}
