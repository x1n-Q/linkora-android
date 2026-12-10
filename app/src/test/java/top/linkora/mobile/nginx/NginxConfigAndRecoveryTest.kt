package top.linkora.mobile.nginx

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NginxConfigAndRecoveryTest {
    @Test
    fun generatesPcreFreeReverseProxyConfig() {
        val root = File("/data/user/0/top.linkora.mobile/files/nginx")
        val conf = NginxConfigStore.generateConfig(
            NginxSettings(
                mode = NginxMode.ReverseProxy,
                listenPort = 8080,
                lanAccess = false,
                upstreamHost = "127.0.0.1",
                upstreamPort = 8787,
            ),
            root,
        )
        assertTrue(conf.contains("daemon off;"))
        assertTrue(conf.contains("master_process off;"))
        assertTrue(conf.contains("listen 127.0.0.1:8080;"))
        assertTrue(conf.contains("proxy_pass http://127.0.0.1:8787;"))
        assertFalse("Config must stay PCRE-free (no regex locations)", conf.contains("location ~"))
    }

    @Test
    fun generatesStaticLanConfigAndSanitizesHost() {
        val root = File("/data/user/0/top.linkora.mobile/files/nginx")
        val conf = NginxConfigStore.generateConfig(
            NginxSettings(
                mode = NginxMode.StaticSite,
                listenPort = 9090,
                lanAccess = true,
                upstreamHost = "bad; host",
                upstreamPort = 8787,
            ),
            root,
        )
        assertTrue(conf.contains("listen 9090;"))
        assertTrue(conf.contains("try_files \$uri \$uri/ =404;"))
        assertEquals("127.0.0.1", NginxConfigStore.sanitizeHost("bad; host"))
        assertEquals("127.0.0.1", NginxConfigStore.sanitizeHost(""))
        assertEquals("localhost", NginxConfigStore.sanitizeHost("localhost"))
    }

    @Test
    fun strictlyMatchesOnlyOwnedNginxDaemon() {
        val root = File("/data/user/0/top.linkora.mobile.pccontrolqa/files/nginx")
        val conf = File(root, "conf/nginx.conf")
        val owned = listOf(
            "/data/app/~~xyz/top.linkora.runtime.nginx/lib/arm64/libnginx_runtime.so",
            "-p", root.absolutePath,
            "-c", conf.absolutePath,
        )
        assertTrue(NginxRuntimeService.isOwnedNginxCommandLine(owned, root, conf))

        val otherApp = listOf(
            "/data/app/~~xyz/top.linkora.runtime.nginx/lib/arm64/libnginx_runtime.so",
            "-p", "/data/user/0/top.linkora.mobile/files/nginx",
            "-c", "/data/user/0/top.linkora.mobile/files/nginx/conf/nginx.conf",
        )
        assertFalse(NginxRuntimeService.isOwnedNginxCommandLine(otherApp, root, conf))
        assertFalse(NginxRuntimeService.isOwnedNginxCommandLine(listOf("/system/bin/sh"), root, conf))
    }
}
