//! Zero-copy screen-capture pixel buffer conversion and fast downsampling (Fase 3):
//! - Direct `ImageReader` RGBA_8888 `DirectByteBuffer` (with arbitrary row/pixel stride) -> packed `ARGB_8888` `IntArray`
//! - Fast bilinear downsampling from packed `ARGB_8888` `Frame.pixels` for low-RAM `/ss` JPEG snapshots

/// Converts a strided `RGBA_8888` byte buffer directly into packed `ARGB_8888` (`0xAARRGGBB`) `i32` pixels.
///
/// Handles arbitrary `row_stride >= width * pixel_stride` and safely tolerates Mali/Redfinger/Gralloc4
/// buffers where the final row omits trailing stride padding (zero-filling any truncated tail pixels).
pub fn rgba_buffer_to_argb(
    src: &[u8],
    width: usize,
    height: usize,
    pixel_stride: usize,
    row_stride: usize,
    force_opaque: bool,
    dst: &mut [i32],
) -> bool {
    if width == 0 || height == 0 || pixel_stride < 4 {
        return false;
    }
    let row_bytes = match width.checked_mul(pixel_stride) {
        Some(v) => v,
        None => return false,
    };
    if row_stride < row_bytes {
        return false;
    }
    let total_pixels = match width.checked_mul(height) {
        Some(v) => v,
        None => return false,
    };
    if dst.len() < total_pixels || src.is_empty() {
        return false;
    }

    let src_len = src.len();
    let fallback_px = if force_opaque { 0xFF00_0000u32 as i32 } else { 0 };

    if pixel_stride == 4 {
        for row in 0..height {
            let dst_row = &mut dst[row * width..(row + 1) * width];
            let row_start = row * row_stride;
            if row_start >= src_len {
                dst_row.fill(fallback_px);
                continue;
            }
            let avail_bytes = src_len - row_start;
            let avail_px = (avail_bytes / 4).min(width);
            let src_row = &src[row_start..row_start + avail_px * 4];

            if force_opaque {
                for (d, chunk) in dst_row[..avail_px].iter_mut().zip(src_row.chunks_exact(4)) {
                    // Little-endian RGBA bytes [R, G, B, A] -> packed 0xFFRRGGBB
                    let px = u32::from_le_bytes([chunk[0], chunk[1], chunk[2], chunk[3]]);
                    let argb = 0xFF00_0000u32
                        | (px & 0x0000_FF00)
                        | ((px & 0x00FF_0000) >> 16)
                        | ((px & 0x0000_00FF) << 16);
                    *d = argb as i32;
                }
            } else {
                for (d, chunk) in dst_row[..avail_px].iter_mut().zip(src_row.chunks_exact(4)) {
                    let px = u32::from_le_bytes([chunk[0], chunk[1], chunk[2], chunk[3]]);
                    let argb = (px & 0xFF00_FF00)
                        | ((px & 0x00FF_0000) >> 16)
                        | ((px & 0x0000_00FF) << 16);
                    *d = argb as i32;
                }
            }

            if avail_px < width {
                dst_row[avail_px..].fill(fallback_px);
            }
        }
    } else {
        for row in 0..height {
            let dst_row = &mut dst[row * width..(row + 1) * width];
            let row_start = row * row_stride;
            if row_start >= src_len {
                dst_row.fill(fallback_px);
                continue;
            }
            for x in 0..width {
                let off = row_start + x * pixel_stride;
                if off + 3 < src_len {
                    let r = src[off] as u32;
                    let g = src[off + 1] as u32;
                    let b = src[off + 2] as u32;
                    let a = if force_opaque { 0xFF } else { src[off + 3] as u32 };
                    dst_row[x] = ((a << 24) | (r << 16) | (g << 8) | b) as i32;
                } else {
                    dst_row[x] = fallback_px;
                }
            }
        }
    }
    true
}

/// Fast bilinear downsampling of packed `ARGB_8888` pixels (`src_w x src_h`) into (`dst_w x dst_h`).
/// Always outputs opaque `0xFFRRGGBB` pixels suited for low-RAM JPEG screenshots.
pub fn downsample_argb(
    src: &[i32],
    src_w: usize,
    src_h: usize,
    dst_w: usize,
    dst_h: usize,
) -> Option<Vec<i32>> {
    if src_w == 0 || src_h == 0 || dst_w == 0 || dst_h == 0 {
        return None;
    }
    let src_len = src_w.checked_mul(src_h)?;
    let dst_len = dst_w.checked_mul(dst_h)?;
    if src.len() < src_len {
        return None;
    }

    let mut out = vec![0i32; dst_len];
    if src_w == dst_w && src_h == dst_h {
        for (d, &s) in out.iter_mut().zip(src[..src_len].iter()) {
            *d = (s as u32 | 0xFF00_0000u32) as i32;
        }
        return Some(out);
    }

    let scale_x = src_w as f32 / dst_w as f32;
    let scale_y = src_h as f32 / dst_h as f32;
    let max_x = src_w - 1;
    let max_y = src_h - 1;

    // Precompute X interpolation coordinates & 8-bit fixed-point weights
    let mut x0_lut = Vec::with_capacity(dst_w);
    let mut x1_lut = Vec::with_capacity(dst_w);
    let mut wx_lut = Vec::with_capacity(dst_w);
    for dx in 0..dst_w {
        let fx = ((dx as f32 + 0.5) * scale_x - 0.5).clamp(0.0, max_x as f32);
        let x0 = fx as usize;
        let x1 = (x0 + 1).min(max_x);
        let wx = ((fx - x0 as f32) * 256.0 + 0.5) as u32;
        x0_lut.push(x0);
        x1_lut.push(x1);
        wx_lut.push(wx.min(256));
    }

    for dy in 0..dst_h {
        let fy = ((dy as f32 + 0.5) * scale_y - 0.5).clamp(0.0, max_y as f32);
        let y0 = fy as usize;
        let y1 = (y0 + 1).min(max_y);
        let wy = (((fy - y0 as f32) * 256.0 + 0.5) as u32).min(256);
        let iwy = 256 - wy;

        let row0 = &src[y0 * src_w..(y0 + 1) * src_w];
        let row1 = &src[y1 * src_w..(y1 + 1) * src_w];
        let dst_row = &mut out[dy * dst_w..(dy + 1) * dst_w];

        for dx in 0..dst_w {
            let x0 = x0_lut[dx];
            let x1 = x1_lut[dx];
            let wx = wx_lut[dx];
            let iwx = 256 - wx;

            let p00 = row0[x0] as u32;
            let p10 = row0[x1] as u32;
            let p01 = row1[x0] as u32;
            let p11 = row1[x1] as u32;

            let w00 = iwx * iwy;
            let w10 = wx * iwy;
            let w01 = iwx * wy;
            let w11 = wx * wy;

            let r = (((p00 >> 16) & 0xFF) * w00
                + ((p10 >> 16) & 0xFF) * w10
                + ((p01 >> 16) & 0xFF) * w01
                + ((p11 >> 16) & 0xFF) * w11
                + 32768)
                >> 16;
            let g = (((p00 >> 8) & 0xFF) * w00
                + ((p10 >> 8) & 0xFF) * w10
                + ((p01 >> 8) & 0xFF) * w01
                + ((p11 >> 8) & 0xFF) * w11
                + 32768)
                >> 16;
            let b = ((p00 & 0xFF) * w00
                + (p10 & 0xFF) * w10
                + (p01 & 0xFF) * w01
                + (p11 & 0xFF) * w11
                + 32768)
                >> 16;

            dst_row[dx] = (0xFF00_0000u32 | (r << 16) | (g << 8) | b) as i32;
        }
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn rgba_strided_conversion_handles_padding_and_short_last_row() {
        // 3x2 image with row_stride = 16 (4 bytes padding per row), last row omits padding (len = 28)
        let mut src = vec![0u8; 28];
        // Row 0: (10,20,30,128), (40,50,60,255), (70,80,90,0) + 4 pad bytes
        src[0..4].copy_from_slice(&[10, 20, 30, 128]);
        src[4..8].copy_from_slice(&[40, 50, 60, 255]);
        src[8..12].copy_from_slice(&[70, 80, 90, 0]);
        // Row 1 starts at offset 16: (200,150,100,255), (1,2,3,255), (255,0,128,255)
        src[16..20].copy_from_slice(&[200, 150, 100, 255]);
        src[20..24].copy_from_slice(&[1, 2, 3, 255]);
        src[24..28].copy_from_slice(&[255, 0, 128, 255]);

        let mut dst = vec![0i32; 6];
        assert!(rgba_buffer_to_argb(&src, 3, 2, 4, 16, false, &mut dst));
        assert_eq!(dst[0] as u32, 0x800A_141E);
        assert_eq!(dst[1] as u32, 0xFF28_323C);
        assert_eq!(dst[2] as u32, 0x0046_505A);
        assert_eq!(dst[3] as u32, 0xFFC8_9664);
        assert_eq!(dst[4] as u32, 0xFF01_0203);
        assert_eq!(dst[5] as u32, 0xFFFF_0080);

        let mut dst_opaque = vec![0i32; 6];
        assert!(rgba_buffer_to_argb(&src, 3, 2, 4, 16, true, &mut dst_opaque));
        assert_eq!(dst_opaque[0] as u32, 0xFF0A_141E);
        assert_eq!(dst_opaque[2] as u32, 0xFF46_505A);
    }

    #[test]
    fn downsample_argb_preserves_solid_color() {
        let solid = 0xFF12_3456u32 as i32;
        let src = vec![solid; 40 * 30];
        let dst = downsample_argb(&src, 40, 30, 10, 8).unwrap();
        assert_eq!(dst.len(), 80);
        assert!(dst.iter().all(|&p| p == solid));
    }
}
