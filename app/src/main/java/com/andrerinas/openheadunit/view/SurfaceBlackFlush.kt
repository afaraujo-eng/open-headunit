package com.andrerinas.openheadunit.view

import android.opengl.EGL14
import android.opengl.GLES20
import android.os.Build
import android.view.Surface
import androidx.annotation.RequiresApi
import com.andrerinas.openheadunit.utils.AppLog

/**
 * Paints a Surface black through a throwaway EGL window surface before a MediaCodec takes it
 * (the "flush black surface" step of AutoKit-style mirroring). Never throws.
 */
object SurfaceBlackFlush {
    fun flush(surface: Surface): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.JELLY_BEAN_MR1 && draw(surface)

    @RequiresApi(Build.VERSION_CODES.JELLY_BEAN_MR1)
    private fun draw(surface: Surface): Boolean {
        var display = EGL14.EGL_NO_DISPLAY
        var eglSurface = EGL14.EGL_NO_SURFACE
        var context = EGL14.EGL_NO_CONTEXT
        var ok = false
        try {
            if (!surface.isValid) {
                AppLog.i("SurfaceBlackFlush: surface invalid, skipped")
                return false
            }
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val ver = IntArray(2)
            if (!EGL14.eglInitialize(display, ver, 0, ver, 1)) throw RuntimeException("eglInitialize")
            val attribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
            val num = IntArray(1)
            if (!EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, num, 0) || num[0] < 1) {
                throw RuntimeException("eglChooseConfig")
            }
            context = EGL14.eglCreateContext(
                display, configs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
            )
            eglSurface = EGL14.eglCreateWindowSurface(display, configs[0], surface, intArrayOf(EGL14.EGL_NONE), 0)
            if (eglSurface == EGL14.EGL_NO_SURFACE) throw RuntimeException("eglCreateWindowSurface")
            if (!EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)) throw RuntimeException("eglMakeCurrent")
            GLES20.glClearColor(0f, 0f, 0f, 1f)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            ok = EGL14.eglSwapBuffers(display, eglSurface)
        } catch (e: Throwable) {
            AppLog.i("SurfaceBlackFlush failed: $e")
        } finally {
            try {
                if (display != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                    if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, eglSurface)
                    if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                    EGL14.eglTerminate(display)
                }
            } catch (e: Throwable) {
                AppLog.i("SurfaceBlackFlush cleanup failed: $e")
            }
        }
        AppLog.i("SurfaceBlackFlush: ${if (ok) "ok" else "not completed"}")
        return ok
    }
}
