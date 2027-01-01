package com.squeezecoin.pandorashield.engine

import com.google.common.truth.Truth.assertThat
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class DnsPacketTest {
    @Test
    fun parsesIpv4DnsQueryAndBuildsNxDomain() {
        val packet = ipv4Query("sowallet.app")
        val q = DnsPacket.parseUdpDns(packet)
        assertThat(q).isNotNull()
        assertThat(q!!.qname).isEqualTo("sowallet.app")
        assertThat(q.qtype).isEqualTo(1)
        val nx = DnsPacket.buildNxDomain(q)
        assertThat(nx[3].toInt() and 0x0f).isEqualTo(3)
        val wrapped = DnsPacket.wrapUdpResponse(q, nx)
        assertThat(wrapped.size).isGreaterThan(28)
        val parsed = DnsPacket.parseUdpDns(wrapped)
        // response has src/dst swapped so dest port is no longer 53; parser still accepts srcPort 53
        assertThat(parsed).isNotNull()
    }

    @Test
    fun parsesIpv6DnsQuery() {
        val dns = dnsQuery("phantom.app")
        val payload = 8 + dns.size
        val buf = ByteBuffer.allocate(40 + payload).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0x60000000)
        buf.putShort(payload.toShort())
        buf.put(17)
        buf.put(64)
        buf.put(ByteArray(16) { if (it == 15) 2 else 0 })
        buf.put(ByteArray(16) { if (it == 15) 3 else 0 })
        buf.putShort(12345)
        buf.putShort(53)
        buf.putShort(payload.toShort())
        buf.putShort(0)
        buf.put(dns)
        val q = DnsPacket.parseUdpDns(buf.array())
        assertThat(q).isNotNull()
        assertThat(q!!.ipVersion).isEqualTo(6)
        assertThat(q.qname).isEqualTo("phantom.app")
        val wrapped = DnsPacket.wrapUdpResponse(q, DnsPacket.buildNxDomain(q))
        assertThat(wrapped.size).isGreaterThan(40)
    }

    @Test
    fun sinkholeWritesZeroAddress() {
        val q = DnsPacket.parseUdpDns(ipv4Query("claim-yj.netlify.app"))!!
        val sink = DnsPacket.buildSinkhole(q)
        assertThat(sink.size).isGreaterThan(q.dnsPayload.size)
        assertThat(sink.takeLast(4)).isEqualTo(listOf(0.toByte(), 0, 0, 0))
    }

    private fun ipv4Query(name: String): ByteArray {
        val dns = dnsQuery(name)
        val total = 20 + 8 + dns.size
        val buf = ByteBuffer.allocate(total).order(ByteOrder.BIG_ENDIAN)
        buf.put(0x45.toByte()); buf.put(0); buf.putShort(total.toShort())
        buf.putShort(0); buf.putShort(0x4000.toShort()); buf.put(64); buf.put(17); buf.putShort(0)
        buf.put(byteArrayOf(10, 0, 0, 2))
        buf.put(byteArrayOf(10, 111, 222.toByte(), 2))
        buf.putShort(54321.toShort()); buf.putShort(53); buf.putShort((8 + dns.size).toShort()); buf.putShort(0)
        buf.put(dns)
        return buf.array()
    }

    private fun dnsQuery(name: String): ByteArray {
        val labels = name.split('.')
        val size = 12 + labels.sumOf { 1 + it.length } + 1 + 4
        val buf = ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN)
        buf.putShort(0x1234); buf.putShort(0x0100); buf.putShort(1); buf.putShort(0); buf.putShort(0); buf.putShort(0)
        labels.forEach { lab ->
            buf.put(lab.length.toByte())
            buf.put(lab.toByteArray(Charsets.US_ASCII))
        }
        buf.put(0)
        buf.putShort(1)
        buf.putShort(1)
        return buf.array()
    }
}
