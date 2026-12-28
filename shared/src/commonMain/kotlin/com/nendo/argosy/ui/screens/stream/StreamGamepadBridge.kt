package com.nendo.argosy.ui.screens.stream

import com.nendo.argosy.platform.PlatformKeyEvent as KeyEvent
import com.nendo.argosy.platform.name
import com.nendo.argosy.platform.action
import com.nendo.argosy.platform.device
import com.nendo.argosy.platform.deviceId
import com.nendo.argosy.platform.downTime
import com.nendo.argosy.platform.eventTime
import com.nendo.argosy.platform.isFromSource
import com.nendo.argosy.platform.keyCode
import com.nendo.argosy.platform.metaState
import com.nendo.argosy.platform.repeatCount
import com.nendo.argosy.platform.scanCode
import com.nendo.argosy.platform.source
import com.nendo.argosy.core.input.AndroidKeyCodes
import com.nendo.argosy.platform.PlatformMotionEvent as MotionEvent
import com.nendo.argosy.platform.actionMasked
import com.nendo.argosy.platform.getAxisValue
import com.nendo.argosy.core.input.AndroidMotionAxes

/**
 * Android WebView has no Gamepad API, so the stream page reads a virtual standard-mapping pad
 * that this bridge keeps current. Key and motion events update button and axis state; [script]
 * renders the state as a call into the page shim installed by [INSTALL_SCRIPT].
 */
class StreamGamepadBridge {
    private val buttons = FloatArray(BUTTON_COUNT)
    private val axes = FloatArray(AXIS_COUNT)
    private val hat = FloatArray(2)
    private val triggerKeys = FloatArray(2)
    private val triggerAxes = FloatArray(2)

    fun onKey(keyCode: Int, pressed: Boolean): Boolean {
        val index = KEY_BUTTONS[keyCode] ?: return false
        val value = if (pressed) 1f else 0f
        when (index) {
            LEFT_TRIGGER -> triggerKeys[0] = value
            RIGHT_TRIGGER -> triggerKeys[1] = value
            else -> buttons[index] = value
        }
        publishTriggers()
        return true
    }

    private fun publishTriggers() {
        buttons[LEFT_TRIGGER] = maxOf(triggerKeys[0], triggerAxes[0])
        buttons[RIGHT_TRIGGER] = maxOf(triggerKeys[1], triggerAxes[1])
    }

    fun onMotion(axis: (Int) -> Float): Boolean {
        axes[0] = axis(AndroidMotionAxes.AXIS_X)
        axes[1] = axis(AndroidMotionAxes.AXIS_Y)
        axes[2] = axis(AndroidMotionAxes.AXIS_Z)
        axes[3] = axis(AndroidMotionAxes.AXIS_RZ)
        triggerAxes[0] = maxOf(axis(AndroidMotionAxes.AXIS_LTRIGGER), axis(AndroidMotionAxes.AXIS_BRAKE))
        triggerAxes[1] = maxOf(axis(AndroidMotionAxes.AXIS_RTRIGGER), axis(AndroidMotionAxes.AXIS_GAS))
        publishTriggers()
        val hatX = axis(AndroidMotionAxes.AXIS_HAT_X)
        val hatY = axis(AndroidMotionAxes.AXIS_HAT_Y)
        if (hatX != hat[0] || hatY != hat[1]) {
            hat[0] = hatX
            hat[1] = hatY
            buttons[DPAD_LEFT] = if (hatX < -HAT_THRESHOLD) 1f else 0f
            buttons[DPAD_RIGHT] = if (hatX > HAT_THRESHOLD) 1f else 0f
            buttons[DPAD_UP] = if (hatY < -HAT_THRESHOLD) 1f else 0f
            buttons[DPAD_DOWN] = if (hatY > HAT_THRESHOLD) 1f else 0f
        }
        return true
    }

    fun buttonValue(index: Int): Float = buttons[index]

    fun axisValue(index: Int): Float = axes[index]

    fun script(): String =
        "window.__argosyPadSet&&window.__argosyPadSet([${buttons.joinToString(",")}],[${axes.joinToString(",")}]);"

    companion object {
        const val BUTTON_COUNT = 17
        const val AXIS_COUNT = 4
        private const val LEFT_TRIGGER = 6
        private const val RIGHT_TRIGGER = 7
        private const val DPAD_UP = 12
        private const val DPAD_DOWN = 13
        private const val DPAD_LEFT = 14
        private const val DPAD_RIGHT = 15
        private const val HAT_THRESHOLD = 0.5f

        private val KEY_BUTTONS = mapOf(
            AndroidKeyCodes.KEYCODE_BUTTON_A to 0,
            AndroidKeyCodes.KEYCODE_BUTTON_B to 1,
            AndroidKeyCodes.KEYCODE_BUTTON_X to 2,
            AndroidKeyCodes.KEYCODE_BUTTON_Y to 3,
            AndroidKeyCodes.KEYCODE_BUTTON_L1 to 4,
            AndroidKeyCodes.KEYCODE_BUTTON_R1 to 5,
            AndroidKeyCodes.KEYCODE_BUTTON_L2 to LEFT_TRIGGER,
            AndroidKeyCodes.KEYCODE_BUTTON_R2 to RIGHT_TRIGGER,
            AndroidKeyCodes.KEYCODE_BUTTON_SELECT to 8,
            AndroidKeyCodes.KEYCODE_BUTTON_START to 9,
            AndroidKeyCodes.KEYCODE_BUTTON_THUMBL to 10,
            AndroidKeyCodes.KEYCODE_BUTTON_THUMBR to 11,
            AndroidKeyCodes.KEYCODE_DPAD_UP to DPAD_UP,
            AndroidKeyCodes.KEYCODE_DPAD_DOWN to DPAD_DOWN,
            AndroidKeyCodes.KEYCODE_DPAD_LEFT to DPAD_LEFT,
            AndroidKeyCodes.KEYCODE_DPAD_RIGHT to DPAD_RIGHT,
            AndroidKeyCodes.KEYCODE_BUTTON_MODE to 16
        )

        val INSTALL_SCRIPT = """
            (function(){
              function install(w) {
                if (w.__argosyPad) return;
                var pad = {
                  id: 'Xbox 360 Controller (XInput STANDARD GAMEPAD)',
                  index: 0, connected: true, mapping: 'standard', timestamp: w.performance.now(),
                  axes: [0,0,0,0], buttons: [], vibrationActuator: null, hapticActuators: []
                };
                for (var i = 0; i < $BUTTON_COUNT; i++) pad.buttons.push({pressed: false, touched: false, value: 0});
                w.__argosyPad = pad;
                w.navigator.getGamepads = function(){ return [pad, null, null, null]; };
                var e = new w.Event('gamepadconnected'); e.gamepad = pad; w.dispatchEvent(e);
                console.log('argosyPad installed in ' + w.location.pathname);
              }
              function each(w, fn) {
                try { fn(w); } catch (err) { return; }
                for (var i = 0; i < w.frames.length; i++) each(w.frames[i], fn);
              }
              window.__argosyPadSet = function(b, a) {
                each(window, function(w) {
                  install(w);
                  var pad = w.__argosyPad;
                  for (var i = 0; i < b.length; i++) {
                    var v = b[i]; pad.buttons[i].value = v; pad.buttons[i].pressed = v > 0.1; pad.buttons[i].touched = v > 0;
                  }
                  for (var j = 0; j < a.length; j++) pad.axes[j] = a[j];
                  pad.timestamp = w.performance.now();
                  if (!w.__argosyPadAnnounced) {
                    w.__argosyPadAnnounced = true;
                    var e = new w.Event('gamepadconnected'); e.gamepad = pad; w.dispatchEvent(e);
                  }
                });
              };
              each(window, install);
            })();
        """.trimIndent()
    }
}
