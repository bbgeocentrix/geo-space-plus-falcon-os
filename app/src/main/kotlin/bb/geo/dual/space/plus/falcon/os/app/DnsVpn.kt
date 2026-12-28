package bb.geo.dual.space.plus.falcon.os.app

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.system.OsConstants

/**
 * Dual-DNS VPN (v3.60): establishes a local TUN that injects up to two DNS servers
 * (primary + backup) without routing general traffic. Other VPNs can still run in
 * parallel on most devices; this only overrides DNS resolution for the app/system.
 * Custom IP addresses are accepted as DNS server strings (e.g. 1.1.1.1 8.8.8.8).
 */
class DnsVpn : VpnService() {
    private var tun: ParcelFileDescriptor? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        tun?.close()
        tun = null
        val servers = intent?.getStringArrayExtra("dns")
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()
            ?.take(2)
        if (servers.isNullOrEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val b = Builder()
                .setSession("Falcon Dual-DNS")
                .setMtu(1500)
                .addAddress("10.111.222.1", 32)
            servers.forEach { host ->
                try {
                    b.addDnsServer(host)
                } catch (t: Throwable) {
                    App.logThrowable("DNS add $host", t)
                }
            }
            b.allowFamily(OsConstants.AF_INET)
            b.allowFamily(OsConstants.AF_INET6)
            // No routes → traffic leaves the device normally; only DNS is overridden.
            tun = b.establish()
            App.log("DnsVpn established primary=${servers.getOrNull(0)} backup=${servers.getOrNull(1)}")
        } catch (t: Throwable) {
            App.logThrowable("DNS VPN", t)
            stopSelf()
        }
        return START_REDELIVER_INTENT
    }

    override fun onDestroy() {
        try { tun?.close() } catch (_: Throwable) {}
        tun = null
        super.onDestroy()
    }
}
