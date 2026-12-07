//! Pure-Rust MovingObjectTracker hot kernels (Fase 3):
//! - 120-bin HSV+Grayscale color quantization (`color_bin`)
//! - Downsampled RGB frame-to-frame motion field + 2-cell-bridge BFS blob extraction (`compute_motion_field`)
//! - Foreground-masked elliptical RGB-NCC (`score_core_rgb_ncc`)
//! - Foreground color window Bhattacharyya + density scoring (`score_color_window`)
//! - Single-pass hybrid backprojection + integral + multi-scale peak scan + Mean-Shift + RGB-NCC (`find_hybrid_in_bounds`)

pub const CHROMATIC_BINS: usize = 108;
pub const ACHROMATIC_BINS: usize = 12;
pub const NUM_BINS: usize = CHROMATIC_BINS + ACHROMATIC_BINS; // 120

const MOTION_RGB_DIFF_THRESHOLD: i32 = 38;
const GLOBAL_CAMERA_MOTION_RATIO: f32 = 0.32;
const MAX_MOTION_BLOBS: usize = 24;

/// Borrowed view of a precomputed foreground-weighted RGB patch (`<= 20x20`).
pub struct CoreRgbPatchRef<'a> {
    pub width: usize,
    pub height: usize,
    pub weights: &'a [f32],
    pub total_weight: f32,
    pub r_zm: &'a [f32],
    pub g_zm: &'a [f32],
    pub b_zm: &'a [f32],
    pub energy: f64,
}

/// Borrowed view of a downsampled motion field's integral table.
pub struct MotionFieldRef<'a> {
    pub region_left: i32,
    pub region_top: i32,
    pub cell_size: i32,
    pub grid_w: i32,
    pub grid_h: i32,
    pub is_global_camera_motion: bool,
    pub integral: &'a [i32],
}

impl<'a> MotionFieldRef<'a> {
    #[inline]
    pub fn motion_ratio_in(&self, left: i32, top: i32, right: i32, bottom: i32) -> f64 {
        if self.is_global_camera_motion || self.grid_w <= 0 || self.grid_h <= 0 || self.cell_size <= 0 {
            return 0.0;
        }
        let gw = self.grid_w;
        let gh = self.grid_h;
        let cell = self.cell_size;
        let gx0 = ((left - self.region_left) / cell).clamp(0, gw - 1);
        let gy0 = ((top - self.region_top) / cell).clamp(0, gh - 1);
        let gx1 = (((right - self.region_left) + cell - 1) / cell).clamp(gx0 + 1, gw);
        let gy1 = (((bottom - self.region_top) + cell - 1) / cell).clamp(gy0 + 1, gh);
        let stride = (gw + 1) as usize;
        let needed = (gh as usize + 1) * stride;
        if self.integral.len() < needed {
            return 0.0;
        }
        let moving = self.integral[gy1 as usize * stride + gx1 as usize]
            - self.integral[gy0 as usize * stride + gx1 as usize]
            - self.integral[gy1 as usize * stride + gx0 as usize]
            + self.integral[gy0 as usize * stride + gx0 as usize];
        let area = (gx1 - gx0) * (gy1 - gy0);
        if area > 0 {
            moving as f64 / area as f64
        } else {
            0.0
        }
    }
}

/// Result of `find_hybrid_in_bounds`.
#[derive(Debug, Clone, Copy)]
pub struct HybridSearchResult {
    pub has_hit: bool,
    pub box_left: i32,
    pub box_top: i32,
    pub box_w: i32,
    pub box_h: i32,
    pub combined: f64,
    pub used_scale: f64,
    pub color_score: f64,
    pub struct_score: f64,
    pub motion_ratio: f64,
    pub evaluated_any: bool,
    pub max_combined_seen: f64,
}

#[derive(Clone, Copy)]
struct MotionBlob {
    left: i32,
    top: i32,
    right: i32,
    bottom: i32,
    cell_count: i32,
    centroid_x: i32,
    centroid_y: i32,
}

/// Exact Kotlin `Double.roundToInt()` / `Math.round(x)` semantics for non-negative values (`floor(x + 0.5)`).
#[inline(always)]
fn round_to_i32_nonneg(v: f64) -> i32 {
    (v + 0.5).floor() as i32
}

/// Exact Kotlin `Float.roundToInt()` semantics for non-negative values (`floor(x + 0.5)`).
#[inline(always)]
fn round_f32_to_i32_nonneg(v: f32) -> i32 {
    (v + 0.5).floor() as i32
}

/// Quantizes an ARGB pixel into one of 120 HSV+Grayscale color bins (exact match to Kotlin `colorBin`).
#[inline(always)]
pub fn color_bin(argb: i32) -> usize {
    let u = argb as u32;
    let r = ((u >> 16) & 0xFF) as i32;
    let g = ((u >> 8) & 0xFF) as i32;
    let b = (u & 0xFF) as i32;
    let max_c = r.max(g.max(b));
    let min_c = r.min(g.min(b));
    let delta = max_c - min_c;
    let delta100 = delta * 100;

    if max_c < 38 || delta100 < max_c * 22 {
        let g_bin = ((max_c * ACHROMATIC_BINS as i32) >> 8).min(ACHROMATIC_BINS as i32 - 1);
        return CHROMATIC_BINS + g_bin as usize;
    }

    let delta_f = delta as f32;
    let hue6 = if max_c == r {
        let v = (g - b) as f32 / delta_f;
        if v < 0.0 {
            v + 6.0
        } else {
            v
        }
    } else if max_c == g {
        (b - r) as f32 / delta_f + 2.0
    } else {
        (r - g) as f32 / delta_f + 4.0
    };
    let h_raw = (hue6 * 2.0) as i32;
    let h_bin = if h_raw >= 12 {
        h_raw - 12
    } else if h_raw < 0 {
        h_raw + 12
    } else {
        h_raw
    };
    let s_bin = if delta100 < max_c * 48 {
        0
    } else if delta100 < max_c * 74 {
        1
    } else {
        2
    };
    let v_bin = if max_c < 115 {
        0
    } else if max_c < 185 {
        1
    } else {
        2
    };
    (h_bin * 9 + s_bin * 3 + v_bin) as usize
}

/// Layout parameters for a downsampled motion grid.
#[derive(Clone, Copy)]
pub struct MotionGridLayout {
    pub r_l: i32,
    pub r_t: i32,
    pub r_r: i32,
    pub r_b: i32,
    pub cell: usize,
    pub gw: usize,
    pub gh: usize,
}

impl MotionGridLayout {
    pub fn new(
        fw: usize,
        fh: usize,
        region_left: i32,
        region_top: i32,
        region_right: i32,
        region_bottom: i32,
    ) -> Option<Self> {
        if fw < 16 || fh < 16 {
            return None;
        }
        let r_l = region_left.clamp(0, fw as i32 - 1);
        let r_t = region_top.clamp(0, fh as i32 - 1);
        let r_r = region_right.clamp(r_l + 1, fw as i32);
        let r_b = region_bottom.clamp(r_t + 1, fh as i32);
        let rw = (r_r - r_l) as usize;
        let rh = (r_b - r_t) as usize;
        if rw < 16 || rh < 16 {
            return None;
        }
        let cell: usize = if rw.max(rh) > 900 { 6 } else { 4 };
        let gw = (rw / cell).max(1);
        let gh = (rh / cell).max(1);
        Some(Self {
            r_l,
            r_t,
            r_r,
            r_b,
            cell,
            gw,
            gh,
        })
    }
}

/// Samples ONLY the `gw * gh` grid points from a full frame (compact ~200 KB for HD instead of 8+ MB).
pub fn sample_motion_grid(pixels: &[i32], fw: usize, fh: usize, layout: MotionGridLayout) -> Option<Vec<i32>> {
    let expected = fw.checked_mul(fh)?;
    if pixels.len() < expected {
        return None;
    }
    let mut samples = Vec::with_capacity(layout.gw * layout.gh);
    let r_l_u = layout.r_l as usize;
    let r_t_u = layout.r_t as usize;
    let r_r_max = (layout.r_r - 1) as usize;
    let r_b_max = (layout.r_b - 1) as usize;
    let cell = layout.cell;
    let half_cell = cell / 2;

    for gy in 0..layout.gh {
        let sy = (r_t_u + gy * cell + half_cell).min(r_b_max);
        let row = &pixels[sy * fw..(sy + 1) * fw];
        for gx in 0..layout.gw {
            let sx = (r_l_u + gx * cell + half_cell).min(r_r_max);
            samples.push(row[sx]);
        }
    }
    Some(samples)
}

/// Diffs `curr` grid points against pre-sampled `prev_samples` and builds `(moving_mask, integral, moving_count)`.
pub fn diff_motion_grid(
    prev_samples: &[i32],
    curr_pixels: &[i32],
    fw: usize,
    fh: usize,
    layout: MotionGridLayout,
) -> Option<(Vec<u8>, Vec<i32>, i32)> {
    let expected = fw.checked_mul(fh)?;
    let g_len = layout.gw * layout.gh;
    if curr_pixels.len() < expected || prev_samples.len() < g_len {
        return None;
    }
    let i_stride = layout.gw + 1;
    let mut moving = vec![0u8; g_len];
    let mut integral = vec![0i32; i_stride * (layout.gh + 1)];
    let mut moving_count: i32 = 0;

    let r_l_u = layout.r_l as usize;
    let r_t_u = layout.r_t as usize;
    let r_r_max = (layout.r_r - 1) as usize;
    let r_b_max = (layout.r_b - 1) as usize;
    let cell = layout.cell;
    let half_cell = cell / 2;

    for gy in 0..layout.gh {
        let sy = (r_t_u + gy * cell + half_cell).min(r_b_max);
        let row = &curr_pixels[sy * fw..(sy + 1) * fw];
        let g_row = gy * layout.gw;
        let i_row = (gy + 1) * i_stride;
        let i_prev_row = gy * i_stride;
        let mut row_sum: i32 = 0;

        for gx in 0..layout.gw {
            let sx = (r_l_u + gx * cell + half_cell).min(r_r_max);
            let a = prev_samples[g_row + gx] as u32;
            let b = row[sx] as u32;
            let diff = (((a >> 16) & 0xFF) as i32 - ((b >> 16) & 0xFF) as i32).abs()
                + (((a >> 8) & 0xFF) as i32 - ((b >> 8) & 0xFF) as i32).abs()
                + ((a & 0xFF) as i32 - (b & 0xFF) as i32).abs();
            let is_mov = if diff >= MOTION_RGB_DIFF_THRESHOLD {
                moving[g_row + gx] = 1;
                moving_count += 1;
                1
            } else {
                0
            };
            row_sum += is_mov;
            integral[i_row + gx + 1] = integral[i_prev_row + gx + 1] + row_sum;
        }
    }
    Some((moving, integral, moving_count))
}

/// Finishes BFS blob extraction and packs the motion field response vector.
pub fn finish_motion_field_packed(
    layout: MotionGridLayout,
    moving: &[u8],
    integral: &[i32],
    moving_count: i32,
) -> Vec<i32> {
    let r_l = layout.r_l;
    let r_t = layout.r_t;
    let r_r = layout.r_r;
    let r_b = layout.r_b;
    let cell = layout.cell;
    let gw = layout.gw;
    let gh = layout.gh;
    let g_len = gw * gh;
    let i_len = integral.len();

    let fraction = moving_count as f32 / g_len.max(1) as f32;
    let is_global_pan = fraction > GLOBAL_CAMERA_MOTION_RATIO;

    let mut blobs: Vec<MotionBlob> = Vec::new();
    if !is_global_pan && moving_count > 0 {
        let mut visited = vec![false; g_len];
        let mut queue = vec![0usize; g_len];
        let max_blob_cells = (g_len / 3) as i32;
        let cell_i = cell as i32;
        let cell_f = cell as f64;

        for start_y in 0..gh {
            for start_x in 0..gw {
                let start_idx = start_y * gw + start_x;
                if moving[start_idx] == 0 || visited[start_idx] {
                    continue;
                }
                let mut head = 0usize;
                let mut tail = 0usize;
                queue[tail] = start_idx;
                tail += 1;
                visited[start_idx] = true;

                let mut min_gx = start_x;
                let mut max_gx = start_x;
                let mut min_gy = start_y;
                let mut max_gy = start_y;
                let mut sum_gx: i64 = 0;
                let mut sum_gy: i64 = 0;
                let mut count: i32 = 0;

                while head < tail {
                    let cur = queue[head];
                    head += 1;
                    let cx = cur % gw;
                    let cy = cur / gw;
                    count += 1;
                    sum_gx += cx as i64;
                    sum_gy += cy as i64;
                    if cx < min_gx {
                        min_gx = cx;
                    }
                    if cx > max_gx {
                        max_gx = cx;
                    }
                    if cy < min_gy {
                        min_gy = cy;
                    }
                    if cy > max_gy {
                        max_gy = cy;
                    }

                    let y0 = cy.saturating_sub(2);
                    let y1 = (cy + 2).min(gh - 1);
                    let x0 = cx.saturating_sub(2);
                    let x1 = (cx + 2).min(gw - 1);
                    for ny in y0..=y1 {
                        let n_row = ny * gw;
                        for nx in x0..=x1 {
                            let n_idx = n_row + nx;
                            if moving[n_idx] != 0 && !visited[n_idx] {
                                visited[n_idx] = true;
                                queue[tail] = n_idx;
                                tail += 1;
                            }
                        }
                    }
                }

                if count >= 3 && count <= max_blob_cells {
                    let b_left = (r_l + min_gx as i32 * cell_i).clamp(r_l, r_r);
                    let b_top = (r_t + min_gy as i32 * cell_i).clamp(r_t, r_b);
                    let b_right = (r_l + (max_gx as i32 + 1) * cell_i).clamp(r_l, r_r);
                    let b_bottom = (r_t + (max_gy as i32 + 1) * cell_i).clamp(r_t, r_b);
                    let c_x = (r_l
                        + round_to_i32_nonneg(
                            (sum_gx as f64 / count as f64) * cell_f + cell_f * 0.5,
                        ))
                    .clamp(b_left, b_right);
                    let c_y = (r_t
                        + round_to_i32_nonneg(
                            (sum_gy as f64 / count as f64) * cell_f + cell_f * 0.5,
                        ))
                    .clamp(b_top, b_bottom);
                    blobs.push(MotionBlob {
                        left: b_left,
                        top: b_top,
                        right: b_right,
                        bottom: b_bottom,
                        cell_count: count,
                        centroid_x: c_x,
                        centroid_y: c_y,
                    });
                }
            }
        }
        blobs.sort_by(|a, b| b.cell_count.cmp(&a.cell_count));
        if blobs.len() > MAX_MOTION_BLOBS {
            blobs.truncate(MAX_MOTION_BLOBS);
        }
    }

    let blob_count = blobs.len();
    let mut out = Vec::with_capacity(7 + blob_count * 7 + i_len);
    out.push(r_l);
    out.push(r_t);
    out.push(cell as i32);
    out.push(gw as i32);
    out.push(gh as i32);
    out.push(moving_count);
    out.push(blob_count as i32);
    for b in &blobs {
        out.push(b.left);
        out.push(b.top);
        out.push(b.right);
        out.push(b.bottom);
        out.push(b.cell_count);
        out.push(b.centroid_x);
        out.push(b.centroid_y);
    }
    out.extend_from_slice(integral);
    out
}

/// Computes downsampled RGB motion field + 2-cell-bridge BFS moving blobs, packed into a flat `Vec<i32>`.
pub fn compute_motion_field_packed(
    prev: &[i32],
    curr: &[i32],
    fw: usize,
    fh: usize,
    region_left: i32,
    region_top: i32,
    region_right: i32,
    region_bottom: i32,
) -> Option<Vec<i32>> {
    let layout = MotionGridLayout::new(fw, fh, region_left, region_top, region_right, region_bottom)?;
    let prev_samples = sample_motion_grid(prev, fw, fh, layout)?;
    let (moving, integral, moving_count) = diff_motion_grid(&prev_samples, curr, fw, fh, layout)?;
    Some(finish_motion_field_packed(layout, &moving, &integral, moving_count))
}

/// Fast zero-motion packed response when `prev === curr` (same pixel array).
pub fn compute_empty_motion_field_packed(
    fw: usize,
    fh: usize,
    region_left: i32,
    region_top: i32,
    region_right: i32,
    region_bottom: i32,
) -> Option<Vec<i32>> {
    if fw < 16 || fh < 16 {
        return None;
    }
    let r_l = region_left.clamp(0, fw as i32 - 1);
    let r_t = region_top.clamp(0, fh as i32 - 1);
    let r_r = region_right.clamp(r_l + 1, fw as i32);
    let r_b = region_bottom.clamp(r_t + 1, fh as i32);
    let rw = (r_r - r_l) as usize;
    let rh = (r_b - r_t) as usize;
    if rw < 16 || rh < 16 {
        return None;
    }
    let cell: usize = if rw.max(rh) > 900 { 6 } else { 4 };
    let gw = (rw / cell).max(1);
    let gh = (rh / cell).max(1);
    let i_len = (gw + 1) * (gh + 1);
    let mut out = vec![0i32; 7 + i_len];
    out[0] = r_l;
    out[1] = r_t;
    out[2] = cell as i32;
    out[3] = gw as i32;
    out[4] = gh as i32;
    out[5] = 0;
    out[6] = 0;
    Some(out)
}

/// Computes foreground-masked multi-channel RGB-NCC in `[-1.0..1.0]` at box `(left, top, win_w, win_h)`.
/// Uses zero-heap stack buffers for standard patches (`<= 20x20`).
pub fn score_core_rgb_ncc(
    pixels: &[i32],
    fw: usize,
    fh: usize,
    patch: &CoreRgbPatchRef<'_>,
    left: i32,
    top: i32,
    win_w: i32,
    win_h: i32,
) -> f64 {
    if patch.energy <= 1e-2 || patch.total_weight <= 1e-4 || win_w < 4 || win_h < 4 || fw == 0 || fh == 0 {
        return 0.0;
    }
    let pw = patch.width;
    let ph = patch.height;
    let n = match pw.checked_mul(ph) {
        Some(v) if v > 0 => v,
        _ => return 0.0,
    };
    if pixels.len() < fw.saturating_mul(fh)
        || patch.weights.len() < n
        || patch.r_zm.len() < n
        || patch.g_zm.len() < n
        || patch.b_zm.len() < n
    {
        return 0.0;
    }

    if n <= 400 {
        let mut sr = [0.0f32; 400];
        let mut sg = [0.0f32; 400];
        let mut sb = [0.0f32; 400];
        score_core_rgb_ncc_buf(
            pixels,
            fw,
            fh,
            patch,
            left,
            top,
            win_w,
            win_h,
            &mut sr[..n],
            &mut sg[..n],
            &mut sb[..n],
        )
    } else {
        let mut sr = vec![0.0f32; n];
        let mut sg = vec![0.0f32; n];
        let mut sb = vec![0.0f32; n];
        score_core_rgb_ncc_buf(
            pixels, fw, fh, patch, left, top, win_w, win_h, &mut sr, &mut sg, &mut sb,
        )
    }
}

#[allow(clippy::too_many_arguments)]
fn score_core_rgb_ncc_buf(
    pixels: &[i32],
    fw: usize,
    fh: usize,
    patch: &CoreRgbPatchRef<'_>,
    left: i32,
    top: i32,
    win_w: i32,
    win_h: i32,
    sr: &mut [f32],
    sg: &mut [f32],
    sb: &mut [f32],
) -> f64 {
    let pw = patch.width;
    let ph = patch.height;
    let n = pw * ph;
    let weights = &patch.weights[..n];
    let fw_max = fw as i32 - 1;
    let fh_max = fh as i32 - 1;
    let win_w_f = win_w as f32;
    let win_h_f = win_h as f32;
    let pw_f = pw as f32;
    let ph_f = ph as f32;

    let mut r_sum = 0.0f64;
    let mut g_sum = 0.0f64;
    let mut b_sum = 0.0f64;

    for py in 0..ph {
        let sy = (top + ((py as f32 + 0.5) * win_h_f / ph_f) as i32).clamp(0, fh_max) as usize;
        let row_off = sy * fw;
        let p_row = py * pw;
        for px in 0..pw {
            let idx = p_row + px;
            let w = weights[idx];
            if w <= 0.0 {
                continue;
            }
            let sx = (left + ((px as f32 + 0.5) * win_w_f / pw_f) as i32).clamp(0, fw_max) as usize;
            let argb = pixels[row_off + sx] as u32;
            let r = ((argb >> 16) & 0xFF) as f32;
            let g = ((argb >> 8) & 0xFF) as f32;
            let b = (argb & 0xFF) as f32;
            sr[idx] = r;
            sg[idx] = g;
            sb[idx] = b;
            r_sum += (r * w) as f64;
            g_sum += (g * w) as f64;
            b_sum += (b * w) as f64;
        }
    }

    let inv_w = 1.0 / patch.total_weight as f64;
    let r_mean = (r_sum * inv_w) as f32;
    let g_mean = (g_sum * inv_w) as f32;
    let b_mean = (b_sum * inv_w) as f32;

    let mut cross = 0.0f64;
    let mut img_energy = 0.0f64;
    let tr = &patch.r_zm[..n];
    let tg = &patch.g_zm[..n];
    let tb = &patch.b_zm[..n];

    for i in 0..n {
        let w = weights[i];
        if w <= 0.0 {
            continue;
        }
        let dr = sr[i] - r_mean;
        let dg = sg[i] - g_mean;
        let db = sb[i] - b_mean;
        let w64 = w as f64;
        cross += w64 * (dr * tr[i] + dg * tg[i] + db * tb[i]) as f64;
        img_energy += w64 * (dr * dr + dg * dg + db * db) as f64;
    }

    if img_energy <= 1e-2 {
        return 0.0;
    }
    (cross / (patch.energy * img_energy).sqrt()).clamp(-1.0, 1.0)
}

/// Evaluates foreground color similarity + coverage of `pixels` inside `(left, top, win_w, win_h)`.
#[allow(clippy::too_many_arguments)]
pub fn score_color_window(
    pixels: &[i32],
    fw: usize,
    fh: usize,
    fg_weight: &[f32; NUM_BINS],
    sqrt_fg_distinct: &[f32; NUM_BINS],
    expected_fg_density: f32,
    left: i32,
    top: i32,
    win_w: i32,
    win_h: i32,
) -> f64 {
    if win_w < 6 || win_h < 6 || fw == 0 || fh == 0 || pixels.len() < fw.saturating_mul(fh) {
        return 0.0;
    }
    let l = left.clamp(0, fw as i32 - 1);
    let t = top.clamp(0, fh as i32 - 1);
    let r = (left + win_w).clamp(l + 1, fw as i32);
    let b = (top + win_h).clamp(t + 1, fh as i32);
    let w = (r - l) as usize;
    let h = (b - t) as usize;

    let stride = (w.max(h) / 22).max(1);
    let cx = (w as f32 - 1.0) * 0.5;
    let cy = (h as f32 - 1.0) * 0.5;
    let rx = (w as f32 * 0.42).max(2.0);
    let ry = (h as f32 * 0.42).max(2.0);

    let mut cand_fg = [0.0f32; NUM_BINS];
    let mut fg_mass = 0.0f32;
    let mut sample_weight_sum = 0.0f32;

    let l_u = l as usize;
    let t_u = t as usize;

    let mut y = 0usize;
    while y < h {
        let ny = (y as f32 - cy) / ry;
        let ny_sq = ny * ny;
        let row_off = (t_u + y) * fw + l_u;
        let mut x = 0usize;
        while x < w {
            let nx = (x as f32 - cx) / rx;
            let dist_sq = nx * nx + ny_sq;
            if dist_sq <= 1.0 {
                let spatial_w = 1.0 - 0.30 * dist_sq;
                let bin = color_bin(pixels[row_off + x]);
                let fw_val = fg_weight[bin];
                if fw_val > 0.0 {
                    let contrib = spatial_w * fw_val;
                    cand_fg[bin] += contrib;
                    fg_mass += contrib;
                }
                sample_weight_sum += spatial_w;
            }
            x += stride;
        }
        y += stride;
    }

    if sample_weight_sum <= 1e-4 || fg_mass <= 1e-4 {
        return 0.0;
    }
    let observed_density = fg_mass / sample_weight_sum;
    let density_ratio = (observed_density / expected_fg_density.max(0.10)).clamp(0.0, 1.45);
    let coverage_factor = if density_ratio < 1.0 {
        density_ratio as f64
    } else {
        (1.0 - (density_ratio as f64 - 1.0) * 0.18).clamp(0.85, 1.0)
    };

    let mut bhatta = 0.0f64;
    let inv_fg = 1.0 / fg_mass as f64;
    for i in 0..NUM_BINS {
        let c = cand_fg[i];
        let st = sqrt_fg_distinct[i];
        if c > 0.0 && st > 0.0 {
            bhatta += st as f64 * (c as f64 * inv_fg).sqrt();
        }
    }
    (bhatta * (0.42 + 0.58 * coverage_factor)).clamp(0.0, 1.0)
}

#[inline]
fn combine_hybrid_score(
    has_chromatic_signature: bool,
    color_score: f64,
    struct_score: f64,
    motion_ratio: f64,
    has_motion_field: bool,
    prioritize_motion: bool,
) -> f64 {
    let motion_boost = if has_motion_field && motion_ratio >= 0.05 {
        (motion_ratio * 0.42).clamp(0.0, 0.14)
    } else {
        0.0
    };
    let static_penalty =
        if prioritize_motion && has_motion_field && motion_ratio < 0.03 && struct_score < 0.78 {
            0.14
        } else {
            0.0
        };

    let raw = if has_chromatic_signature {
        if color_score < 0.34 {
            return 0.0;
        }
        0.74 * color_score + 0.26 * struct_score + motion_boost - static_penalty
    } else {
        0.22 * color_score + 0.78 * struct_score + motion_boost - static_penalty
    };
    raw.clamp(0.0, 0.99)
}

#[allow(clippy::too_many_arguments)]
fn refine_centroid(
    bp: &[f32],
    gw: usize,
    gh: usize,
    r_left: i32,
    r_top: i32,
    stride: i32,
    cx: i32,
    cy: i32,
    win_w: i32,
    win_h: i32,
) -> (i32, i32) {
    let half_gx = ((win_w / 2) / stride).max(1);
    let half_gy = ((win_h / 2) / stride).max(1);
    let cgx = ((cx - r_left) / stride).clamp(0, gw as i32 - 1);
    let cgy = ((cy - r_top) / stride).clamp(0, gh as i32 - 1);
    let x0 = (cgx - half_gx).max(0) as usize;
    let x1 = (cgx + half_gx).min(gw as i32 - 1) as usize;
    let y0 = (cgy - half_gy).max(0) as usize;
    let y1 = (cgy + half_gy).min(gh as i32 - 1) as usize;

    let mut sum_w = 0.0f32;
    let mut sum_x = 0.0f32;
    let mut sum_y = 0.0f32;
    for gy in y0..=y1 {
        let row = gy * gw;
        let gy_f = gy as f32;
        for gx in x0..=x1 {
            let w = bp[row + gx];
            if w > 0.15 {
                sum_w += w;
                sum_x += gx as f32 * w;
                sum_y += gy_f * w;
            }
        }
    }
    if sum_w <= 1e-4 {
        return (cx, cy);
    }
    let ncx = r_left + round_f32_to_i32_nonneg((sum_x / sum_w) * stride as f32);
    let ncy = r_top + round_f32_to_i32_nonneg((sum_y / sum_w) * stride as f32);
    (ncx, ncy)
}

/// Complete single-pass hybrid search inside `[r_left, r_top, r_right, r_bottom]`:
/// backprojection + 2D integral + multi-scale peak scan + 2-step Mean-Shift + color/RGB-NCC/motion scoring.
#[allow(clippy::too_many_arguments)]
pub fn find_hybrid_in_bounds(
    pixels: &[i32],
    fw: usize,
    fh: usize,
    sig_w: i32,
    sig_h: i32,
    fg_weight: &[f32; NUM_BINS],
    sqrt_fg_distinct: &[f32; NUM_BINS],
    expected_fg_density: f32,
    has_chromatic_signature: bool,
    core_patch: &CoreRgbPatchRef<'_>,
    core_patch_mirrored: &CoreRgbPatchRef<'_>,
    live_patch: Option<&CoreRgbPatchRef<'_>>,
    motion: Option<&MotionFieldRef<'_>>,
    threshold: f64,
    r_left: i32,
    r_top: i32,
    r_right: i32,
    r_bottom: i32,
    scales: &[f64],
    match_mirror_x: bool,
    prioritize_motion: bool,
    require_moving_blob: bool,
) -> Option<HybridSearchResult> {
    if fw < 8 || fh < 8 || pixels.len() < fw.saturating_mul(fh) {
        return None;
    }
    let l = r_left.clamp(0, fw as i32 - 1);
    let t = r_top.clamp(0, fh as i32 - 1);
    let r = r_right.clamp(l + 1, fw as i32);
    let b = r_bottom.clamp(t + 1, fh as i32);
    let rw = (r - l) as usize;
    let rh = (b - t) as usize;
    if rw < 8 || rh < 8 {
        return None;
    }

    let stride: usize = if rw * rh > 220_000 { 4 } else { 2 };
    let gw = (rw / stride).max(1);
    let gh = (rh / stride).max(1);
    let i_stride = gw + 1;

    let mut bp = vec![0.0f32; gw * gh];
    let mut integral = vec![0.0f32; i_stride * (gh + 1)];

    let l_u = l as usize;
    let t_u = t as usize;
    let r_max = (r - 1) as usize;
    let b_max = (b - 1) as usize;

    for gy in 0..gh {
        let sy = (t_u + gy * stride).min(b_max);
        let row_off = sy * fw;
        let g_row = gy * gw;
        let i_row = (gy + 1) * i_stride;
        let i_prev = gy * i_stride;
        let mut row_sum = 0.0f32;
        for gx in 0..gw {
            let sx = (l_u + gx * stride).min(r_max);
            let w = fg_weight[color_bin(pixels[row_off + sx])];
            bp[g_row + gx] = w;
            row_sum += w;
            integral[i_row + gx + 1] = integral[i_prev + gx + 1] + row_sum;
        }
    }

    #[derive(Clone, Copy)]
    struct Peak {
        cx: i32,
        cy: i32,
        win_w: i32,
        win_h: i32,
        scale: f64,
        response: f32,
    }

    let mut peaks: Vec<Peak> = Vec::with_capacity(24);
    let min_response = (expected_fg_density * 0.24).clamp(0.04, 0.22);
    let has_active_motion = motion.map_or(false, |m| !m.is_global_camera_motion);
    let stride_i = stride as i32;

    for &s in scales {
        let win_w = round_to_i32_nonneg(sig_w as f64 * s).max(10);
        let win_h = round_to_i32_nonneg(sig_h as f64 * s).max(10);
        if win_w > rw as i32 + win_w / 3 || win_h > rh as i32 + win_h / 3 {
            continue;
        }

        let bw = ((win_w as usize) / stride).clamp(2.min(gw), gw);
        let bh = ((win_h as usize) / stride).clamp(2.min(gh), gh);
        if bw > gw || bh > gh {
            continue;
        }
        let inv_area = 1.0f32 / (bw * bh) as f32;
        let step_g = (bw.min(bh) / 4).max(1);

        let mut gy = 0usize;
        while gy <= gh - bh {
            let y0 = gy * i_stride;
            let y1 = (gy + bh) * i_stride;
            let mut gx = 0usize;
            while gx <= gw - bw {
                let sum = integral[y1 + gx + bw] - integral[y0 + gx + bw] - integral[y1 + gx]
                    + integral[y0 + gx];
                let avg = sum * inv_area;
                if avg >= min_response {
                    let cand_cx = l + (gx + bw / 2) as i32 * stride_i;
                    let cand_cy = t + (gy + bh / 2) as i32 * stride_i;
                    let motion_mul = if has_active_motion && prioritize_motion {
                        let m = motion.unwrap();
                        let mr = m.motion_ratio_in(
                            cand_cx - win_w / 2,
                            cand_cy - win_h / 2,
                            cand_cx + win_w / 2,
                            cand_cy + win_h / 2,
                        ) as f32;
                        if require_moving_blob && mr < 0.04 {
                            gx += step_g;
                            continue;
                        }
                        1.0 + mr * 0.85
                    } else {
                        1.0
                    };
                    let resp = avg * motion_mul;
                    if peaks.len() < 18 || resp > peaks.last().unwrap().response {
                        let dup_idx = peaks.iter().position(|it| {
                            (it.cx - cand_cx).abs() < win_w / 2
                                && (it.cy - cand_cy).abs() < win_h / 2
                        });
                        if let Some(di) = dup_idx {
                            if resp > peaks[di].response {
                                peaks[di] = Peak {
                                    cx: cand_cx,
                                    cy: cand_cy,
                                    win_w,
                                    win_h,
                                    scale: s,
                                    response: resp,
                                };
                            }
                        } else {
                            peaks.push(Peak {
                                cx: cand_cx,
                                cy: cand_cy,
                                win_w,
                                win_h,
                                scale: s,
                                response: resp,
                            });
                            if peaks.len() > 18 {
                                peaks.sort_by(|a, b| b.response.total_cmp(&a.response));
                                peaks.pop();
                            }
                        }
                    }
                }
                gx += step_g;
            }
            gy += step_g;
        }
    }

    if peaks.is_empty() {
        return Some(HybridSearchResult {
            has_hit: false,
            box_left: 0,
            box_top: 0,
            box_w: 0,
            box_h: 0,
            combined: 0.0,
            used_scale: 1.0,
            color_score: 0.0,
            struct_score: 0.0,
            motion_ratio: 0.0,
            evaluated_any: false,
            max_combined_seen: 0.0,
        });
    }

    peaks.sort_by(|a, b| b.response.total_cmp(&a.response));

    let eval_limit = peaks.len().min(8);
    let mut best: Option<HybridSearchResult> = None;
    let mut max_combined_seen = 0.0f64;

    for pk in &peaks[..eval_limit] {
        let mut cx = pk.cx;
        let mut cy = pk.cy;
        for _ in 0..2 {
            let (nx, ny) = refine_centroid(&bp, gw, gh, l, t, stride_i, cx, cy, pk.win_w, pk.win_h);
            cx = nx;
            cy = ny;
        }

        let box_left = (cx - pk.win_w / 2).clamp(0, (fw as i32 - pk.win_w).max(0));
        let box_top = (cy - pk.win_h / 2).clamp(0, (fh as i32 - pk.win_h).max(0));
        let box_w = pk.win_w.min(fw as i32 - box_left);
        let box_h = pk.win_h.min(fh as i32 - box_top);

        let color_score = score_color_window(
            pixels,
            fw,
            fh,
            fg_weight,
            sqrt_fg_distinct,
            expected_fg_density,
            box_left,
            box_top,
            box_w,
            box_h,
        );
        let ncc_normal =
            score_core_rgb_ncc(pixels, fw, fh, core_patch, box_left, box_top, box_w, box_h)
                .max(0.0);
        let ncc_mirror = if match_mirror_x {
            score_core_rgb_ncc(
                pixels,
                fw,
                fh,
                core_patch_mirrored,
                box_left,
                box_top,
                box_w,
                box_h,
            )
            .max(0.0)
        } else {
            0.0
        };
        let live_ncc = if let Some(lp) = live_patch {
            if color_score >= 0.36 {
                score_core_rgb_ncc(pixels, fw, fh, lp, box_left, box_top, box_w, box_h).max(0.0)
            } else {
                0.0
            }
        } else {
            0.0
        };
        let struct_score = ncc_normal.max(ncc_mirror).max(live_ncc);

        let motion_ratio = if has_active_motion {
            motion
                .unwrap()
                .motion_ratio_in(box_left, box_top, box_left + box_w, box_top + box_h)
        } else {
            0.0
        };

        let combined = combine_hybrid_score(
            has_chromatic_signature,
            color_score,
            struct_score,
            motion_ratio,
            has_active_motion,
            prioritize_motion,
        );
        if combined > max_combined_seen {
            max_combined_seen = combined;
        }

        if best.is_none() || combined > best.as_ref().unwrap().combined {
            best = Some(HybridSearchResult {
                has_hit: combined >= threshold,
                box_left,
                box_top,
                box_w,
                box_h,
                combined,
                used_scale: pk.scale,
                color_score,
                struct_score,
                motion_ratio,
                evaluated_any: true,
                max_combined_seen,
            });
        }
    }

    let mut result = best.unwrap();
    result.max_combined_seen = max_combined_seen;
    result.has_hit = result.combined >= threshold;
    Some(result)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn rgb(r: u32, g: u32, b: u32) -> i32 {
        (0xFF00_0000u32 | (r << 16) | (g << 8) | b) as i32
    }

    #[test]
    fn color_bin_covers_achromatic_and_chromatic_ranges() {
        assert_eq!(color_bin(rgb(0, 0, 0)), CHROMATIC_BINS);
        assert_eq!(color_bin(rgb(255, 255, 255)), CHROMATIC_BINS + 11);
        let red_bin = color_bin(rgb(230, 20, 20));
        let green_bin = color_bin(rgb(20, 220, 30));
        let blue_bin = color_bin(rgb(20, 30, 230));
        assert!(red_bin < CHROMATIC_BINS);
        assert!(green_bin < CHROMATIC_BINS);
        assert!(blue_bin < CHROMATIC_BINS);
        assert_ne!(red_bin, green_bin);
        assert_ne!(green_bin, blue_bin);
    }

    #[test]
    fn motion_field_detects_single_moving_blob_and_ignores_static() {
        let w = 240usize;
        let h = 160usize;
        let grass = rgb(58, 145, 52);
        let dragon = rgb(210, 42, 36);
        let mut f0 = vec![grass; w * h];
        let mut f1 = vec![grass; w * h];

        for y in 40..72 {
            for x in 40..72 {
                f0[y * w + x] = dragon;
            }
        }
        for y in 44..76 {
            for x in 110..142 {
                f1[y * w + x] = dragon;
            }
        }

        let packed = compute_motion_field_packed(&f0, &f1, w, h, 0, 0, w as i32, h as i32).unwrap();
        let moving_count = packed[5];
        let blob_count = packed[6];
        assert!(moving_count > 40);
        assert_eq!(blob_count, 2); // departure footprint + arrival footprint
    }
}
