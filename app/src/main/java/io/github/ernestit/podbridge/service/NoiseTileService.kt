package io.github.ernestit.podbridge.service

import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import io.github.ernestit.podbridge.R
import io.github.ernestit.podbridge.aap.Aap
import io.github.ernestit.podbridge.aap.NoiseMode
import io.github.ernestit.podbridge.model.PodsRepo

/** Quick settings tile that steps through the listening modes. */
class NoiseTileService : TileService() {

    override fun onStartListening() = refresh()

    override fun onClick() {
        val state = PodsRepo.state.value
        if (!state.controlConnected) {
            refresh()
            return
        }
        val order = buildList {
            add(NoiseMode.ANC)
            add(NoiseMode.TRANSPARENCY)
            add(NoiseMode.ADAPTIVE)
            if (state.allowOffMode == true) add(NoiseMode.OFF)
        }
        val next = order[(order.indexOf(state.noiseMode) + 1) % order.size]
        PodsRepo.send(Aap.setNoiseMode(next))
    }

    private fun refresh() {
        val tile = qsTile ?: return
        val state = PodsRepo.state.value
        tile.label = getString(R.string.tile_label)
        if (state.controlConnected) {
            tile.state = if (state.noiseMode == NoiseMode.OFF) Tile.STATE_INACTIVE else Tile.STATE_ACTIVE
            tile.subtitle = state.noiseMode?.label ?: ""
        } else {
            tile.state = Tile.STATE_UNAVAILABLE
            tile.subtitle = getString(R.string.tile_not_connected)
        }
        tile.updateTile()
    }
}
