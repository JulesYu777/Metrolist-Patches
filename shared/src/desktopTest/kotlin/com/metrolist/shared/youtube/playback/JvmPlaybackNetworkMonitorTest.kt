package com.metrolist.shared.youtube.playback

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.SocketAddress
import java.net.SocketException
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class JvmPlaybackNetworkMonitorTest {
    private lateinit var previousNetwork: PlaybackNetworkState

    @BeforeTest
    fun saveNetworkState() {
        previousNetwork = PlaybackNetworkStateStore.current
    }

    @AfterTest
    fun restoreNetworkState() {
        PlaybackNetworkStateStore.publish(previousNetwork)
    }

    @Test
    fun showingTheAppDetectsReconnectionWithoutActivePlayback(): Unit =
        runBlocking {
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val connected = AtomicBoolean(false)
            val monitor =
                JvmPlaybackNetworkMonitor(scope, pollIntervalMs = 10, snapshot = {
                    PlaybackNetworkState("foreground-test", connected.get())
                })
            try {
                monitor.setPlaybackActive(false)
                monitor.start()
                withTimeout(5_000) { PlaybackNetworkStateStore.state.first { it.scope == "foreground-test" && !it.connected } }
                connected.set(true)
                monitor.setForegroundActive(true)
                withTimeout(5_000) { PlaybackNetworkStateStore.state.first { it.scope == "foreground-test" && it.connected } }
            } finally {
                monitor.stop()
                scope.coroutineContext[Job]!!.cancelAndJoin()
            }
        }

    @Test
    fun anActiveBridgeWithoutAServiceRouteIsOffline() {
        val bridge = InetAddress.getByName("192.0.2.1")
        val wifi = InetAddress.getByName("192.0.2.2")
        val service = InetAddress.getByName("198.51.100.1")
        val hosts = listOf("music.youtube.com")
        assertFalse(hasPlaybackRoute(hosts, setOf(bridge), { listOf(service) }, { throw SocketException("No route") }))
        assertFalse(hasPlaybackRoute(hosts, setOf(bridge), { listOf(service) }, { wifi }))
        assertTrue(hasPlaybackRoute(hosts, setOf(bridge, wifi), { listOf(service) }, { wifi }))
    }

    @Test
    fun routeChecksTryEachAddressAndSupportALocalProxy() {
        val wifi = InetAddress.getByName("192.0.2.2")
        val ipv4 = InetAddress.getByName("198.51.100.1")
        val ipv6 = InetAddress.getByName("2001:db8::1")
        assertTrue(
            hasPlaybackRoute(listOf("music.youtube.com"), setOf(wifi), { listOf(ipv6, ipv4) }) {
                if (it == ipv6) throw SocketException("IPv6 unavailable")
                wifi
            },
        )
        val loopback = InetAddress.getLoopbackAddress()
        assertTrue(hasPlaybackRoute(listOf("localhost"), setOf(wifi), { listOf(loopback) }, { loopback }))
        assertFalse(hasPlaybackRoute(listOf("music.youtube.com"), setOf(wifi), { error("DNS unavailable") }, { wifi }))
    }

    @Test
    fun onlyRoutedInterfacesAndSourceAddressesAffectTheFingerprint() {
        val wifi = InetAddress.getByName("192.0.2.2")
        val bridge = InetAddress.getByName("192.0.2.3")
        val vpn = InetAddress.getByName("192.0.2.4")
        val destination = InetAddress.getByName("198.51.100.1")
        val hosts = listOf("stream.example.test")

        fun snapshot(
            addresses: Map<InetAddress, String>,
            source: InetAddress,
            proxy: String = "",
        ) = playbackRouteState(hosts, addresses, proxy, { listOf(destination) }, { source })
        val original = snapshot(mapOf(wifi to "wlan0"), wifi)
        val withVirtualInterfaces = mapOf(wifi to "wlan0", bridge to "veth123", vpn to "tailscale0")
        assertEquals(original, snapshot(withVirtualInterfaces, wifi))
        assertEquals(original, snapshot(withVirtualInterfaces + (bridge to "br-new"), wifi))
        assertNotEquals(original, snapshot(withVirtualInterfaces, vpn))
        assertNotEquals(original, snapshot(mapOf(wifi to "eth0"), wifi))
        assertNotEquals(original, snapshot(withVirtualInterfaces, wifi, "localhost:8080"))
        assertFalse(snapshot(mapOf(bridge to "docker0"), wifi).connected)
    }

    @Test
    fun dnsAddressOrderDoesNotCauseNetworkChanges() {
        val local4 = InetAddress.getByName("192.0.2.2")
        val local6 = InetAddress.getByName("2001:db8::2")
        val destinations = listOf(InetAddress.getByName("198.51.100.1"), InetAddress.getByName("2001:db8::1"))
        val interfaces = mapOf(local4 to "wlan0", local6 to "wlan0")

        fun snapshot(destinations: List<InetAddress>) =
            playbackRouteState(
                listOf("stream.example.test"),
                interfaces,
                resolve = { destinations },
                routeAddress = { if (it.address.size == 4) local4 else local6 },
            )
        assertEquals(snapshot(destinations), snapshot(destinations.reversed()))
    }

    @Test
    fun systemHttpAndSocksSelectionDoNotRequireLocalServiceDns() {
        val uri = URI("https://stream.example.test/videoplayback?token=first")
        val wifi = InetAddress.getByName("192.0.2.2")
        val loopback = InetAddress.getByName("127.0.0.1")
        for (type in listOf(Proxy.Type.HTTP, Proxy.Type.SOCKS)) {
            val proxy = Proxy(type, InetSocketAddress(loopback, 1080))
            val selectedUris = mutableListOf<URI>()
            val selector = selector(listOf(proxy)) { selectedUris += it }
            val state =
                playbackProxyRouteState(
                    uri,
                    mapOf(wifi to "wlan0"),
                    selector,
                    resolve = { error("Local DNS unavailable: $it") },
                    routeAddress = {
                        assertEquals(loopback, it)
                        loopback
                    },
                )
            assertTrue(state.connected)
            assertEquals(listOf(uri), selectedUris)
        }
    }

    @Test
    fun unresolvedProxyNamesAreResolvedWithoutResolvingTheService() {
        val wifi = InetAddress.getByName("192.0.2.2")
        val destination = InetAddress.getByName("198.51.100.1")
        val hosts = mutableListOf<String>()
        val state =
            playbackProxyRouteState(
                URI("https://stream.example.test/audio"),
                mapOf(wifi to "wlan0"),
                selector(listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved("proxy.example.test", 1080)))),
                resolve = {
                    hosts += it
                    if (it != "proxy.example.test") error("Service DNS unavailable")
                    listOf(destination)
                },
                routeAddress = { wifi },
            )
        assertTrue(state.connected)
        assertEquals(listOf("proxy.example.test"), hosts)
    }

    @Test
    fun directAndMultipleProxyFallbacksRemainAvailable() {
        val uri = URI("https://stream.example.test/audio")
        val wifi = InetAddress.getByName("192.0.2.2")
        val failed = InetAddress.getByName("198.51.100.1")
        val reachable = InetAddress.getByName("198.51.100.2")
        val first = Proxy(Proxy.Type.HTTP, InetSocketAddress(failed, 8080))
        val second = Proxy(Proxy.Type.SOCKS, InetSocketAddress(reachable, 1080))

        fun snapshot(proxies: List<Proxy>) =
            playbackProxyRouteState(
                uri,
                mapOf(wifi to "wlan0"),
                selector(proxies),
                resolve = { listOf(reachable) },
                routeAddress = {
                    if (it == failed) throw SocketException("No route")
                    wifi
                },
            )
        assertFalse(snapshot(listOf(first)).connected)
        assertTrue(snapshot(listOf(first, second)).connected)
        assertTrue(snapshot(listOf(first, Proxy.NO_PROXY)).connected)
        assertTrue(snapshot(emptyList()).connected)
        assertEquals(snapshot(emptyList()), snapshot(listOf(Proxy.NO_PROXY)))
    }

    @Test
    fun selectedProxyFingerprintIsStableButTracksEndpointAndTypeChanges() {
        val wifi = InetAddress.getByName("192.0.2.2")
        val bridge = InetAddress.getByName("192.0.2.3")
        val destination = InetAddress.getByName("198.51.100.1")
        val http = Proxy(Proxy.Type.HTTP, InetSocketAddress(destination, 8080))
        val socks = Proxy(Proxy.Type.SOCKS, InetSocketAddress(destination, 1080))

        fun snapshot(
            proxies: List<Proxy>,
            url: String = "https://stream.example.test/audio?token=first",
            interfaces: Map<InetAddress, String> = mapOf(wifi to "wlan0"),
        ) = playbackProxyRouteState(URI(url), interfaces, selector(proxies), { error("DNS unavailable") }, { wifi })
        val original = snapshot(listOf(http, socks))
        assertEquals(original, snapshot(listOf(socks, http, http)))
        assertEquals(original, snapshot(listOf(http, socks), "https://another.example.test/audio?token=second"))
        assertEquals(original, snapshot(listOf(http, socks), interfaces = mapOf(wifi to "wlan0", bridge to "docker0")))
        assertNotEquals(snapshot(listOf(http)), snapshot(listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress(destination, 8081)))))
        assertNotEquals(snapshot(listOf(http)), snapshot(listOf(Proxy(Proxy.Type.SOCKS, InetSocketAddress(destination, 8080)))))
        assertNotEquals(snapshot(listOf(http)), snapshot(listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress(bridge, 8080)))))
    }

    private fun selector(
        proxies: List<Proxy>,
        onSelect: (URI) -> Unit = {},
    ): ProxySelector =
        object : ProxySelector() {
            override fun select(uri: URI): List<Proxy> {
                onSelect(uri)
                return proxies
            }

            override fun connectFailed(
                uri: URI,
                sa: SocketAddress,
                ioe: IOException,
            ) = Unit
        }

    @Test
    fun retriesAfterSnapshotFailure() {
        runBlocking {
            val scope = CoroutineScope(coroutineContext + SupervisorJob())
            val attempts = AtomicInteger()
            val initialState = PlaybackNetworkState("network-initial")
            val recoveredState = PlaybackNetworkState("network-recovered")
            PlaybackNetworkStateStore.publish(initialState)
            val monitor =
                JvmPlaybackNetworkMonitor(scope, pollIntervalMs = 10, snapshot = {
                    if (attempts.incrementAndGet() == 1) {
                        throw SocketException("GetIfTable2 failed")
                    }
                    recoveredState
                })
            try {
                monitor.start()
                withTimeout(5_000) { PlaybackNetworkStateStore.state.first { it == recoveredState } }
            } finally {
                monitor.stop()
                scope.coroutineContext[Job]!!.cancelAndJoin()
            }
        }
    }
}
