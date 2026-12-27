package app.linkload.core.platform

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import org.slf4j.LoggerFactory

/**
 * Windows draws the title bar itself and keeps it white unless an app asks for the dark one.
 * Other systems follow their own setting, so this does nothing there.
 */
object TitleBar {
    @Suppress("FunctionName")
    private interface DwmApi : Library {
        fun DwmSetWindowAttribute(hwnd: Pointer, attribute: Int, value: IntByReference, size: Int): Int
    }

    private const val USE_IMMERSIVE_DARK_MODE = 20
    /** The same setting on Windows 10 before version 2004. */
    private const val USE_IMMERSIVE_DARK_MODE_OLD = 19

    private val log = LoggerFactory.getLogger(TitleBar::class.java)
    private val dwm by lazy { Native.load("dwmapi", DwmApi::class.java) }

    /** Best effort: on failure the title bar just stays as it is. */
    fun setDark(windowHandle: Long, dark: Boolean) {
        if (!Os.isWindows || windowHandle == 0L) return
        try {
            val hwnd = Pointer(windowHandle)
            val value = IntByReference(if (dark) 1 else 0)
            if (dwm.DwmSetWindowAttribute(hwnd, USE_IMMERSIVE_DARK_MODE, value, Int.SIZE_BYTES) != 0) {
                dwm.DwmSetWindowAttribute(hwnd, USE_IMMERSIVE_DARK_MODE_OLD, value, Int.SIZE_BYTES)
            }
        } catch (e: Throwable) { // includes UnsatisfiedLinkError
            log.warn("couldn't set the title bar color: {}", e.toString())
        }
    }
}
