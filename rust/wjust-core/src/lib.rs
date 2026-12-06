pub mod crypto;

use jni::objects::{JByteArray, JClass, JString};
use jni::sys::{jboolean, jbyteArray, jint, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

pub const NATIVE_CORE_VERSION: &str = "wjust-core-rust/0.2.0";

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
