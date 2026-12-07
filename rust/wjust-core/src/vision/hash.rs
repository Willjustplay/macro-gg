#[inline(always)]
fn luma_at(argb: i32) -> i32 {
    let p = argb as u32;
    let r = ((p >> 16) & 0xFF) as i32;
    let g = ((p >> 8) & 0xFF) as i32;
    let b = (p & 0xFF) as i32;
    (r * 299 + g * 587 + b * 114) / 1000
}

/// Computes a 64-bit horizontal-gradient perceptual hash matching `VisionAiHash.dHash64`.
pub fn d_hash_64(pixels: &[i32], width: usize, height: usize) -> i64 {
    if width == 0 || height == 0 || pixels.len() < width * height {
        return 0;
    }
    let w = width as i32;
    let h = height as i32;
    let start_x = ((w as f32 * 0.06f32) as i32).clamp(0, (w - 1).max(0));
    let end_x = ((w as f32 * 0.94f32) as i32).clamp(start_x + 1, w);
    let start_y = ((h as f32 * 0.06f32) as i32).clamp(0, (h - 1).max(0));
    let end_y = ((h as f32 * 0.94f32) as i32).clamp(start_y + 1, h);
    let span_w = (end_x - start_x).max(1) as f32;
    let span_h = (end_y - start_y).max(1) as f32;

    let mut hash: u64 = 0;
    let mut bit: u32 = 0;
    for row in 0..8 {
        let y = (start_y + (((row as f32 + 0.5f32) * span_h / 8.0f32) as i32)).clamp(0, h - 1);
        let row_off = (y as usize) * width;
        let x0 = (start_x + ((0.5f32 * span_w / 9.0f32) as i32)).clamp(0, w - 1) as usize;
        let mut prev_luma = luma_at(pixels[row_off + x0]);
        for col in 1..9 {
            let x = (start_x + (((col as f32 + 0.5f32) * span_w / 9.0f32) as i32))
                .clamp(0, w - 1) as usize;
            let cur_luma = luma_at(pixels[row_off + x]);
            if cur_luma > prev_luma {
                hash |= 1u64 << bit;
            }
            prev_luma = cur_luma;
            bit += 1;
        }
    }
    hash as i64
}

/// Returns true when the screen interior is effectively a single solid color,
/// matching `VisionAiHash.isSolidFreezeScreen`.
pub fn is_solid_freeze_screen(
    pixels: &[i32],
    width: usize,
    height: usize,
    max_avg_deviation: f64,
) -> bool {
    if width == 0 || height == 0 || pixels.len() < width * height {
        return true;
    }
    let w = width as i32;
    let h = height as i32;
    let start_x = ((w as f32 * 0.08f32) as i32).clamp(0, (w - 1).max(0));
    let end_x = ((w as f32 * 0.92f32) as i32).clamp(start_x + 1, w);
    let start_y = ((h as f32 * 0.08f32) as i32).clamp(0, (h - 1).max(0));
    let end_y = ((h as f32 * 0.92f32) as i32).clamp(start_y + 1, h);
    let span_w = (end_x - start_x).max(1) as f32;
    let span_h = (end_y - start_y).max(1) as f32;

    let mut samples = [0i32; 256];
    let mut sum: i64 = 0;
    let mut idx = 0usize;
    for r in 0..16 {
        let y = (start_y + (((r as f32 + 0.5f32) * span_h / 16.0f32) as i32)).clamp(0, h - 1);
        let row_off = (y as usize) * width;
        for c in 0..16 {
            let x = (start_x + (((c as f32 + 0.5f32) * span_w / 16.0f32) as i32))
                .clamp(0, w - 1) as usize;
            let lum = luma_at(pixels[row_off + x]);
            samples[idx] = lum;
            idx += 1;
            sum += lum as i64;
        }
    }
    let mean = (sum as f64) / 256.0;
    let mut abs_dev = 0.0f64;
    for &lum in &samples {
        abs_dev += ((lum as f64) - mean).abs();
    }
    (abs_dev / 256.0) <= max_avg_deviation
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn solid_and_gradient_frames_behave_as_expected() {
        let black = vec![0xFF000000u32 as i32; 320 * 240];
        assert!(is_solid_freeze_screen(&black, 320, 240, 4.5));
        assert_eq!(d_hash_64(&black, 320, 240), 0);

        let mut grad = vec![0i32; 320 * 240];
        for y in 0..240 {
            for x in 0..320 {
                let v = (x * 255 / 320) as u32;
                grad[y * 320 + x] = (0xFF000000u32 | (v << 16) | (v << 8) | v) as i32;
            }
        }
        assert!(!is_solid_freeze_screen(&grad, 320, 240, 4.5));
        assert_eq!(d_hash_64(&grad, 320, 240), -1i64); // All 64 horizontal diffs strictly increasing
    }
}
