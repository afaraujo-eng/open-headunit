package com.andrerinas.openheadunit.fakebox

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import com.andrerinas.openheadunit.App
import com.andrerinas.openheadunit.aap.AapService
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxFrameCodec
import com.andrerinas.openheadunit.connection.carplaybox.CarPlayBoxMessages
import com.andrerinas.openheadunit.connection.projection.ProjectionConnection
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Tests only: starts a CarPlay box session against [FakeBoxConnection] instead of USB. */
class FakeBoxReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext
        val settings = App.provide(app).settings
        settings.hasAcceptedDisclaimer = true
        settings.onboardingVersion = 99
        Log.i(TAG, "platform=${settings.projectionPlatform.key} box=${settings.carPlayBoxEnabled} modes=${settings.connectionModes}")
        ContextCompat.startForegroundService(app, Intent(app, AapService::class.java))
        open(File("/data/local/tmp/teste.h264"), 40)
    }

    private fun open(video: File, triesLeft: Int) {
        val service = AapService.instance
        if (service == null) {
            if (triesLeft > 0) Handler(Looper.getMainLooper()).postDelayed({ open(video, triesLeft - 1) }, 250)
            else Log.e(TAG, "service never started")
            return
        }
        val started = service.carPlayBoxManager.start("fake", FakeBoxConnection(video))
        Log.i(TAG, "session started=$started")
        if (started) service.raiseCarPlayBox()
    }
}

/** Speaks the box side of the protocol: echoes Open, plugs a phone, then streams H.264 and PCM. */
class FakeBoxConnection(private val video: File) : ProjectionConnection {
    private val toApp = LinkedBlockingQueue<ByteArray>(64)
    private val fromApp = CarPlayBoxFrameCodec.Decoder()
    private var pending = ByteArray(0)
    private var pos = 0
    @Volatile private var open = false
    @Volatile private var streaming = false

    override val type = ProjectionConnection.Type.USB
    override val isConnected get() = open
    override val isSingleMessage = false

    override suspend fun connect(): Boolean { open = true; return true }
    override fun disconnect() { open = false; Log.i(TAG, "closed by the app") }

    override fun recvBlocking(buf: ByteArray, length: Int, timeout: Int, readFully: Boolean): Int {
        if (pos >= pending.size) {
            pending = toApp.poll(200, TimeUnit.MILLISECONDS) ?: return if (open) 0 else -1
            pos = 0
        }
        val n = minOf(length, pending.size - pos)
        System.arraycopy(pending, pos, buf, 0, n)
        pos += n
        return n
    }

    override fun sendBlocking(buf: ByteArray, length: Int, timeout: Int): Int {
        for (d in fromApp.feed(buf, 0, length)) {
            if (d !is CarPlayBoxFrameCodec.Decoded.Message) { Log.e(TAG, "bad frame from the app"); continue }
            val p = ByteBuffer.wrap(d.frame.payload).order(ByteOrder.LITTLE_ENDIAN)
            when (d.frame.type) {
                CarPlayBoxMessages.TYPE_OPEN -> {
                    Log.i(TAG, "open ${p.getInt(0)}x${p.getInt(4)} fps=${p.getInt(8)}")
                    if (!streaming) { streaming = true; Thread({ stream() }, "fake_box").start() }
                }
                CarPlayBoxMessages.TYPE_TOUCH ->
                    Log.i(TAG, "touch action=${p.getInt(0)} x=${p.getInt(4)} y=${p.getInt(8)}")
                CarPlayBoxMessages.TYPE_COMMAND -> Log.i(TAG, "command ${p.getInt(0)}")
            }
        }
        return length
    }

    private fun send(type: Int, payload: ByteArray) {
        while (open && !toApp.offer(CarPlayBoxFrameCodec.encode(type, payload), 200, TimeUnit.MILLISECONDS)) { /* full */ }
    }

    private fun stream() {
        val frames = split(video.readBytes())
        Log.i(TAG, "video frames=${frames.size}")
        send(CarPlayBoxMessages.TYPE_OPEN, ByteArray(28))
        send(CarPlayBoxMessages.TYPE_BOX_BT_NAME, "AutoKit-Teste".toByteArray())
        Thread.sleep(1500)
        send(CarPlayBoxMessages.TYPE_PLUGGED, le(8).putInt(3).putInt(1).array())
        val pcm = ByteArray(44100 * 4 / 30 / 4 * 4)
        val start = System.nanoTime()
        var n = 0L
        while (open) {
            val f = frames[(n % frames.size).toInt()]
            send(CarPlayBoxMessages.TYPE_VIDEO, le(20 + f.size).putInt(1024).putInt(600).putInt(0).putInt(f.size).putInt(0).put(f).array())
            send(CarPlayBoxMessages.TYPE_AUDIO, le(12 + pcm.size).putInt(1).putFloat(0f).putInt(1).put(pcm).array())
            n++
            if (n % 150 == 0L) Log.i(TAG, "sent $n frames")
            val wait = start + n * 33_333_333L - System.nanoTime()
            if (wait > 0) Thread.sleep(wait / 1_000_000)
        }
    }

    private fun le(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

    /** One picture per access unit delimiter. */
    private fun split(d: ByteArray): List<ByteArray> {
        val at = (0..d.size - 5).filter {
            d[it].toInt() == 0 && d[it + 1].toInt() == 0 && d[it + 2].toInt() == 0 && d[it + 3].toInt() == 1 && d[it + 4].toInt() == 9
        }
        return at.mapIndexed { i, s -> d.copyOfRange(s, if (i + 1 < at.size) at[i + 1] else d.size) }
    }
}

private const val TAG = "FakeBox"
