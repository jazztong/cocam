package io.github.jazztong.cocam

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.provider.MediaStore
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.VisibleForTesting
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.jazztong.cocam.coach.Box
import io.github.jazztong.cocam.coach.Control
import java.util.Locale

/**
 * Taps the mode and zoom in the phone's camera app, which Android only allows an accessibility service to do.
 * It looks at camera apps alone, and only when the smart guide asks it to.
 */
class CameraControl : AccessibilityService() {
    /** The texts on the camera's screen, with what each belongs to. */
    class Look(val controls: List<Control>, private val nodes: List<AccessibilityNodeInfo>, val parts: List<String>) {
        fun node(at: Int) = nodes[at]

        override fun toString() = controls.joinToString("\n") {
            "%s%s at %.2f, %.2f".format(
                Locale.ROOT, it.text, if (it.selected) " (chosen)" else "", it.box.centerX, it.box.centerY)
        }
    }

    private val cameras by lazy {
        val intent = Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
        packageManager.queryIntentActivities(intent, 0).map { it.activityInfo.packageName }.toSet()
    }

    override fun onServiceConnected() {
        running = this
        if (!asked) return
        asked = false
        // Saves the user the way back from the settings.
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun onUnbind(intent: Intent?): Boolean {
        running = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    /** Null when no camera app is on the screen. */
    fun look(): Look? {
        if (Build.VERSION.SDK_INT >= 33) clearCache()
        val root = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { it.root }.firstOrNull { it.packageName in cameras || it.packageName == alsoCamera } ?: return null
        val screen = Rect().also(root::getBoundsInScreen)
        if (screen.isEmpty) return null

        val controls = mutableListOf<Control>()
        val nodes = mutableListOf<AccessibilityNodeInfo>()
        val parts = mutableListOf("${root.packageName}")
        val queue = ArrayDeque(listOf(root))
        var visited = 0
        while (queue.isNotEmpty() && visited++ < MAX_NODES) {
            val node = queue.removeFirst()
            for (i in 0 until node.childCount) node.getChild(i)?.let(queue::add)
            if (!node.isVisibleToUser) continue
            val at = Rect().also(node::getBoundsInScreen)
            val box = Box(
                (at.left - screen.left).toFloat() / screen.width(), (at.top - screen.top).toFloat() / screen.height(),
                (at.right - screen.left).toFloat() / screen.width(), (at.bottom - screen.top).toFloat() / screen.height(),
            )
            if (DebugLog.on) parts += partOf(node, box)
            for (text in setOfNotNull(node.text?.toString(), node.contentDescription?.toString())) {
                controls += Control(text, box, node.isSelected || node.isChecked)
                nodes += node
            }
        }
        return Look(controls, nodes, parts)
    }

    /** One line about a part of the camera's screen, for buttons that have no text. */
    private fun partOf(node: AccessibilityNodeInfo, box: Box) = listOfNotNull(
        node.className?.toString()?.substringAfterLast('.'), node.viewIdResourceName?.substringAfter('/'),
        node.text?.let { "“$it”" }, node.contentDescription?.let { "($it)" },
        "clickable".takeIf { node.isClickable }, "chosen".takeIf { node.isSelected || node.isChecked }, DebugLog.textOf(box),
    ).joinToString(" ")

    /** Whether a camera app is on the screen, null when Android does not tell which apps are. */
    fun seesCamera(): Boolean? {
        if (Build.VERSION.SDK_INT >= 33) clearCache()
        val apps = windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { it.root?.packageName?.toString() } - packageName
        return if (apps.isEmpty()) null else apps.any { it in cameras }
    }

    /** Whether the phone's own quick settings or notifications were pulled over the camera. */
    fun isCovered(): Boolean {
        val screen = windows.maxOfOrNull { window -> Rect().also(window::getBoundsInScreen).height() } ?: return false
        return windows.any {
            val at = Rect().also(it::getBoundsInScreen)
            it.type == AccessibilityWindowInfo.TYPE_SYSTEM && it.isFocused && at.height() > screen / 2
        }
    }

    /** The apps on the screen. */
    fun windowNames() = windows.joinToString("\n") { "${it.type}: ${it.root?.packageName}" }

    fun tap(node: AccessibilityNodeInfo) {
        val button = generateSequence(node) { it.parent }.take(4).firstOrNull { it.isClickable }
        if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
        // Some camera apps draw their controls themselves and only react to a finger.
        val at = Rect().also(node::getBoundsInScreen)
        val path = Path().apply { moveTo(at.exactCenterX(), at.exactCenterY()) }
        val touch = GestureDescription.StrokeDescription(path, 0, 50)
        dispatchGesture(GestureDescription.Builder().addStroke(touch).build(), null, null)
    }

    companion object {
        private const val MAX_NODES = 600

        /** The service, once the user turned it on in the phone's settings. */
        var running by mutableStateOf<CameraControl?>(null)
            private set

        private var asked = false

        /** Opens the phone's settings, where only the user can turn this on. */
        fun askFor(context: Context) {
            asked = true
            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        /** An app to take for a camera app. */
        @VisibleForTesting
        @Volatile var alsoCamera: String? = null

        /** Only one of the two builds has it. */
        fun isOffered(context: Context) = try {
            context.packageManager.getServiceInfo(ComponentName(context, CameraControl::class.java), 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }
}
