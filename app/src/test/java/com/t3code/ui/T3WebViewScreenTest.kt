package com.t3code.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class T3WebViewScreenTest {

    @Test
    fun validatesLoopbackOriginAndHtmlOverlayInjection() {
        assertTrue(isAllowedLocalOrigin("http://127.0.0.1:4321/threads", 4321))
        assertFalse(isAllowedLocalOrigin("http://127.0.0.1:9999/threads", 4321))
        assertFalse(isAllowedLocalOrigin("https://evil.example/", 4321))

        val bridge = T3AndroidBridge(
            context = RuntimeEnvironment.getApplication(),
            expectedOrigin = "http://127.0.0.1:4321",
            onImportFolder = {},
            onExportWorkspace = {},
            onOpenExternalUrl = {},
        )
        assertFalse(bridge.isAuthorizedOrigin())
        bridge.updateCommittedOrigin("http://127.0.0.1:4321/index.html")
        assertTrue(bridge.isAuthorizedOrigin())
        bridge.updateCommittedOrigin("https://evil.example/")
        assertFalse(bridge.isAuthorizedOrigin())

        val html = "<html><head><title>T3</title></head><body></body></html>"
        val injected = injectMobileOverlayIntoHtml(html)
        assertTrue(injected.contains("/__t3_android/mobile.css"))
        assertTrue(injected.contains("/__t3_android/android_bridge.js"))
    }
}
