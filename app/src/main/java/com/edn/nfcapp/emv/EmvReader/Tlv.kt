package com.edn.nfcapp.emv

object Tlv {

    data class Node(val tag: String, val value: ByteArray)

    fun parseAll(data: ByteArray): List<Node> {
        val out = mutableListOf<Node>()
        var i = 0

        while (i < data.size) {
            val tagStart = i
            var tag = data[i].toInt() and 0xFF
            i++

            if ((tag and 0x1F) == 0x1F) {
                while (i < data.size) {
                    val b = data[i].toInt() and 0xFF
                    i++
                    if ((b and 0x80) == 0) break
                }
            }
            val tagBytes = data.copyOfRange(tagStart, i)
            val tagHex = tagBytes.toHex()

            if (i >= data.size) break

            var len = data[i].toInt() and 0xFF
            i++
            if (len and 0x80 != 0) {
                val nb = len and 0x7F
                if (i + nb > data.size) break
                len = 0
                repeat(nb) {
                    len = (len shl 8) or (data[i].toInt() and 0xFF)
                    i++
                }
            }

            if (i + len > data.size) break
            val value = data.copyOfRange(i, i + len)
            i += len

            out.add(Node(tagHex, value))
        }

        return out
    }

    fun findValues(data: ByteArray, wantedTagHex: String): List<ByteArray> {
        val nodes = parseAll(data)
        val out = mutableListOf<ByteArray>()

        for (n in nodes) {
            if (n.tag.equals(wantedTagHex, ignoreCase = true)) {
                out.add(n.value)
            }
            if (isConstructedTag(n.tag)) {
                out.addAll(findValues(n.value, wantedTagHex))
            }
        }
        return out
    }

    private fun isConstructedTag(tagHex: String): Boolean {
        if (tagHex.length < 2) return false
        val firstByte = tagHex.substring(0, 2).toInt(16)
        return (firstByte and 0x20) != 0
    }
}

fun ByteArray.toHex(): String = joinToString("") { "%02X".format(it) }
