package com.edn.nfcapp.emv

import android.nfc.tech.IsoDep

class EmvReader {

    data class CardInfo(
        val ppseOk: Boolean,
        val scheme: String?,
        val aids: List<String>,
        val pan: String?,
        val expiry: String?,
        val cardholderName: String?
    )

    companion object {

        fun readCard(isoDep: IsoDep): CardInfo {

            var ppseOk = false
            val aids = mutableListOf<String>()
            var pan: String? = null
            var expiry: String? = null
            var cardholderName: String? = null

            try {

                val ppse = hex("00A404000E325041592E5359532E444446303100")
                val resp = isoDep.transceive(ppse)

                if (resp.size > 2) {
                    ppseOk = true
                }

                val aidValues = Tlv.findValues(resp, "4F")

                for (aid in aidValues) {

                    val aidHex = aid.toHex()
                    aids.add(aidHex)

                    val selectAid = buildSelectApdu(aid)
                    isoDep.transceive(selectAid)

                    val gpo = hex("80A8000002830000")
                    val gpoResp = isoDep.transceive(gpo)

                    val aflValues = Tlv.findValues(gpoResp, "94")
                    if (aflValues.isEmpty()) continue

                    val records = parseAFL(aflValues[0])

                    for (rec in records) {

                        val apdu = byteArrayOf(
                            0x00.toByte(),
                            0xB2.toByte(),
                            rec.record.toByte(),
                            ((rec.sfi shl 3) or 4).toByte(),
                            0x00.toByte()
                        )

                        val recordResp = isoDep.transceive(apdu)

                        val panValues = Tlv.findValues(recordResp, "5A")
                        if (panValues.isNotEmpty()) {

                            pan = panValues[0].toHex()

                            val expValues = Tlv.findValues(recordResp, "5F24")
                            if (expValues.isNotEmpty()) {
                                expiry = expValues[0].toHex()
                            }

                            val nameValues = Tlv.findValues(recordResp, "5F20")
                            if (nameValues.isNotEmpty()) {
                                cardholderName = String(nameValues[0]).trim()
                            }

                            break
                        }

                        val track2 = Tlv.findValues(recordResp, "57")
                        if (track2.isNotEmpty()) {

                            val track = track2[0].toHex()
                            pan = track.split("D")[0]

                            val nameValues = Tlv.findValues(recordResp, "5F20")
                            if (nameValues.isNotEmpty()) {
                                cardholderName = String(nameValues[0]).trim()
                            }

                            break
                        }
                    }
                }

            } catch (_: Exception) {
            }

            val scheme = detectScheme(aids)

            return CardInfo(
                ppseOk = ppseOk,
                scheme = scheme,
                aids = aids,
                pan = pan,
                expiry = expiry,
                cardholderName = cardholderName
            )
        }

        private fun detectScheme(aids: List<String>): String? {

            for (aid in aids) {

                when {
                    aid.startsWith("A000000003") -> return "Visa"
                    aid.startsWith("A000000004") -> return "Mastercard"
                    aid.startsWith("A000000025") -> return "Amex"
                }
            }

            return null
        }

        data class AFLRecord(
            val sfi: Int,
            val record: Int
        )

        private fun parseAFL(afl: ByteArray): List<AFLRecord> {

            val list = mutableListOf<AFLRecord>()

            var i = 0

            while (i < afl.size) {

                val sfi = (afl[i].toInt() and 0xFF) shr 3
                val first = afl[i + 1].toInt()
                val last = afl[i + 2].toInt()

                for (r in first..last) {
                    list.add(AFLRecord(sfi, r))
                }

                i += 4
            }

            return list
        }

        private fun buildSelectApdu(aid: ByteArray): ByteArray {

            val command = ByteArray(6 + aid.size)

            command[0] = 0x00
            command[1] = 0xA4.toByte()
            command[2] = 0x04
            command[3] = 0x00
            command[4] = aid.size.toByte()

            System.arraycopy(aid, 0, command, 5, aid.size)

            command[5 + aid.size] = 0x00

            return command
        }

        private fun hex(str: String): ByteArray {

            val len = str.length
            val data = ByteArray(len / 2)

            for (i in 0 until len step 2) {
                data[i / 2] =
                    ((Character.digit(str[i], 16) shl 4)
                            + Character.digit(str[i + 1], 16)).toByte()
            }

            return data
        }

        private fun ByteArray.toHex(): String =
            joinToString("") { "%02X".format(it) }
    }
}