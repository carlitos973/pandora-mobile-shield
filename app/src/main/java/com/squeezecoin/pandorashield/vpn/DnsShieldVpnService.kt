package com.squeezecoin.pandorashield.vpn

import android.app.Notification
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.squeezecoin.pandorashield.MainActivity
import com.squeezecoin.pandorashield.PandoraApp
import com.squeezecoin.pandorashield.R
import com.squeezecoin.pandorashield.engine.DnsPacket
import com.squeezecoin.pandorashield.engine.DomainMatcher
import com.squeezecoin.pandorashield.engine.Extractor
import com.squeezecoin.pandorashield.engine.ScanKind
import com.squeezecoin.pandorashield.engine.ShieldLog
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Local DNS-only VPN. No remote VPN server. Only queries sent to the VPN DNS
 * addresses enter the TUN; every other packet stays on the normal network path.
 */
class DnsShieldVpnService : VpnService() {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO + CoroutineExceptionHandler { _, error ->
            ShieldLog.e("DNS shield loop failed", error)
        },
    )
    private var tun: ParcelFileDescriptor? = null
    private var loopJob: Job? = null
    private val running = AtomicBoolean(false)

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopShield()
                return START_NOT_STICKY
            }
            else -> startShield()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        stopShield()
        scope.cancel()
        super.onDestroy()
    }

    override fun onRevoke() {
        stopShield()
        super.onRevoke()
    }

    private fun startShield() {
        if (running.getAndSet(true)) return
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        ServiceCompat.startForeground(this, NOTIF_ID, buildNotification(), type)
        val plan = VpnShieldPlan.forPackage(packageName)
        val builder = Builder()
            .setSession(plan.session)
            .setMtu(1500)
            .addAddress(VPN_ADDR4, 32)
            .addDnsServer(VPN_DNS4)
            .addRoute(VPN_DNS4, 32)
            .setBlocking(true)
        if (plan.excludesOwnTraffic()) {
            try {
                builder.addDisallowedApplication(plan.ownPackage)
                ShieldLog.i("VPN excludes own package ${plan.ownPackage}")
            } catch (e: Exception) {
                ShieldLog.e("Could not exclude own package from VPN", e)
            }
        }
        try {
            builder.addAddress(VPN_ADDR6, 128)
            builder.addDnsServer(VPN_DNS6)
            builder.addRoute(VPN_DNS6, 128)
        } catch (_: Exception) {
            // Some devices reject IPv6 VPN addresses; IPv4 DNS still works.
        }
        if (Build.VERSION.SDK_INT >= 29) {
            builder.setMetered(false)
        }
        tun = builder.establish()
        if (tun == null) {
            running.set(false)
            stopSelf()
            return
        }
        isRunning = true
        loopJob = scope.launch { packetLoop() }
    }

    private fun stopShield() {
        running.set(false)
        isRunning = false
        loopJob?.cancel()
        loopJob = null
        try {
            tun?.close()
        } catch (_: Exception) {
        }
        tun = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private suspend fun packetLoop() {
        val pfd = tun ?: return
        val input = FileInputStream(pfd.fileDescriptor)
        val output = FileOutputStream(pfd.fileDescriptor)
        val buf = ByteArray(32767)
        val repo = PandoraApp.instance.repo
        while (scope.isActive && running.get()) {
            val n = try {
                input.read(buf)
            } catch (_: Exception) {
                break
            }
            if (n <= 0) continue
            val query = DnsPacket.parseUdpDns(buf, n) ?: continue
            val host = Extractor.normalizeHost(query.qname)
            val dnsResponse = try {
                val settings = repo.settings.current()
                val allow = repo.allowDomains()
                if (allow.any { host == it || host.endsWith(".$it") }) {
                    val allowed = forward(query.dnsPayload) ?: DnsPacket.buildNxDomain(query)
                    val response = DnsPacket.wrapUdpResponse(query, allowed)
                    try {
                        output.write(response)
                    } catch (_: Exception) {
                    }
                    continue
                }
                val match = DomainMatcher.match(host, repo.blockedDomains(), allow)
                val feedHit = repo.liveFeedHit(host)
                val cached = repo.cachedSite(host)
                val block = match.blocked || feedHit != null ||
                    cached?.label == com.squeezecoin.pandorashield.engine.SiteLabel.SCAM_BLOCKED ||
                    cached?.label == com.squeezecoin.pandorashield.engine.SiteLabel.SUSPICIOUS
                if (block) {
                    repo.scanDomainAndStore(host, ScanKind.DNS)
                    if (settings.nxdomain) DnsPacket.buildNxDomain(query) else DnsPacket.buildSinkhole(query)
                } else {
                    forward(query.dnsPayload) ?: DnsPacket.buildNxDomain(query)
                }
            } catch (error: Exception) {
                ShieldLog.e("DNS shield query failed for $host", error)
                DnsPacket.buildNxDomain(query)
            }
            val response = DnsPacket.wrapUdpResponse(query, dnsResponse)
            try {
                output.write(response)
            } catch (_: Exception) {
                break
            }
        }
    }

    private fun forward(payload: ByteArray): ByteArray? {
        val upstreams = listOf("1.1.1.1", "8.8.8.8", "9.9.9.9")
        for (up in upstreams) {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket()
                protect(socket)
                socket.soTimeout = 2500
                val addr = InetAddress.getByName(up)
                socket.send(DatagramPacket(payload, payload.size, addr, 53))
                val buf = ByteArray(4096)
                val resp = DatagramPacket(buf, buf.size)
                socket.receive(resp)
                return buf.copyOf(resp.length)
            } catch (_: Exception) {
                // try next upstream
            } finally {
                socket?.close()
            }
        }
        return null
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this,
            1,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this,
            2,
            Intent(this, DnsShieldVpnService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, PandoraApp.CH_SHIELD)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("Pandora DNS shield on")
            .setContentText("Filtering scam and drainer domains. Other traffic is untouched.")
            .setOngoing(true)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setColor(0xFFF4E04D.toInt())
            .build()
    }

    companion object {
        const val ACTION_STOP = "com.squeezecoin.pandorashield.STOP_VPN"
        const val VPN_ADDR4 = "10.111.222.1"
        const val VPN_DNS4 = "10.111.222.2"
        const val VPN_ADDR6 = "fd00:111:222::1"
        const val VPN_DNS6 = "fd00:111:222::2"
        private const val NOTIF_ID = 42
        @Volatile var isRunning: Boolean = false
            private set

        fun start(context: android.content.Context) {
            val i = Intent(context, DnsShieldVpnService::class.java)
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(i) else context.startService(i)
        }

        fun stop(context: android.content.Context) {
            context.startService(Intent(context, DnsShieldVpnService::class.java).setAction(ACTION_STOP))
        }
    }
}
