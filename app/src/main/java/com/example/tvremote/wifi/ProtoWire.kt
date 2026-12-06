package com.example.tvremote.wifi

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream

/**
 * Minimal Protobuf wire-format encoder/decoder for Android TV Remote Protocol v2.
 */
object ProtoWire {

    fun writeVarint(out: ByteArrayOutputStream, value: Long) {
        var v = value
        while (true) {
            if ((v and 0x7FL.inv()) == 0L) {
                out.write(v.toInt())
                return
            }
            out.write(((v.toInt() and 0x7F) or 0x80))
            v = v ushr 7
        }
    }

    fun writeVarintField(out: ByteArrayOutputStream, fieldNumber: Int, value: Long) {
        writeVarint(out, ((fieldNumber shl 3) or 0).toLong())
        writeVarint(out, value)
    }

    fun writeBytesField(out: ByteArrayOutputStream, fieldNumber: Int, data: ByteArray) {
        writeVarint(out, ((fieldNumber shl 3) or 2).toLong())
        writeVarint(out, data.size.toLong())
        out.write(data)
    }

    fun writeStringField(out: ByteArrayOutputStream, fieldNumber: Int, text: String) {
        writeBytesField(out, fieldNumber, text.toByteArray(Charsets.UTF_8))
    }

    fun frameMessage(payload: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        writeVarint(out, payload.size.toLong())
        out.write(payload)
        return out.toByteArray()
    }

    fun sendFramed(stream: OutputStream, payload: ByteArray) {
        stream.write(frameMessage(payload))
        stream.flush()
    }

    fun readFramed(stream: InputStream): ByteArray? {
        var length = 0
        var shift = 0
        while (true) {
            val b = stream.read()
            if (b == -1) return null
            length = length or ((b and 0x7F) shl shift)
            if ((b and 0x80) == 0) break
            shift += 7
            if (shift > 28) throw IllegalStateException("Varint too long")
        }
        val buf = ByteArray(length)
        var offset = 0
        while (offset < length) {
            val read = stream.read(buf, offset, length - offset)
            if (read == -1) return null
            offset += read
        }
        return buf
    }

    /**
     * Parses top-level protobuf fields into a list of (fieldNumber, wireType, rawBytesOrVarint).
     */
    fun parseFields(data: ByteArray): Map<Int, List<Pair<Int, Any>>> {
        val result = mutableMapOf<Int, MutableList<Pair<Int, Any>>>()
        var idx = 0
        fun readVarint(): Long {
            var value = 0L
            var shift = 0
            while (idx < data.size) {
                val b = data[idx++].toInt() and 0xFF
                value = value or ((b.toLong() and 0x7F) shl shift)
                if ((b and 0x80) == 0) return value
                shift += 7
            }
            return value
        }
        while (idx < data.size) {
            val tag = readVarint().toInt()
            val fieldNum = tag ushr 3
            val wireType = tag and 0x07
            val value: Any = when (wireType) {
                0 -> readVarint()
                2 -> {
                    val len = readVarint().toInt()
                    val end = (idx + len).coerceAtMost(data.size)
                    val slice = data.copyOfRange(idx, end)
                    idx = end
                    slice
                }
                1 -> {
                    idx = (idx + 8).coerceAtMost(data.size)
                    0L
                }
                5 -> {
                    idx = (idx + 4).coerceAtMost(data.size)
                    0L
                }
                else -> break
            }
            result.getOrPut(fieldNum) { mutableListOf() }.add(wireType to value)
        }
        return result
    }
}
