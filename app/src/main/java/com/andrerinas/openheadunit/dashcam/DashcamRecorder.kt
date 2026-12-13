package com.andrerinas.openheadunit.dashcam

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.media.ImageReader
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import androidx.annotation.RequiresApi
import java.io.File

/**
 * Camera2 + MediaRecorder recorder that writes short segments into a ring. Only alive while the
 * driver has recording on: [start] opens the camera, [stop] releases it completely, so a paused
 * dashcam costs no heat or battery.
 *
 * Segments rotate every [DashcamPolicy.SEGMENT_SECONDS]; each finished file is reported through
 * [onSegment] so the owner can prune the ring and copy event clips.
 *
 * API 21+ only: the service calls this behind a runtime version check, so the min-16 flavor
 * still links.
 */
@RequiresApi(Build.VERSION_CODES.LOLLIPOP)
@SuppressLint("MissingPermission") // the service checks CAMERA before starting
class DashcamRecorder(
    private val context: Context,
    private val storage: DashcamStorage,
    private val onSegment: (File) -> Unit,
    private val onError: (Throwable) -> Unit,
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
    private val thread = HandlerThread("dashcam-camera").apply { start() }
    private val handler = Handler(thread.looper)

    private var camera: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var recorder: MediaRecorder? = null
    private var imageReader: ImageReader? = null
    private var currentFile: File? = null
    private var running = false

    private val rotate = Runnable { if (running) restartSegment() }

    fun start() {
        if (running) return
        running = true
        val manager = cameraManager ?: run { onError(IllegalStateException("no camera service")); return }
        val id = pickCameraId(manager) ?: run { onError(IllegalStateException("no camera")); return }
        try {
            manager.openCamera(id, object : CameraDevice.StateCallback() {
                override fun onOpened(device: CameraDevice) {
                    camera = device
                    startSegment()
                }

                override fun onDisconnected(device: CameraDevice) {
                    onError(IllegalStateException("camera disconnected"))
                    stop()
                }

                override fun onError(device: CameraDevice, error: Int) {
                    onError(IllegalStateException("camera error $error"))
                    stop()
                }
            }, handler)
        } catch (e: Exception) {
            onError(e)
            stop()
        }
    }

    fun stop() {
        running = false
        handler.removeCallbacks(rotate)
        teardownSegment()
        camera?.close()
        camera = null
        thread.quit()
    }

    private fun restartSegment() {
        val finished = teardownSegment()
        finished?.let(onSegment)
        startSegment()
    }

    private fun startSegment() {
        val device = camera ?: return
        val file = storage.nextSegmentFile(System.currentTimeMillis())
        val rec = MediaRecorder()
        try {
            rec.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            rec.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            rec.setVideoSize(VIDEO_W, VIDEO_H)
            rec.setVideoFrameRate(FRAME_RATE)
            rec.setVideoEncodingBitRate(BIT_RATE)
            rec.setOutputFile(file.absolutePath)
            rec.prepare()
        } catch (e: Exception) {
            runCatching { rec.release() }
            onError(e)
            return
        }
        val recorderSurface = rec.surface
        val reader = ImageReader.newInstance(SMALL_W, SMALL_H, ImageFormat.YUV_420_888, 2).apply {
            setOnImageAvailableListener({ r -> r.acquireLatestImage()?.close() }, handler)
        }
        recorder = rec
        imageReader = reader
        currentFile = file
        val targets = listOf(recorderSurface, reader.surface)
        try {
            device.createCaptureSession(targets, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(configured: CameraCaptureSession) {
                    session = configured
                    try {
                        rec.start()
                        val request = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD)
                        targets.forEach { request.addTarget(it) }
                        request.set(CaptureRequest.CONTROL_MODE, CaptureRequest.CONTROL_MODE_AUTO)
                        configured.setRepeatingRequest(request.build(), null, handler)
                        handler.postDelayed(rotate, DashcamPolicy.SEGMENT_SECONDS * 1000L)
                    } catch (e: Exception) {
                        onError(e)
                        restartSegment()
                    }
                }

                override fun onConfigureFailed(failed: CameraCaptureSession) {
                    onError(IllegalStateException("capture session failed"))
                    restartSegment()
                }
            }, handler)
        } catch (e: CameraAccessException) {
            onError(e)
        }
    }

    /** Stops the current segment and returns the file it wrote, if any. */
    private fun teardownSegment(): File? {
        handler.removeCallbacks(rotate)
        val file = currentFile
        currentFile = null
        runCatching { session?.close() }
        session = null
        recorder?.let { rec ->
            runCatching { rec.stop() }.onFailure { file?.delete() }
            runCatching { rec.release() }
        }
        recorder = null
        runCatching { imageReader?.close() }
        imageReader = null
        return file?.takeIf { it.exists() && it.length() > 0 }
    }

    private fun pickCameraId(manager: CameraManager): String? = try {
        manager.cameraIdList.firstOrNull { id ->
            manager.getCameraCharacteristics(id)
                .get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        } ?: manager.cameraIdList.firstOrNull()
    } catch (e: CameraAccessException) {
        Log.w(TAG, "cannot list cameras", e)
        null
    }

    private companion object {
        const val TAG = "DashcamRecorder"
        const val VIDEO_W = 1280
        const val VIDEO_H = 720
        const val SMALL_W = 320
        const val SMALL_H = 240
        const val FRAME_RATE = 30
        const val BIT_RATE = 4_000_000
    }
}
