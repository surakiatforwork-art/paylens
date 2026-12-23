use jni_sys::{
    JNIEnv, jobject as JByteBuffer, jclass as JClass, jbyteArray as JByteArray,
    jintArray as JIntArray, jint as JInt, jfloat as JFloat, jboolean as JBoolean,
    JNI_FALSE, JNI_TRUE,
};

type JNIEnvPtr = *mut JNIEnv;

// Only borrow the camera plane during the current synchronous JNI invocation.
// Use named JNI bindings for both ABIs, never handwritten table offsets.
unsafe fn get_direct_slice<'a>(env: JNIEnvPtr, buf: JByteBuffer, width: i32, height: i32,
                               stride: i32) -> Option<&'a [u8]> {
    if buf.is_null() || width <= 0 || height <= 0 || stride < width { return None; }
    let table = (*env.as_ref()?).as_ref()?;
    let needed = (height as usize - 1).checked_mul(stride as usize)?.checked_add(width as usize)?;
    let capacity = table.GetDirectBufferCapacity?(env, buf);
    if capacity < needed as i64 || needed > isize::MAX as usize { return None; }
    let addr = table.GetDirectBufferAddress?(env, buf);
    if addr.is_null() { return None; }
    Some(std::slice::from_raw_parts(addr.cast(), needed))
}

unsafe fn fits(env: JNIEnvPtr, arr: jni_sys::jarray, n: usize) -> bool {
    if env.is_null() || arr.is_null() || n == 0 || n > i32::MAX as usize { return false; }
    let Some(table) = (*env).as_ref() else { return false; };
    table.GetArrayLength.is_some_and(|len| len(env, arr) >= n as i32)
}

unsafe fn set_int_array(env: JNIEnvPtr, arr: JIntArray, values: &[i32]) -> bool {
    if !fits(env, arr, values.len()) { return false; }
    let Some(set) = (**env).SetIntArrayRegion else { return false; };
    set(env, arr, 0, values.len() as JInt, values.as_ptr());
    true
}

unsafe fn set_byte_array(env: JNIEnvPtr, arr: JByteArray, values: &[u8]) -> bool {
    if !fits(env, arr, values.len()) { return false; }
    let Some(set) = (**env).SetByteArrayRegion else { return false; };
    set(env, arr, 0, values.len() as JInt, values.as_ptr().cast());
    true
}

/// Computes Laplacian variance (sharpness) and 3%/97% exposure hint in a single zero-copy pass.
/// Returns sharpness score (higher = sharper; < 18.0 is heavily motion-blurred).
#[no_mangle]
pub unsafe extern "system" fn Java_com_paylens_app_NativeSlipEngine_nativeSharpnessAndLight(
    env: JNIEnvPtr,
    _class: JClass,
    y_buffer: JByteBuffer,
    width: JInt,
    height: JInt,
    row_stride: JInt,
    out_light: JIntArray,
) -> JFloat {
    let w = width as usize;
    let h = height as usize;
    let stride = row_stride as usize;
    if w < 16 || h < 16 || stride < w {
        return 100.0;
    }
    let data = match get_direct_slice(env, y_buffer, width, height, row_stride) {
        Some(s) => s,
        _ => return 100.0,
    };

    let side = w.min(h) * 3 / 4;
    let x0 = (w - side) / 2;
    let y0 = (h - side) / 2;
    let inner_x0 = (x0 + side / 4).max(2);
    let inner_x1 = (x0 + side * 3 / 4).min(w - 2);
    let inner_y0 = (y0 + side / 4).max(2);
    let inner_y1 = (y0 + side * 3 / 4).min(h - 2);

    let mut hist = [0u32; 256];
    let mut hist_count = 0u32;
    let mut sum = 0.0f64;
    let mut sum_sq = 0.0f64;
    let mut lap_count = 0u32;

    let mut r = inner_y0;
    while r < inner_y1 {
        let row_prev = (r - 1) * stride;
        let row_curr = r * stride;
        let row_next = (r + 1) * stride;
        let mut c = inner_x0;
        while c < inner_x1 {
            let center = data[row_curr + c] as i32;
            hist[center as usize] += 1;
            hist_count += 1;

            let lap = (data[row_prev + c] as i32)
                + (data[row_next + c] as i32)
                + (data[row_curr + c - 1] as i32)
                + (data[row_curr + c + 1] as i32)
                - 4 * center;
            let lf = lap as f64;
            sum += lf;
            sum_sq += lf * lf;
            lap_count += 1;
            c += 4;
        }
        r += 4;
    }

    if hist_count > 0 {
        let percentile = |pct: u32| -> i32 {
            let target = (hist_count as u64 * pct as u64) / 100;
            let mut acc = 0u64;
            for (i, &cnt) in hist.iter().enumerate() {
                acc += cnt as u64;
                if acc >= target {
                    return i as i32;
                }
            }
            255
        };
        let low = percentile(3);
        let high = percentile(97);
        let light = if high < 95 {
            1
        } else if low > 165 && high >= 230 {
            -1
        } else {
            0
        };
        set_int_array(env, out_light, &[light]);
    }

    if lap_count == 0 {
        return 100.0;
    }
    let mean = sum / lap_count as f64;
    ((sum_sq / lap_count as f64) - mean * mean).max(0.0) as JFloat
}

/// Zero-copy center Y-plane extractor with adaptive contrast stretch + light unsharp mask.
/// Writes [light, low, high] into out_stats and fills out_luma (size = side * side).
#[no_mangle]
pub unsafe extern "system" fn Java_com_paylens_app_NativeSlipEngine_nativePrepareCenterLuma(
    env: JNIEnvPtr,
    _class: JClass,
    y_buffer: JByteBuffer,
    width: JInt,
    height: JInt,
    row_stride: JInt,
    enhance: JBoolean,
    out_luma: JByteArray,
    out_stats: JIntArray,
) -> JBoolean {
    let w = width as usize;
    let h = height as usize;
    let stride = row_stride as usize;
    if w < 32 || h < 32 || stride < w {
        return JNI_FALSE;
    }
    let data = match get_direct_slice(env, y_buffer, width, height, row_stride) {
        Some(s) => s,
        _ => return JNI_FALSE,
    };

    let side = w.min(h) * 3 / 4;
    let x0 = (w - side) / 2;
    let y0 = (h - side) / 2;
    let mut crop = vec![0u8; side * side];
    for r in 0..side {
        let src_off = (y0 + r) * stride + x0;
        crop[r * side..(r + 1) * side].copy_from_slice(&data[src_off..src_off + side]);
    }

    let mut hist = [0u32; 256];
    let mut samples = 0u32;
    let mut r = side / 4;
    while r < side * 3 / 4 {
        let mut c = side / 4;
        while c < side * 3 / 4 {
            hist[crop[r * side + c] as usize] += 1;
            samples += 1;
            c += 4;
        }
        r += 4;
    }
    let pct = |p: u32| -> i32 {
        let target = (samples as u64 * p as u64) / 100;
        let mut acc = 0u64;
        for (i, &cnt) in hist.iter().enumerate() {
            acc += cnt as u64;
            if acc >= target {
                return i as i32;
            }
        }
        255
    };
    let low = pct(3);
    let high = pct(97);
    let light = if high < 95 {
        1
    } else if low > 165 && high >= 230 {
        -1
    } else {
        0
    };
    if !set_int_array(env, out_stats, &[light, low, high]) { return JNI_FALSE; }

    if enhance != 0 && (8..=115).contains(&(high - low)) {
        let gain = (225.0f32 / (high - low) as f32).min(12.0);
        let mid = (high + low) as f32 * 0.5;
        let mut lut = [0u8; 256];
        for (i, slot) in lut.iter_mut().enumerate() {
            let v = 128.0 + (i as f32 - mid) * gain;
            *slot = v.clamp(0.0, 255.0) as u8;
        }
        for px in &mut crop {
            *px = lut[*px as usize];
        }
        // Light 3x3 unsharp pass on stretched crop to crisp up blurry Mini-QR modules
        let mut sharp = crop.clone();
        for rr in 1..side - 1 {
            let row_u = (rr - 1) * side;
            let row_c = rr * side;
            let row_d = (rr + 1) * side;
            for cc in 1..side - 1 {
                let c_val = crop[row_c + cc] as i32;
                let nbr = (crop[row_u + cc] as i32
                    + crop[row_d + cc] as i32
                    + crop[row_c + cc - 1] as i32
                    + crop[row_c + cc + 1] as i32)
                    >> 2;
                let v = c_val + ((c_val - nbr) >> 1);
                sharp[row_c + cc] = v.clamp(0, 255) as u8;
            }
        }
        crop = sharp;
    }

    if set_byte_array(env, out_luma, &crop) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

/// Crops an upright rectangle directly from the raw rotated Y-plane into an ARGB_8888 IntArray
/// for ultra-fast QR-anchored ML Kit OCR without converting or rotating the full camera frame.
#[no_mangle]
pub unsafe extern "system" fn Java_com_paylens_app_NativeSlipEngine_nativeCropUprightGrayToArgb(
    env: JNIEnvPtr,
    _class: JClass,
    y_buffer: JByteBuffer,
    width: JInt,
    height: JInt,
    row_stride: JInt,
    rotation: JInt,
    left: JInt,
    top: JInt,
    right: JInt,
    bottom: JInt,
    out_argb: JIntArray,
) -> JBoolean {
    let w = width as usize;
    let h = height as usize;
    let stride = row_stride as usize;
    let (uw, uh) = match rotation {
        0 | 180 => (width, height),
        90 | 270 => (height, width),
        _ => return JNI_FALSE,
    };
    if left < 0 || top < 0 || right <= left || bottom <= top || right > uw || bottom > uh {
        return JNI_FALSE;
    }
    let rw = (right - left) as usize;
    let rh = (bottom - top) as usize;
    if rw == 0 || rh == 0 || w == 0 || h == 0 || stride < w {
        return JNI_FALSE;
    }
    let data = match get_direct_slice(env, y_buffer, width, height, row_stride) {
        Some(s) => s,
        _ => return JNI_FALSE,
    };

    let Some(count) = rw.checked_mul(rh) else { return JNI_FALSE; };
    if !fits(env, out_argb, count) { return JNI_FALSE; }
    let mut out = vec![0i32; count];
    let rot = ((rotation % 360) + 360) % 360;
    for dy in 0..rh {
        let uy = top as usize + dy;
        let dst_row = dy * rw;
        for dx in 0..rw {
            let ux = left as usize + dx;
            let (sx, sy) = match rot {
                90 => (uy, h.saturating_sub(1).saturating_sub(ux)),
                180 => (
                    w.saturating_sub(1).saturating_sub(ux),
                    h.saturating_sub(1).saturating_sub(uy),
                ),
                270 => (w.saturating_sub(1).saturating_sub(uy), ux),
                _ => (ux, uy),
            };
            let lum = if sx < w && sy < h {
                data[sy * stride + sx] as i32
            } else {
                255
            };
            out[dst_row + dx] = (0xFF << 24) | (lum << 16) | (lum << 8) | lum;
        }
    }

    if set_int_array(env, out_argb, &out) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}
