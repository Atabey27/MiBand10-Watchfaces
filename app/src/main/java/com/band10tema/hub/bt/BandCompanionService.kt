package com.band10tema.hub.bt

import android.companion.AssociationInfo
import android.companion.CompanionDeviceService
import android.os.Build
import androidx.annotation.RequiresApi

/**
 * Official Android CompanionDeviceService for Xiaomi Smart Band 10.
 *
 * Gives Band 10 Tema Hub the same OS-level companion priority and instant
 * presence wake-up (`onDeviceAppeared`) that official watch apps use on HyperOS,
 * firing a 0ms SPP/Channel-5 snipe whenever the band reappears.
 */
@RequiresApi(Build.VERSION_CODES.S)
class BandCompanionService : CompanionDeviceService() {

    override fun onDeviceAppeared(associationInfo: AssociationInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val addr = associationInfo.deviceMacAddress?.toString().orEmpty()
            handleAppeared(addr)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onDeviceAppeared(address: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            handleAppeared(address)
        }
    }

    override fun onDeviceDisappeared(associationInfo: AssociationInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val addr = associationInfo.deviceMacAddress?.toString().orEmpty()
            BandSessionManager.log("🏅 Eşlikçi: bileklik menzilden çıktı ($addr)", LogLevel.INFO)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onDeviceDisappeared(address: String) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            BandSessionManager.log("🏅 Eşlikçi: bileklik menzilden çıktı ($address)", LogLevel.INFO)
        }
    }

    private fun handleAppeared(rawAddr: String) {
        BandSessionManager.init(applicationContext)
        val addr = rawAddr.ifBlank { BandSessionManager.targetDeviceAddress }
        if (addr.isBlank()) return
        val st = BandSessionManager.state.value
        if (BandSessionManager.userRequestedDisconnect || !st.miFitnessGuardEnabled) return
        if (st.connectionState == ConnectionState.CONNECTED) return

        BandSessionManager.log("🏅 Eşlikçi: bileklik göründü ($addr) — 0ms hızlı bağlantı!", LogLevel.OK)
        BandConnectionService.triggerImmediateSnipe(applicationContext, addr)
    }
}
