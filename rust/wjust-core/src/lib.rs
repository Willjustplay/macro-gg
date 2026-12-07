pub mod crypto;
pub mod vision;

use jni::objects::{JByteArray, JClass, JFloatArray, JIntArray, JString, ReleaseMode};
use jni::sys::{jboolean, jbyteArray, jdouble, jfloat, jfloatArray, jint, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

pub const NATIVE_CORE_VERSION: &str = "wjust-core-rust/0.3.0";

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
