package com.tlk.racing.hardware

data class EcuTelemetryData(
    val ecuModel: String? = null,
    val rpm: Int? = null,
    val speedKmh: Int? = null,
    val tpsPercent: Float? = null,
    val injectorMs: Float? = null,
    val ignitionDeg: Float? = null,
    val coolantTempC: Float? = null,
    val batteryVolt: Float? = null,
    val fuelCutActive: Boolean? = null,
    val dtcCodes: List<String> = emptyList()
)

object EcuCommands {
    // คำสั่งมาตรฐานสำหรับส่งไปขอค่าสด / สแกนโค้ด / ลบโค้ด / กู้กล่อง (ปรับเฟรมตามเฟิร์มแวร์บอร์ด TLK จริง)
    val READ_LIVE_DATA = byteArrayOf(0x72, 0x05, 0x00, 0xF0.toByte(), 0x99.toByte())
    val READ_DTC = byteArrayOf(0x72, 0x05, 0x00, 0xF1.toByte(), 0x9A.toByte())
    val CLEAR_DTC = byteArrayOf(0x72, 0x05, 0x00, 0xF2.toByte(), 0x9B.toByte())
    val RECOVERY_PING = byteArrayOf(0x72, 0x05, 0x00, 0xFF.toByte(), 0xA8.toByte())
}

object EcuProtocolParser {

    fun parseLivePacket(bytes: ByteArray): EcuTelemetryData? {
        if (bytes.size < 12) return null
        if ((bytes[0].toInt() and 0xFF) != 0x72) return null

        val rpm = ((bytes[1].toInt() and 0xFF) shl 8) or (bytes[2].toInt() and 0xFF)
        val speed = bytes[3].toInt() and 0xFF
        val tps = (bytes[4].toInt() and 0xFF) * 0.5f
        val injMs = (((bytes[5].toInt() and 0xFF) shl 8) or (bytes[6].toInt() and 0xFF)) / 100f
        val ignDeg = ((bytes[7].toInt() and 0xFF) - 64) * 0.5f
        val tempC = (bytes[8].toInt() and 0xFF) - 40f
        val battV = (bytes[9].toInt() and 0xFF) / 10f
        val fuelCut = (bytes[10].toInt() and 0x01) == 1

        return EcuTelemetryData(
            ecuModel = "TLK-ECU",
            rpm = rpm,
            speedKmh = speed,
            tpsPercent = tps,
            injectorMs = injMs,
            ignitionDeg = ignDeg,
            coolantTempC = tempC,
            batteryVolt = battV,
            fuelCutActive = fuelCut
        )
    }

    fun parseDtcPacket(bytes: ByteArray): List<String> {
        if (bytes.size < 4) return emptyList()
        val codes = mutableListOf<String>()
        var i = 2
        while (i + 1 < bytes.size) {
            val high = bytes[i].toInt() and 0xFF
            val low = bytes[i + 1].toInt() and 0xFF
            if (high != 0 || low != 0) {
                val codeValue = (high shl 8) or low
                codes.add("P${String.format("%04X", codeValue)}")
            }
            i += 2
        }
        return codes.distinct()
    }
}
