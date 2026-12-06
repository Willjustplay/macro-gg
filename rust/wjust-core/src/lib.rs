use jni::objects::JClass;
use jni::sys::{jint, jstring};
use jni::JNIEnv;
use std::panic::{catch_unwind, AssertUnwindSafe};

pub const NATIVE_CORE_VERSION: &str = "wjust-core-rust/0.1.0";

/// Pure-Rust deterministic self-test checksum used to verify JNI call integrity in Fase 0.
pub fn self_test_checksum(a: i32, b: i32) -> i32 {
    a.wrapping_mul(31).wrapping_add(b).wrapping_add(0x574A)
}

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeVersion<'local>(
    env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    let result = catch_unwind(AssertUnwindSafe(|| {
        env.new_string(NATIVE_CORE_VERSION)
            .map(|s| s.into_raw())
            .unwrap_or(std::ptr::null_mut())
    }));
    result.unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_example_nativecore_WjustNativeBridge_nativeSelfTest(
    _env: JNIEnv,
    _class: JClass,
    a: jint,
    b: jint,
) -> jint {
    let result = catch_unwind(|| self_test_checksum(a, b));
    result.unwrap_or(0)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn self_test_checksum_is_deterministic() {
        assert_eq!(self_test_checksum(10, 7), 10 * 31 + 7 + 0x574A);
        assert_eq!(self_test_checksum(-5, 42), (-5i32).wrapping_mul(31).wrapping_add(42).wrapping_add(0x574A));
    }

    #[test]
    fn version_string_has_expected_prefix() {
        assert!(NATIVE_CORE_VERSION.starts_with("wjust-core-rust/"));
    }
}
