package com.squeezecoin.pandorashield.engine

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal IPv4/IPv6 + UDP + DNS codec used by the local VPN DNS filter.
 * Only DNS (UDP/53) is interpreted; other packets are ignored by the service.
 */
object DnsPacket {
    data class Query(
        val ipVersion: Int,
        val srcIp: ByteArray,
        val dstIp: ByteArray,
        val srcPort: Int,
        val dstPort: Int,
        val dnsId: Int,
        val qname: String,
        val qtype: Int,
        val dnsPayload: ByteArray,
        val raw: ByteArray,
    )

    fun parseUdpDns(packet: ByteArray, length: Int = packet.size): Query? {
        if (length < 28) return null
        val version = (packet[0].toInt() ushr 4) and 0x0f
        return when (version) {
            4 -> parseIpv4(packet, length)
            6 -> parseIpv6(packet, length)
            else -> null
        }
    }

    fun buildNxDomain(query: Query): ByteArray = buildDnsResponse(query, rcode = 3, answers = emptyList())

    fun buildSinkhole(query: Query): ByteArray {
        val answers = when (query.qtype) {
            1 -> listOf(Answer.A(byteArrayOf(0, 0, 0, 0)))
            28 -> listOf(Answer.AAAA(ByteArray(16)))
            else -> emptyList()
        }
        val rcode = if (answers.isEmpty()) 0 else 0
        return buildDnsResponse(query, rcode = rcode, answers = answers)
    }

    fun wrapUdpResponse(query: Query, dnsResponse: ByteArray): ByteArray {
        return if (query.ipVersion == 4) wrapIpv4(query, dnsResponse) else wrapIpv6(query, dnsResponse)
    }

    fun readName(buf: ByteArray, offset: Int): Pair<String, Int> {
        val labels = mutableListOf<String>()
        var i = offset
        var jumped = false
        var end = offset
        var hops = 0
        while (i < buf.size && hops < 20) {
            val len = buf[i].toInt() and 0xff
            if (len == 0) {
                if (!jumped) end = i + 1
                break
            }
            if (len and 0xc0 == 0xc0) {
                if (i + 1 >= buf.size) break
                val ptr = ((len and 0x3f) shl 8) or (buf[i + 1].toInt() and 0xff)
                if (!jumped) end = i + 2
                i = ptr
                jumped = true
                hops++
                continue
            }
            i++
            if (i + len > buf.size) break
            labels += String(buf, i, len, Charsets.US_ASCII)
            i += len
            if (!jumped) end = i
        }
        return labels.joinToString(".") to end
    }

    private fun parseIpv4(packet: ByteArray, length: Int): Query? {
        val ihl = (packet[0].toInt() and 0x0f) * 4
        if (ihl < 20 || length < ihl + 8) return null
        val protocol = packet[9].toInt() and 0xff
        if (protocol != 17) return null
        val srcIp = packet.copyOfRange(12, 16)
        val dstIp = packet.copyOfRange(16, 20)
        return parseUdp(4, packet, length, ihl, srcIp, dstIp)
    }

    private fun parseIpv6(packet: ByteArray, length: Int): Query? {
        if (length < 48) return null
        val next = packet[6].toInt() and 0xff
        if (next != 17) return null
        val srcIp = packet.copyOfRange(8, 24)
        val dstIp = packet.copyOfRange(24, 40)
        return parseUdp(6, packet, length, 40, srcIp, dstIp)
    }

    private fun parseUdp(
        version: Int,
        packet: ByteArray,
        length: Int,
        udpOff: Int,
        srcIp: ByteArray,
        dstIp: ByteArray,
    ): Query? {
        val srcPort = u16(packet, udpOff)
        val dstPort = u16(packet, udpOff + 2)
        if (dstPort != 53 && srcPort != 53) return null
        val dnsOff = udpOff + 8
        if (length < dnsOff + 12) return null
        val dns = packet.copyOfRange(dnsOff, length)
        val id = u16(dns, 0)
        val qd = u16(dns, 4)
        if (qd < 1) return null
        val (name, nameEnd) = readName(dns, 12)
        if (nameEnd + 4 > dns.size) return null
        val qtype = u16(dns, nameEnd)
        return Query(version, srcIp, dstIp, srcPort, dstPort, id, name.lowercase(), qtype, dns, packet.copyOf(length))
    }

    private sealed class Answer {
        data class A(val ip: ByteArray) : Answer()
        data class AAAA(val ip: ByteArray) : Answer()
    }

    private fun buildDnsResponse(query: Query, rcode: Int, answers: List<Answer>): ByteArray {
        val q = query.dnsPayload
        val (_, nameEnd) = readName(q, 12)
        val question = q.copyOfRange(12, (nameEnd + 4).coerceAtMost(q.size))
        val out = ByteArrayOutput()
        out.u16(query.dnsId)
        val rd = if (q.size > 2) q[2].toInt() and 0x01 else 0
        out.u8(0x80 or rd) // QR + RD
        out.u8(0x80 or (rcode and 0x0f)) // RA + rcode
        out.u16(1)
        out.u16(answers.size)
        out.u16(0)
        out.u16(0)
        out.bytes(question)
        answers.forEach { ans ->
            out.u16(0xc00c) // pointer to qname
            when (ans) {
                is Answer.A -> {
                    out.u16(1); out.u16(1); out.u32(60); out.u16(4); out.bytes(ans.ip)
                }
                is Answer.AAAA -> {
                    out.u16(28); out.u16(1); out.u32(60); out.u16(16); out.bytes(ans.ip)
                }
            }
        }
        return out.toByteArray()
    }

    private fun wrapIpv4(query: Query, dns: ByteArray): ByteArray {
        val total = 20 + 8 + dns.size
        val buf = ByteBuffer.allocate(total).order(ByteOrder.BIG_ENDIAN)
        buf.put(0x45.toByte())
        buf.put(0)
        buf.putShort(total.toShort())
        buf.putShort(0)
        buf.putShort(0x4000.toShort())
        buf.put(64)
        buf.put(17)
        buf.putShort(0)
        buf.put(query.dstIp)
        buf.put(query.srcIp)
        val ip = buf.array()
        val csum = ipChecksum(ip, 0, 20)
        ip[10] = (csum ushr 8).toByte()
        ip[11] = (csum and 0xff).toByte()
        buf.position(20)
        buf.putShort(query.dstPort.toShort())
        buf.putShort(query.srcPort.toShort())
        buf.putShort((8 + dns.size).toShort())
        buf.putShort(0)
        buf.put(dns)
        val packet = buf.array()
        val udpSum = udpChecksum(packet, 20, 8 + dns.size, query.dstIp, query.srcIp, false)
        packet[26] = (udpSum ushr 8).toByte()
        packet[27] = (udpSum and 0xff).toByte()
        return packet
    }

    private fun wrapIpv6(query: Query, dns: ByteArray): ByteArray {
        val payload = 8 + dns.size
        val buf = ByteBuffer.allocate(40 + payload).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0x60000000)
        buf.putShort(payload.toShort())
        buf.put(17)
        buf.put(64)
        buf.put(query.dstIp)
        buf.put(query.srcIp)
        buf.putShort(query.dstPort.toShort())
        buf.putShort(query.srcPort.toShort())
        buf.putShort(payload.toShort())
        buf.putShort(0)
        buf.put(dns)
        val packet = buf.array()
        val udpSum = udpChecksum(packet, 40, payload, query.dstIp, query.srcIp, true)
        packet[46] = (udpSum ushr 8).toByte()
        packet[47] = (udpSum and 0xff).toByte()
        return packet
    }

    private fun u16(b: ByteArray, off: Int): Int =
        ((b[off].toInt() and 0xff) shl 8) or (b[off + 1].toInt() and 0xff)

    fun ipChecksum(buf: ByteArray, off: Int, len: Int): Int {
        var sum = 0
        var i = off
        val end = off + len
        while (i < end - 1) {
            sum += ((buf[i].toInt() and 0xff) shl 8) or (buf[i + 1].toInt() and 0xff)
            i += 2
        }
        if (i < end) sum += (buf[i].toInt() and 0xff) shl 8
        while (sum ushr 16 != 0) sum = (sum and 0xffff) + (sum ushr 16)
        return sum.inv() and 0xffff
    }

    private fun udpChecksum(
        packet: ByteArray,
        udpOff: Int,
        udpLen: Int,
        src: ByteArray,
        dst: ByteArray,
        ipv6: Boolean,
    ): Int {
        var sum = 0
        fun addBytes(b: ByteArray) {
            var i = 0
            while (i < b.size - 1) {
                sum += ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)
                i += 2
            }
            if (i < b.size) sum += (b[i].toInt() and 0xff) shl 8
        }
        addBytes(src); addBytes(dst)
        if (ipv6) {
            sum += udpLen
            sum += 17
        } else {
            sum += 17
            sum += udpLen
        }
        var i = udpOff
        val end = udpOff + udpLen
        while (i < end - 1) {
            if (i == udpOff + 6) {
                i += 2
                continue
            }
            sum += ((packet[i].toInt() and 0xff) shl 8) or (packet[i + 1].toInt() and 0xff)
            i += 2
        }
        if (i < end) sum += (packet[i].toInt() and 0xff) shl 8
        while (sum ushr 16 != 0) sum = (sum and 0xffff) + (sum ushr 16)
        val c = sum.inv() and 0xffff
        return if (c == 0) 0xffff else c
    }

    private class ByteArrayOutput {
        private val buf = ArrayList<Byte>(128)
        fun u8(v: Int) { buf += v.toByte() }
        fun u16(v: Int) { buf += (v ushr 8).toByte(); buf += (v and 0xff).toByte() }
        fun u32(v: Int) {
            buf += (v ushr 24).toByte(); buf += (v ushr 16).toByte()
            buf += (v ushr 8).toByte(); buf += (v and 0xff).toByte()
        }
        fun bytes(b: ByteArray) { b.forEach { buf += it } }
        fun toByteArray(): ByteArray = ByteArray(buf.size) { buf[it] }
    }
}
