package com.example.service

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.*
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.MainActivity
import com.example.data.AppDatabase
import com.example.data.RecordingEntity
import com.example.data.RecordingRepository
import kotlinx.coroutines.*
import java.io.File
import java.text.SimpleDateFormat
import java.util.*

class ScreenRecordService : Service() {

    private var mediaProjectionManager: MediaProjectionManager? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var mediaRecorder: MediaRecorder? = null
    
    private var recordAudio = false
    private var audioMode = "MEDIA_MIC"
    private var qualityPresetName = "MEDIUM"
    private var screenWidth = 720
    private var screenHeight = 1280
    private var screenDpi = 320
    
    private var serviceScope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var durationJob: Job? = null
    private var startTime = 0L
    private var finalFile: File? = null

    companion object {
        private const val TAG = "ScreenRecordService"
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "ScreenRecordChannel"
        
        const val ACTION_START = "ACTION_START"
        const val ACTION_STOP = "ACTION_STOP"
        
        const val EXTRA_RESULT_CODE = "EXTRA_RESULT_CODE"
        const val EXTRA_RESULT_DATA = "EXTRA_RESULT_DATA"
        const val EXTRA_RECORD_AUDIO = "EXTRA_RECORD_AUDIO"
        const val EXTRA_AUDIO_MODE = "EXTRA_AUDIO_MODE"
        const val EXTRA_QUALITY_PRESET = "EXTRA_QUALITY_PRESET"
        const val EXTRA_SCREEN_WIDTH = "EXTRA_SCREEN_WIDTH"
        const val EXTRA_SCREEN_HEIGHT = "EXTRA_SCREEN_HEIGHT"
        const val EXTRA_SCREEN_DPI = "EXTRA_SCREEN_DPI"
    }

    override fun onCreate() {
        super.onCreate()
        mediaProjectionManager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) return START_NOT_STICKY
        
        when (intent.action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                val resultData = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                recordAudio = intent.getBooleanExtra(EXTRA_RECORD_AUDIO, false)
                audioMode = intent.getStringExtra(EXTRA_AUDIO_MODE) ?: "MEDIA_MIC"
                qualityPresetName = intent.getStringExtra(EXTRA_QUALITY_PRESET) ?: "MEDIUM"
                screenWidth = intent.getIntExtra(EXTRA_SCREEN_WIDTH, 720)
                screenHeight = intent.getIntExtra(EXTRA_SCREEN_HEIGHT, 1280)
                screenDpi = intent.getIntExtra(EXTRA_SCREEN_DPI, 320)
                
                if (resultCode != Activity.RESULT_CANCELED && resultData != null) {
                    // Start as Foreground Service FIRST (Mandatory)
                    startForegroundWithNotification()
                    startRecording(resultCode, resultData)
                } else {
                    stopSelf()
                }
            }
            ACTION_STOP -> {
                stopRecording()
            }
        }
        return START_NOT_STICKY
    }

    private fun startForegroundWithNotification() {
        val stopIntent = Intent(this, ScreenRecordService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPendingIntent = PendingIntent.getService(
            this, 0, stopIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        
        val notificationIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, notificationIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        
        val desc = when (audioMode) {
            "NONE" -> "Recording screen without sound..."
            "MEDIA" -> "Recording screen with device sound only..."
            else -> "Recording screen with ambient microphone..."
        }

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Screen Recording Active")
            .setContentText(desc)
            .setSmallIcon(android.R.drawable.presence_video_online) // Built-in platform drawable ensures immediate rendering
            .setContentIntent(pendingIntent)
            .addAction(android.R.drawable.ic_media_pause, "Stop Recording", stopPendingIntent)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
            
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var serviceType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            val hasMicPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
            if (audioMode != "NONE" && hasMicPermission) {
                serviceType = serviceType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            startForeground(NOTIFICATION_ID, notification, serviceType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun createAndPrepareRecorder(
        width: Int,
        height: Int,
        fps: Int,
        bitrate: Int,
        currentAudioMode: String, // "NONE", "MEDIA", "MEDIA_MIC"
        filePath: String
    ): MediaRecorder {
        val recorder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            MediaRecorder(this)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        
        recorder.apply {
            val hasAudio = currentAudioMode != "NONE"
            if (hasAudio) {
                if (currentAudioMode == "MEDIA") {
                    try {
                        setAudioSource(8) // REMOTE_SUBMIX is 8 for capturing internal system audio
                    } catch (e: Exception) {
                        Log.e(TAG, "REMOTE_SUBMIX audio source registration failed, falling back to MIC", e)
                        setAudioSource(MediaRecorder.AudioSource.MIC)
                    }
                } else {
                    setAudioSource(MediaRecorder.AudioSource.MIC)
                }
            }
            setVideoSource(MediaRecorder.VideoSource.SURFACE)
            
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            
            setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            if (hasAudio) {
                setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            }
            
            setVideoSize(width, height)
            setVideoFrameRate(fps)
            setVideoEncodingBitRate(bitrate)
            
            if (hasAudio) {
                setAudioEncodingBitRate(128000)
                setAudioSamplingRate(44100)
            }
            
            setOutputFile(filePath)
            prepare()
        }
        return recorder
    }

    private fun startRecording(resultCode: Int, resultData: Intent) {
        // Step 1: Immediately acquire getMediaProjection synchronously on the Main Thread
        // to comply with Android 14's strict zero-delay security policy.
        val projection = try {
            mediaProjectionManager?.getMediaProjection(resultCode, resultData)
        } catch (e: Exception) {
            Log.e(TAG, "Failed obtaining MediaProjection token synchronously: ", e)
            null
        }

        if (projection == null) {
            Log.e(TAG, "MediaProjection token acquired was null. Aborting.")
            RecordingStateTracker.setRecording(false)
            stopSelf()
            return
        }

        mediaProjection = projection
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                this@ScreenRecordService.stopRecording()
            }
        }, Handler(Looper.getMainLooper()))

        serviceScope.launch(Dispatchers.Main) {
            try {
                val width: Int
                val height: Int
                val bitrate: Int
                val fps = 60 // strictly lock at 60 FPS to prevent native 120Hz bottleneck on Dimensity 6300
                
                // Adjust dimensions for hardware-efficient AVC/H246 encoders on 16-pixel multiples
                val shortEdge = if (screenWidth < screenHeight) screenWidth else screenHeight
                val longEdge = if (screenWidth < screenHeight) screenHeight else screenWidth
                val isLandscape = screenWidth > screenHeight
                
                val targetShort = when (qualityPresetName) {
                    "LOW" -> 480
                    "HIGH" -> 1080
                    else -> 720
                }
                
                // Optimized target bitrates (4Mbps - 6Mbps) for 720p/1080p @ 60 FPS balance
                bitrate = when (qualityPresetName) {
                    "LOW" -> 4000000   // 4 Mbps for Lite mode high-FPS encoding
                    "HIGH" -> 6000000  // 6 Mbps for crisp Full HD definition
                    else -> 5000000    // 5 Mbps (Highly recommended balanced sweet-spot for Dimensity 6300 GPU logic)
                }
                
                val scale = targetShort.toFloat() / shortEdge.toFloat()
                val targetLong = (longEdge * scale).toInt()
                
                // Ensure divisible-by-16 aspect ratios for reliable hardware encoder block scheduling
                var recWidth = (targetShort / 16) * 16
                var recHeight = (targetLong / 16) * 16
                
                if (recWidth < 16) recWidth = 16
                if (recHeight < 16) recHeight = 16
                
                if (isLandscape) {
                    width = recHeight
                    height = recWidth
                } else {
                    width = recWidth
                    height = recHeight
                }
                
                Log.d(TAG, "Hardware optimized recording aligned size: ${width}x${height} for native spec: ${screenWidth}x${screenHeight} @ 60FPS / ${bitrate / 1000000}Mbps")
                
                // Offload disk creation and heavy encoder initialization to Background Thread (IO Worker) with dynamic, multi-stage fallback resilience
                val (tempRecorder, actualWidth, actualHeight) = withContext(Dispatchers.IO) {
                    val storageDir = getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: filesDir
                    if (!storageDir.exists()) {
                        storageDir.mkdirs()
                    }
                    val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
                    val file = File(storageDir, "REC_$timeStamp.mp4")
                    finalFile = file
                    
                    val hasMicPermission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                        checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
                    } else {
                        true
                    }
                    
                    val actualAudioMode = if (audioMode != "NONE" && hasMicPermission) {
                        audioMode
                    } else {
                        "NONE"
                    }
                    
                    // Attempt 1: Full-spec optimization (e.g. 60 FPS, full quality preset bitrate, mic/audio if requested)
                    try {
                        Log.d(TAG, "Attempt 1: Preparing MediaRecorder with $width x $height @ $fps FPS, $bitrate bps, audioMode=$actualAudioMode")
                        val rec = createAndPrepareRecorder(width, height, fps, bitrate, actualAudioMode, file.absolutePath)
                        return@withContext Triple(rec, width, height)
                    } catch (e: Exception) {
                        Log.w(TAG, "Attempt 1 failed: ${e.message}. Trying Attempt 2 without audio...", e)
                    }
                    
                    // Attempt 2: If audio was used, try without audio
                    if (actualAudioMode != "NONE") {
                        try {
                            Log.d(TAG, "Attempt 2: Preparing MediaRecorder WITHOUT AUDIO with $width x $height @ $fps FPS, $bitrate bps")
                            val rec = createAndPrepareRecorder(width, height, fps, bitrate, "NONE", file.absolutePath)
                            return@withContext Triple(rec, width, height)
                        } catch (e: Exception) {
                            Log.w(TAG, "Attempt 2 failed: ${e.message}.", e)
                        }
                    }
                    
                    // Attempt 3: Safe fallback settings: 30 FPS, lower bitrate (2.5Mbps)
                    try {
                        Log.d(TAG, "Attempt 3: Preparing with 30 FPS, 2.5Mbps, recordAudio=false")
                        val rec = createAndPrepareRecorder(width, height, 30, 2500000, "NONE", file.absolutePath)
                        return@withContext Triple(rec, width, height)
                    } catch (e: Exception) {
                        Log.w(TAG, "Attempt 3 failed: ${e.message}.", e)
                    }
                    
                    // Attempt 4: Absolute bulletproof fallback resolution: 1280x720 or 720x1280 at 30 FPS
                    val fallbackWidth = if (width > height) 1280 else 720
                    val fallbackHeight = if (width > height) 720 else 1280
                    try {
                        Log.d(TAG, "Attempt 4: Preparing fallback resolution: $fallbackWidth x $fallbackHeight, 30 FPS, 1.5Mbps")
                        val rec = createAndPrepareRecorder(fallbackWidth, fallbackHeight, 30, 1500000, "NONE", file.absolutePath)
                        return@withContext Triple(rec, fallbackWidth, fallbackHeight)
                    } catch (e: Exception) {
                        Log.e(TAG, "Attempt 4 failed: ${e.message}", e)
                        throw e
                    }
                }
                
                mediaRecorder = tempRecorder
                
                val surface = mediaRecorder?.surface
                virtualDisplay = mediaProjection?.createVirtualDisplay(
                    "ScreenRecordServiceDisplay",
                    actualWidth,
                    actualHeight,
                    screenDpi,
                    DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    surface,
                    null,
                    null
                )
                
                withContext(Dispatchers.IO) {
                    mediaRecorder?.start()
                }
                
                startTime = System.currentTimeMillis()
                
                RecordingStateTracker.setRecording(true)
                startDurationCounter()
                
            } catch (e: Exception) {
                Log.e(TAG, "Failed starting optimized screen recorder: ", e)
                try {
                    virtualDisplay?.release()
                } catch (ex: Exception) {
                    Log.e(TAG, "Error cleaning up virtualDisplay on failure", ex)
                }
                virtualDisplay = null
                
                try {
                    mediaRecorder?.release()
                } catch (ex: Exception) {
                    Log.e(TAG, "Error cleaning up mediaRecorder on failure", ex)
                }
                mediaRecorder = null
                
                try {
                    mediaProjection?.stop()
                } catch (ex: Exception) {
                    Log.e(TAG, "Error cleaning up mediaProjection on failure", ex)
                }
                mediaProjection = null
                
                RecordingStateTracker.setRecording(false)
                stopSelf()
            }
        }
    }

    private fun startDurationCounter() {
        durationJob?.cancel()
        durationJob = serviceScope.launch {
            while (isActive) {
                val sec = (System.currentTimeMillis() - startTime) / 1000
                RecordingStateTracker.setDuration(sec)
                delay(1000)
            }
        }
    }

    private fun stopRecording() {
        durationJob?.cancel()
        durationJob = null
        RecordingStateTracker.setRecording(false)
        val elapsedMs = System.currentTimeMillis() - startTime
        
        serviceScope.launch(Dispatchers.Main) {
            // Execution Sequence Optimization - Order-dependent Release is vital here
            
            // 1. Release VirtualDisplay immediately to clean screen pipelines
            virtualDisplay?.release()
            virtualDisplay = null
            
            // Offload recorder stop/release & projection stopping off the Main UI Thread (under Dispatchers.IO)
            withContext(Dispatchers.IO) {
                // 2 & 3. Halt media recorder engine safely
                mediaRecorder?.let { recorder ->
                    try {
                        recorder.stop()
                    } catch (e: Exception) {
                        Log.e(TAG, "MediaRecorder stop failed (too short or missing input data?)", e)
                    } finally {
                        recorder.release()
                    }
                }
                mediaRecorder = null
                
                // 4. Conclude and terminate hardware MediaProjection session
                try {
                    mediaProjection?.stop()
                } catch (e: Exception) {
                    Log.e(TAG, "MediaProjection stop failed", e)
                } finally {
                    mediaProjection = null
                }
            }
            
            finalFile?.let { file ->
                if (file.exists() && file.length() > 0 && elapsedMs >= 1000) {
                    saveToDatabase(file, elapsedMs)
                } else if (file.exists()) {
                    withContext(Dispatchers.IO) {
                        file.delete()
                    }
                }
            }
            
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun saveToDatabase(file: File, durationMs: Long) {
        val title = file.nameWithoutExtension
        val size = file.length()
        val timestamp = System.currentTimeMillis()
        
        serviceScope.launch(Dispatchers.IO) {
            val db = AppDatabase.getDatabase(this@ScreenRecordService)
            val repo = RecordingRepository(db.recordingDao())
            repo.insert(
                RecordingEntity(
                    title = title,
                    filePath = file.absolutePath,
                    durationMs = durationMs,
                    fileSize = size,
                    timestamp = timestamp,
                    width = screenWidth,
                    height = screenHeight,
                    isMicRecorded = audioMode == "MEDIA_MIC"
                )
            )
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val serviceChannel = NotificationChannel(
                CHANNEL_ID,
                "Screen Recording Status",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows screen recorder controls and active duration information"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(serviceChannel)
        }
    }

    override fun onDestroy() {
        durationJob?.cancel()
        
        // Strict fallback order-dependent sequence cleanup inside Service destruction lifecycle
        virtualDisplay?.release()
        virtualDisplay = null
        
        mediaRecorder?.let { recorder ->
            try {
                recorder.stop()
            } catch (e: Exception) {
                // Ignore if stopped or uninitialized
            } finally {
                recorder.release()
            }
        }
        mediaRecorder = null
        
        try {
            mediaProjection?.stop()
        } catch (e: Exception) {
            // Ignore
        } finally {
            mediaProjection = null
        }
        
        serviceScope.cancel()
        super.onDestroy()
    }
}
