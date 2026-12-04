package com.dailyvoice.recorder

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var list: LinearLayout
    private lateinit var playerTitle: TextView
    private lateinit var playerClock: TextView
    private lateinit var elapsedText: TextView
    private lateinit var durationText: TextView
    private lateinit var seek: SeekBar
    private lateinit var playPause: Button
    private var player: MediaPlayer? = null
    private var selectedFile: File? = null
    private var userSeeking = false
    private val handler = Handler(Looper.getMainLooper())
    private val playbackRefresh = object : Runnable {
        override fun run() {
            val p = player
            val f = selectedFile
            if (p != null && f != null) {
                try {
                    if (!userSeeking && p.isPlaying.not()) {
                        // Keep the displayed position in sync while paused.
                    }
                    val pos = p.currentPosition
                    val total = p.duration.coerceAtLeast(1)
                    if (!userSeeking) seek.progress = pos
                    elapsedText.text = time(pos)
                    durationText.text = time(total)
                    playerClock.text = "وقت التسجيل: " + recordingClock(f, pos)
                    playPause.text = if (p.isPlaying) "إيقاف مؤقت" else "استكمال"
                } catch (_: Exception) {}
            }
            handler.postDelayed(this, 500)
        }
    }
    private val refresh = object : Runnable {
        override fun run() {
            updateStatus()
            handler.postDelayed(this, 2500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        requestNeededPermissions()
        handler.post(refresh)
        handler.post(playbackRefresh)
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 22, 22, 14)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(0xFFF5F6F8.toInt())
        }
        val title = TextView(this).apply {
            text = "DayVoice"
            textSize = 29f
            setTextColor(0xFF17243A.toInt())
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 2)
        }
        val subtitle = TextView(this).apply {
            text = "تسجيل صوت يومك بالكامل"
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(0xFF687386.toInt())
            setPadding(0, 0, 0, 16)
        }
        status = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(8, 14, 8, 14)
            setBackgroundColor(0xFFE8EDF4.toInt())
        }
        val start = Button(this).apply {
            text = "بدء التسجيل"
            textSize = 16f
            setOnClickListener { startRecording() }
        }
        val stop = Button(this).apply {
            text = "إيقاف التسجيل"
            textSize = 16f
            setOnClickListener {
                stopService(Intent(this@MainActivity, RecordingService::class.java).setAction(RecordingService.ACTION_STOP))
                updateStatus()
            }
        }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        buttons.addView(start, LinearLayout.LayoutParams(0, -2, 1f))
        buttons.addView(stop, LinearLayout.LayoutParams(0, -2, 1f))
        val playerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 12, 14, 12)
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        playerTitle = TextView(this).apply {
            text = "مشغل التسجيلات"
            textSize = 18f
            setTextColor(0xFF17243A.toInt())
        }
        playerClock = TextView(this).apply {
            text = "وقت التسجيل: --:--:--"
            textSize = 14f
            setTextColor(0xFF176B87.toInt())
        }
        seek = SeekBar(this).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar?) { userSeeking = true }
                override fun onStopTrackingTouch(bar: SeekBar?) {
                    val p = player
                    if (p != null) {
                        val target = (bar?.progress ?: 0) * p.duration / 1000
                        p.seekTo(target)
                    }
                    userSeeking = false
                }
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {}
            })
        }
        val times = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        elapsedText = TextView(this).apply { text = "00:00"; textSize = 12f }
        durationText = TextView(this).apply { text = "00:00"; textSize = 12f; gravity = Gravity.END }
        times.addView(elapsedText, LinearLayout.LayoutParams(0, -2, 1f))
        times.addView(durationText, LinearLayout.LayoutParams(0, -2, 1f))
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val back = Button(this).apply { text = "−15 ثانية"; setOnClickListener { seekBy(-15000) } }
        playPause = Button(this).apply { text = "تشغيل / إيقاف"; setOnClickListener { togglePlayback() } }
        val forward = Button(this).apply { text = "+15 ثانية"; setOnClickListener { seekBy(15000) } }
        controls.addView(back)
        controls.addView(playPause)
        controls.addView(forward)
        playerCard.addView(playerTitle)
        playerCard.addView(playerClock)
        playerCard.addView(seek)
        playerCard.addView(times)
        playerCard.addView(controls)
        val refreshButton = Button(this).apply {
            text = "تحديث التسجيلات"
            setOnClickListener { renderFiles() }
        }
        val heading = TextView(this).apply {
            text = "التسجيلات المحفوظة"
            textSize = 19f
            setTextColor(0xFF17243A.toInt())
            setPadding(0, 14, 0, 8)
        }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(list) }
        root.addView(title)
        root.addView(subtitle)
        root.addView(status)
        root.addView(buttons)
        root.addView(playerCard)
        root.addView(refreshButton)
        root.addView(heading)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        renderFiles()
    }

    private fun requestNeededPermissions() {
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = needed.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 40)
    }

    private fun startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestNeededPermissions()
            return
        }
        val intent = Intent(this, RecordingService::class.java).setAction(RecordingService.ACTION_START)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            updateStatus()
        } catch (e: Exception) {
            AlertDialog.Builder(this).setTitle("تعذر بدء التسجيل")
                .setMessage(e.localizedMessage ?: "تحقق من صلاحية الميكروفون")
                .setPositiveButton("حسنًا", null).show()
        }
    }

    private fun recordingsDir(): File =
        File(getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC), "DailyVoiceRecorder")

    private fun updateStatus() {
        val active = RecordingService.isRecording
        status.text = if (active) "● التسجيل يعمل الآن" else "التسجيل متوقف"
        status.setTextColor(if (active) 0xFF16803C.toInt() else 0xFF555555.toInt())
        if (!active) renderFiles()
    }

    private fun renderFiles() {
        if (!::list.isInitialized) return
        list.removeAllViews()
        val files = recordingsDir().listFiles()?.filter { it.isFile && it.length() > 0L }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()
        if (files.isEmpty()) {
            list.addView(TextView(this).apply {
                text = "لا توجد تسجيلات حتى الآن"
                textSize = 15f
                setPadding(8, 12, 8, 12)
            })
            return
        }
        val fmt = SimpleDateFormat("yyyy/MM/dd  hh:mm a", Locale.getDefault())
        files.forEach { file ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(8, 10, 8, 10)
                setBackgroundColor(0xFFFFFFFF.toInt())
            }
            val name = TextView(this).apply {
                text = fmt.format(Date(file.lastModified())) + "   •   " +
                    String.format(Locale.getDefault(), "%.1f MB", file.length() / 1048576.0)
                textSize = 15f
                setTextColor(0xFF263348.toInt())
            }
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val play = Button(this).apply {
                text = "فتح في المشغل"
                setOnClickListener { playFile(file) }
            }
            val delete = Button(this).apply {
                text = "حذف"
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity).setMessage("هل تريد حذف هذا التسجيل نهائيًا؟")
                        .setNegativeButton("إلغاء", null)
                        .setPositiveButton("حذف") { _, _ ->
                            if (selectedFile == file) stopPlayback()
                            file.delete()
                            renderFiles()
                        }.show()
                }
            }
            actions.addView(play)
            actions.addView(delete)
            row.addView(name)
            row.addView(actions)
            list.addView(row)
            list.addView(View(this).apply { setBackgroundColor(0xFFE0E4EA.toInt()) },
                LinearLayout.LayoutParams(-1, 1))
        }
    }

    private fun playFile(file: File) {
        try {
            stopPlayback()
            val mp = MediaPlayer()
            mp.setDataSource(file.absolutePath)
            mp.setOnPreparedListener {
                player = it
                selectedFile = file
                playerTitle.text = file.name
                seek.max = it.duration.coerceAtLeast(1)
                seek.progress = 0
                it.start()
                playPause.text = "إيقاف مؤقت"
            }
            mp.setOnCompletionListener {
                playPause.text = "استكمال"
                it.seekTo(0)
                seek.progress = 0
            }
            mp.setOnErrorListener { mpError, _, _ ->
                mpError.release()
                if (player === mpError) player = null
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            AlertDialog.Builder(this).setMessage("تعذر تشغيل الملف: ${e.localizedMessage}")
                .setPositiveButton("حسنًا", null).show()
        }
    }

    private fun togglePlayback() {
        val p = player ?: return
        try {
            if (p.isPlaying) p.pause() else p.start()
        } catch (_: Exception) {}
    }

    private fun seekBy(delta: Int) {
        val p = player ?: return
        try { p.seekTo((p.currentPosition + delta).coerceIn(0, p.duration)) } catch (_: Exception) {}
    }

    private fun stopPlayback() {
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        player = null
        selectedFile = null
        if (::playerTitle.isInitialized) playerTitle.text = "مشغل التسجيلات"
        if (::playerClock.isInitialized) playerClock.text = "وقت التسجيل: --:--:--"
        if (::seek.isInitialized) seek.progress = 0
        if (::playPause.isInitialized) playPause.text = "تشغيل / إيقاف"
    }

    private fun recordingClock(file: File, positionMs: Int): String {
        val matcher = Regex("Voice_(\\d{8}_\\d{6})").find(file.name)
        val start = matcher?.groupValues?.getOrNull(1)?.let {
            try { SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).parse(it)?.time } catch (_: Exception) { null }
        } ?: file.lastModified()
        return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(start + positionMs))
    }

    private fun time(ms: Int): String {
        val seconds = (ms / 1000).coerceAtLeast(0)
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", seconds / 3600, (seconds % 3600) / 60, seconds % 60)
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        handler.removeCallbacks(playbackRefresh)
        stopPlayback()
        super.onDestroy()
    }
}
