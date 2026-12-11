# CamShield — Redmi Note 10 Pro 50m Smart Vision (Kotlin + Rust)

Ultra-low-compute Android sentry camera app built with **Kotlin (Jetpack Compose + CameraX)** and **Rust (`camshield_core` via NDK/JNI)**, tuned for the **Redmi Note 10 Pro** (Snapdragon 732G · Adreno 618 GPU · Hexagon 688 DSP).

## Key Capabilities
- **Rust Stage-1 Motion & ROI Gate**: Operates directly on the Y-plane (luma) inside enabled touch-and-drag ROIs so idle scenes use near-zero CPU and skip ML inference.
- **50m Long-Range Smart Zoom Crop**: Crops tight high-resolution patches around distant moving clusters inside ROIs before running quantized TFLite (`Person`, `Car`, `Animal`).
- **Auto Hardware Accelerator**: Dynamically selects GPU (Adreno 618), NNAPI (Hexagon 688), or multi-threaded CPU XNNPACK based on live latency & thermal headroom.
- **Multi-ROI Touch & Drag**: Draw, move, resize, toggle, and inspect live per-ROI motion energy directly on top of the camera or video feed.
- **Video Test Mode & Auto-Sensitivity Transfer**: Test any MP4 video (or built-in 50m simulation), run Rust ambient noise floor auto-calibration, and transfer calibrated thresholds & ROIs to the live camera feed.
- **Media Capture & Instant Push**: Saves annotated JPEG snapshots (`Pictures/CamShield/`) and MP4 clips (`Movies/CamShield/`) on movement, plus instant heads-up notifications and optional `ntfy.sh` / webhook remote push alerts.
