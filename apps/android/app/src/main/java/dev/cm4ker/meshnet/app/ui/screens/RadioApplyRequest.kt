package dev.cm4ker.meshnet.app.ui.screens

import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus

internal data class ModemParams(val frequencyKhz: Int, val bandwidthHz: Int, val sf: Int, val cr: Int)

internal enum class RadioReadback { UNVERIFIED, DIFFERENT, MATCH }

internal data class RadioApplyRequest(
    val modem: ModemParams?,
    val tx: Int?,
    val repeat: Boolean?,
    val hash: Int?,
    val previousSelfReads: Long,
    val previousDeviceReads: Long
) {
    fun outcome(snapshot: SessionSnapshot): RadioReadback {
        if (snapshot.status != SessionStatus.READY) return RadioReadback.UNVERIFIED
        val needSelf = modem != null || tx != null
        val needDevice = repeat != null || hash != null
        val haveSelf = snapshot.radioSelfReads > previousSelfReads
        val haveDevice = snapshot.radioDeviceReads > previousDeviceReads
        val self = snapshot.selfInfo
        val device = snapshot.deviceInfo
        if (needSelf && haveSelf && self != null) {
            if (modem != null && (modem.frequencyKhz.toLong() != self.frequencyKhz ||
                    modem.bandwidthHz.toLong() != self.bandwidthHz ||
                    modem.sf != self.spreadingFactor || modem.cr != self.codingRate)) return RadioReadback.DIFFERENT
            if (tx != null && tx != self.txPower) return RadioReadback.DIFFERENT
        }
        if (needDevice && haveDevice && device != null) {
            if (repeat != null && device.repeatEnabled != null && repeat != device.repeatEnabled) return RadioReadback.DIFFERENT
            if (hash != null && device.pathHashMode != null && hash != device.pathHashMode) return RadioReadback.DIFFERENT
        }
        // Older firmware may answer DEVICE_QUERY without the optional repeat/hash bytes.
        if (needSelf && (!haveSelf || self == null) ||
            needDevice && (!haveDevice || device == null || repeat != null && device.repeatEnabled == null ||
                hash != null && device.pathHashMode == null)) return RadioReadback.UNVERIFIED
        return RadioReadback.MATCH
    }
}
