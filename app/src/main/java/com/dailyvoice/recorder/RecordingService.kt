package com.dailyvoice.recorder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordingService : Service() {
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private val handler = Handler(Looper.getMainLooper())
    private var startedAt = 0L
    private val rotateTask = object : Runnable {
        override fun run() {
            if (!isRecording) return
            val elapsed = System.currentTimeMillis() - startedAt
            if (elapsed >= SEGMENT_MS) {
                stopCurrent()
                startSegment()
            }
            handler.postDelayed(this, 10_000L)
        }
    }
    private val cleanupTask = object : Runnable {
        override fun run() {
            if (!isRecording) return
            cleanupOldFiles()
            handler.postDelayed(this, CLEANUP_INTERVAL_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopRecording()
                return START_NOT_STICKY
            }
            ACTION_START, null -> {
                if (!isRecording) {
                    val notification = buildNotification()
                    if (Build.VERSION.SDK_INT >= 29) {
                        startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
                    } else {
                        startForeground(NOTIFICATION_ID, notification)
                    }
                    isRecording = true
                    cleanupOldFiles()
                    startSegment()
                    handler.postDelayed(rotateTask, 10_000L)
                    handler.postDelayed(cleanupTask, CLEANUP_INTERVAL_MS)
                }
            }
        }
        return START_STICKY
    }

    private fun recordingsDir(): File =
        File(getExternalFilesDir(Environment.DIRECTORY_MUSIC), "DailyVoiceRecorder").apply { mkdirs() }

    private fun startSegment() {
        try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val useOpus = Build.VERSION.SDK_INT >= 29
            val file = File(recordingsDir(), "Voice_$stamp." + if (useOpus) "ogg" else "m4a")
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            if (useOpus) {
                r.setOutputFormat(MediaRecorder.OutputFormat.OGG)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
                r.setAudioSamplingRate(16000)
                r.setAudioEncodingBitRate(24000)
            } else {
                r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                r.setAudioSamplingRate(16000)
                r.setAudioEncodingBitRate(32000)
            }
            r.setAudioChannels(1)
            r.setOutputFile(file.absolutePath)
            r.setOnErrorListener { _, _, _ ->
                handler.post {
                    stopCurrent()
                    if (isRecording) startSegment()
                }
            }
            r.prepare()
            r.start()
            recorder = r
            currentFile = file
            startedAt = System.currentTimeMillis()
        } catch (_: Exception) {
            stopCurrent()
            stopRecording()
        }
    }

    private fun stopCurrent() {
        val r = recorder ?: return
        recorder = null
        try { r.stop() } catch (_: Exception) { currentFile?.delete() }
        try { r.reset(); r.release() } catch (_: Exception) {}
        currentFile = null
    }

    private fun cleanupOldFiles() {
        val cutoff = System.currentTimeMillis() - RETENTION_MS
        recordingsDir().listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) file.delete()
        }
    }

    private fun stopRecording() {
        isRecording = false
        handler.removeCallbacks(rotateTask)
        handler.removeCallbacks(cleanupTask)
        stopCurrent()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun buildNotification(): Notification {
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, RecordingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID)
            else @Suppress("DEPRECATION") Notification.Builder(this)
        return builder
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("DayVoice")
            .setContentText("التسجيل الصوتي يعمل")
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(Notification.Action.Builder(null, "إيقاف", stop).build())
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL_ID, "حالة التسجيل", NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "إشعار صامت أثناء التسجيل"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
                lockscreenVisibility = Notification.VISIBILITY_SECRET
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.dailyvoice.recorder.START"
        const val ACTION_STOP = "com.dailyvoice.recorder.STOP"
        private const val CHANNEL_ID = "recording_status"
        private const val NOTIFICATION_ID = 101
        private const val SEGMENT_MS = 2 * 60 * 60 * 1000L
        private const val RETENTION_MS = 30L * 24 * 60 * 60 * 1000
        private const val CLEANUP_INTERVAL_MS = 6L * 60 * 60 * 1000
        @Volatile var isRecording = false
            private set
    }
}
