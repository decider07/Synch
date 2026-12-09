package com.synch.receiver.daemon

import android.hardware.input.InputManager
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import java.io.DataInputStream
import java.io.EOFException

/**
 * Persistent input injection daemon launched by the phone over ADB Stream 2 via `app_process`:
 * `CLASSPATH=$(pm path com.synch.receiver | sed 's/package://') app_process /system/bin com.synch.receiver.daemon.FastInputDaemon`
 *
 * Reads compact binary commands from stdin and injects via `InputManager.injectInputEvent(..., ASYNC)`
 * in <5ms without spawning `input keyevent` processes per button tap.
 */
object FastInputDaemon {
    private const val INJECT_INPUT_EVENT_MODE_ASYNC = 0

    @JvmStatic
    fun main(args: Array<String>) {
        if (Looper.getMainLooper() == null) {
            Looper.prepareMainLooper()
        }

        val inputManager = InputManager::class.java
            .getMethod("getInstance")
            .invoke(null) as InputManager
        val injectMethod = InputManager::class.java
            .getMethod("injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType)

        val stream = DataInputStream(System.`in`)
        var cursorX = 960f
        var cursorY = 540f

        while (true) {
            try {
                val opcode = stream.readByte().toInt()
                when (opcode) {
                    1 -> {
                        val keyCode = stream.readInt()
                        val isLongPress = stream.readByte().toInt() != 0
                        val now = SystemClock.uptimeMillis()
                        val down = KeyEvent(
                            now, now, KeyEvent.ACTION_DOWN, keyCode,
                            if (isLongPress) 1 else 0, 0,
                            KeyCharacterMap.VIRTUAL_KEYBOARD, 0,
                            if (isLongPress) KeyEvent.FLAG_LONG_PRESS else 0,
                            InputDevice.SOURCE_DPAD
                        )
                        injectMethod.invoke(inputManager, down, INJECT_INPUT_EVENT_MODE_ASYNC)
                        val up = KeyEvent(
                            now, now + if (isLongPress) 120L else 12L, KeyEvent.ACTION_UP, keyCode,
                            0, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0,
                            InputDevice.SOURCE_DPAD
                        )
                        injectMethod.invoke(inputManager, up, INJECT_INPUT_EVENT_MODE_ASYNC)
                    }
                    2 -> {
                        val dx = stream.readFloat()
                        val dy = stream.readFloat()
                        val actionOrdinal = stream.readByte().toInt()
                        cursorX = (cursorX + dx).coerceIn(0f, 1920f)
                        cursorY = (cursorY + dy).coerceIn(0f, 1080f)
                        val now = SystemClock.uptimeMillis()
                        val motionAction = if (actionOrdinal == 1) MotionEvent.ACTION_DOWN else MotionEvent.ACTION_HOVER_MOVE
                        val ev = MotionEvent.obtain(now, now, motionAction, cursorX, cursorY, 0)
                        ev.source = InputDevice.SOURCE_MOUSE
                        injectMethod.invoke(inputManager, ev, INJECT_INPUT_EVENT_MODE_ASYNC)
                        if (actionOrdinal == 1) {
                            val up = MotionEvent.obtain(now, now + 15L, MotionEvent.ACTION_UP, cursorX, cursorY, 0)
                            up.source = InputDevice.SOURCE_MOUSE
                            injectMethod.invoke(inputManager, up, INJECT_INPUT_EVENT_MODE_ASYNC)
                            up.recycle()
                        }
                        ev.recycle()
                    }
                    else -> break
                }
            } catch (_: EOFException) {
                break
            } catch (t: Throwable) {
                System.err.println("FastInputDaemon error: ${t.message}")
            }
        }
    }
}
