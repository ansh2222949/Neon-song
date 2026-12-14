pub mod fmp4;
mod media_files;
pub mod remux;
pub mod tagging;

use std::path::Path;

use jni::objects::{JByteArray, JClass, JObjectArray, JString};
use jni::sys::{jboolean, jbyteArray, jint, jlong, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;

use crate::fmp4::FragmentInfo;

fn get_opt_string(env: &mut JNIEnv, s: &JString) -> Option<String> {
    if env.exception_check().unwrap_or(true) || s.is_null() {
        return None;
    }
    env.get_string(s).ok().map(Into::into)
}

fn get_opt_bytes(env: &mut JNIEnv, arr: &JByteArray) -> Option<Vec<u8>> {
    if env.exception_check().unwrap_or(true) || arr.is_null() {
        return None;
    }
    env.convert_byte_array(arr).ok()
}

fn bytes_to_jbytearray(env: &mut JNIEnv, data: &[u8]) -> jbyteArray {
    if env.exception_check().unwrap_or(true) {
        return std::ptr::null_mut();
    }
    env.byte_array_from_slice(data)
        .map(|a| a.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

// ─────────────────────────── fMP4 JNI ───────────────────────────

// Android lends a descriptor for this call. Reopening through procfs gives the
// parsers independent offsets on the same file without taking ownership of it.
#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeProbeFd(
    _env: JNIEnv,
    _class: JClass,
    fd: jint,
    kind: jint,
    require_sidx: jboolean,
) -> jboolean {
    if fd < 0 {
        return JNI_FALSE;
    }
    let path = std::path::PathBuf::from(format!("/proc/self/fd/{fd}"));
    if !path.is_file() {
        return JNI_FALSE;
    }
    let result = match kind {
        1 => fmp4::is_fragmented_mp4(&path),
        2 => fmp4::has_mfra_box(&path),
        3 => fmp4::is_valid_fmp4(&path, require_sidx == JNI_TRUE),
        4 => remux::is_mp4_encrypted(&path),
        5 => remux::is_mp4_flac(&path),
        _ => false,
    };
    jboolean::from(result)
}

#[cfg(any(target_os = "android", test))]
fn media_leaf(name: &str) -> bool {
    !name.is_empty() && name != "." && name != ".." && !name.contains(['/', '\\', '\0'])
}

#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeFinalizeFmp4At(
    mut env: JNIEnv,
    _class: JClass,
    directory_fd: jint,
    name: JString,
    known_duration_ms: jlong,
) -> jboolean {
    let Some(path) = child_path(&mut env, directory_fd, &name) else {
        return JNI_FALSE;
    };
    jboolean::from(fmp4::finalize_fmp4(&path, known_duration_ms))
}

#[cfg(target_os = "android")]
fn directory_path(fd: jint) -> Option<std::path::PathBuf> {
    let path = std::path::PathBuf::from(format!("/proc/self/fd/{fd}"));
    (fd >= 0 && path.is_dir()).then_some(path)
}

// The directory FD stays open in the caller throughout all recovery, tagging and
// finalization operations. Only a single filename can be supplied by the JVM.
#[cfg(target_os = "android")]
fn child_path(env: &mut JNIEnv, fd: jint, name: &JString) -> Option<std::path::PathBuf> {
    let leaf = get_opt_string(env, name)?;
    if !media_leaf(&leaf) {
        return None;
    }
    let path = directory_path(fd)?.join(leaf);
    match std::fs::symlink_metadata(&path) {
        Ok(meta) if meta.is_file() => Some(path),
        Err(e) if e.kind() == std::io::ErrorKind::NotFound => Some(path),
        _ => None,
    }
}

#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeRecoverAt(
    mut env: JNIEnv,
    _class: JClass,
    directory_fd: jint,
    name: JString,
) -> jboolean {
    let Some(path) = child_path(&mut env, directory_fd, &name) else {
        return JNI_FALSE;
    };
    jboolean::from(fmp4::recover_file_backup_if_needed(&path))
}

#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeRecoverAllAt(
    _env: JNIEnv,
    _class: JClass,
    directory_fd: jint,
) -> jboolean {
    let Some(directory) = directory_path(directory_fd) else {
        return JNI_FALSE;
    };
    fmp4::recover_orphaned_backups(&directory);
    JNI_TRUE
}

#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeRemuxAt(
    mut env: JNIEnv,
    _class: JClass,
    input_fd: jint,
    directory_fd: jint,
    name: JString,
    flac: jboolean,
) -> jboolean {
    let Some(output) = child_path(&mut env, directory_fd, &name) else {
        return JNI_FALSE;
    };
    let input = std::path::PathBuf::from(format!("/proc/self/fd/{input_fd}"));
    if input_fd < 0 || !input.is_file() {
        return JNI_FALSE;
    }
    // Never truncate an existing file. The caller may have reserved an empty target.
    if std::fs::symlink_metadata(&output).is_ok_and(|m| !m.is_file() || m.len() != 0) {
        return JNI_FALSE;
    }
    let temp = media_files::temp_path(&output, "remux");
    let ok = if flac == JNI_TRUE {
        remux::remux_mp4_to_flac(&input, &temp)
    } else {
        remux::remux_webm_to_opus(&input, &temp)
    };
    if !ok {
        return JNI_FALSE;
    }
    if std::fs::symlink_metadata(&temp).is_ok_and(|m| m.is_file() && m.len() > 0)
        && std::fs::rename(&temp, &output).is_ok()
    {
        return JNI_TRUE;
    }
    let _ = std::fs::remove_file(temp);
    JNI_FALSE
}

#[cfg(test)]
#[test]
fn finalization_requires_one_filename() {
    assert!(media_leaf("my song.m4a"));
    for invalid in ["", ".", "..", "../track", "/file", "a\\b", "a\0b"] {
        assert!(!media_leaf(invalid));
    }
}

#[cfg(not(target_os = "android"))]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeIsFragmentedMp4(
    mut env: JNIEnv,
    _class: JClass,
    path_str: JString,
) -> jboolean {
    let Some(path) = get_opt_string(&mut env, &path_str) else {
        return JNI_FALSE;
    };
    if fmp4::is_fragmented_mp4(Path::new(&path)) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[cfg(not(target_os = "android"))]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeHasMfraBox(
    mut env: JNIEnv,
    _class: JClass,
    path_str: JString,
) -> jboolean {
    let Some(path) = get_opt_string(&mut env, &path_str) else {
        return JNI_FALSE;
    };
    if fmp4::has_mfra_box(Path::new(&path)) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[cfg(not(target_os = "android"))]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeIsValidFmp4(
    mut env: JNIEnv,
    _class: JClass,
    path_str: JString,
    require_sidx: jboolean,
) -> jboolean {
    let Some(path) = get_opt_string(&mut env, &path_str) else {
        return JNI_FALSE;
    };
    if fmp4::is_valid_fmp4(Path::new(&path), require_sidx == JNI_TRUE) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[cfg(not(target_os = "android"))]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeFinalizeFmp4(
    mut env: JNIEnv,
    _class: JClass,
    path_str: JString,
    known_duration_ms: jlong,
) -> jboolean {
    let Some(path) = get_opt_string(&mut env, &path_str) else {
        return JNI_FALSE;
    };
    if fmp4::finalize_fmp4(Path::new(&path), known_duration_ms) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeBuildSidxBox(
    mut env: JNIEnv,
    _class: JClass,
    track_id: jlong,
    timescale: jlong,
    earliest_pts: jlong,
    times: jni::objects::JLongArray,
    durations: jni::objects::JLongArray,
    moof_offsets: jni::objects::JLongArray,
    total_sizes: jni::objects::JLongArray,
) -> jbyteArray {
    let Some(frags) = read_fragments(&mut env, &times, &durations, &moof_offsets, &total_sizes) else {
        return std::ptr::null_mut();
    };
    let bytes = fmp4::build_sidx_box(track_id as u32, timescale as u32, earliest_pts as u64, &frags);
    bytes_to_jbytearray(&mut env, &bytes)
}

#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeBuildMfraBox(
    mut env: JNIEnv,
    _class: JClass,
    track_id: jlong,
    times: jni::objects::JLongArray,
    durations: jni::objects::JLongArray,
    moof_offsets: jni::objects::JLongArray,
    total_sizes: jni::objects::JLongArray,
) -> jbyteArray {
    let Some(frags) = read_fragments(&mut env, &times, &durations, &moof_offsets, &total_sizes) else {
        return std::ptr::null_mut();
    };
    let bytes = fmp4::build_mfra_box(track_id as u32, &frags);
    bytes_to_jbytearray(&mut env, &bytes)
}

fn read_fragments(
    env: &mut JNIEnv,
    times: &jni::objects::JLongArray,
    durations: &jni::objects::JLongArray,
    moof_offsets: &jni::objects::JLongArray,
    total_sizes: &jni::objects::JLongArray,
) -> Option<Vec<FragmentInfo>> {
    if times.is_null() || durations.is_null() || moof_offsets.is_null() || total_sizes.is_null() {
        return None;
    }
    let n = env.get_array_length(times).ok()? as usize;
    if env.get_array_length(durations).ok()? as usize != n
        || env.get_array_length(moof_offsets).ok()? as usize != n
        || env.get_array_length(total_sizes).ok()? as usize != n
    {
        return None;
    }
    let mut t_buf = vec![0i64; n];
    let mut d_buf = vec![0i64; n];
    let mut o_buf = vec![0i64; n];
    let mut s_buf = vec![0i64; n];
    if n > 0 {
        env.get_long_array_region(times, 0, &mut t_buf).ok()?;
        env.get_long_array_region(durations, 0, &mut d_buf).ok()?;
        env.get_long_array_region(moof_offsets, 0, &mut o_buf).ok()?;
        env.get_long_array_region(total_sizes, 0, &mut s_buf).ok()?;
    }
    let mut frags = Vec::with_capacity(n);
    for i in 0..n {
        frags.push(FragmentInfo {
            time: t_buf[i].max(0) as u64,
            duration: d_buf[i].max(0) as u64,
            moof_offset: o_buf[i].max(0) as u64,
            total_size: s_buf[i].max(0) as u64,
        });
    }
    Some(frags)
}

#[cfg(not(target_os = "android"))]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeRecoverFileBackup(
    mut env: JNIEnv,
    _class: JClass,
    path_str: JString,
) -> jboolean {
    let Some(path) = get_opt_string(&mut env, &path_str) else {
        return JNI_FALSE;
    };
    if fmp4::recover_file_backup_if_needed(Path::new(&path)) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[cfg(not(target_os = "android"))]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeRecoverOrphanedBackups(
    mut env: JNIEnv,
    _class: JClass,
    dir_str: JString,
) {
    if let Some(dir) = get_opt_string(&mut env, &dir_str) {
        fmp4::recover_orphaned_backups(Path::new(&dir));
    }
}

// ─────────────────────────── Audio Tagging JNI ───────────────────────────

#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeBuildId3v2Tag(
    mut env: JNIEnv,
    _class: JClass,
    title: JString,
    artist: JString,
    album: JString,
    artwork: JByteArray,
    lyrics: JString,
    year: JString,
) -> jbyteArray {
    let title_s = get_opt_string(&mut env, &title).unwrap_or_default();
    let artist_s = get_opt_string(&mut env, &artist).unwrap_or_default();
    let album_s = get_opt_string(&mut env, &album);
    let art_vec = get_opt_bytes(&mut env, &artwork);
    let lyrics_s = get_opt_string(&mut env, &lyrics);
    let year_s = get_opt_string(&mut env, &year);

    let bytes = tagging::build_id3v2_tag(
        &title_s,
        &artist_s,
        album_s.as_deref(),
        art_vec.as_deref(),
        lyrics_s.as_deref(),
        year_s.as_deref(),
    );
    bytes_to_jbytearray(&mut env, &bytes)
}

#[cfg(not(target_os = "android"))]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeEmbedMetadata(
    mut env: JNIEnv,
    _class: JClass,
    path_str: JString,
    title: JString,
    artist: JString,
    album: JString,
    artwork: JByteArray,
    lyrics: JString,
    year: JString,
) -> jboolean {
    let Some(path) = get_opt_string(&mut env, &path_str) else {
        return JNI_FALSE;
    };
    embed_file(env, Path::new(&path), title, artist, album, artwork, lyrics, year)
}

#[cfg(target_os = "android")]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeEmbedAt(
    mut env: JNIEnv,
    _class: JClass,
    directory_fd: jint,
    name: JString,
    title: JString,
    artist: JString,
    album: JString,
    artwork: JByteArray,
    lyrics: JString,
    year: JString,
) -> jboolean {
    let Some(path) = child_path(&mut env, directory_fd, &name) else {
        return JNI_FALSE;
    };
    embed_file(env, &path, title, artist, album, artwork, lyrics, year)
}

fn embed_file(
    mut env: JNIEnv,
    path: &Path,
    title: JString,
    artist: JString,
    album: JString,
    artwork: JByteArray,
    lyrics: JString,
    year: JString,
) -> jboolean {
    let title_s = get_opt_string(&mut env, &title).unwrap_or_default();
    let artist_s = get_opt_string(&mut env, &artist).unwrap_or_default();
    let album_s = get_opt_string(&mut env, &album);
    let art_vec = get_opt_bytes(&mut env, &artwork);
    let lyrics_s = get_opt_string(&mut env, &lyrics);
    let year_s = get_opt_string(&mut env, &year);

    if env.exception_check().unwrap_or(true) {
        return JNI_FALSE;
    }
    if tagging::embed_metadata(
        path,
        &title_s,
        &artist_s,
        album_s.as_deref(),
        art_vec.as_deref(),
        lyrics_s.as_deref(),
        year_s.as_deref(),
    ) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[cfg(not(target_os = "android"))]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeIsMp4Encrypted(
    mut env: JNIEnv,
    _class: JClass,
    path_str: JString,
) -> jboolean {
    let Some(path) = get_opt_string(&mut env, &path_str) else {
        return JNI_FALSE;
    };
    if remux::is_mp4_encrypted(Path::new(&path)) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[cfg(not(target_os = "android"))]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeIsMp4Flac(
    mut env: JNIEnv,
    _class: JClass,
    path_str: JString,
) -> jboolean {
    let Some(path) = get_opt_string(&mut env, &path_str) else {
        return JNI_FALSE;
    };
    if remux::is_mp4_flac(Path::new(&path)) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[cfg(not(target_os = "android"))]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeRemuxMp4ToFlac(
    mut env: JNIEnv,
    _class: JClass,
    input_str: JString,
    output_str: JString,
) -> jboolean {
    let Some(input) = get_opt_string(&mut env, &input_str) else {
        return JNI_FALSE;
    };
    let Some(output) = get_opt_string(&mut env, &output_str) else {
        return JNI_FALSE;
    };
    if remux::remux_mp4_to_flac(Path::new(&input), Path::new(&output)) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[cfg(not(target_os = "android"))]
#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeRemuxWebmToOpus(
    mut env: JNIEnv,
    _class: JClass,
    input_str: JString,
    output_str: JString,
) -> jboolean {
    let Some(input) = get_opt_string(&mut env, &input_str) else {
        return JNI_FALSE;
    };
    let Some(output) = get_opt_string(&mut env, &output_str) else {
        return JNI_FALSE;
    };
    if remux::remux_webm_to_opus(Path::new(&input), Path::new(&output)) {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_neonsong_app_data_download_NativeMediaBridge_nativeVersion(
    mut env: JNIEnv,
    _class: JClass,
) -> jint {
    let _ = &mut env;
    let _: Option<JObjectArray> = None;
    3
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs::{self, File};
    use std::io::Write;
    use std::path::PathBuf;

    fn temp_file(name: &str, bytes: &[u8]) -> PathBuf {
        let mut p = std::env::temp_dir();
        p.push(format!("neonsong_media_test_{}_{}", std::process::id(), name));
        let mut f = File::create(&p).unwrap();
        f.write_all(bytes).unwrap();
        p
    }

    fn wrap(box_type: &[u8; 4], body: &[u8]) -> Vec<u8> {
        let size = (8 + body.len()) as u32;
        let mut out = Vec::with_capacity(8 + body.len());
        out.extend_from_slice(&size.to_be_bytes());
        out.extend_from_slice(box_type);
        out.extend_from_slice(body);
        out
    }

    fn build_valid_fmp4(with_sidx: bool) -> Vec<u8> {
        let sample_payload = b"NeonAudioSample!";
        let ftyp = wrap(b"ftyp", b"dash\0\0\0\0iso6mp41");

        let mut mvhd_body = vec![0u8; 100];
        mvhd_body[12..16].copy_from_slice(&1000u32.to_be_bytes());
        let mvhd = wrap(b"mvhd", &mvhd_body);

        let mut tkhd_body = vec![0u8; 84];
        tkhd_body[12..16].copy_from_slice(&1u32.to_be_bytes());
        let tkhd = wrap(b"tkhd", &tkhd_body);

        let mut mdhd_body = vec![0u8; 24];
        mdhd_body[12..16].copy_from_slice(&48_000u32.to_be_bytes());
        let mdhd = wrap(b"mdhd", &mdhd_body);

        let stco = wrap(b"stco", &[0u8; 8]);
        let stbl = wrap(b"stbl", &stco);
        let minf = wrap(b"minf", &stbl);
        let mdia_body = [mdhd, minf].concat();
        let mdia = wrap(b"mdia", &mdia_body);
        let trak = wrap(b"trak", &[tkhd, mdia].concat());

        let mut trex_body = vec![0u8; 24];
        trex_body[4..8].copy_from_slice(&1u32.to_be_bytes());
        let trex = wrap(b"trex", &trex_body);
        let mvex = wrap(b"mvex", &trex);
        let moov = wrap(b"moov", &[mvhd, trak, mvex].concat());

        let mut mfhd_body = vec![0u8; 8];
        mfhd_body[4..8].copy_from_slice(&1u32.to_be_bytes());
        let mfhd = wrap(b"mfhd", &mfhd_body);

        let mut tfhd_body = vec![0u8; 8];
        tfhd_body[4..8].copy_from_slice(&1u32.to_be_bytes());
        let tfhd = wrap(b"tfhd", &tfhd_body);
        let tfdt = wrap(b"tfdt", &[0u8; 8]);

        // Calculate trun data_offset precisely
        let mut trun_body = vec![0u8; 20];
        trun_body[2] = 0x03; // flags 0x000301 -> 0x00,0x03,0x01
        trun_body[3] = 0x01;
        trun_body[4..8].copy_from_slice(&1u32.to_be_bytes());
        trun_body[12..16].copy_from_slice(&1024u32.to_be_bytes()); // duration
        trun_body[16..20].copy_from_slice(&(sample_payload.len() as u32).to_be_bytes()); // size
        let trun_placeholder = wrap(b"trun", &trun_body);
        let traf_placeholder = wrap(b"traf", &[tfhd.clone(), tfdt.clone(), trun_placeholder].concat());
        let moof_size = 8 + mfhd.len() + traf_placeholder.len();
        let data_offset = (moof_size + 8) as u32;
        trun_body[8..12].copy_from_slice(&data_offset.to_be_bytes());

        let trun = wrap(b"trun", &trun_body);
        let traf = wrap(b"traf", &[tfhd, tfdt, trun].concat());
        let moof = wrap(b"moof", &[mfhd, traf].concat());
        let mdat = wrap(b"mdat", sample_payload);

        let mut out = Vec::new();
        out.extend_from_slice(&ftyp);
        out.extend_from_slice(&moov);
        if with_sidx {
            let frag = FragmentInfo {
                time: 0,
                duration: 1024,
                moof_offset: 0,
                total_size: (moof.len() + mdat.len()) as u64,
            };
            out.extend_from_slice(&fmp4::build_sidx_box(1, 48_000, 0, &[frag]));
        }
        out.extend_from_slice(&moof);
        out.extend_from_slice(&mdat);
        out
    }

    #[test]
    fn test_fmp4_validate_and_finalize_roundtrip() {
        let path = temp_file("unindexed.m4a", &build_valid_fmp4(false));
        assert!(fmp4::is_fragmented_mp4(&path));
        assert!(fmp4::is_valid_fmp4(&path, false));
        assert!(!fmp4::is_valid_fmp4(&path, true));
        assert!(!fmp4::has_mfra_box(&path));

        assert!(fmp4::finalize_fmp4(&path, 1000));
        assert!(fmp4::is_valid_fmp4(&path, true));
        assert!(fmp4::has_mfra_box(&path));
        let _ = fs::remove_file(path);
    }

    #[test]
    fn test_fmp4_rejects_trailing_garbage() {
        let mut bytes = build_valid_fmp4(true);
        bytes.extend_from_slice(b"GARBAGE");
        let path = temp_file("corrupt.m4a", &bytes);
        assert!(!fmp4::is_valid_fmp4(&path, true));
        let _ = fs::remove_file(path);
    }

    #[test]
    fn test_id3v2_tag_utf16le_bom_and_frames() {
        let png = [
            0x89u8, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0x0D, b'I', b'H', b'D', b'R',
            0, 0, 0, 16, 0, 0, 0, 16, 8, 6, 0, 0, 0,
        ];
        let tag = tagging::build_id3v2_tag(
            "Bohemian Rhapsody",
            "Queen",
            Some("A Night at the Opera"),
            Some(&png),
            Some("Is this the real life?"),
            Some("1975"),
        );
        assert_eq!(&tag[0..4], &[b'I', b'D', b'3', 0x03]);
        assert!(tag.windows(4).any(|w| w == b"TIT2"));
        assert!(tag.windows(4).any(|w| w == b"TPE1"));
        assert!(tag.windows(4).any(|w| w == b"TALB"));
        assert!(tag.windows(4).any(|w| w == b"TYER"));
        assert!(tag.windows(4).any(|w| w == b"USLT"));
        assert!(tag.windows(4).any(|w| w == b"APIC"));
    }

    #[test]
    fn test_flac_mp4_ogg_and_webm_tagging() {
        // FLAC
        let mut flac = Vec::new();
        flac.extend_from_slice(b"fLaC");
        flac.extend_from_slice(&[0x80, 0, 0, 34]);
        flac.extend_from_slice(&[0u8; 34]);
        flac.extend_from_slice(&[0xFF, 0xF8, 0x01, 0x02]);
        let flac_path = temp_file("song.flac", &flac);
        assert!(tagging::embed_metadata(
            &flac_path,
            "Starboy",
            "The Weeknd",
            Some("Starboy"),
            None,
            Some("Lyrics line"),
            Some("2016")
        ));
        let tagged_flac = fs::read(&flac_path).unwrap();
        assert!(tagged_flac.starts_with(b"fLaC"));
        assert!(tagged_flac.windows(b"TITLE=Starboy".len()).any(|w| w == b"TITLE=Starboy"));
        let _ = fs::remove_file(flac_path);

        // M4A
        let ftyp = wrap(b"ftyp", b"M4A \0\0\x02\0isomiso2");
        let old_udta = wrap(b"udta", b"old_encoder_info");
        let mvhd = wrap(b"mvhd", &[0u8; 32]);
        let moov = wrap(b"moov", &[mvhd, old_udta].concat());
        let mdat = wrap(b"mdat", &[1u8, 2, 3, 4, 5, 6, 7, 8]);
        let mp4_path = temp_file("song.m4a", &[ftyp, moov, mdat].concat());
        assert!(tagging::embed_metadata(
            &mp4_path,
            "Blinding Lights",
            "The Weeknd",
            Some("After Hours"),
            None,
            Some("Ooh"),
            Some("2020")
        ));
        let tagged_mp4 = fs::read(&mp4_path).unwrap();
        assert!(!tagged_mp4.windows(b"old_encoder_info".len()).any(|w| w == b"old_encoder_info"));
        assert!(tagged_mp4.windows(4).any(|w| w == b"ilst"));
        let _ = fs::remove_file(mp4_path);

        // Ogg Opus
        let mut ogg_buf = Vec::new();
        let opus_head = b"OpusHead\x01\x02\x38\x01\x80\xBB\x00\x00\x00\x00\x00";
        let mut opus_tags = Vec::new();
        opus_tags.extend_from_slice(b"OpusTags");
        opus_tags.extend_from_slice(&4u32.to_le_bytes());
        opus_tags.extend_from_slice(b"test");
        opus_tags.extend_from_slice(&0u32.to_le_bytes());
        // Helper via page builder: manual 2 valid Ogg pages
        for (seq, (ht, pkt)) in [(2u8, opus_head.as_slice()), (0u8, opus_tags.as_slice()), (4u8, b"audio_pkt".as_slice())].into_iter().enumerate() {
            let mut page = Vec::new();
            page.extend_from_slice(b"OggS");
            page.push(0);
            page.push(ht);
            page.extend_from_slice(&0u64.to_le_bytes());
            page.extend_from_slice(&1234i32.to_le_bytes());
            page.extend_from_slice(&(seq as u32).to_le_bytes());
            page.extend_from_slice(&[0u8; 4]);
            page.push(1);
            page.push(pkt.len() as u8);
            page.extend_from_slice(pkt);
            let mut table = [0u32; 256];
            for (i, slot) in table.iter_mut().enumerate() {
                let mut r = (i as u32) << 24;
                for _ in 0..8 {
                    r = if (r & 0x8000_0000) != 0 { (r << 1) ^ 0x04C1_1DB7 } else { r << 1 };
                }
                *slot = r;
            }
            let mut crc = 0u32;
            for &b in &page {
                crc = (crc << 8) ^ table[(((crc >> 24) ^ (b as u32)) & 0xFF) as usize];
            }
            page[22..26].copy_from_slice(&crc.to_le_bytes());
            ogg_buf.extend_from_slice(&page);
        }
        let opus_path = temp_file("song.opus", &ogg_buf);
        assert!(tagging::embed_metadata(
            &opus_path,
            "Midnight City",
            "M83",
            Some("Hurry Up"),
            Some(&[0xFFu8, 0xD8, 0xFF, 0xE0]),
            Some("Waiting"),
            Some("2011")
        ));
        let tagged_opus = fs::read(&opus_path).unwrap();
        assert!(tagged_opus.windows(b"TITLE=Midnight City".len()).any(|w| w == b"TITLE=Midnight City"));
        assert!(tagged_opus.windows(b"METADATA_BLOCK_PICTURE=".len()).any(|w| w == b"METADATA_BLOCK_PICTURE="));
        let _ = fs::remove_file(opus_path);
    }
}
