package com.example.atomicclockapp

import android.content.Context
import android.util.Log
import io.github.muntashirakon.adb.AdbAuthenticationFailedException
import io.github.muntashirakon.adb.AdbPairingRequiredException
import io.github.muntashirakon.adb.android.AdbMdns
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Finds the ports Wireless debugging is listening on. Android picks them at random
 * each time it is switched on and announces them on the local network (mDNS).
 * Those announcements can be slow or never arrive (e.g. with a VPN running), so
 * [findConnectPort] falls back to checking the phone's own ports directly.
 */
object AdbPorts {
    private const val TAG = "AtomicClock"


    /** Waits up to [timeoutMs] for this phone's own mDNS announcement of [serviceType]. */
    fun viaMdns(context: Context, serviceType: String, timeoutMs: Long): Pair<InetAddress, Int>? {
        var found: Pair<InetAddress, Int>? = null
        val latch = CountDownLatch(1)
        val mdns = AdbMdns(context, serviceType) { host, port ->
            if (host != null && port > 0 && found == null) {
                found = host to port
                latch.countDown()
            }
        }
        try {
            mdns.start()
            latch.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
        } finally {
            try { mdns.stop() } catch (_: Exception) {}
        }
        return found
    }

    enum class Result {
        CONNECTED,
        /** Wireless debugging answered but refused this app: its pairing was removed. */
        REFUSED,
        NOT_FOUND,
    }

    /**
     * Connects [adb] to Wireless debugging: by its mDNS announcement if that arrives
     * quickly, otherwise by trying each open port on this phone in Android's random-port
     * range.
     */
    fun findConnectPort(context: Context, adb: AdbClient, onStatus: (String) -> Unit): Result {
        var refused = false
        viaMdns(context, AdbMdns.SERVICE_TYPE_TLS_CONNECT, 4_000)?.let { (host, port) ->
            try {
                if (adb.connect(host.hostAddress, port)) return Result.CONNECTED
            } catch (e: Exception) {
                Log.w(TAG, "Wireless debugging at port $port refused the connection", e)
                // The port is certainly Wireless debugging, so this app isn't trusted any more.
                // A plain "pairing required" answer settles it; no need to search further.
                if (e is AdbPairingRequiredException) return Result.REFUSED
                refused = true
            }
        }
        onStatus("Searching for Wireless debugging...")
        for (port in openLocalPorts()) {
            // A fresh client per try: a failed attempt can leave the old one unusable.
            val candidate = AdbClient(context).apply { setTimeout(4, TimeUnit.SECONDS) }
            val ok = try {
                candidate.connect("127.0.0.1", port)
            } catch (e: Exception) {
                Log.w(TAG, "Port $port: ${e.javaClass.simpleName}: ${e.message}")
                if (looksLikeRefusal(e)) refused = true
                false
            } finally {
                candidate.closeQuietly()
            }
            if (ok) {
                try {
                    if (adb.connect("127.0.0.1", port)) return Result.CONNECTED
                } catch (_: Exception) {
                }
            }
        }
        return if (refused) Result.REFUSED else Result.NOT_FOUND
    }

    /** A TLS handshake or adb sign-in failure: something spoke adb but didn't accept our key. */
    private fun looksLikeRefusal(e: Throwable): Boolean {
        var t: Throwable? = e
        while (t != null) {
            if (t is javax.net.ssl.SSLException || t is AdbAuthenticationFailedException ||
                t is AdbPairingRequiredException) return true
            t = t.cause
        }
        return false
    }

    /** Ports accepting connections on 127.0.0.1 within the system's random-port range. */
    fun openLocalPorts(): List<Int> {
        val range = try {
            File("/proc/sys/net/ipv4/ip_local_port_range").readText().trim().split(Regex("\\s+"))
                .let { it[0].toInt()..it[1].toInt() }
        } catch (_: Exception) {
            32768..60999
        }
        val open = ConcurrentLinkedQueue<Int>()
        val pool = Executors.newFixedThreadPool(64)
        for (port in range) {
            pool.execute {
                try {
                    Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 300) }
                    open.add(port)
                } catch (_: Exception) {
                }
            }
        }
        pool.shutdown()
        pool.awaitTermination(30, TimeUnit.SECONDS)
        return open.sorted()
    }
}
