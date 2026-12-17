package com.dailyvoice.recorder

import android.Manifest
import android.app.Activity
import android.app.TimePickerDialog
import android.app.AlarmManager
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.ConcurrentHashMap

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var list: LinearLayout
    private lateinit var playerTitle: TextView
    private lateinit var playerClock: TextView
    private lateinit var elapsedText: TextView
    private lateinit var durationText: TextView
    private lateinit var seek: SeekBar
    private lateinit var playPause: Button
    private lateinit var selectionInfo: TextView
    private lateinit var scheduleSummary: TextView
    private lateinit var startScheduleCheck: CheckBox
    private lateinit var stopScheduleCheck: CheckBox
    private var startMinute = 420
    private var stopMinute = 1380
    private val selectedFiles = linkedSetOf<File>()
    private var player: MediaPlayer? = null
    private var selectedFile: File? = null
    private var userSeeking = false
    private val handler = Handler(Looper.getMainLooper())
    private val metadataExecutor = Executors.newSingleThreadExecutor()
    private val durationCache = ConcurrentHashMap<String, Long>()
    private val playbackRefresh = object : Runnable {
        override fun run() {
            val p = player
            val f = selectedFile
            if (p != null && f != null) try {
                val pos = p.currentPosition
                val total = p.duration.coerceAtLeast(1)
                if (!userSeeking) seek.progress = pos
                elapsedText.text = time(pos)
                durationText.text = time(total)
                playerClock.text = "وقت التسجيل: " + recordingClock(f, pos)
                playPause.text = if (p.isPlaying) "إيقاف مؤقت" else "استكمال"
            } catch (_: Exception) {}
            if (p?.isPlaying == true) handler.postDelayed(this, 1_000L)
        }
    }
    private val refresh = object : Runnable {
        override fun run() {
            updateStatus()
            handler.postDelayed(this, 5_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        loadScheduleSettings()
        requestNeededPermissions()
        if (intent?.action == ACTION_START_FROM_SCHEDULE) startRecording()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 18, 20, 12)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setBackgroundColor(0xFFF3F5F8.toInt())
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
            setPadding(0, 0, 0, 14)
        }
        status = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(8, 13, 8, 13)
            setBackgroundColor(0xFFE8EDF4.toInt())
        }
        val start = Button(this).apply { text = "بدء التسجيل"; setOnClickListener { startRecording() } }
        val stop = Button(this).apply {
            text = "إيقاف التسجيل"
            setOnClickListener {
                stopService(Intent(this@MainActivity, RecordingService::class.java).setAction(RecordingService.ACTION_STOP))
                updateStatus()
                renderFiles()
            }
        }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        buttons.addView(start, LinearLayout.LayoutParams(0, -2, 1f))
        buttons.addView(stop, LinearLayout.LayoutParams(0, -2, 1f))


        val scheduleCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(12, 10, 12, 10)
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        val scheduleTitle = TextView(this).apply {
            text = "الجدولة اليومية"
            textSize = 18f
            setTextColor(0xFF17243A.toInt())
        }
        scheduleSummary = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF687386.toInt())
            setPadding(0, 4, 0, 4)
        }
        startScheduleCheck = CheckBox(this).apply { text = "بدء التسجيل تلقائيًا" }
        stopScheduleCheck = CheckBox(this).apply { text = "إيقاف التسجيل تلقائيًا" }
        val scheduleTimes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val startTimeButton = Button(this).apply { text = "موعد البدء"; setOnClickListener { chooseScheduleTime(true) } }
        val stopTimeButton = Button(this).apply { text = "موعد الإيقاف"; setOnClickListener { chooseScheduleTime(false) } }
        scheduleTimes.addView(startTimeButton, LinearLayout.LayoutParams(0, -2, 1f))
        scheduleTimes.addView(stopTimeButton, LinearLayout.LayoutParams(0, -2, 1f))
        val saveSchedule = Button(this).apply { text = "حفظ الجدولة"; setOnClickListener { saveScheduleSettings() } }
        scheduleCard.addView(scheduleTitle)
        scheduleCard.addView(scheduleSummary)
        scheduleCard.addView(startScheduleCheck)
        scheduleCard.addView(stopScheduleCheck)
        scheduleCard.addView(scheduleTimes)
        scheduleCard.addView(saveSchedule)

        val playerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(14, 12, 14, 12)
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        playerTitle = TextView(this).apply { text = "مشغل التسجيلات"; textSize = 18f; setTextColor(0xFF17243A.toInt()) }
        playerClock = TextView(this).apply { text = "وقت التسجيل: --:--:--"; textSize = 14f; setTextColor(0xFF176B87.toInt()) }
        seek = SeekBar(this).apply {
            max = 1
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar?) { userSeeking = true }
                override fun onStopTrackingTouch(bar: SeekBar?) {
                    try { player?.seekTo((bar?.progress ?: 0).coerceIn(0, player?.duration ?: 0)) } catch (_: Exception) {}
                    userSeeking = false
                }
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {}
            })
        }
        val times = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        elapsedText = TextView(this).apply { text = "00:00:00"; textSize = 12f }
        durationText = TextView(this).apply { text = "00:00:00"; textSize = 12f; gravity = Gravity.END }
        times.addView(elapsedText, LinearLayout.LayoutParams(0, -2, 1f))
        times.addView(durationText, LinearLayout.LayoutParams(0, -2, 1f))
        val controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val back = Button(this).apply { text = "−15 ثانية"; setOnClickListener { seekBy(-15000) } }
        playPause = Button(this).apply { text = "تشغيل / إيقاف"; setOnClickListener { togglePlayback() } }
        val forward = Button(this).apply { text = "+15 ثانية"; setOnClickListener { seekBy(15000) } }
        controls.addView(back); controls.addView(playPause); controls.addView(forward)
        playerCard.addView(playerTitle); playerCard.addView(playerClock); playerCard.addView(seek)
        playerCard.addView(times); playerCard.addView(controls)

        val heading = TextView(this).apply {
            text = "التسجيلات المحفوظة"
            textSize = 19f
            setTextColor(0xFF17243A.toInt())
            setPadding(0, 12, 0, 5)
        }
        selectionInfo = TextView(this).apply { text = "اضغط على مربع التحديد لاختيار أكثر من تسجيل"; textSize = 13f; setTextColor(0xFF687386.toInt()) }
        val bulkActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val deleteSelected = Button(this).apply {
            text = "حذف المحدد"
            setOnClickListener { deleteSelectedFiles() }
        }
        val selectAll = Button(this).apply {
            text = "تحديد الكل"
            setOnClickListener {
                selectedFiles.clear()
                recordingsDir().listFiles()?.filter { it.isFile && it.length() > 0L }?.forEach { selectedFiles.add(it) }
                renderFiles()
            }
        }
        val clearSelection = Button(this).apply {
            text = "إلغاء التحديد"
            setOnClickListener { selectedFiles.clear(); renderFiles() }
        }
        bulkActions.addView(selectAll, LinearLayout.LayoutParams(0, -2, 1f))
        bulkActions.addView(deleteSelected, LinearLayout.LayoutParams(0, -2, 1f))
        bulkActions.addView(clearSelection, LinearLayout.LayoutParams(0, -2, 1f))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(list) }
        val about = Button(this).apply {
            text = "حول"
            setOnClickListener { showAbout() }
        }
        root.addView(title); root.addView(subtitle); root.addView(about); root.addView(status); root.addView(buttons)
        root.addView(scheduleCard); root.addView(playerCard); root.addView(heading); root.addView(selectionInfo); root.addView(bulkActions)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        renderFiles()
    }


    private fun showAbout() {
        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "غير معروف"
        } catch (_: Exception) { "غير معروف" }
        AlertDialog.Builder(this)
            .setTitle("حول DayVoice")
            .setMessage("DayVoice\nتسجيل صوت يومك بالكامل\n\nالإصدار: $versionName")
            .setPositiveButton("حسنًا", null)
            .show()
    }

    private fun loadScheduleSettings() {
        val prefs = getSharedPreferences("daily_schedule", MODE_PRIVATE)
        startMinute = prefs.getInt("start_minute", 420)
        stopMinute = prefs.getInt("stop_minute", 1380)
        startScheduleCheck.isChecked = prefs.getBoolean("start_enabled", false)
        stopScheduleCheck.isChecked = prefs.getBoolean("stop_enabled", false)
        updateScheduleSummary()
    }

    private fun updateScheduleSummary() {
        val start = String.format(Locale.getDefault(), "%02d:%02d", startMinute / 60, startMinute % 60)
        val stop = String.format(Locale.getDefault(), "%02d:%02d", stopMinute / 60, stopMinute % 60)
        scheduleSummary.text = "البدء: " + (if (startScheduleCheck.isChecked) start else "غير مفعّل") +
            "   •   الإيقاف: " + (if (stopScheduleCheck.isChecked) stop else "غير مفعّل")
    }

    private fun chooseScheduleTime(isStart: Boolean) {
        val value = if (isStart) startMinute else stopMinute
        TimePickerDialog(this, { _, hour, minute ->
            if (isStart) startMinute = hour * 60 + minute else stopMinute = hour * 60 + minute
            updateScheduleSummary()
        }, value / 60, value % 60, true).show()
    }

    private fun saveScheduleSettings() {
        getSharedPreferences("daily_schedule", MODE_PRIVATE).edit()
            .putBoolean("start_enabled", startScheduleCheck.isChecked)
            .putBoolean("stop_enabled", stopScheduleCheck.isChecked)
            .putInt("start_minute", startMinute)
            .putInt("stop_minute", stopMinute).apply()
        AlarmSchedule.scheduleAll(this)
        updateScheduleSummary()
        val alarms = getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT >= 31 && !alarms.canScheduleExactAlarms()) {
            AlertDialog.Builder(this).setTitle("السماح بالجدولة الدقيقة")
                .setMessage("فعّل صلاحية المنبهات والتذكيرات لـ DayVoice حتى تعمل المواعيد بأقرب وقت محدد. بدونها قد تتأخر المواعيد.")
                .setNegativeButton("لاحقًا", null)
                .setPositiveButton("فتح الإعدادات") { _, _ ->
                    try { startActivity(Intent(android.provider.Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, android.net.Uri.parse("package:$packageName"))) } catch (_: Exception) {}
                }.show()
        } else {
            AlertDialog.Builder(this).setMessage("تم حفظ مواعيد الجدولة اليومية.")
                .setPositiveButton("حسنًا", null).show()
        }
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent?.action == ACTION_START_FROM_SCHEDULE) startRecording()
    }

    private fun requestNeededPermissions() {
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = needed.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 40)
    }

    private fun startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestNeededPermissions(); return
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

    private fun recordingsDir() = File(getExternalFilesDir(android.os.Environment.DIRECTORY_MUSIC), "DailyVoiceRecorder")

    private fun updateStatus() {
        val active = RecordingService.isRecording
        status.text = if (active) "● التسجيل يعمل الآن" else "التسجيل متوقف"
        status.setTextColor(if (active) 0xFF16803C.toInt() else 0xFF555555.toInt())
    }

    private fun durationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) { 0L } finally { try { retriever.release() } catch (_: Exception) {} }
    }

    private fun renderFiles() {
        if (!::list.isInitialized) return
        list.removeAllViews()
        val files = recordingsDir().listFiles()?.filter { it.isFile && it.length() > 0L }?.sortedByDescending { it.lastModified() } ?: emptyList()
        selectedFiles.retainAll(files.toSet())
        selectionInfo.text = "تم تحديد ${selectedFiles.size} تسجيل"
        if (files.isEmpty()) {
            list.addView(TextView(this).apply { text = "لا توجد تسجيلات حتى الآن"; textSize = 15f; setPadding(8, 12, 8, 12) })
            return
        }
        val fmt = SimpleDateFormat("yyyy/MM/dd  hh:mm a", Locale.getDefault())
        files.forEach { file ->
            val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(8, 8, 8, 8); setBackgroundColor(0xFFFFFFFF.toInt()) }
            val info = TextView(this).apply {
                text = fmt.format(Date(file.lastModified())) + "   •   " +
                    (durationCache[file.absolutePath]?.let { time(it.toInt()) } ?: "جارٍ حساب المدة") +
                    "   •   " + String.format(Locale.getDefault(), "%.1f MB", file.length() / 1048576.0)
                textSize = 14f; setTextColor(0xFF263348.toInt())
            }
            if (!durationCache.containsKey(file.absolutePath)) {
                metadataExecutor.execute {
                    val duration = durationMs(file)
                    durationCache[file.absolutePath] = duration
                    handler.post {
                        if (info.isAttachedToWindow && file.exists()) {
                            info.text = fmt.format(Date(file.lastModified())) + "   •   " + time(duration.toInt()) +
                                "   •   " + String.format(Locale.getDefault(), "%.1f MB", file.length() / 1048576.0)
                        }
                    }
                }
            }
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            val check = CheckBox(this).apply {
                text = "تحديد"
                isChecked = selectedFiles.contains(file)
                setOnCheckedChangeListener { _, checked ->
                    if (checked) selectedFiles.add(file) else selectedFiles.remove(file)
                    selectionInfo.text = "تم تحديد ${selectedFiles.size} تسجيل"
                }
            }
            val play = Button(this).apply { text = "تشغيل"; setOnClickListener { playFile(file) } }
            val share = Button(this).apply { text = "مشاركة"; setOnClickListener { confirmShare(file) } }
            val delete = Button(this).apply { text = "حذف"; setOnClickListener { confirmDelete(file) } }
            actions.addView(check); actions.addView(play); actions.addView(share); actions.addView(delete)
            row.addView(info); row.addView(actions); list.addView(row)
            list.addView(View(this).apply { setBackgroundColor(0xFFE0E4EA.toInt()) }, LinearLayout.LayoutParams(-1, 1))
        }
    }

    private fun confirmDelete(file: File) {
        AlertDialog.Builder(this).setMessage("حذف التسجيل نهائيًا؟")
            .setNegativeButton("إلغاء", null).setPositiveButton("حذف") { _, _ ->
                if (selectedFile == file) stopPlayback()
                file.delete(); selectedFiles.remove(file); renderFiles()
            }.show()
    }

    private fun deleteSelectedFiles() {
        val files = selectedFiles.toList()
        if (files.isEmpty()) {
            AlertDialog.Builder(this).setMessage("حدد تسجيلًا واحدًا على الأقل أولًا").setPositiveButton("حسنًا", null).show()
            return
        }
        AlertDialog.Builder(this).setMessage("سيتم حذف ${files.size} تسجيلات نهائيًا. هل تريد المتابعة؟")
            .setNegativeButton("إلغاء", null).setPositiveButton("حذف") { _, _ ->
                files.forEach { file ->
                    if (selectedFile == file) stopPlayback()
                    file.delete()
                }
                selectedFiles.clear(); renderFiles()
            }.show()
    }

    private fun confirmShare(file: File) {
        val size = String.format(Locale.getDefault(), "%.2f MB", file.length() / 1048576.0)
        val cached = durationCache[file.absolutePath]
        val dialog = AlertDialog.Builder(this).setTitle("مشاركة التسجيل")
            .setMessage("المدة: " + (cached?.let { time(it.toInt()) } ?: "جارٍ حساب المدة") +
                "\nالحجم: $size\n\nاختَر التطبيق الذي تريد الإرسال إليه.")
            .setNegativeButton("إلغاء", null).setPositiveButton("مشاركة") { _, _ -> shareFile(file) }.create()
        dialog.show()
        if (cached == null) metadataExecutor.execute {
            val duration = durationMs(file)
            durationCache[file.absolutePath] = duration
            handler.post {
                if (dialog.isShowing) dialog.setMessage("المدة: ${time(duration.toInt())}\nالحجم: $size\n\nاختَر التطبيق الذي تريد الإرسال إليه.")
            }
        }
    }

    private fun shareFile(file: File) {
        try {
            val uri: Uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = when (file.extension.lowercase(Locale.ROOT)) { "ogg" -> "audio/ogg"; else -> "audio/mp4" }
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = android.content.ClipData.newUri(contentResolver, file.name, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(send, "مشاركة التسجيل"))
        } catch (e: Exception) {
            AlertDialog.Builder(this).setMessage("تعذرت مشاركة الملف: ${e.localizedMessage}").setPositiveButton("حسنًا", null).show()
        }
    }

    private fun playFile(file: File) {
        try {
            stopPlayback()
            val mp = MediaPlayer()
            mp.setDataSource(file.absolutePath)
            mp.setOnPreparedListener {
                player = it; selectedFile = file; playerTitle.text = file.name
                seek.max = it.duration.coerceAtLeast(1); seek.progress = 0
                it.start(); playPause.text = "إيقاف مؤقت"
                handler.removeCallbacks(playbackRefresh)
                handler.post(playbackRefresh)
            }
            mp.setOnCompletionListener {
                playPause.text = "استكمال"; it.seekTo(0); seek.progress = 0
                handler.removeCallbacks(playbackRefresh)
            }
            mp.setOnErrorListener { badPlayer, _, _ ->
                badPlayer.release()
                if (player === badPlayer) player = null
                true
            }
            mp.prepareAsync()
        } catch (e: Exception) {
            AlertDialog.Builder(this).setMessage("تعذر تشغيل الملف: ${e.localizedMessage}").setPositiveButton("حسنًا", null).show()
        }
    }

    private fun togglePlayback() {
        val p = player ?: return
        try {
            if (p.isPlaying) {
                p.pause()
                handler.removeCallbacks(playbackRefresh)
            } else {
                p.start()
                handler.removeCallbacks(playbackRefresh)
                handler.post(playbackRefresh)
            }
        } catch (_: Exception) {}
    }

    private fun seekBy(delta: Int) {
        val p = player ?: return
        try { p.seekTo((p.currentPosition + delta).coerceIn(0, p.duration)) } catch (_: Exception) {}
    }

    private fun stopPlayback() {
        try { player?.stop() } catch (_: Exception) {}
        try { player?.release() } catch (_: Exception) {}
        handler.removeCallbacks(playbackRefresh)
        player = null; selectedFile = null
        if (::playerTitle.isInitialized) playerTitle.text = "مشغل التسجيلات"
        if (::playerClock.isInitialized) playerClock.text = "وقت التسجيل: --:--:--"
        if (::seek.isInitialized) { seek.progress = 0; seek.max = 1 }
        if (::playPause.isInitialized) playPause.text = "تشغيل / إيقاف"
    }

    private fun recordingClock(file: File, positionMs: Int): String {
        val start = Regex("Voice_(\\d{8}_\\d{6})").find(file.name)?.groupValues?.getOrNull(1)?.let {
            try { SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).parse(it)?.time } catch (_: Exception) { null }
        } ?: file.lastModified()
        return SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(start + positionMs))
    }

    private fun time(ms: Int): String {
        val seconds = (ms / 1000).coerceAtLeast(0)
        return String.format(Locale.getDefault(), "%02d:%02d:%02d", seconds / 3600, (seconds % 3600) / 60, seconds % 60)
    }

    override fun onResume() {
        super.onResume()
        updateStatus()
        renderFiles()
        handler.removeCallbacks(refresh)
        handler.post(refresh)
        if (player?.isPlaying == true) {
            handler.removeCallbacks(playbackRefresh)
            handler.post(playbackRefresh)
        }
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        handler.removeCallbacks(playbackRefresh)
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresh); handler.removeCallbacks(playbackRefresh); stopPlayback()
        metadataExecutor.shutdownNow()
        super.onDestroy()
    }
    companion object {
        const val ACTION_START_FROM_SCHEDULE = "com.dailyvoice.recorder.START_FROM_SCHEDULE"
    }
}
