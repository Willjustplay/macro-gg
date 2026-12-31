pub mod crypto;
pub mod vision;

use jni::objects::{JByteArray, JByteBuffer, JClass, JDoubleArray, JFloatArray, JIntArray, JString, ReleaseMode};
use jni::sys::{
    jboolean, jbyteArray, jdouble, jdoubleArray, jfloat, jfloatArray, jint, jintArray, jlong,
    jstring, JNI_FALSE, JNI_TRUE,
};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

pub const NATIVE_CORE_VERSION: &str = "wjust-core-rust/1.0.0";

/// Pure-Rust deterministic self-test checksum used to verify JNI call integrity.
pub fn self_test_checksum(a: i32, b: i32) -> i32 {
    a.wrapping_mul(31).wrapping_add(b).wrapping_add(0x574A)
}

fn jstring_to_rust(env: &mut JNIEnv, input: &JString) -> Option<String> {
    if input.is_null() {
        return Some(String::new());
    }
    env.get_string(input).ok().map(|s| s.into())
}

fn rust_str_to_jstring(env: &JNIEnv, s: &str) -> jstring {
    env.new_string(s)
        .map(|js| js.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeVersion<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    catch_unwind(AssertUnwindSafe(|| rust_str_to_jstring(&env, NATIVE_CORE_VERSION)))
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeSelfTest(
    _env: JNIEnv,
    _class: JClass,
    a: jint,
    b: jint,
) -> jint {
    catch_unwind(|| self_test_checksum(a, b)).unwrap_or(0)
}

// ---- Fase 1: WJM1 AES-256-GCM Container Crypto ----

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeWjmEncrypt<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    zip_bytes: JByteArray<'local>,
) -> jbyteArray {
    catch_unwind(AssertUnwindSafe(|| {
        if zip_bytes.is_null() {
            return std::ptr::null_mut();
        }
        let plain = match env.convert_byte_array(&zip_bytes) {
            Ok(v) => v,
            Err(_) => return std::ptr::null_mut(),
        };
        match crypto::wjm::encrypt_zip_bytes(&plain) {
            Ok(enc) => env
                .byte_array_from_slice(&enc)
                .map(|arr| arr.into_raw())
                .unwrap_or(std::ptr::null_mut()),
            Err(_) => std::ptr::null_mut(),
        }
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeWjmDecrypt<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
    wjm_bytes: JByteArray<'local>,
) -> jbyteArray {
    catch_unwind(AssertUnwindSafe(|| {
        if wjm_bytes.is_null() {
            return std::ptr::null_mut();
        }
        let raw = match env.convert_byte_array(&wjm_bytes) {
            Ok(v) => v,
            Err(_) => return std::ptr::null_mut(),
        };
        match crypto::wjm::decrypt_zip_bytes(&raw) {
            Ok(plain) => env
                .byte_array_from_slice(&plain)
                .map(|arr| arr.into_raw())
                .unwrap_or(std::ptr::null_mut()),
            Err(_) => std::ptr::null_mut(),
        }
    }))
    .unwrap_or(std::ptr::null_mut())
}

// ---- Fase 1: MacroSecurity Hashing & Integrity Seals ----

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeHashPassword<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    password: JString<'local>,
    salt: JString<'local>,
) -> jstring {
    catch_unwind(AssertUnwindSafe(|| {
        let p = match jstring_to_rust(&mut env, &password) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let s = match jstring_to_rust(&mut env, &salt) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let hex = crypto::security::hash_password(&p, &s);
        rust_str_to_jstring(&env, &hex)
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeComputeMacroSeal<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    is_locked: jboolean,
    is_passive: jboolean,
    passive_enabled: jboolean,
    expires_at_epoch_ms: jlong,
    lock_password_hash: JString<'local>,
    lock_salt: JString<'local>,
    one_time_import_token: JString<'local>,
) -> jstring {
    catch_unwind(AssertUnwindSafe(|| {
        let hash = match jstring_to_rust(&mut env, &lock_password_hash) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let salt = match jstring_to_rust(&mut env, &lock_salt) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let tok = match jstring_to_rust(&mut env, &one_time_import_token) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let hex = crypto::security::compute_macro_seal(
            is_locked != JNI_FALSE,
            is_passive != JNI_FALSE,
            passive_enabled != JNI_FALSE,
            expires_at_epoch_ms,
            &hash,
            &salt,
            &tok,
        );
        rust_str_to_jstring(&env, &hex)
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeComputeLegacySealV27<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    is_locked: jboolean,
    is_passive: jboolean,
    expires_at_epoch_ms: jlong,
    lock_password_hash: JString<'local>,
    lock_salt: JString<'local>,
) -> jstring {
    catch_unwind(AssertUnwindSafe(|| {
        let hash = match jstring_to_rust(&mut env, &lock_password_hash) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let salt = match jstring_to_rust(&mut env, &lock_salt) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let hex = crypto::security::compute_legacy_seal_v27(
            is_locked != JNI_FALSE,
            is_passive != JNI_FALSE,
            expires_at_epoch_ms,
            &hash,
            &salt,
        );
        rust_str_to_jstring(&env, &hex)
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeComputeSetSeal<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    is_locked: jboolean,
    expires_at_epoch_ms: jlong,
    lock_password_hash: JString<'local>,
    lock_salt: JString<'local>,
    one_time_import_token: JString<'local>,
) -> jstring {
    catch_unwind(AssertUnwindSafe(|| {
        let hash = match jstring_to_rust(&mut env, &lock_password_hash) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let salt = match jstring_to_rust(&mut env, &lock_salt) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let tok = match jstring_to_rust(&mut env, &one_time_import_token) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let hex = crypto::security::compute_set_seal(
            is_locked != JNI_FALSE,
            expires_at_epoch_ms,
            &hash,
            &salt,
            &tok,
        );
        rust_str_to_jstring(&env, &hex)
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeComputeOneTimeSeal<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    kind: jint,
    token: JString<'local>,
    origin_id: JString<'local>,
    exported_at_epoch_ms: jlong,
) -> jstring {
    catch_unwind(AssertUnwindSafe(|| {
        let tok = match jstring_to_rust(&mut env, &token) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let origin = match jstring_to_rust(&mut env, &origin_id) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let hex = crypto::security::compute_one_time_seal(kind, &tok, &origin, exported_at_epoch_ms);
        rust_str_to_jstring(&env, &hex)
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeConstantTimeEquals<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    a: JString<'local>,
    b: JString<'local>,
) -> jboolean {
    catch_unwind(AssertUnwindSafe(|| {
        let sa = match jstring_to_rust(&mut env, &a) {
            Some(v) => v,
            None => return JNI_FALSE,
        };
        let sb = match jstring_to_rust(&mut env, &b) {
            Some(v) => v,
            None => return JNI_FALSE,
        };
        if crypto::security::constant_time_equals(&sa, &sb) {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }))
    .unwrap_or(JNI_FALSE)
}

// ---- Fase 2: Vision Hot Kernels (dHash, Freeze, Downsample, SIMD NCC scoreMap, Shape+Color Verify) ----

fn read_opt_float_array(env: &JNIEnv, arr: &JFloatArray) -> Option<Vec<f32>> {
    if arr.is_null() {
        return None;
    }
    let len = env.get_array_length(arr).ok()?;
    if len <= 0 {
        return Some(Vec::new());
    }
    let mut buf = vec![0.0f32; len as usize];
    env.get_float_array_region(arr, 0, &mut buf).ok()?;
    Some(buf)
}

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeDHash64<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JIntArray<'local>,
    width: jint,
    height: jint,
) -> jlong {
    catch_unwind(AssertUnwindSafe(|| {
        if pixels.is_null() || width <= 0 || height <= 0 {
            return 0;
        }
        let guard = match unsafe { env.get_array_elements_critical(&pixels, ReleaseMode::NoCopyBack) } {
            Ok(g) => g,
            Err(_) => return 0,
        };
        vision::hash::d_hash_64(&guard, width as usize, height as usize)
    }))
    .unwrap_or(0)
}

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeIsSolidFreezeScreen<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JIntArray<'local>,
    width: jint,
    height: jint,
    max_avg_deviation: jdouble,
) -> jboolean {
    catch_unwind(AssertUnwindSafe(|| {
        if pixels.is_null() || width <= 0 || height <= 0 {
            return JNI_TRUE;
        }
        let guard = match unsafe { env.get_array_elements_critical(&pixels, ReleaseMode::NoCopyBack) } {
            Ok(g) => g,
            Err(_) => return JNI_FALSE,
        };
        if vision::hash::is_solid_freeze_screen(&guard, width as usize, height as usize, max_avg_deviation) {
            JNI_TRUE
        } else {
            JNI_FALSE
        }
    }))
    .unwrap_or(JNI_FALSE)
}

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeFrameChannelDownsampled<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JIntArray<'local>,
    fw: jint,
    fh: jint,
    left: jint,
    top: jint,
    w: jint,
    h: jint,
    factor: jint,
    channel: jint,
) -> jfloatArray {
    catch_unwind(AssertUnwindSafe(|| {
        if pixels.is_null() || fw <= 0 || fh <= 0 || left < 0 || top < 0 || w <= 0 || h <= 0 || factor < 1 {
            return std::ptr::null_mut();
        }
        let computed = {
            let guard = match unsafe { env.get_array_elements_critical(&pixels, ReleaseMode::NoCopyBack) } {
                Ok(g) => g,
                Err(_) => return std::ptr::null_mut(),
            };
            vision::matcher::frame_channel_downsampled(
                &guard,
                fw as usize,
                fh as usize,
                left as usize,
                top as usize,
                w as usize,
                h as usize,
                factor as usize,
                channel,
            )
        };
        let out_vec = match computed {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let jarr = match env.new_float_array(out_vec.len() as i32) {
            Ok(a) => a,
            Err(_) => return std::ptr::null_mut(),
        };
        if env.set_float_array_region(&jarr, 0, &out_vec).is_err() {
            return std::ptr::null_mut();
        }
        jarr.into_raw()
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeScoreMap<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    img_data: JFloatArray<'local>,
    iw: jint,
    ih: jint,
    zm_data: JFloatArray<'local>,
    tw: jint,
    th: jint,
    t_mean: jfloat,
    zm_sum: jdouble,
    t_energy: jdouble,
    x0: jint,
    y0: jint,
    ow: jint,
    oh: jint,
    max_workers: jint,
) -> jfloatArray {
    catch_unwind(AssertUnwindSafe(|| {
        if img_data.is_null()
            || zm_data.is_null()
            || iw <= 0
            || ih <= 0
            || tw <= 0
            || th <= 0
            || x0 < 0
            || y0 < 0
            || ow <= 0
            || oh <= 0
        {
            return std::ptr::null_mut();
        }
        let zm = match read_opt_float_array(&env, &zm_data) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let computed = {
            // Non-critical get_array_elements is safe across scoped worker threads and avoids copying on ART.
            let img_guard = match unsafe { env.get_array_elements(&img_data, ReleaseMode::NoCopyBack) } {
                Ok(g) => g,
                Err(_) => return std::ptr::null_mut(),
            };
            vision::matcher::score_map(
                &img_guard,
                iw as usize,
                ih as usize,
                &zm,
                tw as usize,
                th as usize,
                t_mean,
                zm_sum,
                t_energy,
                x0 as usize,
                y0 as usize,
                ow as usize,
                oh as usize,
                max_workers.max(1) as usize,
            )
        };
        let out_vec = match computed {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let jarr = match env.new_float_array(out_vec.len() as i32) {
            Ok(a) => a,
            Err(_) => return std::ptr::null_mut(),
        };
        if env.set_float_array_region(&jarr, 0, &out_vec).is_err() {
            return std::ptr::null_mut();
        }
        jarr.into_raw()
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeVerifyShapeAndColor<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JIntArray<'local>,
    fw: jint,
    fh: jint,
    rx: jint,
    ry: jint,
    tpl_w: jint,
    tpl_h: jint,
    pw: jint,
    ph: jint,
    stride: jint,
    has_color: jboolean,
    t_luma_arr: JFloatArray<'local>,
    t_rg_arr: JFloatArray<'local>,
    t_yb_arr: JFloatArray<'local>,
    t_chroma_mag_arr: JFloatArray<'local>,
    t_gray_gx_arr: JFloatArray<'local>,
    t_gray_gy_arr: JFloatArray<'local>,
    t_gray_grad_energy: jdouble,
    t_rgb_grad_arr: JFloatArray<'local>,
    t_rgb_grad_energy: jdouble,
    raw_ncc_score: jdouble,
    match_mode: jint,
) -> jdouble {
    catch_unwind(AssertUnwindSafe(|| {
        if pixels.is_null()
            || fw <= 0
            || fh <= 0
            || rx < 0
            || ry < 0
            || tpl_w <= 0
            || tpl_h <= 0
            || pw <= 0
            || ph <= 0
            || stride <= 0
        {
            return raw_ncc_score.clamp(0.0, 1.0);
        }
        // Copy compact precomputed template signature arrays (<= ~12 KB) before zero-copy locking screen pixels.
        let t_luma = match read_opt_float_array(&env, &t_luma_arr) {
            Some(v) => v,
            None => return raw_ncc_score.clamp(0.0, 1.0),
        };
        let t_rg = read_opt_float_array(&env, &t_rg_arr);
        let t_yb = read_opt_float_array(&env, &t_yb_arr);
        let t_chroma_mag = read_opt_float_array(&env, &t_chroma_mag_arr);
        let t_gray_gx = read_opt_float_array(&env, &t_gray_gx_arr).unwrap_or_default();
        let t_gray_gy = read_opt_float_array(&env, &t_gray_gy_arr).unwrap_or_default();
        let t_rgb_grad = read_opt_float_array(&env, &t_rgb_grad_arr);

        let guard = match unsafe { env.get_array_elements_critical(&pixels, ReleaseMode::NoCopyBack) } {
            Ok(g) => g,
            Err(_) => return raw_ncc_score.clamp(0.0, 1.0),
        };
        vision::matcher::verify_shape_and_color(
            &guard,
            fw as usize,
            fh as usize,
            rx as usize,
            ry as usize,
            tpl_w as usize,
            tpl_h as usize,
            pw as usize,
            ph as usize,
            stride as usize,
            has_color != JNI_FALSE,
            &t_luma,
            t_rg.as_deref(),
            t_yb.as_deref(),
            t_chroma_mag.as_deref(),
            &t_gray_gx,
            &t_gray_gy,
            t_gray_grad_energy,
            t_rgb_grad.as_deref(),
            t_rgb_grad_energy,
            raw_ncc_score,
            match_mode,
        )
    }))
    .unwrap_or_else(|_| raw_ncc_score.clamp(0.0, 1.0))
}

// ---- Fase 3: MovingObjectTracker & Zero-Copy Frame Capture Pipeline ----

fn read_fixed_120_floats(env: &JNIEnv, arr: &JFloatArray) -> Option<[f32; vision::tracker::NUM_BINS]> {
    if arr.is_null() {
        return None;
    }
    let len = env.get_array_length(arr).ok()?;
    if len < vision::tracker::NUM_BINS as i32 {
        return None;
    }
    let mut out = [0.0f32; vision::tracker::NUM_BINS];
    env.get_float_array_region(arr, 0, &mut out).ok()?;
    Some(out)
}

fn read_opt_double_array(env: &JNIEnv, arr: &JDoubleArray) -> Option<Vec<f64>> {
    if arr.is_null() {
        return None;
    }
    let len = env.get_array_length(arr).ok()?;
    if len <= 0 {
        return Some(Vec::new());
    }
    let mut buf = vec![0.0f64; len as usize];
    env.get_double_array_region(arr, 0, &mut buf).ok()?;
    Some(buf)
}

fn read_opt_int_array(env: &JNIEnv, arr: &JIntArray) -> Option<Vec<i32>> {
    if arr.is_null() {
        return None;
    }
    let len = env.get_array_length(arr).ok()?;
    if len <= 0 {
        return Some(Vec::new());
    }
    let mut buf = vec![0i32; len as usize];
    env.get_int_array_region(arr, 0, &mut buf).ok()?;
    Some(buf)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeComputeMotionField<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    prev_pixels: JIntArray<'local>,
    curr_pixels: JIntArray<'local>,
    fw: jint,
    fh: jint,
    region_left: jint,
    region_top: jint,
    region_right: jint,
    region_bottom: jint,
) -> jintArray {
    catch_unwind(AssertUnwindSafe(|| {
        if prev_pixels.is_null() || curr_pixels.is_null() || fw < 16 || fh < 16 {
            return std::ptr::null_mut();
        }
        let same_array = env.is_same_object(&prev_pixels, &curr_pixels).unwrap_or(false);
        let computed = if same_array {
            vision::tracker::compute_empty_motion_field_packed(
                fw as usize,
                fh as usize,
                region_left,
                region_top,
                region_right,
                region_bottom,
            )
        } else {
            let layout = match vision::tracker::MotionGridLayout::new(
                fw as usize,
                fh as usize,
                region_left,
                region_top,
                region_right,
                region_bottom,
            ) {
                Some(l) => l,
                None => return std::ptr::null_mut(),
            };
            let prev_samples = {
                let prev_guard = match unsafe {
                    env.get_array_elements_critical(&prev_pixels, ReleaseMode::NoCopyBack)
                } {
                    Ok(g) => g,
                    Err(_) => return std::ptr::null_mut(),
                };
                match vision::tracker::sample_motion_grid(&prev_guard, fw as usize, fh as usize, layout) {
                    Some(s) => s,
                    None => return std::ptr::null_mut(),
                }
            };
            let (moving, integral, moving_count) = {
                let curr_guard = match unsafe {
                    env.get_array_elements_critical(&curr_pixels, ReleaseMode::NoCopyBack)
                } {
                    Ok(g) => g,
                    Err(_) => return std::ptr::null_mut(),
                };
                match vision::tracker::diff_motion_grid(
                    &prev_samples,
                    &curr_guard,
                    fw as usize,
                    fh as usize,
                    layout,
                ) {
                    Some(res) => res,
                    None => return std::ptr::null_mut(),
                }
            };
            Some(vision::tracker::finish_motion_field_packed(
                layout,
                &moving,
                &integral,
                moving_count,
            ))
        };
        let out_vec = match computed {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let jarr = match env.new_int_array(out_vec.len() as i32) {
            Ok(a) => a,
            Err(_) => return std::ptr::null_mut(),
        };
        if env.set_int_array_region(&jarr, 0, &out_vec).is_err() {
            return std::ptr::null_mut();
        }
        jarr.into_raw()
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeScoreCoreRgbNcc<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JIntArray<'local>,
    fw: jint,
    fh: jint,
    pw: jint,
    ph: jint,
    weights_arr: JFloatArray<'local>,
    total_weight: jfloat,
    r_zm_arr: JFloatArray<'local>,
    g_zm_arr: JFloatArray<'local>,
    b_zm_arr: JFloatArray<'local>,
    energy: jdouble,
    left: jint,
    top: jint,
    win_w: jint,
    win_h: jint,
) -> jdouble {
    catch_unwind(AssertUnwindSafe(|| {
        if pixels.is_null()
            || weights_arr.is_null()
            || r_zm_arr.is_null()
            || g_zm_arr.is_null()
            || b_zm_arr.is_null()
            || fw <= 0
            || fh <= 0
            || pw <= 0
            || ph <= 0
            || win_w < 4
            || win_h < 4
        {
            return 0.0;
        }
        let n = (pw as usize).saturating_mul(ph as usize);
        if n == 0 {
            return 0.0;
        }
        // Fast stack path for standard <= 20x20 patches (zero Rust heap allocation!)
        if n <= 400 {
            let mut weights = [0.0f32; 400];
            let mut r_zm = [0.0f32; 400];
            let mut g_zm = [0.0f32; 400];
            let mut b_zm = [0.0f32; 400];
            if env.get_float_array_region(&weights_arr, 0, &mut weights[..n]).is_err()
                || env.get_float_array_region(&r_zm_arr, 0, &mut r_zm[..n]).is_err()
                || env.get_float_array_region(&g_zm_arr, 0, &mut g_zm[..n]).is_err()
                || env.get_float_array_region(&b_zm_arr, 0, &mut b_zm[..n]).is_err()
            {
                return 0.0;
            }
            let patch = vision::tracker::CoreRgbPatchRef {
                width: pw as usize,
                height: ph as usize,
                weights: &weights[..n],
                total_weight,
                r_zm: &r_zm[..n],
                g_zm: &g_zm[..n],
                b_zm: &b_zm[..n],
                energy,
            };
            let guard = match unsafe { env.get_array_elements_critical(&pixels, ReleaseMode::NoCopyBack) } {
                Ok(g) => g,
                Err(_) => return 0.0,
            };
            return vision::tracker::score_core_rgb_ncc(
                &guard,
                fw as usize,
                fh as usize,
                &patch,
                left,
                top,
                win_w,
                win_h,
            );
        }

        let weights = match read_opt_float_array(&env, &weights_arr) {
            Some(v) => v,
            None => return 0.0,
        };
        let r_zm = match read_opt_float_array(&env, &r_zm_arr) {
            Some(v) => v,
            None => return 0.0,
        };
        let g_zm = match read_opt_float_array(&env, &g_zm_arr) {
            Some(v) => v,
            None => return 0.0,
        };
        let b_zm = match read_opt_float_array(&env, &b_zm_arr) {
            Some(v) => v,
            None => return 0.0,
        };
        let patch = vision::tracker::CoreRgbPatchRef {
            width: pw as usize,
            height: ph as usize,
            weights: &weights,
            total_weight,
            r_zm: &r_zm,
            g_zm: &g_zm,
            b_zm: &b_zm,
            energy,
        };
        let guard = match unsafe { env.get_array_elements_critical(&pixels, ReleaseMode::NoCopyBack) } {
            Ok(g) => g,
            Err(_) => return 0.0,
        };
        vision::tracker::score_core_rgb_ncc(
            &guard,
            fw as usize,
            fh as usize,
            &patch,
            left,
            top,
            win_w,
            win_h,
        )
    }))
    .unwrap_or(0.0)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeScoreColorWindow<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JIntArray<'local>,
    fw: jint,
    fh: jint,
    fg_weight_arr: JFloatArray<'local>,
    sqrt_fg_distinct_arr: JFloatArray<'local>,
    expected_fg_density: jfloat,
    left: jint,
    top: jint,
    win_w: jint,
    win_h: jint,
) -> jdouble {
    catch_unwind(AssertUnwindSafe(|| {
        if pixels.is_null() || fw <= 0 || fh <= 0 || win_w < 6 || win_h < 6 {
            return 0.0;
        }
        let fg_weight = match read_fixed_120_floats(&env, &fg_weight_arr) {
            Some(v) => v,
            None => return 0.0,
        };
        let sqrt_fg_distinct = match read_fixed_120_floats(&env, &sqrt_fg_distinct_arr) {
            Some(v) => v,
            None => return 0.0,
        };
        let guard = match unsafe { env.get_array_elements_critical(&pixels, ReleaseMode::NoCopyBack) } {
            Ok(g) => g,
            Err(_) => return 0.0,
        };
        vision::tracker::score_color_window(
            &guard,
            fw as usize,
            fh as usize,
            &fg_weight,
            &sqrt_fg_distinct,
            expected_fg_density,
            left,
            top,
            win_w,
            win_h,
        )
    }))
    .unwrap_or(0.0)
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeFindHybridInBounds<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    pixels: JIntArray<'local>,
    fw: jint,
    fh: jint,
    sig_w: jint,
    sig_h: jint,
    fg_weight_arr: JFloatArray<'local>,
    sqrt_fg_distinct_arr: JFloatArray<'local>,
    expected_fg_density: jfloat,
    has_chromatic_signature: jboolean,
    // Core patch (normal)
    cp_w: jint,
    cp_h: jint,
    cp_weights: JFloatArray<'local>,
    cp_total_weight: jfloat,
    cp_r_zm: JFloatArray<'local>,
    cp_g_zm: JFloatArray<'local>,
    cp_b_zm: JFloatArray<'local>,
    cp_energy: jdouble,
    // Core patch (mirrored)
    mp_w: jint,
    mp_h: jint,
    mp_weights: JFloatArray<'local>,
    mp_total_weight: jfloat,
    mp_r_zm: JFloatArray<'local>,
    mp_g_zm: JFloatArray<'local>,
    mp_b_zm: JFloatArray<'local>,
    mp_energy: jdouble,
    // Optional live patch (lp_w <= 0 when absent)
    lp_w: jint,
    lp_h: jint,
    lp_weights: JFloatArray<'local>,
    lp_total_weight: jfloat,
    lp_r_zm: JFloatArray<'local>,
    lp_g_zm: JFloatArray<'local>,
    lp_b_zm: JFloatArray<'local>,
    lp_energy: jdouble,
    // Optional motion field (has_motion == JNI_FALSE when absent)
    has_motion: jboolean,
    m_region_left: jint,
    m_region_top: jint,
    m_cell_size: jint,
    m_grid_w: jint,
    m_grid_h: jint,
    m_is_global_pan: jboolean,
    m_integral_arr: JIntArray<'local>,
    // Search bounds & flags
    threshold: jdouble,
    r_left: jint,
    r_top: jint,
    r_right: jint,
    r_bottom: jint,
    scales_arr: JDoubleArray<'local>,
    match_mirror_x: jboolean,
    prioritize_motion: jboolean,
    require_moving_blob: jboolean,
) -> jdoubleArray {
    catch_unwind(AssertUnwindSafe(|| {
        if pixels.is_null() || fw < 8 || fh < 8 || sig_w <= 0 || sig_h <= 0 {
            return std::ptr::null_mut();
        }
        let fg_weight = match read_fixed_120_floats(&env, &fg_weight_arr) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let sqrt_fg_distinct = match read_fixed_120_floats(&env, &sqrt_fg_distinct_arr) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let scales = match read_opt_double_array(&env, &scales_arr) {
            Some(v) if !v.is_empty() => v,
            _ => return std::ptr::null_mut(),
        };

        let cp_w_v = match read_opt_float_array(&env, &cp_weights) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let cp_r_v = match read_opt_float_array(&env, &cp_r_zm) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let cp_g_v = match read_opt_float_array(&env, &cp_g_zm) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let cp_b_v = match read_opt_float_array(&env, &cp_b_zm) {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let core_patch = vision::tracker::CoreRgbPatchRef {
            width: cp_w.max(0) as usize,
            height: cp_h.max(0) as usize,
            weights: &cp_w_v,
            total_weight: cp_total_weight,
            r_zm: &cp_r_v,
            g_zm: &cp_g_v,
            b_zm: &cp_b_v,
            energy: cp_energy,
        };

        let mp_w_v = read_opt_float_array(&env, &mp_weights).unwrap_or_default();
        let mp_r_v = read_opt_float_array(&env, &mp_r_zm).unwrap_or_default();
        let mp_g_v = read_opt_float_array(&env, &mp_g_zm).unwrap_or_default();
        let mp_b_v = read_opt_float_array(&env, &mp_b_zm).unwrap_or_default();
        let core_patch_mirrored = vision::tracker::CoreRgbPatchRef {
            width: mp_w.max(0) as usize,
            height: mp_h.max(0) as usize,
            weights: &mp_w_v,
            total_weight: mp_total_weight,
            r_zm: &mp_r_v,
            g_zm: &mp_g_v,
            b_zm: &mp_b_v,
            energy: mp_energy,
        };

        let lp_w_v = if lp_w > 0 && lp_h > 0 {
            read_opt_float_array(&env, &lp_weights)
        } else {
            None
        };
        let lp_r_v = if lp_w_v.is_some() {
            read_opt_float_array(&env, &lp_r_zm)
        } else {
            None
        };
        let lp_g_v = if lp_r_v.is_some() {
            read_opt_float_array(&env, &lp_g_zm)
        } else {
            None
        };
        let lp_b_v = if lp_g_v.is_some() {
            read_opt_float_array(&env, &lp_b_zm)
        } else {
            None
        };
        let live_patch_storage = match (&lp_w_v, &lp_r_v, &lp_g_v, &lp_b_v) {
            (Some(w), Some(r), Some(g), Some(b)) => Some(vision::tracker::CoreRgbPatchRef {
                width: lp_w as usize,
                height: lp_h as usize,
                weights: w,
                total_weight: lp_total_weight,
                r_zm: r,
                g_zm: g,
                b_zm: b,
                energy: lp_energy,
            }),
            _ => None,
        };

        let m_int_v = if has_motion != JNI_FALSE && m_is_global_pan == JNI_FALSE {
            read_opt_int_array(&env, &m_integral_arr)
        } else {
            None
        };
        let motion_storage = if has_motion != JNI_FALSE {
            Some(vision::tracker::MotionFieldRef {
                region_left: m_region_left,
                region_top: m_region_top,
                cell_size: m_cell_size,
                grid_w: m_grid_w,
                grid_h: m_grid_h,
                is_global_camera_motion: m_is_global_pan != JNI_FALSE,
                integral: m_int_v.as_deref().unwrap_or(&[]),
            })
        } else {
            None
        };

        let result = {
            let guard =
                match unsafe { env.get_array_elements_critical(&pixels, ReleaseMode::NoCopyBack) } {
                    Ok(g) => g,
                    Err(_) => return std::ptr::null_mut(),
                };
            vision::tracker::find_hybrid_in_bounds(
                &guard,
                fw as usize,
                fh as usize,
                sig_w,
                sig_h,
                &fg_weight,
                &sqrt_fg_distinct,
                expected_fg_density,
                has_chromatic_signature != JNI_FALSE,
                &core_patch,
                &core_patch_mirrored,
                live_patch_storage.as_ref(),
                motion_storage.as_ref(),
                threshold,
                r_left,
                r_top,
                r_right,
                r_bottom,
                &scales,
                match_mirror_x != JNI_FALSE,
                prioritize_motion != JNI_FALSE,
                require_moving_blob != JNI_FALSE,
            )
        };

        let res = match result {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let out_arr: [f64; 12] = [
            if res.has_hit { 1.0 } else { 0.0 },
            res.box_left as f64,
            res.box_top as f64,
            res.box_w as f64,
            res.box_h as f64,
            res.combined,
            res.used_scale,
            res.color_score,
            res.struct_score,
            res.motion_ratio,
            if res.evaluated_any { 1.0 } else { 0.0 },
            res.max_combined_seen,
        ];
        let jarr = match env.new_double_array(out_arr.len() as i32) {
            Ok(a) => a,
            Err(_) => return std::ptr::null_mut(),
        };
        if env.set_double_array_region(&jarr, 0, &out_arr).is_err() {
            return std::ptr::null_mut();
        }
        jarr.into_raw()
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeRgbaBufferToArgb<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    rgba_direct_buffer: JByteBuffer<'local>,
    buffer_limit: jint,
    width: jint,
    height: jint,
    pixel_stride: jint,
    row_stride: jint,
    force_opaque: jboolean,
    dst_argb: JIntArray<'local>,
) -> jboolean {
    catch_unwind(AssertUnwindSafe(|| {
        if rgba_direct_buffer.is_null()
            || dst_argb.is_null()
            || width <= 0
            || height <= 0
            || pixel_stride < 4
            || row_stride <= 0
            || buffer_limit <= 0
        {
            return JNI_FALSE;
        }
        let ptr = match env.get_direct_buffer_address(&rgba_direct_buffer) {
            Ok(p) if !p.is_null() => p,
            _ => return JNI_FALSE,
        };
        let cap = match env.get_direct_buffer_capacity(&rgba_direct_buffer) {
            Ok(c) if c > 0 => c,
            _ => return JNI_FALSE,
        };
        let valid_len = (buffer_limit as usize).min(cap);
        if valid_len == 0 {
            return JNI_FALSE;
        }
        let src_slice = unsafe { std::slice::from_raw_parts(ptr as *const u8, valid_len) };

        let dst_guard =
            match unsafe { env.get_array_elements_critical(&dst_argb, ReleaseMode::CopyBack) } {
                Ok(g) => g,
                Err(_) => return JNI_FALSE,
            };
        let dst_slice = unsafe { std::slice::from_raw_parts_mut(dst_guard.as_ptr(), dst_guard.len()) };

        let ok = vision::capture::rgba_buffer_to_argb(
            src_slice,
            width as usize,
            height as usize,
            pixel_stride as usize,
            row_stride as usize,
            force_opaque != JNI_FALSE,
            dst_slice,
        );
        if ok { JNI_TRUE } else { JNI_FALSE }
    }))
    .unwrap_or(JNI_FALSE)
}

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeDownsampleArgb<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    src_pixels: JIntArray<'local>,
    src_w: jint,
    src_h: jint,
    dst_w: jint,
    dst_h: jint,
) -> jintArray {
    catch_unwind(AssertUnwindSafe(|| {
        if src_pixels.is_null() || src_w <= 0 || src_h <= 0 || dst_w <= 0 || dst_h <= 0 {
            return std::ptr::null_mut();
        }
        let computed = {
            let guard =
                match unsafe { env.get_array_elements_critical(&src_pixels, ReleaseMode::NoCopyBack) }
                {
                    Ok(g) => g,
                    Err(_) => return std::ptr::null_mut(),
                };
            vision::capture::downsample_argb(
                &guard,
                src_w as usize,
                src_h as usize,
                dst_w as usize,
                dst_h as usize,
            )
        };
        let out_vec = match computed {
            Some(v) => v,
            None => return std::ptr::null_mut(),
        };
        let jarr = match env.new_int_array(out_vec.len() as i32) {
            Ok(a) => a,
            Err(_) => return std::ptr::null_mut(),
        };
        if env.set_int_array_region(&jarr, 0, &out_vec).is_err() {
            return std::ptr::null_mut();
        }
        jarr.into_raw()
    }))
    .unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn self_test_checksum_is_deterministic() {
        assert_eq!(self_test_checksum(10, 7), 10 * 31 + 7 + 0x574A);
        assert_eq!(
            self_test_checksum(-5, 42),
            (-5i32).wrapping_mul(31).wrapping_add(42).wrapping_add(0x574A)
        );
    }

    #[test]
    fn version_string_has_expected_prefix() {
        assert!(NATIVE_CORE_VERSION.starts_with("wjust-core-rust/"));
    }
}
