package com.ivory.magicgardenspatial.content.roomgarden

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.Window

/** Read-only Activity Window tap; every dispatch and return value stays with the original callback.
 * Spatial attachment windows may bypass it: absence of events is not proof of no cancellation. */
internal object IvyAndroidInputObserver {
    fun install(context:Context,session:RoomIvySession):()->Unit {
        var current=context
        val seen=mutableSetOf<Context>()
        while(current is ContextWrapper && current !is Activity && seen.add(current)) current=current.baseContext
        val window=(current as? Activity)?.window
        val original=window?.callback
        if(window==null || original==null) {
            session.diagnosticLifecycle("androidWindowObserverUnavailable")
            return {}
        }
        fun observe(event:MotionEvent) {
            if(!session.drawing.planting) return
            val action=when(event.actionMasked) {
                MotionEvent.ACTION_DOWN -> "DOWN"
                MotionEvent.ACTION_UP -> "UP"
                MotionEvent.ACTION_POINTER_DOWN -> "POINTER_DOWN"
                MotionEvent.ACTION_POINTER_UP -> "POINTER_UP"
                MotionEvent.ACTION_CANCEL -> "CANCEL"
                MotionEvent.ACTION_MOVE -> "MOVE"
                MotionEvent.ACTION_BUTTON_PRESS -> "BUTTON_PRESS"
                MotionEvent.ACTION_BUTTON_RELEASE -> "BUTTON_RELEASE"
                else -> "OTHER_${event.actionMasked}"
            }
            session.diagnosticAndroid(action,event.eventTime,SystemClock.uptimeMillis(),event.source,event.buttonState,event.deviceId,event.flags)
        }
        val callback=object:Window.Callback by original {
            override fun dispatchTouchEvent(event:MotionEvent):Boolean {
                observe(event); return original.dispatchTouchEvent(event)
            }
            override fun dispatchGenericMotionEvent(event:MotionEvent):Boolean {
                observe(event); return original.dispatchGenericMotionEvent(event)
            }
            override fun onWindowFocusChanged(hasFocus:Boolean) {
                session.diagnosticLifecycle("windowFocus=$hasFocus")
                original.onWindowFocusChanged(hasFocus)
            }
        }
        window.callback=callback
        session.diagnosticLifecycle("androidWindowObserverInstalled")
        return {
            if(window.callback===callback) window.callback=original
            session.diagnosticLifecycle("androidWindowObserverDisposed")
        }
    }
}
