package com.dailyvoice.recorder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class RecordingService : Service() {
    private var recorder: MediaRecorder? = null
    private var currentFile: File? = null
    private val handler = Handler(Looper.getMainLooper())
    private val audioManager by lazy { getSystemService(AudioManager::class.java) }
    private var startedAt = 0L
    private var retryDelayMs = RETRY_INTERVAL_MS

    private val retryTask = object : Runnable {
        override fun run() {
            if (!isRecording || recorder != null) return
            if (isPhoneCallActive() || hasExternalRecorder()) {
                handler.postDelayed(this, RETRY_INTERVAL_MS)
                return
            }
            startSegment()
        }
    }

    private val rotateTask = object : Runnable {
        override fun run() {
            if (!isRecording) return
            if (recorder != null && System.currentTimeMillis() - startedAt >= SEGMENT_MS) {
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

    private val audioCallback = if (Build.VERSION.SDK_INT >= 24) {
        object : AudioManager.AudioRecordingCallback() {
            override fun onRecordingConfigChanged(configs: MutableList<android.media.AudioRecordingConfiguration>?) {
                handler.post { handleAudioAvailabilityChanged() }
            }
        }
    } else null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        if (Build.VERSION.SDK_INT >= 24) {
            audioCallback?.let { audioManager.registerAudioRecordingCallback(it, handler) }
        }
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
                    retryDelayMs = RETRY_INTERVAL_MS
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

    private fun isPhoneCallActive(): Boolean {
        return try {
            audioManager.mode == AudioManager.MODE_IN_CALL ||
                audioManager.mode == AudioManager.MODE_IN_COMMUNICATION
        } catch (_: Exception) { false }
    }

    private fun hasExternalRecorder(): Boolean {
        if (Build.VERSION.SDK_INT < 24) return false
        return try {
            val activeCount = audioManager.activeRecordingConfigurations.size
            if (recorder == null) activeCount > 0 else activeCount > 1
        } catch (_: Exception) {
            false
        }
    }

    private fun handleAudioAvailabilityChanged() {
        if (!isRecording) return
        if (recorder != null) {
            val configs = if (Build.VERSION.SDK_INT >= 24) {
                try { audioManager.activeRecordingConfigurations }
                catch (_: Exception) { emptyList() }
            } else emptyList()

            val silenced = Build.VERSION.SDK_INT >= 29 &&
                configs.any { it.isClientSilenced }

            if (silenced || hasExternalRecorder()) {
                stopCurrent()
                scheduleRetry()
                return
            }
        } else if (!isPhoneCallActive() && !hasExternalRecorder()) {
            handler.removeCallbacks(retryTask)
            startSegment()
        }
    }

    private fun scheduleRetry() {
        if (!isRecording) return
        handler.removeCallbacks(retryTask)
        handler.postDelayed(retryTask, retryDelayMs)
        retryDelayMs = (retryDelayMs * 2).coerceAtMost(MAX_RETRY_DELAY_MS)
    }

    private fun startSegment() {
        if (!isRecording || recorder != null) return
        if (isPhoneCallActive() || hasExternalRecorder()) {
            scheduleRetry()
            return
        }

        var file: File? = null
        var candidate: MediaRecorder? = null
        try {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val useOpus = Build.VERSION.SDK_INT >= 29
            file = File(recordingsDir(), "Voice_$stamp." + if (useOpus) "ogg" else "m4a")
            candidate = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            candidate.setAudioSource(MediaRecorder.AudioSource.MIC)
            if (useOpus) {
                candidate.setOutputFormat(MediaRecorder.OutputFormat.OGG)
                candidate.setAudioEncoder(MediaRecorder.AudioEncoder.OPUS)
                candidate.setAudioSamplingRate(16000)
                candidate.setAudioEncodingBitRate(24000)
            } else {
                candidate.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                candidate.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                candidate.setAudioSamplingRate(16000)
                candidate.setAudioEncodingBitRate(32000)
            }
            candidate.setAudioChannels(1)
            candidate.setOutputFile(file.absolutePath)
            candidate.setOnErrorListener { _, _, _ ->
                handler.post {
                    stopCurrent()
                    scheduleRetry()
                }
            }
            candidate.prepare()
            candidate.start()
            recorder = candidate
            currentFile = file
            startedAt = System.currentTimeMillis()
            retryDelayMs = RETRY_INTERVAL_MS
            handler.removeCallbacks(retryTask)
        } catch (_: Exception) {
            try { candidate?.release() } catch (_: Exception) {}
            file?.delete()
            recorder = null
            currentFile = null
                scheduleRetry()
        }
    }

    private fun stopCurrent() {
        val r = recorder ?: return
        recorder = null
        try { r.stop() } catch (_: Exception) { currentFile?.delete() }
        try { r.reset(); r.release() } catch (_: Exception) {}
        val finishedFile = currentFile
        currentFile = null
        if (finishedFile != null && (!finishedFile.exists() || finishedFile.length() <= 0L)) {
            finishedFile.delete()
        }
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
        handler.removeCallbacks(retryTask)
        stopCurrent()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        if (Build.VERSION.SDK_INT >= 24) {
            try { audioCallback?.let { audioManager.unregisterAudioRecordingCallback(it) } } catch (_: Exception) {}
        }
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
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
        private const val RETRY_INTERVAL_MS = 10_000L
        private const val MAX_RETRY_DELAY_MS = 60_000L
        @Volatile var isRecording = false
            private set
    }
}
