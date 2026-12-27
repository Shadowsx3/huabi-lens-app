package com.huabi.lens.yomitan

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/**
 * Minimal stored-mode zip writer that takes entry names as raw bytes. Needed
 * for two cases `java.util.zip.ZipOutputStream` refuses or cannot produce:
 * duplicate entry names and non-UTF-8 (CP932) filename bytes with the UTF-8
 * flag unset.
 */
internal fun writeRawStoredZip(file: File, entries: List<Pair<ByteArray, ByteArray>>) {
    val out = ByteArrayOutputStream()
    val central = ByteArrayOutputStream()
    val offsets = mutableListOf<Int>()
    for ((nameBytes, data) in entries) {
        val crc = CRC32().apply { update(data) }.value
        offsets += out.size()
        val local = ByteBuffer.allocate(30).order(ByteOrder.LITTLE_ENDIAN)
        local.putInt(0x04034b50)
        local.putShort(20.toShort()) // version needed
        local.putShort(0)            // flags (no UTF-8 flag)
        local.putShort(0)            // method: stored
        local.putShort(0)            // mod time
        local.putShort(0)            // mod date
        local.putInt(crc.toInt())
        local.putInt(data.size)
        local.putInt(data.size)
        local.putShort(nameBytes.size.toShort())
        local.putShort(0)
        val localBytes = local.array()
        out.write(localBytes, 0, localBytes.size)
        out.write(nameBytes, 0, nameBytes.size)
        out.write(data, 0, data.size)
    }
    val centralStart = out.size()
    for ((i, pair) in entries.withIndex()) {
        val nameBytes = pair.first
        val data = pair.second
        val crc = CRC32().apply { update(data) }.value
        val cd = ByteBuffer.allocate(46).order(ByteOrder.LITTLE_ENDIAN)
        cd.putInt(0x02014b50)
        cd.putShort(20.toShort()) // version made by
        cd.putShort(20.toShort()) // version needed
        cd.putShort(0)            // flags
        cd.putShort(0)            // method stored
        cd.putShort(0)            // mod time
        cd.putShort(0)            // mod date
        cd.putInt(crc.toInt())
        cd.putInt(data.size)
        cd.putInt(data.size)
        cd.putShort(nameBytes.size.toShort())
        cd.putShort(0)            // extra len
        cd.putShort(0)            // comment len
        cd.putShort(0)            // disk number
        cd.putShort(0)            // internal attrs
        cd.putInt(0)              // external attrs
        cd.putInt(offsets[i])
        val cdBytes = cd.array()
        central.write(cdBytes, 0, cdBytes.size)
        central.write(nameBytes, 0, nameBytes.size)
    }
    val centralBytes = central.toByteArray()
    out.write(centralBytes, 0, centralBytes.size)
    val eocd = ByteBuffer.allocate(22).order(ByteOrder.LITTLE_ENDIAN)
    eocd.putInt(0x06054b50)
    eocd.putShort(0)
    eocd.putShort(0)
    eocd.putShort(entries.size.toShort())
    eocd.putShort(entries.size.toShort())
    eocd.putInt(centralBytes.size)
    eocd.putInt(centralStart)
    eocd.putShort(0)
    val eocdBytes = eocd.array()
    out.write(eocdBytes, 0, eocdBytes.size)
    file.writeBytes(out.toByteArray())
}
