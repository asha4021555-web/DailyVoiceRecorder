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
import android.widget.TextView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var list: LinearLayout
    private var player: MediaPlayer? = null
    private val handler = Handler(Looper.getMainLooper())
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
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(22, 26, 22, 16)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val title = TextView(this).apply {
            text = "مسجل الصوت اليومي"
            textSize = 25f
            gravity = Gravity.CENTER
            setPadding(0, 8, 0, 18)
        }
        status = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.CENTER
            setPadding(8, 14, 8, 14)
        }
        val start = Button(this).apply {
            text = "بدء التسجيل"
            textSize = 17f
            setOnClickListener { startRecording() }
        }
        val stop = Button(this).apply {
            text = "إيقاف التسجيل"
            textSize = 17f
            setOnClickListener {
                stopService(Intent(this@MainActivity, RecordingService::class.java))
                updateStatus()
            }
        }
        val refreshButton = Button(this).apply {
            text = "تحديث التسجيلات"
            setOnClickListener { renderFiles() }
        }
        val heading = TextView(this).apply {
            text = "التسجيلات المحفوظة"
            textSize = 19f
            setPadding(0, 18, 0, 8)
        }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(list) }

        root.addView(title)
        root.addView(status)
        root.addView(start)
        root.addView(stop)
        root.addView(refreshButton)
        root.addView(heading)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        renderFiles()
    }

    private fun requestNeededPermissions() {
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        val missing = needed.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            requestPermissions(missing.toTypedArray(), 40)
        }
    }

    private fun startRecording() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestNeededPermissions()
            return
        }
        val intent = Intent(this, RecordingService::class.java).setAction(RecordingService.ACTION_START)
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
            else startService(intent)
            updateStatus()
        } catch (e: Exception) {
            AlertDialog.Builder(this)
                .setTitle("تعذر بدء التسجيل")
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
        val files = recordingsDir().listFiles()
            ?.filter { it.isFile && it.length() > 0L }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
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
            }
            val name = TextView(this).apply {
                text = fmt.format(Date(file.lastModified())) + "   •   " +
                    String.format(Locale.getDefault(), "%.1f MB", file.length() / 1048576.0)
                textSize = 15f
            }
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            val play = Button(this).apply {
                text = "تشغيل"
                setOnClickListener { playFile(file) }
            }
            val delete = Button(this).apply {
                text = "حذف"
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setMessage("هل تريد حذف هذا التسجيل نهائيًا؟")
                        .setNegativeButton("إلغاء", null)
                        .setPositiveButton("حذف") { _, _ ->
                            if (player != null) {
                                try { player?.stop(); player?.release() } catch (_: Exception) {}
                                player = null
                            }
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
            val divider = View(this).apply { setBackgroundColor(0xFFE0E0E0.toInt()) }
            list.addView(divider, LinearLayout.LayoutParams(-1, 1))
        }
    }

    private fun playFile(file: File) {
        try {
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { it.release(); if (player === it) player = null }
                prepare()
                start()
            }
        } catch (e: Exception) {
            AlertDialog.Builder(this).setMessage("تعذر تشغيل الملف: ${e.localizedMessage}")
                .setPositiveButton("حسنًا", null).show()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresh)
        player?.release()
        player = null
        super.onDestroy()
    }
}
