use jni::objects::{JByteBuffer, JClass, JFloatArray, JIntArray, JString};
use jni::sys::{jfloat, jint, jlong};
use jni::JNIEnv;
use std::slice;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct RoiRect {
    pub id: i32,
    pub x0: f32,
    pub y0: f32,
    pub x1: f32,
    pub y1: f32,
    pub enabled: bool,
}

#[derive(Clone, Debug)]
pub struct MotionAnalysisResult {
    pub triggered: bool,
    pub max_motion_score: f32,
    pub triggered_roi_id: i32,
    pub crop_x0: f32,
    pub crop_y0: f32,
    pub crop_x1: f32,
    pub crop_y1: f32,
    pub active_pixel_ratio: f32,
    pub per_roi_energy: Vec<f32>,
}

#[derive(Clone, Copy, Debug)]
pub struct AutoCalibrationResult {
    pub recommended_sensitivity: i32,
    pub recommended_min_area_pct: f32,
    pub ambient_noise_rms: f32,
    pub peak_noise_delta: f32,
}

pub struct MotionRoiEngine {
    bg_w: usize,
    bg_h: usize,
    bg_luma: Vec<f32>,
    prev_calib_luma: Vec<u8>,
    calib_noise_samples: Vec<f32>,
    calib_peak_samples: Vec<f32>,
    frame_counter: u64,
}

impl MotionRoiEngine {
    pub fn new() -> Self {
        Self {
            bg_w: 0,
            bg_h: 0,
            bg_luma: Vec::new(),
            prev_calib_luma: Vec::new(),
            calib_noise_samples: Vec::new(),
            calib_peak_samples: Vec::new(),
            frame_counter: 0,
        }
    }

    pub fn reset_background(&mut self) {
        self.bg_w = 0;
        self.bg_h = 0;
        self.bg_luma.clear();
        self.frame_counter = 0;
    }

    pub fn clear_calibration(&mut self) {
        self.prev_calib_luma.clear();
        self.calib_noise_samples.clear();
        self.calib_peak_samples.clear();
    }

    #[inline]
    fn sensitivity_to_luma_threshold(sensitivity: i32) -> f32 {
        let s = sensitivity.clamp(1, 100) as f32;
        // sensitivity 100 -> delta threshold ~6.0 (ultra sensitive for 50m distant targets)
        // sensitivity 1 -> delta threshold ~55.0 (ignores heavy wind/noise)
        56.0 - (s / 100.0) * 50.0
    }

    pub fn parse_rois(flat: &[f32]) -> Vec<RoiRect> {
        let mut out = Vec::new();
        for chunk in flat.chunks_exact(6) {
            let x0 = chunk[1].clamp(0.0, 1.0);
            let y0 = chunk[2].clamp(0.0, 1.0);
            let x1 = chunk[3].clamp(0.0, 1.0);
            let y1 = chunk[4].clamp(0.0, 1.0);
            if x1 > x0 + 0.01 && y1 > y0 + 0.01 {
                out.push(RoiRect {
                    id: chunk[0] as i32,
                    x0,
                    y0,
                    x1,
                    y1,
                    enabled: chunk[5] > 0.5,
                });
            }
        }
        out
    }

    pub fn analyze_luma_grid(
        &mut self,
        y_bytes: &[u8],
        width: usize,
        height: usize,
        row_stride: usize,
        rois: &[RoiRect],
        sensitivity: i32,
        min_area_pct: f32,
        stride_step: usize,
    ) -> MotionAnalysisResult {
        if width < 16 || height < 16 || row_stride < width || y_bytes.len() < (height - 1) * row_stride + width {
            return MotionAnalysisResult {
                triggered: false,
                max_motion_score: 0.0,
                triggered_roi_id: -1,
                crop_x0: 0.0,
                crop_y0: 0.0,
                crop_x1: 1.0,
                crop_y1: 1.0,
                active_pixel_ratio: 0.0,
                per_roi_energy: vec![0.0; rois.len()],
            };
        }

        let step = stride_step.clamp(1, 8);
        let grid_w = (width / step).max(8);
        let grid_h = (height / step).max(8);

        if self.bg_w != grid_w || self.bg_h != grid_h || self.bg_luma.len() != grid_w * grid_h {
            self.bg_w = grid_w;
            self.bg_h = grid_h;
            self.bg_luma = vec![0.0; grid_w * grid_h];
            for gy in 0..grid_h {
                let sy = (gy * step).min(height - 1);
                let row_off = sy * row_stride;
                for gx in 0..grid_w {
                    let sx = (gx * step).min(width - 1);
                    self.bg_luma[gy * grid_w + gx] = y_bytes[row_off + sx] as f32;
                }
            }
            self.frame_counter = 1;
            return MotionAnalysisResult {
                triggered: false,
                max_motion_score: 0.0,
                triggered_roi_id: -1,
                crop_x0: 0.0,
                crop_y0: 0.0,
                crop_x1: 1.0,
                crop_y1: 1.0,
                active_pixel_ratio: 0.0,
                per_roi_energy: vec![0.0; rois.len()],
            };
        }

        let delta_thresh = Self::sensitivity_to_luma_threshold(sensitivity);
        let min_ratio = (min_area_pct / 100.0).clamp(0.0005, 0.5);
        let active_rois: Vec<(usize, RoiRect)> = if rois.is_empty() {
            vec![(
                0,
                RoiRect {
                    id: 0,
                    x0: 0.0,
                    y0: 0.0,
                    x1: 1.0,
                    y1: 1.0,
                    enabled: true,
                },
            )]
        } else {
            rois.iter()
                .enumerate()
                .filter(|(_, r)| r.enabled)
                .map(|(i, r)| (i, *r))
                .collect()
        };

        let mut per_roi_energy = vec![0.0f32; rois.len()];
        let mut best_roi_id = -1;
        let mut best_score = 0.0f32;
        let mut best_ratio = 0.0f32;
        let mut best_bbox = (0.0f32, 0.0f32, 1.0f32, 1.0f32);
        let mut any_triggered = false;

        // First update background gently only for inspected ROI pixels (cheapest compute!)
        let alpha = if self.frame_counter < 10 { 0.25 } else { 0.06 };
        self.frame_counter += 1;

        for (orig_idx, roi) in active_rois {
            let gx0 = ((roi.x0 * grid_w as f32).floor() as usize).min(grid_w - 1);
            let gy0 = ((roi.y0 * grid_h as f32).floor() as usize).min(grid_h - 1);
            let gx1 = ((roi.x1 * grid_w as f32).ceil() as usize).clamp(gx0 + 1, grid_w);
            let gy1 = ((roi.y1 * grid_h as f32).ceil() as usize).clamp(gy0 + 1, grid_h);

            let mut total_samples = 0usize;
            let mut active_samples = 0usize;
            let mut sum_excess = 0.0f32;
            let mut min_gx = gx1;
            let mut min_gy = gy1;
            let mut max_gx = gx0;
            let mut max_gy = gy0;

            for gy in gy0..gy1 {
                let sy = (gy * step).min(height - 1);
                let row_off = sy * row_stride;
                let bg_off = gy * grid_w;
                for gx in gx0..gx1 {
                    let sx = (gx * step).min(width - 1);
                    let cur = y_bytes[row_off + sx] as f32;
                    let bg = self.bg_luma[bg_off + gx];
                    let diff = (cur - bg).abs();

                    total_samples += 1;
                    if diff > delta_thresh {
                        active_samples += 1;
                        sum_excess += (diff - delta_thresh) / 255.0;
                        if gx < min_gx { min_gx = gx; }
                        if gy < min_gy { min_gy = gy; }
                        if gx > max_gx { max_gx = gx; }
                        if gy > max_gy { max_gy = gy; }
                        // Slower background adaptation on active foreground pixels
                        self.bg_luma[bg_off + gx] = bg + (cur - bg) * (alpha * 0.25);
                    } else {
                        self.bg_luma[bg_off + gx] = bg + (cur - bg) * alpha;
                    }
                }
            }

            if total_samples == 0 {
                continue;
            }

            let ratio = active_samples as f32 / total_samples as f32;
            let energy = (ratio * 3.5 + (sum_excess / total_samples as f32) * 8.0).clamp(0.0, 1.0);

            if orig_idx < per_roi_energy.len() {
                per_roi_energy[orig_idx] = energy;
            }

            // Trigger if ratio meets min_area_pct (and at least 2 active grid cells to reject 1px hot-pixel noise)
            let roi_triggered = active_samples >= 2 && ratio >= min_ratio;
            if roi_triggered && (!any_triggered || energy > best_score) {
                any_triggered = true;
                best_score = energy;
                best_ratio = ratio;
                best_roi_id = roi.id;
                best_bbox = Self::compute_50m_zoom_crop(
                    min_gx as f32 / grid_w as f32,
                    min_gy as f32 / grid_h as f32,
                    (max_gx + 1) as f32 / grid_w as f32,
                    (max_gy + 1) as f32 / grid_h as f32,
                    roi,
                    width as f32 / height as f32,
                );
            } else if !any_triggered && energy > best_score {
                best_score = energy;
                best_ratio = ratio;
                best_roi_id = roi.id;
                best_bbox = (roi.x0, roi.y0, roi.x1, roi.y1);
            }
        }

        MotionAnalysisResult {
            triggered: any_triggered,
            max_motion_score: best_score,
            triggered_roi_id: best_roi_id,
            crop_x0: best_bbox.0,
            crop_y0: best_bbox.1,
            crop_x1: best_bbox.2,
            crop_y1: best_bbox.3,
            active_pixel_ratio: best_ratio,
            per_roi_energy,
        }
    }

    /// Computes a tight, aspect-corrected crop around distant 50m targets inside the ROI
    /// so small targets (10-25px in 1080p) fill a meaningful portion of the 300x300 detector input.
    fn compute_50m_zoom_crop(
        bx0: f32,
        by0: f32,
        bx1: f32,
        by1: f32,
        roi: RoiRect,
        frame_aspect: f32,
    ) -> (f32, f32, f32, f32) {
        let cx = (bx0 + bx1) * 0.5;
        let cy = (by0 + by1) * 0.5;
        let bw = (bx1 - bx0).max(0.04);
        let bh = (by1 - by0).max(0.04);

        // Add generous context around the moving cluster, but cap minimum crop span at 0.18
        // for clean ~50m telephoto-like magnification without severe JPEG/sensor noise clipping.
        let roi_span = ((roi.x1 - roi.x0).max(roi.y1 - roi.y0)).clamp(0.18, 1.0);
        let mut span = (bw.max(bh) * 2.4).clamp(0.18, roi_span.max(0.32));

        // Maintain square physical aspect in normalized space
        let mut half_w = span * 0.5;
        let mut half_h = (span * frame_aspect) * 0.5;
        if half_h > 0.5 {
            let scale = 0.5 / half_h;
            half_h = 0.5;
            half_w *= scale;
        }
        if half_w > 0.5 {
            let scale = 0.5 / half_w;
            half_w = 0.5;
            half_h *= scale;
        }
        span = half_w.max(half_h) * 2.0;
        let _ = span;

        let mut x0 = cx - half_w;
        let mut x1 = cx + half_w;
        if x0 < 0.0 {
            x1 -= x0;
            x0 = 0.0;
        }
        if x1 > 1.0 {
            x0 -= x1 - 1.0;
            x1 = 1.0;
        }

        let mut y0 = cy - half_h;
        let mut y1 = cy + half_h;
        if y0 < 0.0 {
            y1 -= y0;
            y0 = 0.0;
        }
        if y1 > 1.0 {
            y0 -= y1 - 1.0;
            y1 = 1.0;
        }

        (
            x0.clamp(0.0, 0.98),
            y0.clamp(0.0, 0.98),
            x1.clamp(0.02, 1.0),
            y1.clamp(0.02, 1.0),
        )
    }

    pub fn add_calibration_sample_luma(
        &mut self,
        y_bytes: &[u8],
        width: usize,
        height: usize,
        row_stride: usize,
        rois: &[RoiRect],
    ) -> f32 {
        if width < 16 || height < 16 || row_stride < width || y_bytes.len() < (height - 1) * row_stride + width {
            return 0.0;
        }
        let step = 4usize;
        let gw = (width / step).max(8);
        let gh = (height / step).max(8);
        let mut current = Vec::with_capacity(gw * gh);
        for gy in 0..gh {
            let row_off = (gy * step).min(height - 1) * row_stride;
            for gx in 0..gw {
                current.push(y_bytes[row_off + (gx * step).min(width - 1)]);
            }
        }

        if self.prev_calib_luma.len() != current.len() {
            self.prev_calib_luma = current;
            return 0.0;
        }

        let active_rois: Vec<RoiRect> = if rois.is_empty() {
            vec![RoiRect { id: 0, x0: 0.0, y0: 0.0, x1: 1.0, y1: 1.0, enabled: true }]
        } else {
            rois.iter().copied().filter(|r| r.enabled).collect()
        };

        let mut sum_sq = 0.0f32;
        let mut count = 0usize;
        let mut peak = 0.0f32;

        for roi in active_rois {
            let gx0 = ((roi.x0 * gw as f32).floor() as usize).min(gw - 1);
            let gy0 = ((roi.y0 * gh as f32).floor() as usize).min(gh - 1);
            let gx1 = ((roi.x1 * gw as f32).ceil() as usize).clamp(gx0 + 1, gw);
            let gy1 = ((roi.y1 * gh as f32).ceil() as usize).clamp(gy0 + 1, gh);
            for gy in gy0..gy1 {
                for gx in gx0..gx1 {
                    let idx = gy * gw + gx;
                    let d = (current[idx] as f32 - self.prev_calib_luma[idx] as f32).abs();
                    sum_sq += d * d;
                    if d > peak {
                        peak = d;
                    }
                    count += 1;
                }
            }
        }

        self.prev_calib_luma = current;
        if count == 0 {
            return 0.0;
        }
        let rms = (sum_sq / count as f32).sqrt();
        self.calib_noise_samples.push(rms);
        self.calib_peak_samples.push(peak);
        rms
    }

    pub fn compute_auto_calibration(&self) -> AutoCalibrationResult {
        if self.calib_noise_samples.is_empty() {
            return AutoCalibrationResult {
                recommended_sensitivity: 72,
                recommended_min_area_pct: 0.35,
                ambient_noise_rms: 2.5,
                peak_noise_delta: 8.0,
            };
        }

        let n = self.calib_noise_samples.len() as f32;
        let mean_rms = self.calib_noise_samples.iter().sum::<f32>() / n;
        let var = self
            .calib_noise_samples
            .iter()
            .map(|x| (x - mean_rms) * (x - mean_rms))
            .sum::<f32>()
            / n;
        let sigma = var.sqrt();

        let mut sorted_peaks = self.calib_peak_samples.clone();
        sorted_peaks.sort_by(|a, b| a.partial_cmp(b).unwrap_or(std::cmp::Ordering::Equal));
        let p85_peak = sorted_peaks[((sorted_peaks.len() as f32 * 0.85) as usize).min(sorted_peaks.len() - 1)];

        // Desired luma threshold sits safely above ambient noise + jitter margin
        let target_delta = (mean_rms * 2.8 + sigma * 2.5 + p85_peak * 0.38).clamp(7.0, 48.0);
        // Invert sensitivity_to_luma_threshold: delta = 56 - (s/100)*50 => s = ((56 - delta)/50)*100
        let rec_sens = (((56.0 - target_delta) / 50.0) * 100.0).round().clamp(18.0, 95.0) as i32;

        // Higher noise environments get slightly larger min_area_pct to suppress foliage shimmer
        let rec_min_area = (0.18 + (mean_rms / 25.0) * 0.9).clamp(0.15, 1.8);

        AutoCalibrationResult {
            recommended_sensitivity: rec_sens,
            recommended_min_area_pct: rec_min_area,
            ambient_noise_rms: mean_rms,
            peak_noise_delta: p85_peak,
        }
    }
}

pub fn argb_to_luma(argb: &[i32]) -> Vec<u8> {
    let mut y = Vec::with_capacity(argb.len());
    for &px in argb {
        let r = ((px >> 16) & 0xFF) as u32;
        let g = ((px >> 8) & 0xFF) as u32;
        let b = (px & 0xFF) as u32;
        // Fast integer ITU-R BT.601 luma
        let luma = (77 * r + 150 * g + 29 * b) >> 8;
        y.push(luma.min(255) as u8);
    }
    y
}

pub fn extract_yuv420_crop_to_rgb(
    y_buf: &[u8],
    u_buf: &[u8],
    v_buf: &[u8],
    width: usize,
    height: usize,
    y_stride: usize,
    uv_stride: usize,
    uv_pixel_stride: usize,
    crop_x0: f32,
    crop_y0: f32,
    crop_x1: f32,
    crop_y1: f32,
    out_rgb: &mut [u8],
    target_size: usize,
) {
    if width == 0 || height == 0 || target_size == 0 || out_rgb.len() < target_size * target_size * 3 {
        return;
    }
    let sx0 = (crop_x0.clamp(0.0, 0.99) * width as f32) as usize;
    let sy0 = (crop_y0.clamp(0.0, 0.99) * height as f32) as usize;
    let sx1 = ((crop_x1.clamp(0.01, 1.0) * width as f32) as usize).clamp(sx0 + 1, width);
    let sy1 = ((crop_y1.clamp(0.01, 1.0) * height as f32) as usize).clamp(sy0 + 1, height);

    let cw = (sx1 - sx0) as f32;
    let ch = (sy1 - sy0) as f32;

    for ty in 0..target_size {
        let sy = (sy0 + ((ty as f32 + 0.5) * ch / target_size as f32) as usize).min(height - 1);
        let y_row = sy * y_stride;
        let uv_row = (sy >> 1) * uv_stride;

        for tx in 0..target_size {
            let sx = (sx0 + ((tx as f32 + 0.5) * cw / target_size as f32) as usize).min(width - 1);
            let y_idx = y_row + sx;
            let uv_idx = uv_row + (sx >> 1) * uv_pixel_stride;

            let y_val = *y_buf.get(y_idx).unwrap_or(&0) as i32;
            let u_val = *u_buf.get(uv_idx).unwrap_or(&128) as i32 - 128;
            let v_val = *v_buf.get(uv_idx).unwrap_or(&128) as i32 - 128;

            let r = (y_val + ((359 * v_val) >> 8)).clamp(0, 255) as u8;
            let g = (y_val - ((88 * u_val + 183 * v_val) >> 8)).clamp(0, 255) as u8;
            let b = (y_val + ((454 * u_val) >> 8)).clamp(0, 255) as u8;

            let o = (ty * target_size + tx) * 3;
            out_rgb[o] = r;
            out_rgb[o + 1] = g;
            out_rgb[o + 2] = b;
        }
    }
}

pub fn extract_argb_crop_to_rgb(
    argb: &[i32],
    width: usize,
    height: usize,
    crop_x0: f32,
    crop_y0: f32,
    crop_x1: f32,
    crop_y1: f32,
    out_rgb: &mut [u8],
    target_size: usize,
) {
    if width == 0 || height == 0 || argb.len() < width * height || out_rgb.len() < target_size * target_size * 3 {
        return;
    }
    let sx0 = (crop_x0.clamp(0.0, 0.99) * width as f32) as usize;
    let sy0 = (crop_y0.clamp(0.0, 0.99) * height as f32) as usize;
    let sx1 = ((crop_x1.clamp(0.01, 1.0) * width as f32) as usize).clamp(sx0 + 1, width);
    let sy1 = ((crop_y1.clamp(0.01, 1.0) * height as f32) as usize).clamp(sy0 + 1, height);

    let cw = (sx1 - sx0) as f32;
    let ch = (sy1 - sy0) as f32;

    for ty in 0..target_size {
        let sy = (sy0 + ((ty as f32 + 0.5) * ch / target_size as f32) as usize).min(height - 1);
        let row = sy * width;
        for tx in 0..target_size {
            let sx = (sx0 + ((tx as f32 + 0.5) * cw / target_size as f32) as usize).min(width - 1);
            let px = argb[row + sx];
            let o = (ty * target_size + tx) * 3;
            out_rgb[o] = ((px >> 16) & 0xFF) as u8;
            out_rgb[o + 1] = ((px >> 8) & 0xFF) as u8;
            out_rgb[o + 2] = (px & 0xFF) as u8;
        }
    }
}

fn pack_analysis_result<'local>(env: &mut JNIEnv<'local>, res: &MotionAnalysisResult) -> jni::errors::Result<JFloatArray<'local>> {
    let mut packed = Vec::with_capacity(8 + res.per_roi_energy.len());
    packed.push(if res.triggered { 1.0 } else { 0.0 });
    packed.push(res.max_motion_score);
    packed.push(res.triggered_roi_id as f32);
    packed.push(res.crop_x0);
    packed.push(res.crop_y0);
    packed.push(res.crop_x1);
    packed.push(res.crop_y1);
    packed.push(res.active_pixel_ratio);
    packed.extend_from_slice(&res.per_roi_energy);

    let out = env.new_float_array(packed.len() as i32)?;
    env.set_float_array_region(&out, 0, &packed)?;
    Ok(out)
}

unsafe fn direct_buffer_slice<'a>(env: &JNIEnv, buf: &'a JByteBuffer<'a>) -> Option<&'a [u8]> {
    let ptr = env.get_direct_buffer_address(buf).ok()?;
    let cap = env.get_direct_buffer_capacity(buf).ok()?;
    if ptr.is_null() || cap == 0 {
        None
    } else {
        Some(slice::from_raw_parts(ptr, cap))
    }
}

unsafe fn direct_buffer_slice_mut<'a>(env: &JNIEnv, buf: &'a JByteBuffer<'a>) -> Option<&'a mut [u8]> {
    let ptr = env.get_direct_buffer_address(buf).ok()?;
    let cap = env.get_direct_buffer_capacity(buf).ok()?;
    if ptr.is_null() || cap == 0 {
        None
    } else {
        Some(slice::from_raw_parts_mut(ptr, cap))
    }
}

#[no_mangle]
pub extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeCreateEngine(
    _env: JNIEnv,
    _class: JClass,
) -> jlong {
    Box::into_raw(Box::new(MotionRoiEngine::new())) as jlong
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeDestroyEngine(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        drop(Box::from_raw(handle as *mut MotionRoiEngine));
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeResetBackground(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        let engine = &mut *(handle as *mut MotionRoiEngine);
        engine.reset_background();
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeAnalyzeYPlane<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    y_buffer: JByteBuffer<'local>,
    width: jint,
    height: jint,
    row_stride: jint,
    roi_flat: JFloatArray<'local>,
    sensitivity: jint,
    min_area_pct: jfloat,
    stride_step: jint,
) -> JFloatArray<'local> {
    if handle == 0 {
        return env.new_float_array(8).expect("alloc float array");
    }
    let engine = &mut *(handle as *mut MotionRoiEngine);
    let len = env.get_array_length(&roi_flat).unwrap_or(0) as usize;
    let mut roi_vec = vec![0.0f32; len];
    if len > 0 {
        let _ = env.get_float_array_region(&roi_flat, 0, &mut roi_vec);
    }
    let rois = MotionRoiEngine::parse_rois(&roi_vec);

    let Some(y_slice) = direct_buffer_slice(&env, &y_buffer) else {
        return env.new_float_array(8).expect("alloc float array");
    };
    let res = engine.analyze_luma_grid(
        y_slice,
        width.max(0) as usize,
        height.max(0) as usize,
        row_stride.max(0) as usize,
        &rois,
        sensitivity,
        min_area_pct,
        stride_step.max(1) as usize,
    );
    match pack_analysis_result(&mut env, &res) {
        Ok(arr) => arr,
        Err(_) => env.new_float_array(8).expect("alloc float array"),
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeAnalyzeArgb<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    argb_array: JIntArray<'local>,
    width: jint,
    height: jint,
    roi_flat: JFloatArray<'local>,
    sensitivity: jint,
    min_area_pct: jfloat,
    stride_step: jint,
) -> JFloatArray<'local> {
    if handle == 0 {
        return env.new_float_array(8).expect("alloc float array");
    }
    let engine = &mut *(handle as *mut MotionRoiEngine);
    let px_len = env.get_array_length(&argb_array).unwrap_or(0) as usize;
    let mut argb_vec = vec![0i32; px_len];
    if px_len > 0 {
        let _ = env.get_int_array_region(&argb_array, 0, &mut argb_vec);
    }
    let y_bytes = argb_to_luma(&argb_vec);

    let roi_len = env.get_array_length(&roi_flat).unwrap_or(0) as usize;
    let mut roi_vec = vec![0.0f32; roi_len];
    if roi_len > 0 {
        let _ = env.get_float_array_region(&roi_flat, 0, &mut roi_vec);
    }
    let rois = MotionRoiEngine::parse_rois(&roi_vec);

    let w = width.max(0) as usize;
    let h = height.max(0) as usize;
    let res = engine.analyze_luma_grid(
        &y_bytes,
        w,
        h,
        w,
        &rois,
        sensitivity,
        min_area_pct,
        stride_step.max(1) as usize,
    );
    match pack_analysis_result(&mut env, &res) {
        Ok(arr) => arr,
        Err(_) => env.new_float_array(8).expect("alloc float array"),
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeExtractYuvCropToRgb<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    y_buffer: JByteBuffer<'local>,
    u_buffer: JByteBuffer<'local>,
    v_buffer: JByteBuffer<'local>,
    width: jint,
    height: jint,
    y_stride: jint,
    uv_stride: jint,
    uv_pixel_stride: jint,
    crop_x0: jfloat,
    crop_y0: jfloat,
    crop_x1: jfloat,
    crop_y1: jfloat,
    out_rgb_buffer: JByteBuffer<'local>,
    target_size: jint,
) {
    let (Some(y_s), Some(u_s), Some(v_s), Some(out_s)) = (
        direct_buffer_slice(&env, &y_buffer),
        direct_buffer_slice(&env, &u_buffer),
        direct_buffer_slice(&env, &v_buffer),
        direct_buffer_slice_mut(&env, &out_rgb_buffer),
    ) else {
        return;
    };

    extract_yuv420_crop_to_rgb(
        y_s,
        u_s,
        v_s,
        width.max(0) as usize,
        height.max(0) as usize,
        y_stride.max(0) as usize,
        uv_stride.max(0) as usize,
        uv_pixel_stride.max(1) as usize,
        crop_x0,
        crop_y0,
        crop_x1,
        crop_y1,
        out_s,
        target_size.max(1) as usize,
    );
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeExtractArgbCropToRgb<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    argb_array: JIntArray<'local>,
    width: jint,
    height: jint,
    crop_x0: jfloat,
    crop_y0: jfloat,
    crop_x1: jfloat,
    crop_y1: jfloat,
    out_rgb_buffer: JByteBuffer<'local>,
    target_size: jint,
) {
    let px_len = env.get_array_length(&argb_array).unwrap_or(0) as usize;
    let mut argb_vec = vec![0i32; px_len];
    if px_len > 0 {
        let _ = env.get_int_array_region(&argb_array, 0, &mut argb_vec);
    }
    let Some(out_s) = direct_buffer_slice_mut(&env, &out_rgb_buffer) else {
        return;
    };
    extract_argb_crop_to_rgb(
        &argb_vec,
        width.max(0) as usize,
        height.max(0) as usize,
        crop_x0,
        crop_y0,
        crop_x1,
        crop_y1,
        out_s,
        target_size.max(1) as usize,
    );
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeClearCalibrationSamples(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        let engine = &mut *(handle as *mut MotionRoiEngine);
        engine.clear_calibration();
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeAddCalibrationSampleY<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    y_buffer: JByteBuffer<'local>,
    width: jint,
    height: jint,
    row_stride: jint,
    roi_flat: JFloatArray<'local>,
) -> jfloat {
    if handle == 0 {
        return 0.0;
    }
    let engine = &mut *(handle as *mut MotionRoiEngine);
    let len = env.get_array_length(&roi_flat).unwrap_or(0) as usize;
    let mut roi_vec = vec![0.0f32; len];
    if len > 0 {
        let _ = env.get_float_array_region(&roi_flat, 0, &mut roi_vec);
    }
    let rois = MotionRoiEngine::parse_rois(&roi_vec);
    let Some(y_slice) = direct_buffer_slice(&env, &y_buffer) else {
        return 0.0;
    };
    engine.add_calibration_sample_luma(
        y_slice,
        width.max(0) as usize,
        height.max(0) as usize,
        row_stride.max(0) as usize,
        &rois,
    )
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeAddCalibrationSampleArgb<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    argb_array: JIntArray<'local>,
    width: jint,
    height: jint,
    roi_flat: JFloatArray<'local>,
) -> jfloat {
    if handle == 0 {
        return 0.0;
    }
    let engine = &mut *(handle as *mut MotionRoiEngine);
    let px_len = env.get_array_length(&argb_array).unwrap_or(0) as usize;
    let mut argb_vec = vec![0i32; px_len];
    if px_len > 0 {
        let _ = env.get_int_array_region(&argb_array, 0, &mut argb_vec);
    }
    let y_bytes = argb_to_luma(&argb_vec);
    let len = env.get_array_length(&roi_flat).unwrap_or(0) as usize;
    let mut roi_vec = vec![0.0f32; len];
    if len > 0 {
        let _ = env.get_float_array_region(&roi_flat, 0, &mut roi_vec);
    }
    let rois = MotionRoiEngine::parse_rois(&roi_vec);
    let w = width.max(0) as usize;
    let h = height.max(0) as usize;
    engine.add_calibration_sample_luma(&y_bytes, w, h, w, &rois)
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeComputeAutoCalibration<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
) -> JFloatArray<'local> {
    let out = env.new_float_array(4).expect("alloc calibration array");
    if handle == 0 {
        return out;
    }
    let engine = &*(handle as *mut MotionRoiEngine);
    let res = engine.compute_auto_calibration();
    let arr = [
        res.recommended_sensitivity as f32,
        res.recommended_min_area_pct,
        res.ambient_noise_rms,
        res.peak_noise_delta,
    ];
    let _ = env.set_float_array_region(&out, 0, &arr);
    out
}

#[no_mangle]
pub extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeGetAbiInfo<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> JString<'local> {
    let arch = std::env::consts::ARCH;
    let info = format!("xnappi_core rust-{}", arch);
    env.new_string(info).expect("create abi string")
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn roi_gate_ignores_motion_outside_roi_and_triggers_inside_50m_target() {
        let mut engine = MotionRoiEngine::new();
        let w = 320usize;
        let h = 240usize;
        let bg = vec![60u8; w * h];
        let rois = vec![RoiRect {
            id: 7,
            x0: 0.60,
            y0: 0.25,
            x1: 0.90,
            y1: 0.65,
            enabled: true,
        }];

        // Prime background
        let init = engine.analyze_luma_grid(&bg, w, h, w, &rois, 80, 0.25, 2);
        assert!(!init.triggered);

        // Motion OUTSIDE the ROI (top-left)
        let mut outside = bg.clone();
        for y in 10..50 {
            for x in 10..50 {
                outside[y * w + x] = 220;
            }
        }
        let res_out = engine.analyze_luma_grid(&outside, w, h, w, &rois, 80, 0.25, 2);
        assert!(!res_out.triggered, "Motion outside ROI must not trigger inference");

        // Distant 50m small target INSIDE ROI (small 10x18 patch)
        let mut inside = bg.clone();
        for y in 90..108 {
            for x in 230..240 {
                inside[y * w + x] = 210;
            }
        }
        let res_in = engine.analyze_luma_grid(&inside, w, h, w, &rois, 82, 0.25, 2);
        assert!(res_in.triggered, "Distant small target inside ROI must trigger");
        assert_eq!(res_in.triggered_roi_id, 7);
        // Zoomed crop should stay localized around right-hand ROI rather than full frame
        assert!(res_in.crop_x1 - res_in.crop_x0 < 0.75);
        assert!(res_in.crop_x0 > 0.35);
    }

    #[test]
    fn auto_calibration_adapts_sensitivity_to_ambient_noise() {
        let w = 160usize;
        let h = 120usize;
        let rois = vec![RoiRect { id: 1, x0: 0.0, y0: 0.0, x1: 1.0, y1: 1.0, enabled: true }];

        // Calm scene
        let mut calm_engine = MotionRoiEngine::new();
        let f1 = vec![100u8; w * h];
        let mut f2 = vec![101u8; w * h];
        f2[10] = 103;
        calm_engine.add_calibration_sample_luma(&f1, w, h, w, &rois);
        calm_engine.add_calibration_sample_luma(&f2, w, h, w, &rois);
        calm_engine.add_calibration_sample_luma(&f1, w, h, w, &rois);
        let calm_res = calm_engine.compute_auto_calibration();

        // Windy/noisy scene
        let mut noisy_engine = MotionRoiEngine::new();
        let mut n2 = vec![100u8; w * h];
        for (i, px) in n2.iter_mut().enumerate() {
            *px = if i % 2 == 0 { 132 } else { 72 };
        }
        noisy_engine.add_calibration_sample_luma(&f1, w, h, w, &rois);
        noisy_engine.add_calibration_sample_luma(&n2, w, h, w, &rois);
        noisy_engine.add_calibration_sample_luma(&f1, w, h, w, &rois);
        let noisy_res = noisy_engine.compute_auto_calibration();

        assert!(
            calm_res.recommended_sensitivity > noisy_res.recommended_sensitivity,
            "Calm scene sensitivity ({}) should exceed noisy scene sensitivity ({})",
            calm_res.recommended_sensitivity,
            noisy_res.recommended_sensitivity
        );
    }

    #[test]
    fn yuv_crop_to_rgb_produces_expected_output_size() {
        let w = 64usize;
        let h = 64usize;
        let y = vec![200u8; w * h];
        let u = vec![128u8; (w / 2) * (h / 2)];
        let v = vec![128u8; (w / 2) * (h / 2)];
        let mut out = vec![0u8; 32 * 32 * 3];
        extract_yuv420_crop_to_rgb(&y, &u, &v, w, h, w, w / 2, 1, 0.25, 0.25, 0.75, 0.75, &mut out, 32);
        assert!(out.iter().all(|&c| (198..=202).contains(&c)));
    }
}
