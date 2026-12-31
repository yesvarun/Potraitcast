package com.yesvarun.dubhashiya

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.*
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Log
import kotlin.concurrent.thread

/** Copies the sound this app's own browser is playing. Nothing is recorded or sent anywhere. */
class ListenService : Service() {
    private var projection: MediaProjection? = null
    private var rec: AudioRecord? = null
    @Volatile private var on = false

    override fun onBind(i: Intent?) = null

    override fun onStartCommand(i: Intent?, flags: Int, id: Int): Int {
        val data = i?.getParcelableExtra<Intent>("data")
        if (i?.action == "stop" || data == null) { stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel("listen", "Live subtitles", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, ListenService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, "listen").setSmallIcon(R.drawable.ic_note).setContentTitle("Subtitles are on")
            .setContentText(if (Proof.active && Proof.hears) "Hearing the video. Its sound goes to Gemini for proofreading." else "Hearing the video. The sound stays on the phone.").setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build()).build()
        try {
            startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            end()
            val p = getSystemService(MediaProjectionManager::class.java).getMediaProjection(i.getIntExtra("code", 0), data)!!
            p.registerCallback(object : MediaProjection.Callback() { override fun onStop() { stopSelf() } }, Handler(Looper.getMainLooper()))
            projection = p; begin(p)
        } catch (e: Throwable) { Log.e("Dubhashiya", "listen", e); Session.refused(); stopSelf() }
        return START_NOT_STICKY
    }

    @android.annotation.SuppressLint("MissingPermission")
    private fun begin(p: MediaProjection) {
        val want = AudioPlaybackCaptureConfiguration.Builder(p).addMatchingUsage(AudioAttributes.USAGE_MEDIA).addMatchingUsage(AudioAttributes.USAGE_GAME)
            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).addMatchingUid(Process.myUid()).build()
        val r = AudioRecord.Builder().setAudioPlaybackCaptureConfig(want).setBufferSizeInBytes(RATE * 2 * 2)
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_IN_MONO).build()).build()
        rec = r; on = true; r.startRecording(); Session.hearing()
        thread(name = "sound") {
            val b = ShortArray(RATE / 10)
            while (on) {
                val k = r.read(b, 0, b.size)
                if (k < 0) break
                if (k > 0) Session.sound(FloatArray(k) { b[it] / 32768f })
            }
            r.release()
        }
    }

    private fun end() { on = false; rec = null; projection?.stop(); projection = null }
    override fun onDestroy() { end(); Session.soundEnded(); super.onDestroy() }

    companion object {
        const val RATE = 16000
        fun start(c: Context, code: Int, data: Intent) = c.startForegroundService(Intent(c, ListenService::class.java).putExtra("code", code).putExtra("data", data))
        fun stop(c: Context) { c.stopService(Intent(c, ListenService::class.java)) }
    }
}
