package com.example.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Environment
import android.util.DisplayMetrics
import android.util.Log
import android.view.WindowManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.AppDatabase
import com.example.data.RecordingEntity
import com.example.data.RecordingRepository
import com.example.service.RecordingStateTracker
import com.example.service.ScreenRecordService
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.io.File

class RecordingViewModel(application: Application) : AndroidViewModel(application) {

    private val db = AppDatabase.getDatabase(application)
    private val repository = RecordingRepository(db.recordingDao())
    
    val recordings: StateFlow<List<RecordingEntity>> = repository.allRecordings
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val isRecording: StateFlow<Boolean> = RecordingStateTracker.isRecording
    val recordingDuration: StateFlow<Long> = RecordingStateTracker.recordingDurationSeconds

    val recordAudio = MutableStateFlow(true)
    val audioMode = MutableStateFlow("MEDIA_MIC") // "NONE", "MEDIA", "MEDIA_MIC"

    fun setAudioMode(mode: String) {
        audioMode.value = mode
        recordAudio.value = (mode != "NONE")
    }

    val selectedQuality = MutableStateFlow("MEDIUM") // "LOW", "MEDIUM", "HIGH"
    val countdownSeconds = MutableStateFlow(0) // 0, 3, 5

    private val _countdownRemaining = MutableStateFlow<Int?>(null)
    val countdownRemaining: StateFlow<Int?> = _countdownRemaining.asStateFlow()

    private val _uiEvent = MutableSharedFlow<String>()
    val uiEvent: SharedFlow<String> = _uiEvent.asSharedFlow()

    private var countdownJob: Job? = null

    fun startRecordingCountdown(onRequestScreenCapture: () -> Unit) {
        val count = countdownSeconds.value
        if (count == 0) {
            onRequestScreenCapture()
        } else {
            countdownJob?.cancel()
            countdownJob = viewModelScope.launch {
                _countdownRemaining.value = count
                var remaining = count
                while (remaining > 0) {
                    delay(1000)
                    remaining--
                    _countdownRemaining.value = if (remaining == 0) null else remaining
                }
                _countdownRemaining.value = null
                onRequestScreenCapture()
            }
        }
    }

    fun cancelCountdown() {
        countdownJob?.cancel()
        countdownJob = null
        _countdownRemaining.value = null
    }

    fun startService(
        resultCode: Int,
        resultData: Intent,
        screenWidth: Int? = null,
        screenHeight: Int? = null,
        screenDpi: Int? = null
    ) {
        viewModelScope.launch {
            try {
                val context = getApplication<Application>().applicationContext
                val width: Int
                val height: Int
                val dpi: Int

                if (screenWidth != null && screenHeight != null && screenDpi != null) {
                    width = screenWidth
                    height = screenHeight
                    dpi = screenDpi
                } else {
                    val metrics = context.resources.displayMetrics
                    width = metrics.widthPixels
                    height = metrics.heightPixels
                    dpi = metrics.densityDpi
                }

                val serviceIntent = Intent(context, ScreenRecordService::class.java).apply {
                    action = ScreenRecordService.ACTION_START
                    putExtra(ScreenRecordService.EXTRA_RESULT_CODE, resultCode)
                    putExtra(ScreenRecordService.EXTRA_RESULT_DATA, resultData)
                    putExtra(ScreenRecordService.EXTRA_RECORD_AUDIO, recordAudio.value)
                    putExtra(ScreenRecordService.EXTRA_AUDIO_MODE, audioMode.value)
                    putExtra(ScreenRecordService.EXTRA_QUALITY_PRESET, selectedQuality.value)
                    putExtra(ScreenRecordService.EXTRA_SCREEN_WIDTH, width)
                    putExtra(ScreenRecordService.EXTRA_SCREEN_HEIGHT, height)
                    putExtra(ScreenRecordService.EXTRA_SCREEN_DPI, dpi)
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(serviceIntent)
                } else {
                    context.startService(serviceIntent)
                }
            } catch (e: Exception) {
                Log.e("RecordingViewModel", "Failed starting Record Service", e)
                _uiEvent.emit("Error starting service: ${e.localizedMessage}")
            }
        }
    }

    fun stopRecording() {
        viewModelScope.launch {
            val context = getApplication<Application>().applicationContext
            val serviceIntent = Intent(context, ScreenRecordService::class.java).apply {
                action = ScreenRecordService.ACTION_STOP
            }
            context.startService(serviceIntent)
        }
    }

    fun deleteRecording(entity: RecordingEntity) {
        viewModelScope.launch {
            try {
                val file = File(entity.filePath)
                if (file.exists()) {
                    file.delete()
                }
                repository.delete(entity.id)
                _uiEvent.emit("Recording deleted successfully")
            } catch (e: Exception) {
                _uiEvent.emit("Error deleting record: ${e.localizedMessage}")
            }
        }
    }

    fun exportToGallery(entity: RecordingEntity) {
        viewModelScope.launch {
            val context = getApplication<Application>().applicationContext
            val file = File(entity.filePath)
            if (!file.exists()) {
                _uiEvent.emit("File does not exist")
                return@launch
            }

            try {
                val contentValues = android.content.ContentValues().apply {
                    put(android.provider.MediaStore.Video.Media.DISPLAY_NAME, "REC_${System.currentTimeMillis() / 1000}.mp4")
                    put(android.provider.MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(android.provider.MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/QuickRecorder")
                    put(android.provider.MediaStore.Video.Media.DATE_ADDED, System.currentTimeMillis() / 1000)
                }

                val resolver = context.contentResolver
                val collectionUri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    android.provider.MediaStore.Video.Media.getContentUri(android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    android.provider.MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                }

                val videoUri = resolver.insert(collectionUri, contentValues)
                if (videoUri != null) {
                    resolver.openOutputStream(videoUri)?.use { out ->
                        file.inputStream().use { input ->
                            input.copyTo(out)
                        }
                    }
                    _uiEvent.emit("Successfully exported to custom gallery album!")
                } else {
                    _uiEvent.emit("Failed registering to standard gallery folder")
                }
            } catch (e: Exception) {
                Log.e("RecordingViewModel", "Error exporting to photo folder", e)
                _uiEvent.emit("Export failure: ${e.localizedMessage}")
            }
        }
    }
}
