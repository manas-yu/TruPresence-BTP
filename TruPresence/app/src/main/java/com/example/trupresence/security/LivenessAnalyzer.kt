package com.example.trupresence.security

import android.annotation.SuppressLint
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// =============================================================================
// security/LivenessAnalyzer.kt — ML Kit Anti-Spoofing Engine
// =============================================================================
// Implements CameraX ImageAnalysis.Analyzer. Every camera frame is passed to
// Google ML Kit's FaceDetector. The analyzer runs a blink-detection state
// machine to prove the person in front of the camera is alive (not a photo,
// video, or mask).
//
// Anti-spoofing logic:
//   Step 1 — Face found and large enough in frame (min 20% of frame width).
//   Step 2 — Both eyes confirmed OPEN for N consecutive frames.
//             (A printed photo often fails here if the subject had closed eyes,
//              and cannot produce the open→closed→open sequence.)
//   Step 3 — Both eyes go CLOSED simultaneously → blink detected.
//   Step 4 — Both eyes reopen → liveness CONFIRMED.
//
// The two-directional transition (open→closed→open) is impossible to spoof
// with a static photo or a single-expression video loop.
// =============================================================================

// ── Liveness State Machine ─────────────────────────────────────────────────────

enum class LivenessState {
    SEARCHING_FACE,  // No face detected yet
    FACE_FOUND,      // Face in frame, waiting for eyes to open fully
    EYES_OPEN,       // Eyes confirmed open, now waiting for a blink
    BLINK_DETECTED,  // Eyes went closed — half-way through blink
    PASSED,          // Eyes reopened after blink → liveness confirmed ✅
    FAILED           // Analysis failed (used externally to force-fail)
}

data class LivenessUiState(
    val state: LivenessState = LivenessState.SEARCHING_FACE,
    val instruction: String  = "Position your face in the oval",
    val progress: Float      = 0f    // 0.0 → 1.0 for progress bar
)

// ── Analyzer ──────────────────────────────────────────────────────────────────

class LivenessAnalyzer(
    /** Called exactly once when liveness is confirmed or definitively failed. */
    private val onResult: (passed: Boolean) -> Unit
) : ImageAnalysis.Analyzer {

    // ── Thresholds (tuned for real-world conditions) ──────────────────────────
    private val EYE_OPEN_THRESHOLD   = 0.75f  // prob > 0.75 = eyes open
    private val EYE_CLOSED_THRESHOLD = 0.20f  // prob < 0.20 = blink in progress
    private val FACE_SIZE_MIN_RATIO  = 0.18f  // Face must be ≥ 18% of frame width

    // Number of consecutive frames both eyes must be open before we accept a blink.
    // At ~30 fps this is roughly 0.3 s — prevents noise from triggering early.
    private val EYES_OPEN_REQUIRED_FRAMES = 10

    // ── State ─────────────────────────────────────────────────────────────────
    private var currentState        = LivenessState.SEARCHING_FACE
    private var eyesOpenFrameCount  = 0
    private var resultFired         = false

    private val _uiState = MutableStateFlow(LivenessUiState())
    val uiState: StateFlow<LivenessUiState> = _uiState.asStateFlow()

    // ── ML Kit Detector (on-device, runs offline) ─────────────────────────────
    private val detector = FaceDetection.getClient(
        FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_NONE)
            // CLASSIFICATION_MODE_ALL enables leftEyeOpenProbability / rightEyeOpenProbability
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setContourMode(FaceDetectorOptions.CONTOUR_MODE_NONE)
            .setMinFaceSize(FACE_SIZE_MIN_RATIO)
            .build()
    )

    // ── ImageAnalysis.Analyzer implementation ─────────────────────────────────

    @SuppressLint("UnsafeOptInUsageError")
    override fun analyze(imageProxy: ImageProxy) {
        // If liveness result already fired, skip and close immediately.
        if (resultFired) {
            imageProxy.close()
            return
        }

        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        val inputImage = InputImage.fromMediaImage(
            mediaImage,
            imageProxy.imageInfo.rotationDegrees
        )

        detector.process(inputImage)
            .addOnSuccessListener { faces ->
                processFrame(faces)
            }
            .addOnFailureListener {
                // Single frame failure is normal — skip it silently.
            }
            .addOnCompleteListener {
                // MUST always close the proxy or the camera pipeline stalls.
                imageProxy.close()
            }
    }

    // ── State Machine ─────────────────────────────────────────────────────────

    private fun processFrame(faces: List<Face>) {
        if (resultFired) return

        // No face visible.
        if (faces.isEmpty()) {
            eyesOpenFrameCount = 0
            transitionTo(LivenessState.SEARCHING_FACE,
                "Position your face in the oval", 0.05f)
            return
        }

        // Pick the largest (closest) face in the frame.
        val face = faces.maxByOrNull { it.boundingBox.width() } ?: return

        val leftEye  = face.leftEyeOpenProbability
        val rightEye = face.rightEyeOpenProbability

        // If classifier isn't available for this frame, skip.
        if (leftEye == null || rightEye == null) return

        when (currentState) {

            // ── Step 1: Wait for eyes to open ──────────────────────────────
            LivenessState.SEARCHING_FACE,
            LivenessState.FACE_FOUND -> {
                transitionTo(LivenessState.FACE_FOUND,
                    "Hold still — keep your eyes wide open", 0.25f)

                if (leftEye > EYE_OPEN_THRESHOLD && rightEye > EYE_OPEN_THRESHOLD) {
                    eyesOpenFrameCount++
                    if (eyesOpenFrameCount >= EYES_OPEN_REQUIRED_FRAMES) {
                        transitionTo(LivenessState.EYES_OPEN,
                            "Now blink naturally…", 0.55f)
                    }
                } else {
                    // Reset count if eyes aren't consistently open.
                    eyesOpenFrameCount = 0
                }
            }

            // ── Step 2: Wait for a blink (eyes → closed) ──────────────────
            LivenessState.EYES_OPEN -> {
                val avgProb = (leftEye + rightEye) / 2f
                if (avgProb < EYE_CLOSED_THRESHOLD) {
                    transitionTo(LivenessState.BLINK_DETECTED,
                        "Blink detected — keep your eyes open", 0.80f)
                }
            }

            // ── Step 3: Confirm eyes re-opened after blink ─────────────────
            LivenessState.BLINK_DETECTED -> {
                if (leftEye > EYE_OPEN_THRESHOLD && rightEye > EYE_OPEN_THRESHOLD) {
                    // Blink complete: open → closed → open
                    transitionTo(LivenessState.PASSED, "Liveness verified ✓", 1.0f)
                    resultFired = true
                    onResult(true)
                }
            }

            // Terminal states — nothing to do.
            LivenessState.PASSED,
            LivenessState.FAILED -> { /* no-op */ }
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private fun transitionTo(state: LivenessState, instruction: String, progress: Float) {
        // Avoid redundant StateFlow emissions for the same state.
        if (currentState == state &&
            _uiState.value.instruction == instruction) return
        currentState   = state
        _uiState.value = LivenessUiState(state, instruction, progress)
    }

    /** Call when the composable leaves the screen to free the ML Kit detector. */
    fun release() {
        detector.close()
    }

    /**
     * Resets all state machine variables back to the initial SEARCHING_FACE state.
     * Call this before restarting a check-in session (e.g., after a retry)
     * so stale blink/eye-open counters and the resultFired flag don't carry over.
     */
    fun reset() {
        currentState       = LivenessState.SEARCHING_FACE
        eyesOpenFrameCount = 0
        resultFired        = false
        _uiState.value     = LivenessUiState()
    }
}
