use std::fs::{self, File};
use std::io::{BufReader, BufWriter, Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::time::{SystemTime, UNIX_EPOCH};

const MFRO_BOX_SIZE: u64 = 16;
const COPY_BUFFER_SIZE: usize = 64 * 1024;
const MAX_MOOV_BYTES: u64 = 32 * 1024 * 1024;
const MAX_MOOF_BYTES: u64 = 16 * 1024 * 1024;
const MAX_SCAN_MOOF_BYTES: usize = 512 * 1024;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub struct FragmentInfo {
    pub time: u64,
    pub duration: u64,
    pub moof_offset: u64,
    pub total_size: u64,
}

#[derive(Clone, Debug)]
struct MoovInfo {
    movie_timescale: u64,
    movie_duration: u64,
    movie_duration_offset: Option<u64>,
    movie_duration_is_64: bool,
    track_id: u64,
    track_duration: u64,
    track_duration_offset: Option<u64>,
    track_duration_is_64: bool,
    media_timescale: u64,
    media_duration: u64,
    media_duration_offset: Option<u64>,
    media_duration_is_64: bool,
}

impl Default for MoovInfo {
    fn default() -> Self {
        Self {
            movie_timescale: 1000,
            movie_duration: 0,
            movie_duration_offset: None,
            movie_duration_is_64: false,
            track_id: 1,
            track_duration: 0,
            track_duration_offset: None,
            track_duration_is_64: false,
            media_timescale: 48_000,
            media_duration: 0,
            media_duration_offset: None,
            media_duration_is_64: false,
        }
    }
}

#[derive(Clone, Copy, Debug)]
struct FragmentPair {
    moof_offset: u64,
    moof_size: u64,
    mdat_offset: u64,
    mdat_size: u64,
    mdat_header_size: u64,
}

#[derive(Clone, Copy, Debug)]
struct TopBoxHeader {
    box_type: [u8; 4],
    box_size: u64,
    header_size: u64,
}

#[inline]
fn be_u16(bytes: &[u8], offset: usize) -> Option<u16> {
    let slice = bytes.get(offset..offset.checked_add(2)?)?;
    Some(u16::from_be_bytes([slice[0], slice[1]]))
}

#[inline]
fn be_u32(bytes: &[u8], offset: usize) -> Option<u32> {
    let slice = bytes.get(offset..offset.checked_add(4)?)?;
    Some(u32::from_be_bytes([slice[0], slice[1], slice[2], slice[3]]))
}

#[inline]
fn be_i32(bytes: &[u8], offset: usize) -> Option<i32> {
    let slice = bytes.get(offset..offset.checked_add(4)?)?;
    Some(i32::from_be_bytes([slice[0], slice[1], slice[2], slice[3]]))
}

#[inline]
fn be_u64(bytes: &[u8], offset: usize) -> Option<u64> {
    let slice = bytes.get(offset..offset.checked_add(8)?)?;
    Some(u64::from_be_bytes([
        slice[0], slice[1], slice[2], slice[3], slice[4], slice[5], slice[6], slice[7],
    ]))
}

#[inline]
fn box_type_of(bytes: &[u8], offset: usize) -> Option<[u8; 4]> {
    let slice = bytes.get(offset..offset.checked_add(4)?)?;
    Some([slice[0], slice[1], slice[2], slice[3]])
}

#[inline]
fn parse_slice_box_bounds(bytes: &[u8], pos: usize, end: usize) -> Option<([u8; 4], usize, usize)> {
    if pos.checked_add(8)? > end {
        return None;
    }
    let size32 = be_u32(bytes, pos)?;
    let box_type = box_type_of(bytes, pos + 4)?;
    let (header_size, box_size) = if size32 == 1 {
        if pos.checked_add(16)? > end {
            return None;
        }
        let ext = be_u64(bytes, pos + 8)?;
        let ext_usize = usize::try_from(ext).ok()?;
        (16usize, ext_usize)
    } else if size32 == 0 {
        (8usize, end.checked_sub(pos)?)
    } else {
        (8usize, size32 as usize)
    };
    if box_size < header_size || pos.checked_add(box_size)? > end {
        return None;
    }
    Some((box_type, header_size, box_size))
}

fn read_top_box_header(file: &mut File, pos: u64, file_len: u64) -> Option<TopBoxHeader> {
    if pos.checked_add(8)? > file_len {
        return None;
    }
    file.seek(SeekFrom::Start(pos)).ok()?;
    let mut header = [0u8; 16];
    file.read_exact(&mut header[..8]).ok()?;
    let size32 = be_u32(&header, 0)?;
    let box_type = box_type_of(&header, 4)?;
    let (header_size, box_size) = if size32 == 1 {
        if pos.checked_add(16)? > file_len {
            return None;
        }
        file.read_exact(&mut header[8..16]).ok()?;
        let large = be_u64(&header, 8)?;
        if large < 16 || large > file_len - pos {
            return None;
        }
        (16u64, large)
    } else if size32 == 0 {
        (8u64, file_len - pos)
    } else {
        (8u64, u64::from(size32))
    };
    if box_size < header_size || pos.checked_add(box_size)? > file_len {
        return None;
    }
    Some(TopBoxHeader {
        box_type,
        box_size,
        header_size,
    })
}

pub fn is_fragmented_mp4(path: &Path) -> bool {
    let Ok(mut file) = crate::media_files::read(path) else {
        return false;
    };
    let Ok(meta) = file.metadata() else {
        return false;
    };
    if !meta.is_file() || meta.len() < 32 {
        return false;
    }
    let length = meta.len();
    let mut pos = 0u64;
    while pos.checked_add(8).is_some_and(|end| end <= length) {
        let Some(hdr) = read_top_box_header(&mut file, pos, length) else {
            break;
        };
        if &hdr.box_type == b"moof" {
            return true;
        }
        pos = match pos.checked_add(hdr.box_size) {
            Some(next) => next,
            None => break,
        };
    }
    false
}

pub fn has_mfra_box(path: &Path) -> bool {
    let Ok(mut file) = crate::media_files::read(path) else {
        return false;
    };
    let Ok(meta) = file.metadata() else {
        return false;
    };
    let length = meta.len();
    if !meta.is_file() || length < MFRO_BOX_SIZE {
        return false;
    }
    if file.seek(SeekFrom::Start(length - MFRO_BOX_SIZE)).is_err() {
        return false;
    }
    let mut footer = [0u8; 16];
    if file.read_exact(&mut footer).is_err() {
        return false;
    }
    if &footer[4..8] != b"mfro" {
        return false;
    }
    let Some(mfra_size) = be_u32(&footer, 12).map(u64::from) else {
        return false;
    };
    if mfra_size < MFRO_BOX_SIZE || mfra_size > length {
        return false;
    }
    let Some(mfra_type_offset) = (length - mfra_size).checked_add(4) else {
        return false;
    };
    if file.seek(SeekFrom::Start(mfra_type_offset)).is_err() {
        return false;
    }
    let mut mfra_type = [0u8; 4];
    if file.read_exact(&mut mfra_type).is_err() {
        return false;
    }
    &mfra_type == b"mfra"
}

pub fn is_valid_fmp4(path: &Path, require_sidx: bool) -> bool {
    is_valid_fmp4_inner(path, require_sidx).unwrap_or(false)
}

fn is_valid_fmp4_inner(path: &Path, require_sidx: bool) -> Option<bool> {
    let mut file = crate::media_files::read(path).ok()?;
    let meta = file.metadata().ok()?;
    let length = meta.len();
    if !meta.is_file() || length < 32 {
        return Some(false);
    }

    let mut pos = 0u64;
    let mut has_ftyp = false;
    let mut has_moov = false;
    let mut has_sidx = false;
    let mut has_moof = false;
    let mut has_mdat = false;
    let mut moov_offset: Option<u64> = None;
    let mut moov_size = 0u64;
    let mut first_moof_offset: Option<u64> = None;
    let mut current_moof_offset: Option<u64> = None;
    let mut current_moof_size = 0u64;
    let mut sidx_offset: Option<u64> = None;
    let mut sidx_size = 0u64;
    let mut fragments: Vec<FragmentPair> = Vec::new();

    while pos.checked_add(8).is_some_and(|end| end <= length) {
        let Some(hdr) = read_top_box_header(&mut file, pos, length) else {
            return Some(false);
        };
        match &hdr.box_type {
            b"ftyp" => {
                if pos != 0 {
                    return Some(false);
                }
                has_ftyp = true;
            }
            b"moov" => {
                has_moov = true;
                moov_offset = Some(pos);
                moov_size = hdr.box_size;
            }
            b"sidx" => {
                has_sidx = true;
                if sidx_offset.is_none() {
                    sidx_offset = Some(pos);
                    sidx_size = hdr.box_size;
                }
            }
            b"moof" => {
                has_moof = true;
                if first_moof_offset.is_none() {
                    first_moof_offset = Some(pos);
                }
                current_moof_offset = Some(pos);
                current_moof_size = hdr.box_size;
            }
            b"mdat" => {
                has_mdat = true;
                if let Some(moof_off) = current_moof_offset.take() {
                    fragments.push(FragmentPair {
                        moof_offset: moof_off,
                        moof_size: current_moof_size,
                        mdat_offset: pos,
                        mdat_size: hdr.box_size,
                        mdat_header_size: hdr.header_size,
                    });
                }
            }
            _ => {}
        }
        pos = pos.checked_add(hdr.box_size)?;
    }

    if pos != length || !has_ftyp || !has_moov || !has_moof || !has_mdat || fragments.is_empty() {
        return Some(false);
    }
    if require_sidx {
        let (Some(s_off), Some(m_off)) = (sidx_offset, first_moof_offset) else {
            return Some(false);
        };
        if !has_sidx || s_off > m_off {
            return Some(false);
        }
    }

    // Validate deep moov hierarchy
    let m_off = moov_offset?;
    if !(32..=MAX_MOOV_BYTES).contains(&moov_size) {
        return Some(false);
    }
    let mut moov_bytes = vec![0u8; moov_size as usize];
    if file.seek(SeekFrom::Start(m_off)).is_err() || file.read_exact(&mut moov_bytes).is_err() {
        return Some(false);
    }

    let mut mvhd_found = false;
    let mut trak_found = false;
    let mut mdhd_found = false;
    let mut mvex_found = false;
    let mut trex_found = false;
    let mut parsed_track_id: Option<u64> = None;

    let mut moov_pos = 8usize;
    while moov_pos + 8 <= moov_bytes.len() {
        let (sub_type, hdr_len, sub_size) =
            parse_slice_box_bounds(&moov_bytes, moov_pos, moov_bytes.len())?;
        let sub_payload = moov_pos + hdr_len;
        let sub_end = moov_pos + sub_size;
        let sub_payload_size = sub_size - hdr_len;

        match &sub_type {
            b"mvhd" => {
                mvhd_found = true;
                let &version = moov_bytes.get(sub_payload)?;
                let timescale = if version == 1 && sub_payload_size >= 32 {
                    be_u32(&moov_bytes, sub_payload + 20).map(u64::from).unwrap_or(0)
                } else if version == 0 && sub_payload_size >= 20 {
                    be_u32(&moov_bytes, sub_payload + 12).map(u64::from).unwrap_or(0)
                } else {
                    0
                };
                if timescale == 0 {
                    return Some(false);
                }
            }
            b"trak" => {
                trak_found = true;
                let mut trak_pos = sub_payload;
                while trak_pos + 8 <= sub_end {
                    let (c_type, c_hdr, c_size) =
                        parse_slice_box_bounds(&moov_bytes, trak_pos, sub_end)?;
                    let c_payload = trak_pos + c_hdr;
                    let c_end = trak_pos + c_size;
                    let c_payload_size = c_size - c_hdr;
                    match &c_type {
                        b"tkhd" => {
                            let &version = moov_bytes.get(c_payload)?;
                            if version == 1 && c_payload_size >= 36 {
                                parsed_track_id = be_u32(&moov_bytes, c_payload + 20).map(u64::from);
                            } else if version == 0 && c_payload_size >= 24 {
                                parsed_track_id = be_u32(&moov_bytes, c_payload + 12).map(u64::from);
                            }
                        }
                        b"mdia" => {
                            let mut mdia_pos = c_payload;
                            while mdia_pos + 8 <= c_end {
                                let (m_type, m_hdr, m_size) =
                                    parse_slice_box_bounds(&moov_bytes, mdia_pos, c_end)?;
                                if &m_type == b"mdhd" {
                                    mdhd_found = true;
                                    let m_payload = mdia_pos + m_hdr;
                                    let m_payload_size = m_size - m_hdr;
                                    let &version = moov_bytes.get(m_payload)?;
                                    let media_timescale = if version == 1 && m_payload_size >= 32 {
                                        be_u32(&moov_bytes, m_payload + 20)
                                            .map(u64::from)
                                            .unwrap_or(0)
                                    } else if version == 0 && m_payload_size >= 20 {
                                        be_u32(&moov_bytes, m_payload + 12)
                                            .map(u64::from)
                                            .unwrap_or(0)
                                    } else {
                                        0
                                    };
                                    if media_timescale == 0 {
                                        return Some(false);
                                    }
                                }
                                mdia_pos += m_size;
                            }
                        }
                        _ => {}
                    }
                    trak_pos = c_end;
                }
            }
            b"mvex" => {
                mvex_found = true;
                let mut mvex_pos = sub_payload;
                while mvex_pos + 8 <= sub_end {
                    let (c_type, c_hdr, c_size) =
                        parse_slice_box_bounds(&moov_bytes, mvex_pos, sub_end)?;
                    if &c_type == b"trex" {
                        trex_found = true;
                        let c_payload = mvex_pos + c_hdr;
                        let c_payload_size = c_size - c_hdr;
                        if c_payload_size >= 20 {
                            if let (Some(expected_tid), Some(trex_tid)) = (
                                parsed_track_id.filter(|&id| id > 0),
                                be_u32(&moov_bytes, c_payload + 4).map(u64::from),
                            ) {
                                if trex_tid != expected_tid {
                                    return Some(false);
                                }
                            }
                        }
                    }
                    mvex_pos += c_size;
                }
            }
            _ => {}
        }
        moov_pos = sub_end;
    }

    if !mvhd_found || !trak_found || !mdhd_found || !mvex_found || !trex_found {
        return Some(false);
    }

    // Validate every fragment
    for frag in &fragments {
        if !(16..=MAX_MOOF_BYTES).contains(&frag.moof_size) {
            return Some(false);
        }
        let mut moof_bytes = vec![0u8; frag.moof_size as usize];
        if file.seek(SeekFrom::Start(frag.moof_offset)).is_err()
            || file.read_exact(&mut moof_bytes).is_err()
        {
            return Some(false);
        }

        let mut mfhd_found = false;
        let mut traf_found = false;
        let mut tfhd_found = false;
        let mut tfdt_found = false;
        let mut trun_found = false;
        let mut base_data_offset = frag.moof_offset;
        let mut sample_data_offset: Option<u64> = None;
        let mut total_sample_size = 0u64;

        let mut moof_pos = 8usize;
        while moof_pos + 8 <= moof_bytes.len() {
            let (sub_type, hdr_len, sub_size) =
                parse_slice_box_bounds(&moof_bytes, moof_pos, moof_bytes.len())?;
            let sub_payload = moof_pos + hdr_len;
            let sub_end = moof_pos + sub_size;
            let sub_payload_size = sub_size - hdr_len;

            match &sub_type {
                b"mfhd" => {
                    mfhd_found = true;
                    if sub_payload_size < 8 {
                        return Some(false);
                    }
                    let seq = be_i32(&moof_bytes, sub_payload + 4)?;
                    if seq <= 0 {
                        return Some(false);
                    }
                }
                b"traf" => {
                    traf_found = true;
                    let mut traf_pos = sub_payload;
                    let mut default_sample_size = 0u64;

                    while traf_pos + 8 <= sub_end {
                        let (c_type, c_hdr, c_size) =
                            parse_slice_box_bounds(&moof_bytes, traf_pos, sub_end)?;
                        let c_payload = traf_pos + c_hdr;
                        let c_end = traf_pos + c_size;
                        let c_payload_size = c_size - c_hdr;

                        match &c_type {
                            b"tfhd" => {
                                tfhd_found = true;
                                if c_payload_size < 8 {
                                    return Some(false);
                                }
                                let flags = read_flags_u24(&moof_bytes, c_payload + 1)?;
                                let mut cursor = c_payload + 8;
                                if (flags & 0x00_0001) != 0 && cursor + 8 <= c_end {
                                    let bdo = be_u64(&moof_bytes, cursor)?;
                                    if bdo > length {
                                        return Some(false);
                                    }
                                    base_data_offset = bdo;
                                    cursor += 8;
                                }
                                if (flags & 0x00_0002) != 0 {
                                    cursor += 4;
                                }
                                if (flags & 0x00_0008) != 0 {
                                    cursor += 4;
                                }
                                if (flags & 0x00_0010) != 0 && cursor + 4 <= c_end {
                                    default_sample_size =
                                        be_u32(&moof_bytes, cursor).map(u64::from).unwrap_or(0);
                                }
                            }
                            b"tfdt" => {
                                tfdt_found = true;
                                if c_payload_size < 8 {
                                    return Some(false);
                                }
                            }
                            b"trun" => {
                                trun_found = true;
                                if c_payload_size < 8 {
                                    return Some(false);
                                }
                                let flags = read_flags_u24(&moof_bytes, c_payload + 1)?;
                                let sample_count_i = be_i32(&moof_bytes, c_payload + 4)?;
                                if sample_count_i <= 0 || sample_count_i > 1_000_000 {
                                    return Some(false);
                                }
                                let sample_count = sample_count_i as u64;
                                let mut cursor = c_payload + 8;
                                if (flags & 0x00_0001) != 0 && cursor + 4 <= c_end {
                                    let data_offset_val = be_i32(&moof_bytes, cursor)? as i64;
                                    let resolved = (base_data_offset as i128) + (data_offset_val as i128);
                                    if resolved < 0 || resolved > u64::MAX as i128 {
                                        return Some(false);
                                    }
                                    sample_data_offset = Some(resolved as u64);
                                    cursor += 4;
                                } else {
                                    sample_data_offset = Some(base_data_offset);
                                }
                                if (flags & 0x00_0004) != 0 {
                                    cursor += 4;
                                }
                                if (flags & 0x00_0200) != 0 {
                                    let has_dur = (flags & 0x00_0100) != 0;
                                    let has_flags = (flags & 0x00_0400) != 0;
                                    let has_ct = (flags & 0x00_0800) != 0;
                                    let entry_size = (if has_dur { 4 } else { 0 })
                                        + 4
                                        + (if has_flags { 4 } else { 0 })
                                        + (if has_ct { 4 } else { 0 });
                                    for _ in 0..sample_count {
                                        let size_offset = cursor + (if has_dur { 4 } else { 0 });
                                        if size_offset + 4 > c_end {
                                            return Some(false);
                                        }
                                        let s_size = u64::from(be_u32(&moof_bytes, size_offset)?);
                                        total_sample_size = total_sample_size.checked_add(s_size)?;
                                        cursor = cursor.checked_add(entry_size)?;
                                    }
                                } else if default_sample_size > 0 {
                                    total_sample_size = default_sample_size.checked_mul(sample_count)?;
                                }
                            }
                            _ => {}
                        }
                        traf_pos = c_end;
                    }
                }
                _ => {}
            }
            moof_pos = sub_end;
        }

        if !mfhd_found || !traf_found || !tfhd_found || !tfdt_found || !trun_found {
            return Some(false);
        }

        let sdo = sample_data_offset?;
        let mdat_payload_start = frag.mdat_offset.checked_add(frag.mdat_header_size)?;
        let mdat_payload_end = frag.mdat_offset.checked_add(frag.mdat_size)?;
        let sample_end = sdo.checked_add(total_sample_size)?;
        if sdo < mdat_payload_start
            || sdo > mdat_payload_end
            || sample_end > mdat_payload_end
            || total_sample_size == 0
        {
            return Some(false);
        }
    }

    if has_sidx {
        let s_off = sidx_offset?;
        if sidx_size < 32 || sidx_size > MAX_MOOV_BYTES {
            return Some(false);
        }
        let mut sidx_bytes = vec![0u8; sidx_size as usize];
        if file.seek(SeekFrom::Start(s_off)).is_err() || file.read_exact(&mut sidx_bytes).is_err() {
            return Some(false);
        }
        let version = sidx_bytes[8];
        let ref_count_offset = if version == 0 { 30 } else { 38 };
        let first_ref_offset = if version == 0 { 32 } else { 40 };
        if (sidx_size as usize) < first_ref_offset + 12 {
            return Some(false);
        }
        let ref_count = be_u16(&sidx_bytes, ref_count_offset)?;
        if ref_count == 0 {
            return Some(false);
        }
        let first_word = be_u32(&sidx_bytes, first_ref_offset)?;
        let ref_size = u64::from(first_word & 0x7FFF_FFFF);
        if ref_count == 1 && fragments.len() == 1 {
            let expected_subseg = fragments[0].moof_size.saturating_add(fragments[0].mdat_size);
            if ref_size != expected_subseg {
                return Some(false);
            }
        }
    }

    Some(true)
}

fn read_flags_u24(bytes: &[u8], offset: usize) -> Option<u32> {
    let s = bytes.get(offset..offset + 3)?;
    Some(((s[0] as u32) << 16) | ((s[1] as u32) << 8) | (s[2] as u32))
}

pub fn build_sidx_box(
    track_id: u32,
    timescale: u32,
    earliest_presentation_time: u64,
    fragments: &[FragmentInfo],
) -> Vec<u8> {
    let reference_count = fragments.len().min(65535);
    let total_box_size = 32usize + reference_count * 12;
    let mut out = Vec::with_capacity(total_box_size);

    out.extend_from_slice(&(total_box_size as u32).to_be_bytes());
    out.extend_from_slice(b"sidx");
    out.extend_from_slice(&0u32.to_be_bytes()); // version=0, flags=0
    out.extend_from_slice(&track_id.to_be_bytes());
    let eff_scale = if timescale > 0 { timescale } else { 48_000 };
    out.extend_from_slice(&eff_scale.to_be_bytes());
    out.extend_from_slice(&((earliest_presentation_time & 0xFFFF_FFFF) as u32).to_be_bytes());
    out.extend_from_slice(&0u32.to_be_bytes()); // first_offset = 0
    out.extend_from_slice(&0u16.to_be_bytes()); // reserved
    out.extend_from_slice(&(reference_count as u16).to_be_bytes());

    for frag in &fragments[..reference_count] {
        let ref_size = (frag.total_size & 0x7FFF_FFFF) as u32;
        let dur = (frag.duration & 0xFFFF_FFFF) as u32;
        out.extend_from_slice(&ref_size.to_be_bytes());
        out.extend_from_slice(&dur.to_be_bytes());
        out.extend_from_slice(&0x9000_0000u32.to_be_bytes());
    }
    out
}

pub fn build_mfra_box(track_id: u32, entries: &[FragmentInfo]) -> Vec<u8> {
    let tfra_payload_size = 16usize + entries.len() * 19;
    let tfra_box_size = 8usize + tfra_payload_size;
    let total_mfra_size = 8usize + tfra_box_size + (MFRO_BOX_SIZE as usize);
    let mut out = Vec::with_capacity(total_mfra_size);

    out.extend_from_slice(&(total_mfra_size as u32).to_be_bytes());
    out.extend_from_slice(b"mfra");

    out.extend_from_slice(&(tfra_box_size as u32).to_be_bytes());
    out.extend_from_slice(b"tfra");
    out.extend_from_slice(&[1u8, 0, 0, 0]); // version 1, flags 0
    out.extend_from_slice(&track_id.to_be_bytes());
    out.extend_from_slice(&0u32.to_be_bytes()); // 0x00 -> length sizes 1 byte each
    out.extend_from_slice(&(entries.len() as u32).to_be_bytes());
    for entry in entries {
        out.extend_from_slice(&entry.time.to_be_bytes());
        out.extend_from_slice(&entry.moof_offset.to_be_bytes());
        out.extend_from_slice(&[1u8, 1, 1]);
    }

    out.extend_from_slice(&(MFRO_BOX_SIZE as u32).to_be_bytes());
    out.extend_from_slice(b"mfro");
    out.extend_from_slice(&0u32.to_be_bytes());
    out.extend_from_slice(&(total_mfra_size as u32).to_be_bytes());

    out
}

fn parse_moov_info(file: &mut File, moov_start: u64, moov_size: u64, info: &mut MoovInfo) {
    let Ok(size_usize) = usize::try_from(moov_size) else {
        return;
    };
    let mut moov_bytes = vec![0u8; size_usize];
    if file.seek(SeekFrom::Start(moov_start)).is_err() || file.read_exact(&mut moov_bytes).is_err() {
        return;
    }

    let mut pos = 0usize;
    while pos + 8 <= moov_bytes.len() {
        let Some((box_type, hdr_len, box_size)) =
            parse_slice_box_bounds(&moov_bytes, pos, moov_bytes.len())
        else {
            break;
        };
        let payload = pos + hdr_len;
        let payload_len = box_size - hdr_len;
        match &box_type {
            b"mvhd" => {
                if let Some(&version) = moov_bytes.get(payload) {
                    if version == 1 && payload_len >= 32 {
                        info.movie_timescale =
                            be_u32(&moov_bytes, payload + 20).map(u64::from).unwrap_or(1000);
                        info.movie_duration = be_u64(&moov_bytes, payload + 24).unwrap_or(0);
                        info.movie_duration_offset = Some(moov_start + (payload + 24) as u64);
                        info.movie_duration_is_64 = true;
                    } else if version == 0 && payload_len >= 20 {
                        info.movie_timescale =
                            be_u32(&moov_bytes, payload + 12).map(u64::from).unwrap_or(1000);
                        info.movie_duration =
                            be_u32(&moov_bytes, payload + 16).map(u64::from).unwrap_or(0);
                        info.movie_duration_offset = Some(moov_start + (payload + 16) as u64);
                        info.movie_duration_is_64 = false;
                    }
                }
            }
            b"trak" => parse_trak_box(&moov_bytes[payload..pos + box_size], moov_start + payload as u64, info),
            _ => {}
        }
        pos += box_size;
    }
}

fn parse_trak_box(bytes: &[u8], file_trak_start: u64, info: &mut MoovInfo) {
    let mut pos = 0usize;
    while pos + 8 <= bytes.len() {
        let Some((box_type, hdr_len, box_size)) = parse_slice_box_bounds(bytes, pos, bytes.len()) else {
            break;
        };
        let payload = pos + hdr_len;
        let payload_len = box_size - hdr_len;
        match &box_type {
            b"tkhd" => {
                if let Some(&version) = bytes.get(payload) {
                    if version == 1 && payload_len >= 36 {
                        info.track_id = be_u32(bytes, payload + 20).map(u64::from).unwrap_or(1);
                        info.track_duration = be_u64(bytes, payload + 28).unwrap_or(0);
                        info.track_duration_offset = Some(file_trak_start + (payload + 28) as u64);
                        info.track_duration_is_64 = true;
                    } else if version == 0 && payload_len >= 24 {
                        info.track_id = be_u32(bytes, payload + 12).map(u64::from).unwrap_or(1);
                        info.track_duration =
                            be_u32(bytes, payload + 20).map(u64::from).unwrap_or(0);
                        info.track_duration_offset = Some(file_trak_start + (payload + 20) as u64);
                        info.track_duration_is_64 = false;
                    }
                }
            }
            b"mdia" => parse_mdia_box(&bytes[payload..pos + box_size], file_trak_start + payload as u64, info),
            _ => {}
        }
        pos += box_size;
    }
}

fn parse_mdia_box(bytes: &[u8], file_mdia_start: u64, info: &mut MoovInfo) {
    let mut pos = 0usize;
    while pos + 8 <= bytes.len() {
        let Some((box_type, hdr_len, box_size)) = parse_slice_box_bounds(bytes, pos, bytes.len()) else {
            break;
        };
        let payload = pos + hdr_len;
        let payload_len = box_size - hdr_len;
        if &box_type == b"mdhd" {
            if let Some(&version) = bytes.get(payload) {
                if version == 1 && payload_len >= 32 {
                    info.media_timescale =
                        be_u32(bytes, payload + 20).map(u64::from).unwrap_or(48_000);
                    info.media_duration = be_u64(bytes, payload + 24).unwrap_or(0);
                    info.media_duration_offset = Some(file_mdia_start + (payload + 24) as u64);
                    info.media_duration_is_64 = true;
                } else if version == 0 && payload_len >= 20 {
                    info.media_timescale =
                        be_u32(bytes, payload + 12).map(u64::from).unwrap_or(48_000);
                    info.media_duration = be_u32(bytes, payload + 16).map(u64::from).unwrap_or(0);
                    info.media_duration_offset = Some(file_mdia_start + (payload + 16) as u64);
                    info.media_duration_is_64 = false;
                }
            }
        }
        pos += box_size;
    }
}

fn parse_moof_timing(
    file: &mut File,
    payload_start: u64,
    payload_size: u64,
    fallback_time: u64,
) -> (u64, u64) {
    let cap = usize::try_from(payload_size).unwrap_or(MAX_SCAN_MOOF_BYTES).min(MAX_SCAN_MOOF_BYTES);
    let mut moof_bytes = vec![0u8; cap];
    if file.seek(SeekFrom::Start(payload_start)).is_err() || file.read_exact(&mut moof_bytes).is_err() {
        return (fallback_time, 0);
    }

    let mut frag_time = fallback_time;
    let mut frag_duration = 0u64;
    let mut pos = 0usize;

    while pos + 8 <= moof_bytes.len() {
        let Some((box_type, hdr_len, box_size)) =
            parse_slice_box_bounds(&moof_bytes, pos, moof_bytes.len())
        else {
            break;
        };
        if &box_type == b"traf" {
            let mut traf_pos = pos + hdr_len;
            let traf_end = pos + box_size;
            let mut default_sample_duration = 0u64;

            while traf_pos + 8 <= traf_end {
                let Some((sub_type, s_hdr, sub_size)) =
                    parse_slice_box_bounds(&moof_bytes, traf_pos, traf_end)
                else {
                    break;
                };
                let sub_payload = traf_pos + s_hdr;
                let sub_end = traf_pos + sub_size;
                let sub_len = sub_size - s_hdr;
                match &sub_type {
                    b"tfhd" if sub_len >= 8 => {
                        if let Some(flags) = read_flags_u24(&moof_bytes, sub_payload + 1) {
                            let mut cursor = sub_payload + 8;
                            if (flags & 0x00_0001) != 0 && cursor + 8 <= sub_end {
                                cursor += 8;
                            }
                            if (flags & 0x00_0002) != 0 && cursor + 4 <= sub_end {
                                cursor += 4;
                            }
                            if (flags & 0x00_0008) != 0 && cursor + 4 <= sub_end {
                                default_sample_duration =
                                    be_u32(&moof_bytes, cursor).map(u64::from).unwrap_or(0);
                            }
                        }
                    }
                    b"tfdt" if sub_len >= 4 => {
                        let version = moof_bytes[sub_payload];
                        if version == 1 && sub_len >= 12 {
                            frag_time = be_u64(&moof_bytes, sub_payload + 4).unwrap_or(frag_time);
                        } else if version == 0 && sub_len >= 8 {
                            frag_time = be_u32(&moof_bytes, sub_payload + 4)
                                .map(u64::from)
                                .unwrap_or(frag_time);
                        }
                    }
                    b"trun" if sub_len >= 8 => {
                        if let Some(flags) = read_flags_u24(&moof_bytes, sub_payload + 1) {
                            let sample_count =
                                be_u32(&moof_bytes, sub_payload + 4).unwrap_or(0) as usize;
                            if (flags & 0x00_0100) != 0 {
                                let mut cursor = sub_payload + 8;
                                if (flags & 0x00_0001) != 0 {
                                    cursor += 4;
                                }
                                if (flags & 0x00_0004) != 0 {
                                    cursor += 4;
                                }
                                let entry_size = 4
                                    + (if (flags & 0x00_0200) != 0 { 4 } else { 0 })
                                    + (if (flags & 0x00_0400) != 0 { 4 } else { 0 })
                                    + (if (flags & 0x00_0800) != 0 { 4 } else { 0 });
                                let mut total_dur = 0u64;
                                for _ in 0..sample_count.min(4096) {
                                    if cursor + 4 > sub_end {
                                        break;
                                    }
                                    total_dur = total_dur
                                        .saturating_add(u64::from(be_u32(&moof_bytes, cursor).unwrap_or(0)));
                                    cursor += entry_size;
                                }
                                if total_dur > 0 {
                                    frag_duration = total_dur;
                                }
                            } else if default_sample_duration > 0 && sample_count > 0 {
                                frag_duration =
                                    default_sample_duration.saturating_mul(sample_count as u64);
                            }
                        }
                    }
                    _ => {}
                }
                traf_pos = sub_end;
            }
        }
        pos += box_size;
    }
    (frag_time, frag_duration)
}

fn write_duration_field(file: &mut File, offset: u64, is_64: bool, value: u64) -> std::io::Result<()> {
    file.seek(SeekFrom::Start(offset))?;
    if is_64 {
        file.write_all(&value.to_be_bytes())
    } else {
        file.write_all(&((value & 0xFFFF_FFFF) as u32).to_be_bytes())
    }
}

fn patch_durations(file: &mut File, info: &MoovInfo, total_media_dur: u64, known_dur_ms: u64) {
    let media_scale = if info.media_timescale > 0 { info.media_timescale } else { 48_000 };
    let movie_scale = if info.movie_timescale > 0 { info.movie_timescale } else { 1000 };
    let effective_media = if total_media_dur > 0 {
        total_media_dur
    } else if known_dur_ms > 0 {
        known_dur_ms.saturating_mul(media_scale) / 1000
    } else {
        0
    };
    if effective_media == 0 {
        return;
    }
    let movie_dur = effective_media.saturating_mul(movie_scale) / media_scale;
    if let Some(off) = info.movie_duration_offset {
        let _ = write_duration_field(file, off, info.movie_duration_is_64, movie_dur);
    }
    if let Some(off) = info.track_duration_offset {
        let _ = write_duration_field(file, off, info.track_duration_is_64, movie_dur);
    }
    if let Some(off) = info.media_duration_offset {
        let _ = write_duration_field(file, off, info.media_duration_is_64, effective_media);
    }
}

fn patch_durations_if_zero(file: &mut File, info: &MoovInfo, known_dur_ms: u64) {
    if known_dur_ms == 0 {
        return;
    }
    let movie_scale = if info.movie_timescale > 0 { info.movie_timescale } else { 1000 };
    let movie_dur = known_dur_ms.saturating_mul(movie_scale) / 1000;
    let media_scale = if info.media_timescale > 0 { info.media_timescale } else { 48_000 };
    let media_dur = known_dur_ms.saturating_mul(media_scale) / 1000;
    if info.movie_duration == 0 {
        if let Some(off) = info.movie_duration_offset {
            let _ = write_duration_field(file, off, info.movie_duration_is_64, movie_dur);
        }
    }
    if info.track_duration == 0 {
        if let Some(off) = info.track_duration_offset {
            let _ = write_duration_field(file, off, info.track_duration_is_64, movie_dur);
        }
    }
    if info.media_duration == 0 {
        if let Some(off) = info.media_duration_offset {
            let _ = write_duration_field(file, off, info.media_duration_is_64, media_dur);
        }
    }
}

fn is_missing_or_zero_len(path: &Path) -> bool {
    match fs::symlink_metadata(path) {
        Ok(m) => {
            if m.is_file() {
                m.len() == 0
            } else {
                // On JVM/Windows, File.length() on a directory returns 0. Preserving the
                // target guard lets backup recovery reject directory targets cleanly.
                true
            }
        }
        Err(_) => true,
    }
}

pub fn recover_file_backup_if_needed(target: &Path) -> bool {
    let Some(parent) = target.parent() else {
        return false;
    };
    let Some(name) = target.file_name().and_then(|n| n.to_str()) else {
        return false;
    };
    let backup = parent.join(format!("{name}.bak"));
    let backup_ok = fs::symlink_metadata(&backup)
        .map(|m| m.is_file() && m.len() > 0)
        .unwrap_or(false);
    if !backup_ok || fs::symlink_metadata(target).is_ok_and(|m| !m.is_file()) {
        return false;
    }
    if is_missing_or_zero_len(target) {
        if let Ok(m) = fs::symlink_metadata(target) {
            if m.is_dir() {
                return false;
            }
            let _ = fs::remove_file(target);
        }
        return fs::rename(&backup, target).is_ok();
    }
    false
}

pub fn recover_orphaned_backups(directory: &Path) {
    let Ok(entries) = fs::read_dir(directory) else {
        return;
    };
    for entry in entries.flatten() {
        let path = entry.path();
        let Some(name) = path.file_name().and_then(|n| n.to_str()) else {
            continue;
        };
        let Some(orig_name) = name.strip_suffix(".bak") else {
            continue;
        };
        if orig_name.is_empty() || orig_name == "." || orig_name == ".."
            || !entry.file_type().map(|t| t.is_file()).unwrap_or(false)
        {
            continue;
        }
        let original = directory.join(orig_name);
        if fs::symlink_metadata(&original).is_ok_and(|m| !m.is_file()) {
            continue;
        }
        if is_missing_or_zero_len(&original) {
            if let Ok(m) = fs::symlink_metadata(&original) {
                if m.is_file() {
                    let _ = fs::remove_file(&original);
                }
            }
            let _ = fs::rename(&path, &original);
        } else {
            let _ = fs::remove_file(&path);
        }
    }
}

pub fn replace_file_atomically(temp_file: &Path, target_file: &Path, backup_file: &Path) -> bool {
    let temp_ok = fs::symlink_metadata(temp_file)
        .map(|m| m.is_file() && m.len() > 0)
        .unwrap_or(false);
    if !temp_ok || !is_valid_fmp4(temp_file, true) {
        return false;
    }
    replace_file_unverified(temp_file, target_file, backup_file)
}

pub(crate) fn replace_file_unverified(temp_file: &Path, target_file: &Path, backup_file: &Path) -> bool {
    if backup_file.exists() {
        if is_missing_or_zero_len(target_file) {
            if let Ok(m) = fs::symlink_metadata(target_file) {
                if m.is_file() {
                    let _ = fs::remove_file(target_file);
                }
            }
            if fs::rename(backup_file, target_file).is_err() {
                return false;
            }
            return false;
        } else {
            let _ = fs::remove_file(backup_file);
        }
    }

    let temp_ok = fs::symlink_metadata(temp_file)
        .map(|m| m.is_file() && m.len() > 0)
        .unwrap_or(false);
    if !temp_ok {
        return false;
    }

    // Try atomic single rename first. If target isn't a regular file or platform refuses
    // overwrite, run the 3-phase journaling backup swap.
    if fs::symlink_metadata(target_file).is_ok_and(|m| !m.is_file()) {
        return false;
    }

    if fs::rename(temp_file, target_file).is_ok() {
        if backup_file.exists() {
            let _ = fs::remove_file(backup_file);
        }
        return true;
    }

    if fs::rename(target_file, backup_file).is_err() {
        return false;
    }
    if fs::rename(temp_file, target_file).is_err() {
        let _ = fs::rename(backup_file, target_file);
        return false;
    }
    let valid_target = fs::symlink_metadata(target_file)
        .map(|m| m.is_file() && m.len() > 0)
        .unwrap_or(false);
    if valid_target {
        let _ = fs::remove_file(backup_file);
        true
    } else {
        let _ = fs::remove_file(target_file);
        let _ = fs::rename(backup_file, target_file);
        false
    }
}

fn copy_exact<R: Read, W: Write>(reader: &mut R, writer: &mut W, mut count: u64) -> std::io::Result<()> {
    let mut buf = [0u8; COPY_BUFFER_SIZE];
    while count > 0 {
        let to_read = (count.min(buf.len() as u64)) as usize;
        let read = reader.read(&mut buf[..to_read])?;
        if read == 0 {
            break;
        }
        writer.write_all(&buf[..read])?;
        count -= read as u64;
    }
    Ok(())
}

pub fn finalize_fmp4(path: &Path, known_duration_ms: i64) -> bool {
    let known_dur = u64::try_from(known_duration_ms.max(0)).unwrap_or(0);
    recover_file_backup_if_needed(path);
    if let Some(parent) = path.parent() {
        recover_orphaned_backups(parent);
    }

    let Ok(meta) = fs::symlink_metadata(path) else {
        return false;
    };
    if !meta.is_file() || meta.len() < 32 {
        return false;
    }
    if !is_valid_fmp4(path, false) {
        return false;
    }

    let mut moov_info = MoovInfo::default();
    let mut fragments: Vec<FragmentInfo> = Vec::new();
    let mut first_moof_offset: Option<u64> = None;
    let mut has_sidx = false;
    let mut current_moof_offset: Option<u64> = None;
    let mut current_moof_size = 0u64;
    let mut current_frag_time = 0u64;
    let mut current_frag_dur = 0u64;
    let mut last_frag_end = 0u64;

    {
        let Ok(mut file) = crate::media_files::read(path) else {
            return false;
        };
        let length = meta.len();
        let mut pos = 0u64;
        while pos.checked_add(8).is_some_and(|end| end <= length) {
            let Some(hdr) = read_top_box_header(&mut file, pos, length) else {
                break;
            };
            let payload_start = pos + hdr.header_size;
            let payload_size = hdr.box_size - hdr.header_size;
            match &hdr.box_type {
                b"moov" => {
                    if (1..=MAX_MOOV_BYTES).contains(&payload_size) {
                        parse_moov_info(&mut file, payload_start, payload_size, &mut moov_info);
                    }
                }
                b"sidx" => {
                    has_sidx = true;
                }
                b"moof" => {
                    if first_moof_offset.is_none() {
                        first_moof_offset = Some(pos);
                    }
                    current_moof_offset = Some(pos);
                    current_moof_size = hdr.box_size;
                    let (ftime, fdur) = parse_moof_timing(&mut file, payload_start, payload_size, last_frag_end);
                    current_frag_time = ftime;
                    current_frag_dur = fdur;
                    last_frag_end = ftime.saturating_add(fdur);
                }
                b"mdat" => {
                    if let Some(moof_off) = current_moof_offset.take() {
                        fragments.push(FragmentInfo {
                            time: current_frag_time,
                            duration: current_frag_dur,
                            moof_offset: moof_off,
                            total_size: current_moof_size.saturating_add(hdr.box_size),
                        });
                    }
                }
                _ => {}
            }
            pos += hdr.box_size;
        }
    }

    let Some(first_moof) = first_moof_offset else {
        if known_dur > 0 {
            if let Ok(mut rw) = crate::media_files::edit(path) {
                patch_durations_if_zero(&mut rw, &moov_info, known_dur);
                let _ = rw.sync_data();
            }
        }
        return true;
    };
    if fragments.is_empty() {
        if known_dur > 0 {
            if let Ok(mut rw) = crate::media_files::edit(path) {
                patch_durations_if_zero(&mut rw, &moov_info, known_dur);
                let _ = rw.sync_data();
            }
        }
        return true;
    }

    let total_media_duration = if last_frag_end > 0 {
        last_frag_end
    } else if known_dur > 0 && moov_info.media_timescale > 0 {
        known_dur.saturating_mul(moov_info.media_timescale) / 1000
    } else {
        0
    };

    let mut sidx_inserted_size = 0u64;
    if !has_sidx && fragments.len() <= 65535 {
        let sidx_bytes = build_sidx_box(
            (moov_info.track_id & 0xFFFF_FFFF) as u32,
            (moov_info.media_timescale & 0xFFFF_FFFF) as u32,
            fragments[0].time,
            &fragments,
        );
        let parent_dir = path.parent().unwrap_or_else(|| Path::new("."));
        let file_name = path.file_name().and_then(|n| n.to_str()).unwrap_or("media.m4a");
        let nonce = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let temp_path: PathBuf = parent_dir.join(format!("{file_name}.sidx_tmp_{nonce}"));
        let backup_path: PathBuf = parent_dir.join(format!("{file_name}.bak"));

        let write_result = (|| -> std::io::Result<()> {
            let input_file = crate::media_files::read(path)?;
            let mut reader = BufReader::with_capacity(COPY_BUFFER_SIZE, input_file);
            let out_file = crate::media_files::create(&temp_path)?;
            let mut writer = BufWriter::with_capacity(COPY_BUFFER_SIZE, out_file);
            copy_exact(&mut reader, &mut writer, first_moof)?;
            writer.write_all(&sidx_bytes)?;
            std::io::copy(&mut reader, &mut writer)?;
            writer.flush()?;
            let inner = writer.into_inner().map_err(|e| e.into_error())?;
            inner.sync_all()?;
            Ok(())
        })();

        if write_result.is_ok() {
            let expected_size = meta.len().saturating_add(sidx_bytes.len() as u64);
            let actual_size = fs::symlink_metadata(&temp_path).map(|m| m.len()).unwrap_or(0);
            if actual_size == expected_size
                && actual_size > 0
                && is_valid_fmp4(&temp_path, true)
                && replace_file_atomically(&temp_path, path, &backup_path)
            {
                sidx_inserted_size = sidx_bytes.len() as u64;
            }
        }
        if temp_path.exists() {
            let _ = fs::remove_file(&temp_path);
        }
    }

    let Ok(mut rw) = crate::media_files::edit(path) else {
        return false;
    };
    patch_durations(&mut rw, &moov_info, total_media_duration, known_dur);

    let Ok(cur_len) = rw.metadata().map(|m| m.len()) else {
        return false;
    };
    let already_has_mfra = if cur_len >= MFRO_BOX_SIZE {
        let mut footer = [0u8; 16];
        rw.seek(SeekFrom::Start(cur_len - MFRO_BOX_SIZE)).is_ok()
            && rw.read_exact(&mut footer).is_ok()
            && &footer[4..8] == b"mfro"
    } else {
        false
    };

    if !already_has_mfra {
        let shifted: Vec<FragmentInfo> = if sidx_inserted_size > 0 {
            fragments
                .iter()
                .map(|f| FragmentInfo {
                    moof_offset: f.moof_offset.saturating_add(sidx_inserted_size),
                    ..*f
                })
                .collect()
        } else {
            fragments
        };
        let mfra_bytes = build_mfra_box((moov_info.track_id & 0xFFFF_FFFF) as u32, &shifted);
        if rw.seek(SeekFrom::Start(cur_len)).is_err() || rw.write_all(&mfra_bytes).is_err() {
            return false;
        }
    }
    let _ = rw.sync_data();
    true
}

#[cfg(test)]
mod tests {
    use super::*;

    fn box_wrap(box_type: &[u8; 4], payload: &[u8]) -> Vec<u8> {
        let mut out = Vec::with_capacity(8 + payload.len());
        out.extend_from_slice(&((8 + payload.len()) as u32).to_be_bytes());
        out.extend_from_slice(box_type);
        out.extend_from_slice(payload);
        out
    }

    fn build_valid_fixture(with_sidx: bool) -> Vec<u8> {
        let ftyp = box_wrap(b"ftyp", b"iso5\x00\x00\x02\x00iso5dash");
        let mut mvhd = vec![0u8; 24];
        mvhd[12..16].copy_from_slice(&1000u32.to_be_bytes());
        let mvhd_box = box_wrap(b"mvhd", &mvhd);

        let mut tkhd = vec![0u8; 84];
        tkhd[12..16].copy_from_slice(&1u32.to_be_bytes());
        let tkhd_box = box_wrap(b"tkhd", &tkhd);

        let mut mdhd = vec![0u8; 24];
        mdhd[12..16].copy_from_slice(&48_000u32.to_be_bytes());
        let mdhd_box = box_wrap(b"mdhd", &mdhd);
        let mdia_box = box_wrap(b"mdia", &mdhd_box);

        let mut trak_payload = Vec::new();
        trak_payload.extend_from_slice(&tkhd_box);
        trak_payload.extend_from_slice(&mdia_box);
        let trak_box = box_wrap(b"trak", &trak_payload);

        let mut trex = vec![0u8; 24];
        trex[4..8].copy_from_slice(&1u32.to_be_bytes());
        let mvex_box = box_wrap(b"mvex", &box_wrap(b"trex", &trex));

        let mut moov_payload = Vec::new();
        moov_payload.extend_from_slice(&mvhd_box);
        moov_payload.extend_from_slice(&trak_box);
        moov_payload.extend_from_slice(&mvex_box);
        let moov_box = box_wrap(b"moov", &moov_payload);

        let mut mfhd = vec![0u8; 8];
        mfhd[4..8].copy_from_slice(&1u32.to_be_bytes());
        let mfhd_box = box_wrap(b"mfhd", &mfhd);

        let mut tfhd = vec![0u8; 16];
        tfhd[2] = 0x02;
        tfhd[3] = 0x08;
        tfhd[4..8].copy_from_slice(&1u32.to_be_bytes());
        tfhd[8..12].copy_from_slice(&1024u32.to_be_bytes());
        let tfhd_box = box_wrap(b"tfhd", &tfhd);

        let tfdt_box = box_wrap(b"tfdt", &[0u8; 8]);
        let payload = b"NeonAudioSample!";

        let mut trun_size_bytes = vec![0u8; 16];
        trun_size_bytes[2] = 0x02;
        trun_size_bytes[3] = 0x01; // data_offset_present + sample_size_present
        trun_size_bytes[4..8].copy_from_slice(&1u32.to_be_bytes());
        trun_size_bytes[12..16].copy_from_slice(&(payload.len() as u32).to_be_bytes());
        let preliminary_trun = box_wrap(b"trun", &trun_size_bytes);

        let mut traf_tmp = Vec::new();
        traf_tmp.extend_from_slice(&tfhd_box);
        traf_tmp.extend_from_slice(&tfdt_box);
        traf_tmp.extend_from_slice(&preliminary_trun);
        let preliminary_moof = box_wrap(b"moof", &[mfhd_box.clone(), box_wrap(b"traf", &traf_tmp)].concat());
        let data_offset = (preliminary_moof.len() + 8) as i32;
        trun_size_bytes[8..12].copy_from_slice(&data_offset.to_be_bytes());
        let trun_box = box_wrap(b"trun", &trun_size_bytes);

        let traf_box = box_wrap(b"traf", &[tfhd_box, tfdt_box, trun_box].concat());
        let moof_box = box_wrap(b"moof", &[mfhd_box, traf_box].concat());
        let mdat_box = box_wrap(b"mdat", payload);

        let mut file_bytes = Vec::new();
        file_bytes.extend_from_slice(&ftyp);
        file_bytes.extend_from_slice(&moov_box);
        if with_sidx {
            let frag = FragmentInfo {
                time: 0,
                duration: 1024,
                moof_offset: 0,
                total_size: (moof_box.len() + mdat_box.len()) as u64,
            };
            file_bytes.extend_from_slice(&build_sidx_box(1, 48_000, 0, &[frag]));
        }
        file_bytes.extend_from_slice(&moof_box);
        file_bytes.extend_from_slice(&mdat_box);
        file_bytes
    }

    #[test]
    fn finalize_and_validate_fmp4_roundtrip() {
        let dir = std::env::temp_dir().join("neonsong_media_fmp4_test");
        let _ = fs::create_dir_all(&dir);
        let path = dir.join("roundtrip.m4a");
        fs::write(&path, build_valid_fixture(false)).unwrap();

        assert!(is_fragmented_mp4(&path));
        assert!(is_valid_fmp4(&path, false));
        assert!(!is_valid_fmp4(&path, true));
        assert!(!has_mfra_box(&path));

        assert!(finalize_fmp4(&path, 1000));
        assert!(is_valid_fmp4(&path, true));
        assert!(has_mfra_box(&path));

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn corrupt_sidx_and_trailing_garbage_rejected() {
        let dir = std::env::temp_dir().join("neonsong_media_fmp4_corrupt");
        let _ = fs::create_dir_all(&dir);
        let bad_path = dir.join("trailing.m4a");
        let mut bytes = build_valid_fixture(true);
        bytes.extend_from_slice(b"GARBAGE_BYTES");
        fs::write(&bad_path, bytes).unwrap();
        assert!(!is_valid_fmp4(&bad_path, true));
        let _ = fs::remove_dir_all(&dir);
    }
}
