package com.jarvis.assistant.automation.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Rect
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * The single accessibility service that lets JARVIS actually drive other apps:
 * WhatsApp send / call / delete, YouTube auto-play, subscribe and fullscreen,
 * plus the node lookups ActionVerifier uses to confirm an action really landed.
 */
class JarvisAccessibilityService : AccessibilityService() {

    private sealed class Pending {
        class WhatsAppSend(val message: String) : Pending()
        class WhatsAppCall(val video: Boolean) : Pending()
        class WhatsAppDelete(val forEveryone: Boolean) : Pending()
        class YouTubeAutoPlay : Pending()
        class YouTubeSubscribe : Pending()
        class YouTubeFullscreen : Pending()
        class SkipAd : Pending()
    }

    private var pending: Pending? = null
    private var attempts = 0
    private var armedAt = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(TAG, "JARVIS accessibility service connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        Log.i(TAG, "JARVIS accessibility service unbound")
        return if (intent == null) true else super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    override fun onInterrupt() {
        Log.w(TAG, "Accessibility service interrupted")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        val action = pending ?: return
        if (attempts >= MAX_ATTEMPTS || System.currentTimeMillis() - armedAt > TIMEOUT_MS) {
            pending = null
            attempts = 0
            return
        }
        attempts++
        if (runPending(action)) {
            Log.i(TAG, "Armed accessibility action completed")
            pending = null
            attempts = 0
        }
    }

    private fun arm(action: Pending) {
        pending = action
        attempts = 0
        armedAt = System.currentTimeMillis()
    }

    private fun runPending(action: Pending): Boolean = when (action) {
        is Pending.WhatsAppSend -> clickWhatsAppSend()
        is Pending.WhatsAppCall -> clickWhatsAppCall(action.video)
        is Pending.WhatsAppDelete -> clickWhatsAppDelete(action.forEveryone)
        is Pending.YouTubeAutoPlay -> clickFirstYouTubeResult()
        is Pending.YouTubeSubscribe -> subscribeChannel()
        is Pending.YouTubeFullscreen -> enterFullscreen()
        is Pending.SkipAd -> skipAd()
    }

    fun getActiveRootNode(): AccessibilityNodeInfo? = try {
        rootInActiveWindow
    } catch (e: Exception) {
        Log.w(TAG, "Active root unavailable: " + e.message)
        null
    }

    fun getAppRootNode(): AccessibilityNodeInfo? {
        var node = getActiveRootNode()
        var hops = 0
        while (node != null && node.parent != null && hops < 2) {
            node = node.parent
            hops++
        }
        return node ?: getActiveRootNode()
    }

    fun findNodeCoveringRect(root: AccessibilityNodeInfo, rect: Rect): AccessibilityNodeInfo? {
        if (rect.width() <= 0 || rect.height() <= 0) return null
        var best: AccessibilityNodeInfo? = null
        var bestArea = Int.MAX_VALUE
        forEachNode(root) { node ->
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.contains(rect.centerX(), rect.centerY())) {
                val area = bounds.width() * bounds.height()
                if (area in 1 until bestArea) {
                    bestArea = area
                    best = node
                }
            }
        }
        return best
    }

    fun findNodeWithInputFocus(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var focused: AccessibilityNodeInfo? = null
        forEachNode(root) { node ->
            if (focused == null && node.isEditable && node.isFocused) focused = node
        }
        if (focused != null) return focused
        val viaFocus = try { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) } catch (e: Exception) { null }
        if (viaFocus != null) return viaFocus
        var firstEditable: AccessibilityNodeInfo? = null
        forEachNode(root) { node ->
            if (firstEditable == null && node.isEditable && node.isVisibleToUser) firstEditable = node
        }
        return firstEditable
    }

    private fun forEachNode(root: AccessibilityNodeInfo, visit: (AccessibilityNodeInfo) -> Unit) {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < MAX_NODES) {
            val node = queue.removeFirst()
            visited++
            visit(node)
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                queue.add(child)
            }
        }
    }

    fun skipAd(): Boolean {
        val root = getActiveRootNode() ?: return false
        val node = findFirst(root) { text -> text.contains("skip", ignoreCase = true) && text.contains("ad", ignoreCase = true) }
            ?: findFirst(root) { text -> text.trim().equals("Skip", ignoreCase = true) }
            ?: return false
        return clickNode(node)
    }

    fun likeVideo(): Boolean {
        val root = getActiveRootNode() ?: return false
        val node = findFirst(root) { text -> text.equals("like", ignoreCase = true) || text.contains("like this video", ignoreCase = true) }
            ?: return false
        return clickNode(node)
    }

    fun subscribeChannel(): Boolean {
        val root = getActiveRootNode() ?: return false
        val node = findFirst(root) { text -> text.equals("subscribe", ignoreCase = true) }
        val already = findFirst(root) { text -> text.contains("subscribed", ignoreCase = true) }
        if (node == null) return already != null
        return clickNode(node)
    }

    private fun enterFullscreen(): Boolean {
        val root = getActiveRootNode() ?: return false
        val node = findFirst(root) { text ->
            text.contains("full screen", ignoreCase = true) || text.contains("fullscreen", ignoreCase = true)
        } ?: return false
        return clickNode(node)
    }

    private fun clickFirstYouTubeResult(): Boolean {
        val root = getActiveRootNode() ?: return false
        var candidate: AccessibilityNodeInfo? = null
        var bestArea = 0
        forEachNode(root) { node ->
            if (node.isClickable && node.isVisibleToUser) {
                val bounds = Rect()
                node.getBoundsInScreen(bounds)
                val area = bounds.width() * bounds.height()
                if (area > bestArea && area > MIN_RESULT_AREA) {
                    bestArea = area
                    candidate = node
                }
            }
        }
        val target = candidate ?: return false
        return clickNode(target)
    }

    private fun clickWhatsAppSend(): Boolean {
        val root = getActiveRootNode() ?: return false
        val node = findById(root, "send")
            ?: findFirst(root) { text -> text.equals("send", ignoreCase = true) }
            ?: return false
        return clickNode(node)
    }

    private fun clickWhatsAppCall(video: Boolean): Boolean {
        val root = getActiveRootNode() ?: return false
        val wanted = if (video) "video call" else "voice call"
        val node = findFirst(root) { text -> text.contains(wanted, ignoreCase = true) }
            ?: findFirst(root) { text -> text.equals("call", ignoreCase = true) }
            ?: return false
        return clickNode(node)
    }

    private fun clickWhatsAppDelete(forEveryone: Boolean): Boolean {
        val root = getActiveRootNode() ?: return false
        if (forEveryone) {
            val everyone = findFirst(root) { text -> text.contains("delete for everyone", ignoreCase = true) }
            if (everyone != null) return clickNode(everyone)
        }
        val node = findFirst(root) { text -> text.trim().equals("delete", ignoreCase = true) } ?: return false
        return clickNode(node)
    }

    private fun findFirst(root: AccessibilityNodeInfo, matches: (String) -> Boolean): AccessibilityNodeInfo? {
        var hit: AccessibilityNodeInfo? = null
        forEachNode(root) { node ->
            if (hit == null) {
                val label = node.text?.toString() ?: node.contentDescription?.toString() ?: ""
                if (label.isNotBlank() && matches(label.trim())) hit = node
            }
        }
        return hit
    }

    private fun findById(root: AccessibilityNodeInfo, needle: String): AccessibilityNodeInfo? {
        var hit: AccessibilityNodeInfo? = null
        forEachNode(root) { node ->
            if (hit == null) {
                val id = node.viewIdResourceName ?: ""
                if (id.contains(needle, ignoreCase = true)) hit = node
            }
        }
        return hit
    }

    private fun clickNode(node: AccessibilityNodeInfo): Boolean {
        var current: AccessibilityNodeInfo? = node
        var hops = 0
        while (current != null && hops < 4) {
            if (current.isClickable) {
                return try {
                    current.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } catch (e: Exception) {
                    Log.w(TAG, "Click failed: " + e.message)
                    false
                }
            }
            current = current.parent
            hops++
        }
        return try {
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } catch (e: Exception) {
            false
        }
    }

    fun scheduleWhatsAppCallAutoTap(callType: String) {
        val wantsVideo = callType.contains("video", ignoreCase = true)
        val labels = if (wantsVideo) listOf("video call", "Video call", "Video") else listOf("voice call", "Voice call", "Voice", "Call")
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            val root = rootInActiveWindow ?: return@postDelayed
            var target: android.view.accessibility.AccessibilityNodeInfo? = null
            for (label in labels) {
                target = root.findAccessibilityNodeInfosByText(label)?.firstOrNull { it.isClickable }
                if (target != null) break
            }
            target?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
        }, 1400L)
    }

    fun scheduleWhatsAppAutoSend() {
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            val root = rootInActiveWindow ?: return@postDelayed
            val send = root.findAccessibilityNodeInfosByViewId("com.whatsapp:id/send")?.firstOrNull()
                ?: root.findAccessibilityNodeInfosByText("Send")?.firstOrNull()
            send?.performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK)
        }, 1400L)
    }

    companion object {
        fun isRunning(): Boolean = instance != null
        private const val TAG = "JarvisA11y"
        private const val MAX_ATTEMPTS = 25
        private const val TIMEOUT_MS = 15000L
        private const val MAX_NODES = 2500
        private const val MIN_RESULT_AREA = 40000

        @Volatile
        var instance: JarvisAccessibilityService? = null
            private set

        fun triggerWhatsAppSend(message: String) {
            instance?.arm(Pending.WhatsAppSend(message))
        }

        fun triggerWhatsAppCall(video: Boolean) {
            instance?.arm(Pending.WhatsAppCall(video))
        }

        fun triggerWhatsAppDelete(forEveryone: Boolean) {
            instance?.arm(Pending.WhatsAppDelete(forEveryone))
        }

        fun triggerYouTubeAutoPlay() {
            instance?.arm(Pending.YouTubeAutoPlay())
        }

        fun triggerYouTubeSubscribe() {
            instance?.arm(Pending.YouTubeSubscribe())
        }

        fun triggerYouTubeFullscreen(): Boolean {
            val service = instance ?: return false
            service.arm(Pending.YouTubeFullscreen())
            return true
        }

        fun triggerSkipAd(): Boolean {
            val service = instance ?: return false
            service.arm(Pending.SkipAd())
            return true
        }
    }
}
