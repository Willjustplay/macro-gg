const FLAT_EPS: f64 = 1e-2;
const PARALLEL_WORK_THRESHOLD: u64 = 1_500_000;

/// Single-pass ARGB -> channel projection + optional power-of-2 box downsampling.
/// `channel`: `0 = LUMA`, `1 = OPPONENT_RG`, `2 = OPPONENT_YB`.
pub fn frame_channel_downsampled(
    pixels: &[i32],
    fw: usize,
    fh: usize,
    left: usize,
    top: usize,
    w: usize,
    h: usize,
    factor: usize,
    channel: i32,
) -> Option<Vec<f32>> {
    if fw == 0 || fh == 0 || w == 0 || h == 0 || left + w > fw || top + h > fh {
        return None;
    }
    if pixels.len() < fw * fh {
        return None;
    }

    if factor <= 1 {
        let mut out = vec![0.0f32; w * h];
        match channel {
            1 => {
                for y in 0..h {
                    let src_row = &pixels[(top + y) * fw + left..(top + y) * fw + left + w];
                    let dst_row = &mut out[y * w..(y + 1) * w];
                    for (dst, &argb) in dst_row.iter_mut().zip(src_row.iter()) {
                        let p = argb as u32;
                        let r = ((p >> 16) & 0xFF) as i32;
                        let g = ((p >> 8) & 0xFF) as i32;
                        *dst = (r - g) as f32 * 0.5f32 + 127.5f32;
                    }
                }
            }
            2 => {
                for y in 0..h {
                    let src_row = &pixels[(top + y) * fw + left..(top + y) * fw + left + w];
                    let dst_row = &mut out[y * w..(y + 1) * w];
                    for (dst, &argb) in dst_row.iter_mut().zip(src_row.iter()) {
                        let p = argb as u32;
                        let r = ((p >> 16) & 0xFF) as i32;
                        let g = ((p >> 8) & 0xFF) as i32;
                        let b = (p & 0xFF) as i32;
                        *dst = ((r + g) as f32 * 0.5f32 - b as f32) * 0.5f32 + 127.5f32;
                    }
                }
            }
            _ => {
                for y in 0..h {
                    let src_row = &pixels[(top + y) * fw + left..(top + y) * fw + left + w];
                    let dst_row = &mut out[y * w..(y + 1) * w];
                    for (dst, &argb) in dst_row.iter_mut().zip(src_row.iter()) {
                        let p = argb as u32;
                        let r = ((p >> 16) & 0xFF) as i32;
                        let g = ((p >> 8) & 0xFF) as i32;
                        let b = (p & 0xFF) as i32;
                        *dst = (r * 299 + g * 587 + b * 114) as f32 / 1000.0f32;
                    }
                }
            }
        }
        return Some(out);
    }

    let nw = (w / factor).max(1);
    let nh = (h / factor).max(1);
    let mut out = vec![0.0f32; nw * nh];
    let area = (factor * factor) as f32;

    match channel {
        1 => {
            let inv = 0.5f32 / area;
            for y in 0..nh {
                let base_y = top + y * factor;
                let row_out = y * nw;
                for x in 0..nw {
                    let base_x = left + x * factor;
                    let mut sum: i32 = 0;
                    for dy in 0..factor {
                        let row_slice = &pixels[(base_y + dy) * fw + base_x..(base_y + dy) * fw + base_x + factor];
                        for &argb in row_slice {
                            let p = argb as u32;
                            sum += ((p >> 16) & 0xFF) as i32 - ((p >> 8) & 0xFF) as i32;
                        }
                    }
                    out[row_out + x] = (sum as f32) * inv + 127.5f32;
                }
            }
        }
        2 => {
            let inv = 0.25f32 / area;
            for y in 0..nh {
                let base_y = top + y * factor;
                let row_out = y * nw;
                for x in 0..nw {
                    let base_x = left + x * factor;
                    let mut sum: i32 = 0;
                    for dy in 0..factor {
                        let row_slice = &pixels[(base_y + dy) * fw + base_x..(base_y + dy) * fw + base_x + factor];
                        for &argb in row_slice {
                            let p = argb as u32;
                            sum += ((p >> 16) & 0xFF) as i32 + ((p >> 8) & 0xFF) as i32 - 2 * (p & 0xFF) as i32;
                        }
                    }
                    out[row_out + x] = (sum as f32) * inv + 127.5f32;
                }
            }
        }
        _ => {
            let inv = 1.0f32 / (1000.0f32 * area);
            for y in 0..nh {
                let base_y = top + y * factor;
                let row_out = y * nw;
                for x in 0..nw {
                    let base_x = left + x * factor;
                    let mut sum: i32 = 0;
                    for dy in 0..factor {
                        let row_slice = &pixels[(base_y + dy) * fw + base_x..(base_y + dy) * fw + base_x + factor];
                        for &argb in row_slice {
                            let p = argb as u32;
                            sum += ((p >> 16) & 0xFF) as i32 * 299
                                + ((p >> 8) & 0xFF) as i32 * 587
                                + (p & 0xFF) as i32 * 114;
                        }
                    }
                    out[row_out + x] = (sum as f32) * inv;
                }
            }
        }
    }
    Some(out)
}

#[inline(always)]
fn dot_f32_simd(a: &[f32], b: &[f32]) -> f32 {
    debug_assert_eq!(a.len(), b.len());
    let mut s0 = 0.0f32;
    let mut s1 = 0.0f32;
    let mut s2 = 0.0f32;
    let mut s3 = 0.0f32;
    let chunks_a = a.chunks_exact(4);
    let chunks_b = b.chunks_exact(4);
    let rem_a = chunks_a.remainder();
    let rem_b = chunks_b.remainder();
    for (ca, cb) in chunks_a.zip(chunks_b) {
        s0 += ca[0] * cb[0];
        s1 += ca[1] * cb[1];
        s2 += ca[2] * cb[2];
        s3 += ca[3] * cb[3];
    }
    let mut total = (s0 + s1) + (s2 + s3);
    for (&x, &y) in rem_a.iter().zip(rem_b.iter()) {
        total += x * y;
    }
    total
}

/// SIMD-vectorized zero-mean Normalized Cross-Correlation (NCC) score map
/// matching `TemplateMatcher.scoreMap` with optional lightweight `std::thread::scope` parallelism.
#[allow(clippy::too_many_arguments)]
pub fn score_map(
    img: &[f32],
    iw: usize,
    ih: usize,
    zm: &[f32],
    tw: usize,
    th: usize,
    t_mean: f32,
    zm_sum: f64,
    t_energy: f64,
    x0: usize,
    y0: usize,
    ow: usize,
    oh: usize,
    max_workers: usize,
) -> Option<Vec<f32>> {
    if iw == 0 || ih == 0 || tw == 0 || th == 0 || ow == 0 || oh == 0 {
        return None;
    }
    let aw = ow + tw - 1;
    let ah = oh + th - 1;
    if x0 + aw > iw || y0 + ah > ih || img.len() < iw * ih || zm.len() < tw * th {
        return None;
    }

    let stride = aw + 1;
    let mut sum = vec![0.0f64; (aw + 1) * (ah + 1)];
    let mut sq = vec![0.0f64; (aw + 1) * (ah + 1)];
    for y in 0..ah {
        let mut row_s = 0.0f64;
        let mut row_q = 0.0f64;
        let src_row = &img[(y0 + y) * iw + x0..(y0 + y) * iw + x0 + aw];
        let prev_row = y * stride;
        let cur_row = prev_row + stride;
        for (x, &vf) in src_row.iter().enumerate() {
            let v = vf as f64;
            row_s += v;
            row_q += v * v;
            let i = cur_row + x + 1;
            sum[i] = sum[prev_row + x + 1] + row_s;
            sq[i] = sq[prev_row + x + 1] + row_q;
        }
    }

    let n = (tw * th) as f64;
    let t_flat = (t_energy / n) < FLAT_EPS;
    let mut out = vec![0.0f32; ow * oh];

    let compute_slice = |out_slice: &mut [f32], y_start: usize, y_end: usize| {
        for y in y_start..y_end {
            let local_row = (y - y_start) * ow;
            let a_row = y * stride;
            let c_row = (y + th) * stride;
            let img_base_y = y0 + y;
            for x in 0..ow {
                let a = a_row + x;
                let b = a + tw;
                let c = c_row + x;
                let d = c + tw;
                let ws = sum[d] - sum[b] - sum[c] + sum[a];
                let wq = sq[d] - sq[b] - sq[c] + sq[a];
                let w_mean = ws / n;
                let w_var = (wq - ws * w_mean).max(0.0);
                let score = if t_flat || (w_var / n) < FLAT_EPS {
                    if t_flat && (w_var / n) < 4.0 {
                        1.0 - (w_mean - t_mean as f64).abs() / 255.0
                    } else {
                        0.0
                    }
                } else {
                    let mut cross = 0.0f64;
                    let img_base_x = x0 + x;
                    for ty in 0..th {
                        let ii = (img_base_y + ty) * iw + img_base_x;
                        let ti = ty * tw;
                        let row_cross = dot_f32_simd(&img[ii..ii + tw], &zm[ti..ti + tw]);
                        cross += row_cross as f64;
                    }
                    cross -= w_mean * zm_sum;
                    (cross / (w_var * t_energy).sqrt()).clamp(-1.0, 1.0)
                };
                out_slice[local_row + x] = score as f32;
            }
        }
    };

    let work_ops = (ow as u64) * (oh as u64) * (tw as u64) * (th as u64);
    let workers = max_workers.clamp(1, 8);
    if workers > 1 && oh >= 16 && work_ops >= PARALLEL_WORK_THRESHOLD {
        let slices = workers.min(oh / 8).max(2);
        let rows_per_chunk = (oh + slices - 1) / slices;
        std::thread::scope(|scope| {
            let mut y_cursor = 0usize;
            for chunk in out.chunks_mut(rows_per_chunk * ow) {
                let rows_here = chunk.len() / ow;
                let ys = y_cursor;
                let ye = ys + rows_here;
                y_cursor = ye;
                scope.spawn(move || {
                    compute_slice(chunk, ys, ye);
                });
            }
        });
    } else {
        compute_slice(&mut out, 0, oh);
    }

    Some(out)
}

/// Full-resolution dual-cue verifier matching `TemplateMatcher.verifyShapeAndColor`.
/// `match_mode`: `0 = SHAPE_AND_COLOR`, `1 = STRICT`, `2 = SHAPE_ONLY`.
#[allow(clippy::too_many_arguments)]
pub fn verify_shape_and_color(
    pixels: &[i32],
    fw: usize,
    fh: usize,
    rx: usize,
    ry: usize,
    tpl_w: usize,
    tpl_h: usize,
    pw: usize,
    ph: usize,
    stride: usize,
    has_color: bool,
    t_luma: &[f32],
    t_rg: Option<&[f32]>,
    t_yb: Option<&[f32]>,
    t_chroma_mag: Option<&[f32]>,
    t_gray_gx: &[f32],
    t_gray_gy: &[f32],
    t_gray_grad_energy: f64,
    t_rgb_grad: Option<&[f32]>,
    t_rgb_grad_energy: f64,
    raw_ncc_score: f64,
    match_mode: i32,
) -> f64 {
    let ncc = raw_ncc_score.clamp(0.0, 1.0);
    if ncc < 0.30 {
        return ncc;
    }
    if stride == 0 || pw == 0 || ph == 0 || rx + tpl_w > fw || ry + tpl_h > fh || pixels.len() < fw * fh {
        return ncc;
    }
    let n = pw * ph;
    if t_luma.len() < n {
        return ncc;
    }

    let strict = match_mode == 1;
    let use_color = match_mode != 2 && has_color;
    let inv_area = 1.0f32 / ((stride * stride) as f32);

    let mut c_luma = vec![0.0f32; n];
    let mut c_r = if use_color { vec![0.0f32; n] } else { Vec::new() };
    let mut c_g = if use_color { vec![0.0f32; n] } else { Vec::new() };
    let mut c_b = if use_color { vec![0.0f32; n] } else { Vec::new() };

    let chroma_deadzone = if strict { 8.0 } else { 15.0 };
    let mut weighted_chroma_err_sum = 0.0f64;
    let mut weight_sum = 0.0f64;
    let mut vivid_chroma_err_sum = 0.0f64;
    let mut vivid_count = 0usize;
    let mut abs_luma_diff_sum = 0.0f64;

    let color_slices = if use_color {
        match (t_rg, t_yb, t_chroma_mag) {
            (Some(rg), Some(yb), Some(cm)) if rg.len() >= n && yb.len() >= n && cm.len() >= n => {
                Some((rg, yb, cm))
            }
            _ => None,
        }
    } else {
        None
    };

    for gy in 0..ph {
        let base_y = ry + gy * stride;
        let dst_row = gy * pw;
        for gx in 0..pw {
            let base_x = rx + gx * stride;
            let (r, g, b): (f32, f32, f32) = if stride == 1 {
                let p = pixels[base_y * fw + base_x] as u32;
                (
                    ((p >> 16) & 0xFF) as f32,
                    ((p >> 8) & 0xFF) as f32,
                    (p & 0xFF) as f32,
                )
            } else {
                let mut sr = 0i32;
                let mut sg = 0i32;
                let mut sb = 0i32;
                for dy in 0..stride {
                    let row_slice = &pixels[(base_y + dy) * fw + base_x..(base_y + dy) * fw + base_x + stride];
                    for &argb in row_slice {
                        let p = argb as u32;
                        sr += ((p >> 16) & 0xFF) as i32;
                        sg += ((p >> 8) & 0xFF) as i32;
                        sb += (p & 0xFF) as i32;
                    }
                }
                (sr as f32 * inv_area, sg as f32 * inv_area, sb as f32 * inv_area)
            };

            let idx = dst_row + gx;
            let lum = r * 0.299f32 + g * 0.587f32 + b * 0.114f32;
            c_luma[idx] = lum;

            if let Some((trg, tyb, tcm)) = color_slices {
                c_r[idx] = r;
                c_g[idx] = g;
                c_b[idx] = b;

                let rg = r - g;
                let yb = 0.5f32 * (r + g) - b;
                let d_rg = (rg - trg[idx]) as f64;
                let d_yb = (yb - tyb[idx]) as f64;
                let chroma_dist = (d_rg * d_rg + d_yb * d_yb).sqrt();
                let eff_chroma = (chroma_dist - chroma_deadzone).max(0.0);
                let c_mag = ((rg as f64) * (rg as f64) + (yb as f64) * (yb as f64)).sqrt();
                let max_chroma = (tcm[idx] as f64).max(c_mag);
                let w = 1.0 + 3.0 * (max_chroma / 255.0).min(1.5);
                weighted_chroma_err_sum += w * eff_chroma;
                weight_sum += w;
                if max_chroma >= 36.0 {
                    vivid_chroma_err_sum += eff_chroma;
                    vivid_count += 1;
                }
                abs_luma_diff_sum += ((lum as f64) - (t_luma[idx] as f64)).abs();
            }
        }
    }

    let grad_count = pw.saturating_sub(2) * ph.saturating_sub(2);
    let shape_score: f64 = if grad_count > 0 {
        if let (true, Some(t_grad)) = (use_color, t_rgb_grad.filter(|g| g.len() >= grad_count * 6)) {
            if t_rgb_grad_energy < 48.0 {
                ncc
            } else {
                let mut dot = 0.0f64;
                let mut c_energy = 0.0f64;
                let mut gi = 0usize;
                for y in 1..ph - 1 {
                    let r_prev = (y - 1) * pw;
                    let r_curr = y * pw;
                    let r_next = (y + 1) * pw;
                    for x in 1..pw - 1 {
                        let crx = ((c_r[r_prev + x + 1] + 2.0f32 * c_r[r_curr + x + 1] + c_r[r_next + x + 1])
                            - (c_r[r_prev + x - 1] + 2.0f32 * c_r[r_curr + x - 1] + c_r[r_next + x - 1]))
                            as f64;
                        let cry = ((c_r[r_next + x - 1] + 2.0f32 * c_r[r_next + x] + c_r[r_next + x + 1])
                            - (c_r[r_prev + x - 1] + 2.0f32 * c_r[r_prev + x] + c_r[r_prev + x + 1]))
                            as f64;
                        let cgx = ((c_g[r_prev + x + 1] + 2.0f32 * c_g[r_curr + x + 1] + c_g[r_next + x + 1])
                            - (c_g[r_prev + x - 1] + 2.0f32 * c_g[r_curr + x - 1] + c_g[r_next + x - 1]))
                            as f64;
                        let cgy = ((c_g[r_next + x - 1] + 2.0f32 * c_g[r_next + x] + c_g[r_next + x + 1])
                            - (c_g[r_prev + x - 1] + 2.0f32 * c_g[r_prev + x] + c_g[r_prev + x + 1]))
                            as f64;
                        let cbx = ((c_b[r_prev + x + 1] + 2.0f32 * c_b[r_curr + x + 1] + c_b[r_next + x + 1])
                            - (c_b[r_prev + x - 1] + 2.0f32 * c_b[r_curr + x - 1] + c_b[r_next + x - 1]))
                            as f64;
                        let cby = ((c_b[r_next + x - 1] + 2.0f32 * c_b[r_next + x] + c_b[r_next + x + 1])
                            - (c_b[r_prev + x - 1] + 2.0f32 * c_b[r_prev + x] + c_b[r_prev + x + 1]))
                            as f64;
                        let o = gi * 6;
                        dot += (t_grad[o] as f64) * crx
                            + (t_grad[o + 1] as f64) * cry
                            + (t_grad[o + 2] as f64) * cgx
                            + (t_grad[o + 3] as f64) * cgy
                            + (t_grad[o + 4] as f64) * cbx
                            + (t_grad[o + 5] as f64) * cby;
                        c_energy += crx * crx + cry * cry + cgx * cgx + cgy * cgy + cbx * cbx + cby * cby;
                        gi += 1;
                    }
                }
                if c_energy < 48.0 {
                    0.0
                } else {
                    let raw_cos = (dot / (t_rgb_grad_energy * c_energy).sqrt()).clamp(0.0, 1.0);
                    let amp_ratio = (c_energy.min(t_rgb_grad_energy) / c_energy.max(t_rgb_grad_energy)).sqrt();
                    let min_amp = if strict { 0.68 } else { 0.50 };
                    let amp_factor = if amp_ratio >= min_amp {
                        1.0
                    } else {
                        (amp_ratio / min_amp).clamp(0.0, 1.0)
                    };
                    raw_cos * (0.45 + 0.55 * amp_factor)
                }
            }
        } else if t_gray_grad_energy < 16.0 || t_gray_gx.len() < grad_count || t_gray_gy.len() < grad_count {
            ncc
        } else {
            let mut dot = 0.0f64;
            let mut c_energy = 0.0f64;
            let mut gi = 0usize;
            for y in 1..ph - 1 {
                let r_prev = (y - 1) * pw;
                let r_curr = y * pw;
                let r_next = (y + 1) * pw;
                for x in 1..pw - 1 {
                    let gx = ((c_luma[r_prev + x + 1] + 2.0f32 * c_luma[r_curr + x + 1] + c_luma[r_next + x + 1])
                        - (c_luma[r_prev + x - 1] + 2.0f32 * c_luma[r_curr + x - 1] + c_luma[r_next + x - 1]))
                        as f64;
                    let gy = ((c_luma[r_next + x - 1] + 2.0f32 * c_luma[r_next + x] + c_luma[r_next + x + 1])
                        - (c_luma[r_prev + x - 1] + 2.0f32 * c_luma[r_prev + x] + c_luma[r_prev + x + 1]))
                        as f64;
                    dot += (t_gray_gx[gi] as f64) * gx + (t_gray_gy[gi] as f64) * gy;
                    c_energy += gx * gx + gy * gy;
                    gi += 1;
                }
            }
            if c_energy < 16.0 {
                0.0
            } else {
                let raw_cos = (dot / (t_gray_grad_energy * c_energy).sqrt()).clamp(0.0, 1.0);
                let amp_ratio = (c_energy.min(t_gray_grad_energy) / c_energy.max(t_gray_grad_energy)).sqrt();
                let amp_factor = if amp_ratio >= 0.45 {
                    1.0
                } else {
                    (amp_ratio / 0.45).clamp(0.0, 1.0)
                };
                raw_cos * (0.50 + 0.50 * amp_factor)
            }
        }
    } else {
        ncc
    };

    if !use_color {
        let weighted = 0.56 * ncc + 0.44 * shape_score;
        let shape_gated = ncc * (0.45 + 0.55 * shape_score);
        return weighted.min(shape_gated).clamp(0.0, 1.0);
    }

    let mean_chroma_err = if weight_sum > 0.0 {
        weighted_chroma_err_sum / weight_sum
    } else {
        0.0
    };
    let chroma_scale = if strict { 82.0 } else { 125.0 };
    let global_chroma_sim = (1.0 - mean_chroma_err / chroma_scale).clamp(0.0, 1.0);
    let min_vivid_pixels = 4usize.max(n / 25);
    let chroma_sim = if vivid_count >= min_vivid_pixels {
        let vivid_mean_err = vivid_chroma_err_sum / (vivid_count as f64);
        let vivid_scale = if strict { 95.0 } else { 145.0 };
        let vivid_sim = (1.0 - vivid_mean_err / vivid_scale).clamp(0.0, 1.0);
        global_chroma_sim.min(0.35 * global_chroma_sim + 0.65 * vivid_sim)
    } else {
        global_chroma_sim
    };

    let mean_luma_diff = abs_luma_diff_sum / (n.max(1) as f64);
    let luma_deadzone = if strict { 12.0 } else { 24.0 };
    let luma_scale = if strict { 78.0 } else { 120.0 };
    let luma_level_sim = (1.0 - (mean_luma_diff - luma_deadzone).max(0.0) / luma_scale).clamp(0.0, 1.0);

    let color_score =
        chroma_sim.min(luma_level_sim) * 0.55 + (0.65 * chroma_sim + 0.35 * luma_level_sim) * 0.45;

    if strict {
        let struct_score = 0.48 * ncc + 0.52 * shape_score;
        let weighted = 0.34 * ncc + 0.34 * shape_score + 0.32 * color_score;
        let color_gated = struct_score * (0.15 + 0.85 * color_score);
        let shape_gated = ncc * (0.28 + 0.72 * shape_score);
        weighted.min(color_gated.min(shape_gated)).clamp(0.0, 1.0)
    } else {
        let struct_score = 0.58 * ncc + 0.42 * shape_score;
        let weighted = 0.44 * ncc + 0.26 * shape_score + 0.30 * color_score;
        let color_gated = struct_score * (0.25 + 0.75 * color_score);
        let shape_gated = ncc * (0.45 + 0.55 * shape_score);
        weighted.min(color_gated.min(shape_gated)).clamp(0.0, 1.0)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn score_map_finds_exact_planted_template() {
        let iw = 64usize;
        let ih = 64usize;
        let tw = 16usize;
        let th = 16usize;
        let mut img = vec![20.0f32; iw * ih];
        let mut tpl = vec![0.0f32; tw * th];
        for y in 0..th {
            for x in 0..tw {
                let v = ((x * 13 + y * 29) % 200) as f32;
                tpl[y * tw + x] = v;
                img[(19 + y) * iw + (27 + x)] = v + 15.0;
            }
        }
        let n = (tw * th) as f64;
        let mean = (tpl.iter().map(|&v| v as f64).sum::<f64>() / n) as f32;
        let zm: Vec<f32> = tpl.iter().map(|&v| v - mean).collect();
        let zm_sum: f64 = zm.iter().map(|&v| v as f64).sum();
        let energy: f64 = zm.iter().map(|&v| (v as f64) * (v as f64)).sum();

        let ow = iw - tw + 1;
        let oh = ih - th + 1;
        let map = score_map(&img, iw, ih, &zm, tw, th, mean, zm_sum, energy, 0, 0, ow, oh, 2).unwrap();
        let (best_idx, &best_val) = map
            .iter()
            .enumerate()
            .max_by(|a, b| a.1.partial_cmp(b.1).unwrap())
            .unwrap();
        assert_eq!(best_idx % ow, 27);
        assert_eq!(best_idx / ow, 19);
        assert!(best_val > 0.999);
    }
}
