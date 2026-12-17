use jni::objects::{JByteBuffer, JClass, JFloatArray, JIntArray, JString};
use jni::sys::{jfloat, jint, jlong};
use jni::JNIEnv;
use std::slice;
use std::sync::Mutex;
use std::time::Instant;

pub const HEATMAP_W: usize = 48;
pub const HEATMAP_H: usize = 32;
pub const ROI_FLOAT_STRIDE: usize = 10;

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct RoiRect {
    pub id: i32,
    pub x0: f32,
    pub y0: f32,
    pub x1: f32,
    pub y1: f32,
    pub enabled: bool,
    pub is_mask: bool,
    pub sensitivity: i32,
    pub min_area_pct: f32,
    pub scan_active: bool,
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
    pub avg_luma: f32,
    pub stage1_ms: f32,
    pub per_roi_energy: Vec<f32>,
}

#[derive(Clone, Copy, Debug)]
pub struct AutoCalibrationResult {
    pub recommended_sensitivity: i32,
    pub recommended_min_area_pct: f32,
    pub ambient_noise_rms: f32,
    pub peak_noise_delta: f32,
}

#[inline]
pub fn display_to_source_norm(dx: f32, dy: f32, rotation_deg: i32) -> (f32, f32) {
    match ((rotation_deg % 360) + 360) % 360 {
        90 => (dy, 1.0 - dx),
        180 => (1.0 - dx, 1.0 - dy),
        270 => (1.0 - dy, dx),
        _ => (dx, dy),
    }
}

pub struct MotionRoiEngine {
    bg_luma: Vec<f32>,
    heatmap: Vec<f32>,
    prev_calib_luma: Vec<u8>,
    calib_noise_samples: Vec<f32>,
    calib_peak_samples: Vec<f32>,
    frame_counter: u64,
}

impl MotionRoiEngine {
    pub fn new() -> Self {
        Self {
            bg_luma: Vec::new(),
            heatmap: vec![0.0; HEATMAP_W * HEATMAP_H],
            prev_calib_luma: Vec::new(),
            calib_noise_samples: Vec::new(),
            calib_peak_samples: Vec::new(),
            frame_counter: 0,
        }
    }

    pub fn reset_background(&mut self) {
        self.bg_luma.clear();
        self.heatmap.fill(0.0);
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
        54.0 - (s / 100.0) * 48.0
    }

    pub fn parse_rois(flat: &[f32]) -> Vec<RoiRect> {
        let mut out = Vec::new();
        for chunk in flat.chunks_exact(ROI_FLOAT_STRIDE) {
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
                    is_mask: chunk[6] > 0.5,
                    sensitivity: (chunk[7].round() as i32).clamp(1, 100),
                    min_area_pct: chunk[8].clamp(0.05, 5.0),
                    scan_active: chunk[9] > 0.5,
                });
            }
        }
        out
    }

    /// Operates in upright display space by sampling raw Y-plane through `display_to_source_norm`.
    /// Evaluates each ROI with its OWN individual `sensitivity`, `min_area_pct`, and `scan_active` pace!
    pub fn analyze_y_plane_display_aligned(
        &mut self,
        y_bytes: &[u8],
        src_w: usize,
        src_h: usize,
        row_stride: usize,
        rotation_deg: i32,
        rois: &[RoiRect],
        global_sensitivity: i32,
        global_min_area_pct: f32,
        stride_step: usize,
    ) -> MotionAnalysisResult {
        let t0 = Instant::now();
        if src_w < 16
            || src_h < 16
            || row_stride < src_w
            || y_bytes.len() < (src_h - 1) * row_stride + src_w
        {
            return MotionAnalysisResult {
                triggered: false,
                max_motion_score: 0.0,
                triggered_roi_id: -1,
                crop_x0: 0.0,
                crop_y0: 0.0,
                crop_x1: 1.0,
                crop_y1: 1.0,
                active_pixel_ratio: 0.0,
                avg_luma: 128.0,
                stage1_ms: t0.elapsed().as_secs_f32() * 1000.0,
                per_roi_energy: vec![0.0; rois.len()],
            };
        }

        let mult = match stride_step.clamp(1, 5) {
            1 => 3,
            2 | 3 => 2,
            _ => 1,
        };
        let gw = HEATMAP_W * mult;
        let gh = HEATMAP_H * mult;

        if self.bg_luma.len() != gw * gh {
            self.bg_luma = vec![0.0; gw * gh];
            for gy in 0..gh {
                let dy = (gy as f32 + 0.5) / gh as f32;
                for gx in 0..gw {
                    let dx = (gx as f32 + 0.5) / gw as f32;
                    let (sxn, syn) = display_to_source_norm(dx, dy, rotation_deg);
                    let sx = ((sxn * src_w as f32) as usize).min(src_w - 1);
                    let sy = ((syn * src_h as f32) as usize).min(src_h - 1);
                    self.bg_luma[gy * gw + gx] = y_bytes[sy * row_stride + sx] as f32;
                }
            }
            self.heatmap.fill(0.0);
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
                avg_luma: 128.0,
                stage1_ms: t0.elapsed().as_secs_f32() * 1000.0,
                per_roi_energy: vec![0.0; rois.len()],
            };
        }

        let masks: Vec<RoiRect> = rois.iter().copied().filter(|r| r.enabled && r.is_mask).collect();
        let watch_rois: Vec<(usize, RoiRect)> = {
            let explicit: Vec<(usize, RoiRect)> = rois
                .iter()
                .enumerate()
                .filter(|(_, r)| r.enabled && !r.is_mask)
                .map(|(i, r)| (i, *r))
                .collect();
            if explicit.is_empty() && rois.iter().all(|r| !r.enabled || r.is_mask) {
                vec![(
                    0,
                    RoiRect {
                        id: 0,
                        x0: 0.0,
                        y0: 0.0,
                        x1: 1.0,
                        y1: 1.0,
                        enabled: true,
                        is_mask: false,
                        sensitivity: global_sensitivity.clamp(1, 100),
                        min_area_pct: global_min_area_pct.clamp(0.05, 5.0),
                        scan_active: true,
                    },
                )]
            } else {
                explicit
            }
        };

        // Use most sensitive enabled watch ROI threshold to preserve foreground pixels in bg model + heatmap
        let base_sens = watch_rois
            .iter()
            .map(|(_, r)| r.sensitivity)
            .max()
            .unwrap_or(global_sensitivity)
            .max(global_sensitivity);
        let heat_thresh = Self::sensitivity_to_luma_threshold(base_sens);
        let alpha = if self.frame_counter < 10 { 0.25 } else { 0.07 };
        self.frame_counter += 1;

        for cell in self.heatmap.iter_mut() {
            *cell *= 0.84;
        }

        let total_cells = gw * gh;
        let mut cur_grid = vec![0.0f32; total_cells];
        let mut signed_diff_grid = vec![0.0f32; total_cells];
        let mut mask_grid = vec![0u8; total_cells];
        let mut luma_sum = 0.0f32;
        let mut signed_sum = 0.0f32;
        let mut pos_count = 0usize;
        let mut neg_count = 0usize;

        for gy in 0..gh {
            let dy = (gy as f32 + 0.5) / gh as f32;
            for gx in 0..gw {
                let dx = (gx as f32 + 0.5) / gw as f32;
                let (sxn, syn) = display_to_source_norm(dx, dy, rotation_deg);
                let sx = ((sxn * src_w as f32) as usize).min(src_w - 1);
                let sy = ((syn * src_h as f32) as usize).min(src_h - 1);

                let cur = y_bytes[sy * row_stride + sx] as f32;
                luma_sum += cur;
                let idx = gy * gw + gx;
                cur_grid[idx] = cur;
                let sdiff = cur - self.bg_luma[idx];
                signed_diff_grid[idx] = sdiff;
                signed_sum += sdiff;
                if sdiff > 2.5 {
                    pos_count += 1;
                } else if sdiff < -2.5 {
                    neg_count += 1;
                }
                if masks.iter().any(|m| dx >= m.x0 && dx <= m.x1 && dy >= m.y0 && dy <= m.y1) {
                    mask_grid[idx] = 1;
                }
            }
        }

        // Suppress global auto-exposure / illumination flicker across empty scenes
        let mean_delta = signed_sum / total_cells as f32;
        let dominant_frac = (pos_count.max(neg_count) as f32) / total_cells as f32;
        let is_global_ae_shift = dominant_frac >= 0.62 && mean_delta.abs() > 2.5;
        let global_offset = if is_global_ae_shift { mean_delta } else { 0.0 };

        let mut raw_diff_grid = vec![0.0f32; total_cells];
        for gy in 0..gh {
            let hy = (gy / mult).min(HEATMAP_H - 1);
            for gx in 0..gw {
                let idx = gy * gw + gx;
                let cur = cur_grid[idx];
                let bg = self.bg_luma[idx];
                let diff = (signed_diff_grid[idx] - global_offset).abs();
                raw_diff_grid[idx] = diff;

                if mask_grid[idx] == 1 {
                    self.bg_luma[idx] = bg + (cur - bg) * alpha;
                } else if is_global_ae_shift && diff <= heat_thresh {
                    self.bg_luma[idx] = bg + (cur - bg) * 0.55;
                } else if diff > heat_thresh {
                    let inst_heat = ((diff - heat_thresh * 0.45) / 68.0).clamp(0.0, 1.0);
                    let hx = (gx / mult).min(HEATMAP_W - 1);
                    let h_idx = hy * HEATMAP_W + hx;
                    if inst_heat > self.heatmap[h_idx] {
                        self.heatmap[h_idx] = inst_heat;
                    }
                    self.bg_luma[idx] = bg + (cur - bg) * (alpha * 0.25);
                } else {
                    self.bg_luma[idx] = bg + (cur - bg) * alpha;
                }
            }
        }

        let avg_luma = luma_sum / total_cells as f32;

        let mut per_roi_energy = vec![0.0f32; rois.len()];
        let mut best_roi_id = -1;
        let mut best_score = 0.0f32;
        let mut best_ratio = 0.0f32;
        let mut best_bbox = (0.0f32, 0.0f32, 1.0f32, 1.0f32);
        let mut any_triggered = false;

        let disp_aspect = if ((rotation_deg % 180) + 180) % 180 == 90 {
            src_h as f32 / src_w as f32
        } else {
            src_w as f32 / src_h as f32
        };

        for (orig_idx, roi) in watch_rois {
            if !roi.scan_active {
                if orig_idx < per_roi_energy.len() {
                    // Sentinel -1.0 tells Kotlin this ROI skipped this frame due to its pace setting
                    per_roi_energy[orig_idx] = -1.0;
                }
                continue;
            }

            let base_roi_thresh = Self::sensitivity_to_luma_threshold(roi.sensitivity);
            let roi_thresh = if avg_luma < 68.0 {
                let night_scale = (0.56 + (avg_luma / 68.0) * 0.44).clamp(0.56, 1.0);
                (base_roi_thresh * night_scale).max(4.5)
            } else {
                base_roi_thresh
            };
            let roi_min_ratio = (roi.min_area_pct / 100.0).clamp(0.0005, 0.45);

            let gx0 = ((roi.x0 * gw as f32).floor() as usize).min(gw - 1);
            let gy0 = ((roi.y0 * gh as f32).floor() as usize).min(gh - 1);
            let gx1 = ((roi.x1 * gw as f32).ceil() as usize).clamp(gx0 + 1, gw);
            let gy1 = ((roi.y1 * gh as f32).ceil() as usize).clamp(gy0 + 1, gh);

            let mut total_samples = 0usize;
            let mut active_samples = 0usize;
            let mut sum_excess = 0.0f32;
            let mut min_gx = gx1;
            let mut min_gy = gy1;
            let mut max_gx = gx0;
            let mut max_gy = gy0;

            for gy in gy0..gy1 {
                let row_off = gy * gw;
                for gx in gx0..gx1 {
                    total_samples += 1;
                    let idx = row_off + gx;
                    if mask_grid[idx] == 0 {
                        let d = raw_diff_grid[idx];
                        if d > roi_thresh {
                            let neighbor_thresh = roi_thresh * 0.65;
                            let has_neighbor = (gx > 0 && raw_diff_grid[idx - 1] > neighbor_thresh)
                                || (gx + 1 < gw && raw_diff_grid[idx + 1] > neighbor_thresh)
                                || (gy > 0 && raw_diff_grid[idx - gw] > neighbor_thresh)
                                || (gy + 1 < gh && raw_diff_grid[idx + gw] > neighbor_thresh);
                            if has_neighbor {
                                active_samples += 1;
                                sum_excess += (d - roi_thresh) / 255.0;
                                if gx < min_gx { min_gx = gx; }
                                if gy < min_gy { min_gy = gy; }
                                if gx > max_gx { max_gx = gx; }
                                if gy > max_gy { max_gy = gy; }
                            }
                        }
                    }
                }
            }

            if total_samples == 0 {
                continue;
            }
            let ratio = active_samples as f32 / total_samples as f32;
            let energy = (ratio * 3.8 + (sum_excess / total_samples as f32) * 8.0).clamp(0.0, 1.0);
            if orig_idx < per_roi_energy.len() {
                per_roi_energy[orig_idx] = energy;
            }

            let roi_triggered = active_samples >= 2 && ratio >= roi_min_ratio;
            if roi_triggered && (!any_triggered || energy > best_score) {
                any_triggered = true;
                best_score = energy;
                best_ratio = ratio;
                best_roi_id = roi.id;
                best_bbox = Self::compute_50m_zoom_crop(
                    min_gx as f32 / gw as f32,
                    min_gy as f32 / gh as f32,
                    (max_gx + 1) as f32 / gw as f32,
                    (max_gy + 1) as f32 / gh as f32,
                    disp_aspect,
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
            avg_luma,
            stage1_ms: t0.elapsed().as_secs_f32() * 1000.0,
            per_roi_energy,
        }
    }

    fn compute_50m_zoom_crop(
        bx0: f32,
        by0: f32,
        bx1: f32,
        by1: f32,
        disp_aspect: f32,
    ) -> (f32, f32, f32, f32) {
        let cx = (bx0 + bx1) * 0.5;
        let cy = (by0 + by1) * 0.5;
        let bw = (bx1 - bx0).max(0.05);
        let bh = (by1 - by0).max(0.05);
        let aspect = disp_aspect.clamp(0.4, 2.5);

        let min_half_w = (bw * 0.78).max((bh * 0.78) / aspect).max(0.15);
        let half_w = min_half_w.min(0.5);
        let half_h = (half_w * aspect).max(bh * 0.72).clamp(0.17, 0.5);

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
            x0.clamp(0.0, 0.96),
            y0.clamp(0.0, 0.96),
            x1.clamp(0.04, 1.0),
            y1.clamp(0.04, 1.0),
        )
    }

    pub fn compute_box_motion_energy(&self, x0: f32, y0: f32, x1: f32, y1: f32) -> f32 {
        let bx0 = x0.clamp(0.0, 0.99);
        let by0 = y0.clamp(0.0, 0.99);
        let bx1 = x1.clamp(bx0 + 0.01, 1.0);
        let by1 = y1.clamp(by0 + 0.01, 1.0);
        let hx0 = ((bx0 * HEATMAP_W as f32).floor() as usize).min(HEATMAP_W - 1);
        let hy0 = ((by0 * HEATMAP_H as f32).floor() as usize).min(HEATMAP_H - 1);
        let hx1 = ((bx1 * HEATMAP_W as f32).ceil() as usize).clamp(hx0 + 1, HEATMAP_W);
        let hy1 = ((by1 * HEATMAP_H as f32).ceil() as usize).clamp(hy0 + 1, HEATMAP_H);
        // Inset by 1 heatmap cell on large boxes (>= 3 cells) so adjacent shadows or passersby
        // grazing the outer bumper margin do not trigger a stationary parked car.
        let cx0 = if hx1 - hx0 >= 4 { hx0 + 1 } else { hx0 };
        let cx1 = if hx1 - hx0 >= 4 { hx1 - 1 } else { hx1 };
        let cy0 = if hy1 - hy0 >= 4 { hy0 + 1 } else { hy0 };
        let cy1 = if hy1 - hy0 >= 4 { hy1 - 1 } else { hy1 };
        let mut peak = 0.0f32;
        let mut sum = 0.0f32;
        let mut active_cells = 0usize;
        let mut count = 0usize;
        for hy in cy0..cy1 {
            for hx in cx0..cx1 {
                let v = self.heatmap[hy * HEATMAP_W + hx];
                if v > peak { peak = v; }
                if v >= 0.12 { active_cells += 1; }
                sum += v;
                count += 1;
            }
        }
        if count == 0 {
            return 0.0;
        }
        let mean = sum / count as f32;
        let active_frac = active_cells as f32 / count as f32;
        if count < 6 {
            (mean * 0.45 + active_frac * 0.30 + peak * 0.25).clamp(0.0, 1.0)
        } else {
            let base = (mean * 0.50 + active_frac * 0.35 + peak * 0.15).clamp(0.0, 1.0);
            if active_frac < 0.16 {
                let scale = (active_frac / 0.16).clamp(0.0, 1.0);
                (base * scale * scale).clamp(0.0, 1.0)
            } else {
                base
            }
        }
    }

    pub fn write_heatmap_argb(&self, palette: i32, out_argb: &mut [i32]) {
        let len = out_argb.len().min(self.heatmap.len());
        for i in 0..len {
            let v = self.heatmap[i].clamp(0.0, 1.0);
            if v < 0.04 {
                out_argb[i] = 0;
                continue;
            }
            let alpha = ((v * 210.0).round() as i32).clamp(0, 220);
            let (r, g, b) = match palette {
                1 => {
                    let r = (v * 90.0) as i32;
                    let g = (140.0 + v * 115.0) as i32;
                    let b = 255;
                    (r, g, b)
                }
                2 => {
                    let r = 255;
                    let g = ((1.0 - v) * 90.0) as i32;
                    let b = 36;
                    (r, g, b)
                }
                _ => {
                    if v < 0.45 {
                        let t = v / 0.45;
                        ((t * 235.0) as i32, (t * 80.0) as i32, ((1.0 - t) * 210.0 + 40.0) as i32)
                    } else {
                        let t = (v - 0.45) / 0.55;
                        (255, (80.0 + t * 165.0) as i32, (t * 65.0) as i32)
                    }
                }
            };
            out_argb[i] = (alpha << 24) | ((r & 0xFF) << 16) | ((g & 0xFF) << 8) | (b & 0xFF);
        }
    }

    pub fn add_calibration_sample_luma(
        &mut self,
        y_bytes: &[u8],
        src_w: usize,
        src_h: usize,
        row_stride: usize,
        rotation_deg: i32,
        rois: &[RoiRect],
    ) -> f32 {
        if src_w < 16 || src_h < 16 || row_stride < src_w || y_bytes.len() < (src_h - 1) * row_stride + src_w {
            return 0.0;
        }
        let gw = HEATMAP_W;
        let gh = HEATMAP_H;
        let mut current = Vec::with_capacity(gw * gh);
        for gy in 0..gh {
            let dy = (gy as f32 + 0.5) / gh as f32;
            for gx in 0..gw {
                let dx = (gx as f32 + 0.5) / gw as f32;
                let (sxn, syn) = display_to_source_norm(dx, dy, rotation_deg);
                let sx = ((sxn * src_w as f32) as usize).min(src_w - 1);
                let sy = ((syn * src_h as f32) as usize).min(src_h - 1);
                current.push(y_bytes[sy * row_stride + sx]);
            }
        }

        if self.prev_calib_luma.len() != current.len() {
            self.prev_calib_luma = current;
            return 0.0;
        }

        let active_rois: Vec<RoiRect> = rois.iter().copied().filter(|r| r.enabled && !r.is_mask).collect();
        let eval_rois = if active_rois.is_empty() {
            vec![RoiRect {
                id: 0,
                x0: 0.0,
                y0: 0.0,
                x1: 1.0,
                y1: 1.0,
                enabled: true,
                is_mask: false,
                sensitivity: 76,
                min_area_pct: 0.22,
                scan_active: true,
            }]
        } else {
            active_rois
        };

        let mut sum_sq = 0.0f32;
        let mut count = 0usize;
        let mut peak = 0.0f32;

        for roi in eval_rois {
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
                recommended_sensitivity: 74,
                recommended_min_area_pct: 0.30,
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

        let target_delta = (mean_rms * 2.7 + sigma * 2.4 + p85_peak * 0.36).clamp(7.0, 48.0);
        let rec_sens = (((54.0 - target_delta) / 48.0) * 100.0).round().clamp(18.0, 95.0) as i32;
        let rec_min_area = (0.16 + (mean_rms / 25.0) * 0.85).clamp(0.14, 1.8);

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
        y.push(((77 * r + 150 * g + 29 * b) >> 8).min(255) as u8);
    }
    y
}

const NIGHT_TILE_X: usize = 6;
const NIGHT_TILE_Y: usize = 4;

struct NightTileGrid {
    lows: [[f32; NIGHT_TILE_X]; NIGHT_TILE_Y],
    inv_spans_255: [[f32; NIGHT_TILE_X]; NIGHT_TILE_Y],
    gamma_lut: [f32; 256],
    shadow_lut: [f32; 256],
}

impl NightTileGrid {
    fn from_samples(tile_bins: &[[[u8; 25]; NIGHT_TILE_X]; NIGHT_TILE_Y], gain: f32) -> Self {
        let mut all_vals = [0u8; NIGHT_TILE_X * NIGHT_TILE_Y * 25];
        let mut idx = 0usize;
        for row in tile_bins.iter() {
            for cell in row.iter() {
                all_vals[idx..idx + 25].copy_from_slice(cell);
                idx += 25;
            }
        }
        all_vals.sort_unstable();
        let global_p4 = all_vals[(all_vals.len() / 25).min(all_vals.len() - 1)] as f32;
        let min_span = (62.0 / gain.clamp(1.0, 2.8)).clamp(22.0, 48.0);
        let gamma = (1.0 / (1.0 + (gain - 1.0) * 1.15)).clamp(0.42, 0.90);

        let mut lows = [[0.0f32; NIGHT_TILE_X]; NIGHT_TILE_Y];
        let mut inv_spans_255 = [[255.0 / min_span; NIGHT_TILE_X]; NIGHT_TILE_Y];

        for ty in 0..NIGHT_TILE_Y {
            for tx in 0..NIGHT_TILE_X {
                let mut sorted = tile_bins[ty][tx];
                sorted.sort_unstable();
                let local_p5 = sorted[1] as f32;
                let local_p92 = sorted[23] as f32;
                let eff_low = local_p5 * 0.35 + global_p4 * 0.65;
                let eff_high = local_p92.max(eff_low + min_span);
                lows[ty][tx] = eff_low;
                inv_spans_255[ty][tx] = 255.0 / (eff_high - eff_low).max(16.0);
            }
        }

        let mut gamma_lut = [0.0f32; 256];
        let mut shadow_lut = [0.0f32; 256];
        for i in 0..256 {
            let n = i as f32 / 255.0;
            gamma_lut[i] = n.powf(gamma) * 255.0 * 0.74;
            shadow_lut[i] = ((i as f32 * gain) / 255.0).clamp(0.0, 1.0).powf(0.68) * 255.0 * 0.26;
        }

        Self {
            lows,
            inv_spans_255,
            gamma_lut,
            shadow_lut,
        }
    }

    #[inline(always)]
    fn map_luma(&self, y_clean: f32, ux: f32, uy: f32) -> f32 {
        let fx = (ux.clamp(0.0, 1.0) * NIGHT_TILE_X as f32 - 0.5).clamp(0.0, (NIGHT_TILE_X - 1) as f32);
        let fy = (uy.clamp(0.0, 1.0) * NIGHT_TILE_Y as f32 - 0.5).clamp(0.0, (NIGHT_TILE_Y - 1) as f32);
        let x0 = fx as usize;
        let y0 = fy as usize;
        let x1 = (x0 + 1).min(NIGHT_TILE_X - 1);
        let y1 = (y0 + 1).min(NIGHT_TILE_Y - 1);
        let wx = fx - x0 as f32;
        let wy = fy - y0 as f32;
        let iwx = 1.0 - wx;
        let iwy = 1.0 - wy;

        let l0 = self.lows[y0][x0] * iwx + self.lows[y0][x1] * wx;
        let l1 = self.lows[y1][x0] * iwx + self.lows[y1][x1] * wx;
        let eff_low = l0 * iwy + l1 * wy;

        let s0 = self.inv_spans_255[y0][x0] * iwx + self.inv_spans_255[y0][x1] * wx;
        let s1 = self.inv_spans_255[y1][x0] * iwx + self.inv_spans_255[y1][x1] * wx;
        let inv_span = s0 * iwy + s1 * wy;

        let lut_idx = (((y_clean - eff_low) * inv_span) as i32).clamp(0, 255) as usize;
        let y_idx = (y_clean as i32).clamp(0, 255) as usize;
        (self.gamma_lut[lut_idx] + self.shadow_lut[y_idx]).clamp(0.0, 255.0)
    }
}

pub fn extract_yuv420_crop_to_rgb_rotated(
    y_buf: &[u8],
    u_buf: &[u8],
    v_buf: &[u8],
    src_w: usize,
    src_h: usize,
    y_stride: usize,
    uv_stride: usize,
    uv_pixel_stride: usize,
    rotation_deg: i32,
    crop_x0: f32,
    crop_y0: f32,
    crop_x1: f32,
    crop_y1: f32,
    night_gain: f32,
    out_rgb: &mut [u8],
    target_size: usize,
) {
    if src_w == 0 || src_h == 0 || target_size == 0 || out_rgb.len() < target_size * target_size * 3 {
        return;
    }
    let cx0 = crop_x0.clamp(0.0, 0.98);
    let cy0 = crop_y0.clamp(0.0, 0.98);
    let cw = (crop_x1.clamp(cx0 + 0.02, 1.0) - cx0).max(0.02);
    let ch = (crop_y1.clamp(cy0 + 0.02, 1.0) - cy0).max(0.02);
    let gain = night_gain.clamp(1.0, 2.8);
    let apply_gain = gain > 1.05;

    let tile_grid: Option<NightTileGrid> = if apply_gain {
        let mut tile_bins = [[[0u8; 25]; NIGHT_TILE_X]; NIGHT_TILE_Y];
        for t_y in 0..NIGHT_TILE_Y {
            for t_x in 0..NIGHT_TILE_X {
                let mut k = 0usize;
                for sy_i in 0..5 {
                    let uy = (t_y as f32 + (sy_i as f32 + 0.5) / 5.0) / NIGHT_TILE_Y as f32;
                    let dy = cy0 + uy * ch;
                    for sx_i in 0..5 {
                        let ux = (t_x as f32 + (sx_i as f32 + 0.5) / 5.0) / NIGHT_TILE_X as f32;
                        let dx = cx0 + ux * cw;
                        let (sxn, syn) = display_to_source_norm(dx, dy, rotation_deg);
                        let sx = ((sxn * src_w as f32) as usize).min(src_w - 1);
                        let sy = ((syn * src_h as f32) as usize).min(src_h - 1);
                        tile_bins[t_y][t_x][k] = *y_buf.get(sy * y_stride + sx).unwrap_or(&0);
                        k += 1;
                    }
                }
            }
        }
        Some(NightTileGrid::from_samples(&tile_bins, gain))
    } else {
        None
    };
    let denoise_y = apply_gain && gain >= 1.25 && src_w >= 4 && src_h >= 4;
    let uv_scale = if apply_gain {
        (1.0 / (1.0 + (gain - 1.0) * 0.45)).clamp(0.45, 1.0)
    } else {
        1.0
    };

    for ty in 0..target_size {
        let uy = (ty as f32 + 0.5) / target_size as f32;
        let dy = cy0 + uy * ch;
        for tx in 0..target_size {
            let ux = (tx as f32 + 0.5) / target_size as f32;
            let dx = cx0 + ux * cw;
            let (sxn, syn) = display_to_source_norm(dx, dy, rotation_deg);
            let sx = ((sxn * src_w as f32) as usize).min(src_w - 1);
            let sy = ((syn * src_h as f32) as usize).min(src_h - 1);
            let y_idx = sy * y_stride + sx;
            let uv_idx = (sy >> 1) * uv_stride + (sx >> 1) * uv_pixel_stride;
            let y_raw = *y_buf.get(y_idx).unwrap_or(&0) as usize;
            let y_clean = if denoise_y {
                let y_r = *y_buf.get(sy * y_stride + (sx + 1).min(src_w - 1)).unwrap_or(&(y_raw as u8)) as usize;
                let y_d = *y_buf.get((sy + 1).min(src_h - 1) * y_stride + sx).unwrap_or(&(y_raw as u8)) as usize;
                ((y_raw * 2 + y_r + y_d) >> 2).min(255)
            } else {
                y_raw
            };
            let y_val = if let Some(ref grid) = tile_grid {
                grid.map_luma(y_clean as f32, ux, uy) as i32
            } else {
                y_clean as i32
            };
            let u_raw = *u_buf.get(uv_idx).unwrap_or(&128) as i32 - 128;
            let v_raw = *v_buf.get(uv_idx).unwrap_or(&128) as i32 - 128;
            let u_val = if apply_gain { ((u_raw as f32) * uv_scale) as i32 } else { u_raw };
            let v_val = if apply_gain { ((v_raw as f32) * uv_scale) as i32 } else { v_raw };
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

pub fn yuv420_to_argb_rotated(
    y_buf: &[u8],
    u_buf: &[u8],
    v_buf: &[u8],
    src_w: usize,
    src_h: usize,
    y_stride: usize,
    uv_stride: usize,
    uv_pixel_stride: usize,
    rotation_deg: i32,
    out_w: usize,
    out_h: usize,
    out_argb: &mut [i32],
) {
    if src_w == 0 || src_h == 0 || out_w == 0 || out_h == 0 || out_argb.len() < out_w * out_h {
        return;
    }
    for oy in 0..out_h {
        let dy = (oy as f32 + 0.5) / out_h as f32;
        let row_off = oy * out_w;
        for ox in 0..out_w {
            let dx = (ox as f32 + 0.5) / out_w as f32;
            let (sxn, syn) = display_to_source_norm(dx, dy, rotation_deg);
            let sx = ((sxn * src_w as f32) as usize).min(src_w - 1);
            let sy = ((syn * src_h as f32) as usize).min(src_h - 1);
            let y_val = *y_buf.get(sy * y_stride + sx).unwrap_or(&0) as i32;
            let uv_idx = (sy >> 1) * uv_stride + (sx >> 1) * uv_pixel_stride;
            let u_val = *u_buf.get(uv_idx).unwrap_or(&128) as i32 - 128;
            let v_val = *v_buf.get(uv_idx).unwrap_or(&128) as i32 - 128;
            let r = (y_val + ((359 * v_val) >> 8)).clamp(0, 255);
            let g = (y_val - ((88 * u_val + 183 * v_val) >> 8)).clamp(0, 255);
            let b = (y_val + ((454 * u_val) >> 8)).clamp(0, 255);
            out_argb[row_off + ox] = (0xFF << 24) | (r << 16) | (g << 8) | b;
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
    night_gain: f32,
    out_rgb: &mut [u8],
    target_size: usize,
) {
    if width == 0 || height == 0 || argb.len() < width * height || out_rgb.len() < target_size * target_size * 3 {
        return;
    }
    let sx0 = (crop_x0.clamp(0.0, 0.98) * width as f32) as usize;
    let sy0 = (crop_y0.clamp(0.0, 0.98) * height as f32) as usize;
    let sx1 = ((crop_x1.clamp(0.02, 1.0) * width as f32) as usize).clamp(sx0 + 1, width);
    let sy1 = ((crop_y1.clamp(0.02, 1.0) * height as f32) as usize).clamp(sy0 + 1, height);
    let cw = (sx1 - sx0) as f32;
    let ch = (sy1 - sy0) as f32;
    let gain = night_gain.clamp(1.0, 2.8);
    let apply_gain = gain > 1.05;

    let tile_grid: Option<NightTileGrid> = if apply_gain {
        let mut tile_bins = [[[0u8; 25]; NIGHT_TILE_X]; NIGHT_TILE_Y];
        for t_y in 0..NIGHT_TILE_Y {
            for t_x in 0..NIGHT_TILE_X {
                let mut k = 0usize;
                for sy_i in 0..5 {
                    let uy = (t_y as f32 + (sy_i as f32 + 0.5) / 5.0) / NIGHT_TILE_Y as f32;
                    let sy = (sy0 + (uy * ch) as usize).min(height - 1);
                    let row = sy * width;
                    for sx_i in 0..5 {
                        let ux = (t_x as f32 + (sx_i as f32 + 0.5) / 5.0) / NIGHT_TILE_X as f32;
                        let sx = (sx0 + (ux * cw) as usize).min(width - 1);
                        let px = argb[row + sx];
                        let r = ((px >> 16) & 0xFF) as u32;
                        let g = ((px >> 8) & 0xFF) as u32;
                        let b = (px & 0xFF) as u32;
                        tile_bins[t_y][t_x][k] = ((77 * r + 150 * g + 29 * b) >> 8).min(255) as u8;
                        k += 1;
                    }
                }
            }
        }
        Some(NightTileGrid::from_samples(&tile_bins, gain))
    } else {
        None
    };

    for ty in 0..target_size {
        let uy = (ty as f32 + 0.5) / target_size as f32;
        let sy = (sy0 + (uy * ch) as usize).min(height - 1);
        let row = sy * width;
        for tx in 0..target_size {
            let ux = (tx as f32 + 0.5) / target_size as f32;
            let sx = (sx0 + (ux * cw) as usize).min(width - 1);
            let px = argb[row + sx];
            let r_f = ((px >> 16) & 0xFF) as f32;
            let g_f = ((px >> 8) & 0xFF) as f32;
            let b_f = (px & 0xFF) as f32;
            let (r, g, b) = if let Some(ref grid) = tile_grid {
                let y_raw = (0.299 * r_f + 0.587 * g_f + 0.114 * b_f).clamp(0.0, 255.0);
                let y_out = grid.map_luma(y_raw, ux, uy);
                let scale = if y_raw > 2.0 { (y_out / y_raw).clamp(0.85, 6.5) } else { gain * 2.2 };
                (
                    (r_f * scale).clamp(0.0, 255.0) as u8,
                    (g_f * scale).clamp(0.0, 255.0) as u8,
                    (b_f * scale).clamp(0.0, 255.0) as u8,
                )
            } else {
                (r_f as u8, g_f as u8, b_f as u8)
            };
            let o = (ty * target_size + tx) * 3;
            out_rgb[o] = r;
            out_rgb[o + 1] = g;
            out_rgb[o + 2] = b;
        }
    }
}

fn pack_analysis_result<'local>(
    env: &mut JNIEnv<'local>,
    res: &MotionAnalysisResult,
) -> jni::errors::Result<JFloatArray<'local>> {
    let mut packed = Vec::with_capacity(10 + res.per_roi_energy.len());
    packed.push(if res.triggered { 1.0 } else { 0.0 });
    packed.push(res.max_motion_score);
    packed.push(res.triggered_roi_id as f32);
    packed.push(res.crop_x0);
    packed.push(res.crop_y0);
    packed.push(res.crop_x1);
    packed.push(res.crop_y1);
    packed.push(res.active_pixel_ratio);
    packed.push(res.avg_luma);
    packed.push(res.stage1_ms);
    packed.extend_from_slice(&res.per_roi_energy);

    let out = env.new_float_array(packed.len() as i32)?;
    env.set_float_array_region(&out, 0, &packed)?;
    Ok(out)
}

unsafe fn direct_buffer_slice_offset<'a>(
    env: &JNIEnv,
    buf: &'a JByteBuffer<'a>,
    offset: jint,
) -> Option<&'a [u8]> {
    let ptr = env.get_direct_buffer_address(buf).ok()?;
    let cap = env.get_direct_buffer_capacity(buf).ok()?;
    let off = (offset.max(0) as usize).min(cap);
    if ptr.is_null() || cap <= off {
        None
    } else {
        Some(slice::from_raw_parts(ptr.add(off), cap - off))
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
    Box::into_raw(Box::new(Mutex::new(MotionRoiEngine::new()))) as jlong
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeDestroyEngine(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        drop(Box::from_raw(handle as *mut Mutex<MotionRoiEngine>));
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeResetBackground(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
) {
    if handle != 0 {
        let lock = &*(handle as *const Mutex<MotionRoiEngine>);
        if let Ok(mut engine) = lock.lock() {
            engine.reset_background();
        }
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeAnalyzeYPlane<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    y_buffer: JByteBuffer<'local>,
    y_offset: jint,
    width: jint,
    height: jint,
    row_stride: jint,
    rotation_deg: jint,
    roi_flat: JFloatArray<'local>,
    sensitivity: jint,
    min_area_pct: jfloat,
    stride_step: jint,
) -> JFloatArray<'local> {
    if handle == 0 {
        return env.new_float_array(10).expect("alloc float array");
    }
    let len = env.get_array_length(&roi_flat).unwrap_or(0) as usize;
    let mut roi_vec = vec![0.0f32; len];
    if len > 0 {
        let _ = env.get_float_array_region(&roi_flat, 0, &mut roi_vec);
    }
    let rois = MotionRoiEngine::parse_rois(&roi_vec);

    let Some(y_slice) = direct_buffer_slice_offset(&env, &y_buffer, y_offset) else {
        return env.new_float_array(10).expect("alloc float array");
    };
    let lock = &*(handle as *const Mutex<MotionRoiEngine>);
    let Ok(mut engine) = lock.lock() else {
        return env.new_float_array(10).expect("alloc float array");
    };
    let res = engine.analyze_y_plane_display_aligned(
        y_slice,
        width.max(0) as usize,
        height.max(0) as usize,
        row_stride.max(0) as usize,
        rotation_deg,
        &rois,
        sensitivity,
        min_area_pct,
        stride_step.max(1) as usize,
    );
    match pack_analysis_result(&mut env, &res) {
        Ok(arr) => arr,
        Err(_) => env.new_float_array(10).expect("alloc float array"),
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
        return env.new_float_array(10).expect("alloc float array");
    }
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
    let lock = &*(handle as *const Mutex<MotionRoiEngine>);
    let Ok(mut engine) = lock.lock() else {
        return env.new_float_array(10).expect("alloc float array");
    };
    let res = engine.analyze_y_plane_display_aligned(
        &y_bytes,
        w,
        h,
        w,
        0,
        &rois,
        sensitivity,
        min_area_pct,
        stride_step.max(1) as usize,
    );
    match pack_analysis_result(&mut env, &res) {
        Ok(arr) => arr,
        Err(_) => env.new_float_array(10).expect("alloc float array"),
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeGetHeatmapArgb<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    palette: jint,
    out_argb: JIntArray<'local>,
) {
    if handle == 0 {
        return;
    }
    let len = env.get_array_length(&out_argb).unwrap_or(0) as usize;
    if len == 0 {
        return;
    }
    let mut buf = vec![0i32; len];
    let lock = &*(handle as *const Mutex<MotionRoiEngine>);
    if let Ok(engine) = lock.lock() {
        engine.write_heatmap_argb(palette, &mut buf);
    } else {
        return;
    }
    let _ = env.set_int_array_region(&out_argb, 0, &buf);
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeExtractYuvCropToRgb<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    y_buffer: JByteBuffer<'local>,
    y_offset: jint,
    u_buffer: JByteBuffer<'local>,
    u_offset: jint,
    v_buffer: JByteBuffer<'local>,
    v_offset: jint,
    width: jint,
    height: jint,
    y_stride: jint,
    uv_stride: jint,
    uv_pixel_stride: jint,
    rotation_deg: jint,
    crop_x0: jfloat,
    crop_y0: jfloat,
    crop_x1: jfloat,
    crop_y1: jfloat,
    night_gain: jfloat,
    out_rgb_buffer: JByteBuffer<'local>,
    target_size: jint,
) {
    let (Some(y_s), Some(u_s), Some(v_s), Some(out_s)) = (
        direct_buffer_slice_offset(&env, &y_buffer, y_offset),
        direct_buffer_slice_offset(&env, &u_buffer, u_offset),
        direct_buffer_slice_offset(&env, &v_buffer, v_offset),
        direct_buffer_slice_mut(&env, &out_rgb_buffer),
    ) else {
        return;
    };
    extract_yuv420_crop_to_rgb_rotated(
        y_s,
        u_s,
        v_s,
        width.max(0) as usize,
        height.max(0) as usize,
        y_stride.max(0) as usize,
        uv_stride.max(0) as usize,
        uv_pixel_stride.max(1) as usize,
        rotation_deg,
        crop_x0,
        crop_y0,
        crop_x1,
        crop_y1,
        night_gain,
        out_s,
        target_size.max(1) as usize,
    );
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeYuvToArgbRotated<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    y_buffer: JByteBuffer<'local>,
    y_offset: jint,
    u_buffer: JByteBuffer<'local>,
    u_offset: jint,
    v_buffer: JByteBuffer<'local>,
    v_offset: jint,
    width: jint,
    height: jint,
    y_stride: jint,
    uv_stride: jint,
    uv_pixel_stride: jint,
    rotation_deg: jint,
    out_w: jint,
    out_h: jint,
    out_argb: JIntArray<'local>,
) {
    let (Some(y_s), Some(u_s), Some(v_s)) = (
        direct_buffer_slice_offset(&env, &y_buffer, y_offset),
        direct_buffer_slice_offset(&env, &u_buffer, u_offset),
        direct_buffer_slice_offset(&env, &v_buffer, v_offset),
    ) else {
        return;
    };
    let ow = out_w.max(1) as usize;
    let oh = out_h.max(1) as usize;
    let mut argb = vec![0i32; ow * oh];
    yuv420_to_argb_rotated(
        y_s,
        u_s,
        v_s,
        width.max(0) as usize,
        height.max(0) as usize,
        y_stride.max(0) as usize,
        uv_stride.max(0) as usize,
        uv_pixel_stride.max(1) as usize,
        rotation_deg,
        ow,
        oh,
        &mut argb,
    );
    let _ = env.set_int_array_region(&out_argb, 0, &argb);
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
    night_gain: jfloat,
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
        night_gain,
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
        let lock = &*(handle as *const Mutex<MotionRoiEngine>);
        if let Ok(mut engine) = lock.lock() {
            engine.clear_calibration();
        }
    }
}

#[no_mangle]
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeAddCalibrationSampleY<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    y_buffer: JByteBuffer<'local>,
    y_offset: jint,
    width: jint,
    height: jint,
    row_stride: jint,
    rotation_deg: jint,
    roi_flat: JFloatArray<'local>,
) -> jfloat {
    if handle == 0 {
        return 0.0;
    }
    let len = env.get_array_length(&roi_flat).unwrap_or(0) as usize;
    let mut roi_vec = vec![0.0f32; len];
    if len > 0 {
        let _ = env.get_float_array_region(&roi_flat, 0, &mut roi_vec);
    }
    let rois = MotionRoiEngine::parse_rois(&roi_vec);
    let Some(y_slice) = direct_buffer_slice_offset(&env, &y_buffer, y_offset) else {
        return 0.0;
    };
    let lock = &*(handle as *const Mutex<MotionRoiEngine>);
    let Ok(mut engine) = lock.lock() else {
        return 0.0;
    };
    engine.add_calibration_sample_luma(
        y_slice,
        width.max(0) as usize,
        height.max(0) as usize,
        row_stride.max(0) as usize,
        rotation_deg,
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
    let lock = &*(handle as *const Mutex<MotionRoiEngine>);
    let Ok(mut engine) = lock.lock() else {
        return 0.0;
    };
    engine.add_calibration_sample_luma(&y_bytes, w, h, w, 0, &rois)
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
    let lock = &*(handle as *const Mutex<MotionRoiEngine>);
    let Ok(engine) = lock.lock() else {
        return out;
    };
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
pub unsafe extern "system" fn Java_com_xnappi_vision_nativecore_NativeCore_nativeGetBoxMotionEnergy(
    _env: JNIEnv,
    _class: JClass,
    handle: jlong,
    x0: jfloat,
    y0: jfloat,
    x1: jfloat,
    y1: jfloat,
) -> jfloat {
    if handle == 0 {
        return 0.0;
    }
    let lock = &*(handle as *const Mutex<MotionRoiEngine>);
    let Ok(engine) = lock.lock() else {
        return 0.0;
    };
    engine.compute_box_motion_energy(x0, y0, x1, y1)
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

    fn mk_roi(id: i32, x0: f32, y0: f32, x1: f32, y1: f32, is_mask: bool, sens: i32, scan_active: bool) -> RoiRect {
        RoiRect {
            id,
            x0,
            y0,
            x1,
            y1,
            enabled: true,
            is_mask,
            sensitivity: sens,
            min_area_pct: 0.22,
            scan_active,
        }
    }

    #[test]
    fn rotation_90_aligns_display_rois_and_heatmap_with_sensor_buffer() {
        let mut engine = MotionRoiEngine::new();
        let w = 160usize;
        let h = 120usize;
        let bg = vec![50u8; w * h];
        let rois = vec![mk_roi(3, 0.60, 0.05, 0.95, 0.35, false, 80, true)];
        let init = engine.analyze_y_plane_display_aligned(&bg, w, h, w, 90, &rois, 80, 0.25, 2);
        assert!(!init.triggered);

        let mut moved = bg.clone();
        for sy in 16..34 {
            for sx in 22..42 {
                moved[sy * w + sx] = 225;
            }
        }
        let res = engine.analyze_y_plane_display_aligned(&moved, w, h, w, 90, &rois, 80, 0.25, 2);
        assert!(res.triggered, "Portrait top-right ROI must trigger from sensor top-left when rotation=90");
        assert_eq!(res.triggered_roi_id, 3);

        let mut hmap = vec![0i32; HEATMAP_W * HEATMAP_H];
        engine.write_heatmap_argb(0, &mut hmap);
        let top_right_lit = (0..HEATMAP_H / 2)
            .flat_map(|y| (HEATMAP_W / 2..HEATMAP_W).map(move |x| y * HEATMAP_W + x))
            .any(|idx| hmap[idx] != 0);
        assert!(top_right_lit, "Heatmap must light up in display top-right");
    }

    #[test]
    fn mask_zone_ignores_swaying_tree_inside_watch_roi() {
        let mut engine = MotionRoiEngine::new();
        let w = 160usize;
        let h = 120usize;
        let bg = vec![60u8; w * h];
        let rois = vec![
            mk_roi(1, 0.1, 0.1, 0.9, 0.9, false, 80, true),
            mk_roi(2, 0.2, 0.2, 0.5, 0.5, true, 80, true),
        ];
        engine.analyze_y_plane_display_aligned(&bg, w, h, w, 0, &rois, 80, 0.25, 2);

        let mut masked_motion = bg.clone();
        for y in 30..50 {
            for x in 40..70 {
                masked_motion[y * w + x] = 230;
            }
        }
        let res = engine.analyze_y_plane_display_aligned(&masked_motion, w, h, w, 0, &rois, 80, 0.25, 2);
        assert!(!res.triggered, "Motion inside ignore mask must be suppressed");
    }

    #[test]
    fn per_roi_individual_sensitivity_and_pace_work_independently() {
        let mut engine = MotionRoiEngine::new();
        let w = 160usize;
        let h = 120usize;
        let bg = vec![80u8; w * h];
        // ROI 1 (left): low sensitivity (15 => threshold ~47), ROI 2 (right): high sensitivity (90 => threshold ~11)
        let rois = vec![
            mk_roi(1, 0.05, 0.2, 0.40, 0.8, false, 15, true),
            mk_roi(2, 0.55, 0.2, 0.95, 0.8, false, 90, true),
        ];
        engine.analyze_y_plane_display_aligned(&bg, w, h, w, 0, &rois, 50, 0.20, 2);

        // Apply subtle +22 luma shift inside BOTH ROIs -> only ROI 2 (high sens) should trigger!
        let mut subtle = bg.clone();
        for y in 40..75 {
            for x in 20..50 { subtle[y * w + x] = 102; }
            for x in 100..135 { subtle[y * w + x] = 102; }
        }
        let res = engine.analyze_y_plane_display_aligned(&subtle, w, h, w, 0, &rois, 50, 0.20, 2);
        assert!(res.triggered);
        assert_eq!(res.triggered_roi_id, 2);

        // Now mark ROI 2 scan_active = false (pace skipped this tick) -> should NOT trigger and report -1.0 energy!
        let rois_paused = vec![
            mk_roi(1, 0.05, 0.2, 0.40, 0.8, false, 15, true),
            mk_roi(2, 0.55, 0.2, 0.95, 0.8, false, 90, false),
        ];
        let res2 = engine.analyze_y_plane_display_aligned(&subtle, w, h, w, 0, &rois_paused, 50, 0.20, 2);
        assert!(!res2.triggered);
        assert!(res2.per_roi_energy[1] < 0.0, "Skipped pace ROI must report -1.0 sentinel");
    }

    #[test]
    fn global_exposure_shift_does_not_trigger_empty_room_motion() {
        let mut engine = MotionRoiEngine::new();
        let w = 160usize;
        let h = 120usize;
        let bg = vec![60u8; w * h];
        let rois = vec![mk_roi(1, 0.05, 0.05, 0.95, 0.95, false, 85, true)];
        engine.analyze_y_plane_display_aligned(&bg, w, h, w, 0, &rois, 85, 0.20, 2);

        // Uniform +25 brightness jump across 100% of frame (Camera2 auto-exposure step)
        let ae_shifted = vec![85u8; w * h];
        let res = engine.analyze_y_plane_display_aligned(&ae_shifted, w, h, w, 0, &rois, 85, 0.20, 2);
        assert!(!res.triggered, "Uniform global AE brightness shift must NOT trigger motion");
        assert!(engine.compute_box_motion_energy(0.2, 0.2, 0.5, 0.6) < 0.02);
    }

    #[test]
    fn box_motion_energy_distinguishes_moving_object_from_empty_corner() {
        let mut engine = MotionRoiEngine::new();
        let w = 160usize;
        let h = 120usize;
        let bg = vec![50u8; w * h];
        let rois = vec![mk_roi(1, 0.05, 0.05, 0.95, 0.95, false, 75, true)];
        engine.analyze_y_plane_display_aligned(&bg, w, h, w, 0, &rois, 75, 0.20, 2);

        let mut moved = bg.clone();
        for y in 20..45 {
            for x in 20..45 {
                moved[y * w + x] = 220;
            }
        }
        let res = engine.analyze_y_plane_display_aligned(&moved, w, h, w, 0, &rois, 75, 0.20, 2);
        assert!(res.triggered);
        let moving_energy = engine.compute_box_motion_energy(0.10, 0.14, 0.30, 0.40);
        let empty_energy = engine.compute_box_motion_energy(0.65, 0.65, 0.90, 0.90);
        assert!(moving_energy > 0.25, "Moving box must have high energy, got {}", moving_energy);
        assert!(empty_energy < 0.02, "Empty corner must have near-zero energy, got {}", empty_energy);
    }
    #[test]
    fn close_target_crop_expands_up_to_full_frame_without_clipping() {
        let (x0, y0, x1, y1) = MotionRoiEngine::compute_50m_zoom_crop(0.2, 0.15, 0.7, 0.85, 0.75);
        assert!(y1 - y0 > 0.80, "Close object crop must not clip vertically");
        assert!(x1 - x0 > 0.50);
    }

    #[test]
    fn parked_car_with_corner_flicker_is_suppressed_by_core_gate() {
        let mut engine = MotionRoiEngine::new();
        let w = 160usize;
        let h = 120usize;
        let bg = vec![60u8; w * h];
        let rois = vec![mk_roi(1, 0.05, 0.05, 0.95, 0.95, false, 80, true)];
        engine.analyze_y_plane_display_aligned(&bg, w, h, w, 0, &rois, 80, 0.20, 2);
        // Simulate a tiny edge flicker (4x4 px) at the bumper corner of a large parked car (0.15..0.65, 0.30..0.80)
        let mut flicker = bg.clone();
        for y in 36..41 {
            for x in 24..29 {
                flicker[y * w + x] = 220;
            }
        }
        engine.analyze_y_plane_display_aligned(&flicker, w, h, w, 0, &rois, 80, 0.20, 2);
        let parked_energy = engine.compute_box_motion_energy(0.15, 0.30, 0.65, 0.80);
        assert!(parked_energy < 0.04, "Edge corner flicker must NOT energize a parked car, got {}", parked_energy);
    }

    #[test]
    fn night_vision_lut_lifts_dark_silhouettes_into_visible_contrast() {
        let w = 64usize;
        let h = 64usize;
        let mut y = vec![8u8; w * h];
        // Dim dark person silhouette at y=24 against dark night background y=8
        for py in 16..48 {
            for px in 24..40 {
                y[py * w + px] = 24;
            }
        }
        let u = vec![128u8; (w / 2) * (h / 2)];
        let v = vec![128u8; (w / 2) * (h / 2)];
        let mut rgb = vec![0u8; 32 * 32 * 3];
        extract_yuv420_crop_to_rgb_rotated(
            &y, &u, &v, w, h, w, w / 2, 1, 0,
            0.0, 0.0, 1.0, 1.0, 2.2,
            &mut rgb, 32,
        );
        let bg_sample = rgb[(2 * 32 + 2) * 3];
        let person_sample = rgb[(16 * 32 + 16) * 3];
        assert!(person_sample > 120, "Dark silhouette must lift >120 for MobileNetV1, got {}", person_sample);
        assert!(person_sample - bg_sample > 55, "Night contrast separation must be strong: bg={}, person={}", bg_sample, person_sample);
    }

    #[test]
    fn night_tile_clahe_lifts_dark_person_despite_bright_streetlamp_glare() {
        let w = 96usize;
        let h = 64usize;
        // Dark lit night street asphalt/background y=38
        let mut y = vec![38u8; w * h];
        // Blazing streetlamp glare (y=255) in upper-right sky tile (would crush a global p97 LUT!)
        for sy in 2..16 {
            for sx in 56..86 {
                y[sy * w + sx] = 255;
            }
        }
        // Dark-clothed walking person silhouette (y=12) in lower-center foreground tile
        for py in 24..56 {
            for px in 34..48 {
                y[py * w + px] = 12;
            }
        }
        let u = vec![128u8; (w / 2) * (h / 2)];
        let v = vec![128u8; (w / 2) * (h / 2)];
        let mut rgb = vec![0u8; 48 * 48 * 3];
        extract_yuv420_crop_to_rgb_rotated(
            &y, &u, &v, w, h, w, w / 2, 1, 0,
            0.0, 0.0, 1.0, 1.0, 2.3,
            &mut rgb, 48,
        );
        // Sample person coat center (x=20, y=30 in 48x48) vs adjacent lit street (x=10, y=30)
        let person_px = rgb[(30 * 48 + 20) * 3] as i32;
        let street_px = rgb[(30 * 48 + 10) * 3] as i32;
        assert!(
            street_px - person_px > 65,
            "Local tile CLAHE must strongly separate dark silhouette from lit street even with y=255 lamp: street={}, person={}",
            street_px, person_px
        );
    }
}
