use std::fs::{self, File};
use std::io::{BufReader, BufWriter, Read, Seek, SeekFrom, Write};
use std::path::Path;
use std::time::{SystemTime, UNIX_EPOCH};

use crate::tagging::ogg_crc32;

const COPY_BUFFER: usize = 64 * 1024;
const MAX_MOOV_BYTES: u64 = 8 * 1024 * 1024;
const MAX_BOX_WALK_DEPTH: usize = 32;
const STREAMINFO_TYPE: u8 = 0;
const STREAMINFO_LENGTH: usize = 34;
const LAST_METADATA_BLOCK_FLAG: u8 = 0x80;

const OGG_MAX_SEGMENTS: usize = 255;
const TARGET_PAGE_PAYLOAD: usize = 60 * 1024;
const MAX_OPUS_PACKET_BYTES: usize = 2 * 1024 * 1024;
const MAX_WEBM_TRACKS_BYTES: usize = 4 * 1024 * 1024;

// ---------------------------------------------------------------------------
// Shared MP4 box header reader
// ---------------------------------------------------------------------------

#[derive(Clone, Copy, Debug)]
struct Mp4BoxHeader {
    kind: [u8; 4],
    box_size: u64,
    header_size: u64,
}

fn read_mp4_box_header_at<R: Read + Seek>(r: &mut R, offset: u64, end: u64) -> Option<Mp4BoxHeader> {
    if offset.checked_add(8)? > end {
        return None;
    }
    r.seek(SeekFrom::Start(offset)).ok()?;
    let mut hdr = [0u8; 16];
    r.read_exact(&mut hdr[..8]).ok()?;
    let size32 = u32::from_be_bytes([hdr[0], hdr[1], hdr[2], hdr[3]]) as u64;
    let kind = [hdr[4], hdr[5], hdr[6], hdr[7]];
    let (box_size, header_size) = if size32 == 1 {
        if offset.checked_add(16)? > end {
            return None;
        }
        r.read_exact(&mut hdr[8..16]).ok()?;
        let s64 = u64::from_be_bytes(hdr[8..16].try_into().ok()?);
        if s64 < 16 {
            return None;
        }
        (s64, 16u64)
    } else if size32 == 0 {
        (end - offset, 8u64)
    } else {
        if size32 < 8 {
            return None;
        }
        (size32, 8u64)
    };
    if box_size < header_size || offset.checked_add(box_size)? > end {
        return None;
    }
    Some(Mp4BoxHeader {
        kind,
        box_size,
        header_size,
    })
}

// ---------------------------------------------------------------------------
// 1. Mp4EncryptionScanner
// ---------------------------------------------------------------------------

#[inline]
fn is_protection_box(kind: &[u8; 4]) -> bool {
    matches!(kind, b"senc" | b"saiz" | b"saio" | b"sbgp" | b"sgpd")
}

#[inline]
fn is_mp4_container_box(kind: &[u8; 4]) -> bool {
    matches!(
        kind,
        b"moov"
            | b"trak"
            | b"mdia"
            | b"minf"
            | b"stbl"
            | b"moof"
            | b"traf"
            | b"mfra"
            | b"edts"
            | b"mvex"
            | b"strk"
            | b"sinf"
            | b"schi"
    )
}

fn walk_encryption_boxes(
    reader: &mut BufReader<File>,
    start: u64,
    end: u64,
    depth: usize,
) -> bool {
    if depth >= MAX_BOX_WALK_DEPTH {
        return true; // Fail safe toward DRM on pathological nesting
    }
    let mut off = start;
    while off.saturating_add(8) <= end {
        let Some(hdr) = read_mp4_box_header_at(reader, off, end) else {
            return true;
        };
        if is_protection_box(&hdr.kind) {
            return true;
        }
        if is_mp4_container_box(&hdr.kind) && hdr.box_size > hdr.header_size {
            if walk_encryption_boxes(reader, off + hdr.header_size, off + hdr.box_size, depth + 1)
            {
                return true;
            }
        }
        if hdr.box_size == 0 {
            break;
        }
        off += hdr.box_size;
    }
    false
}

/// Mirrors `Mp4EncryptionScanner.isEncrypted`:
/// - Missing or 0-byte file -> `false`
/// - Valid BMFF box walk finding `senc`/`saiz`/`saio`/`sbgp`/`sgpd` -> `true`
/// - Corrupt/truncated box structure -> `true` (fails safe toward DRM path)
pub fn is_mp4_encrypted(path: &Path) -> bool {
    let Ok(meta) = fs::metadata(path) else {
        return false;
    };
    let len = meta.len();
    if !meta.is_file() || len == 0 {
        return false;
    }
    let Ok(f) = crate::media_files::read(path) else {
        return true;
    };
    let mut reader = BufReader::with_capacity(COPY_BUFFER, f);
    walk_encryption_boxes(&mut reader, 0, len, 0)
}

// ---------------------------------------------------------------------------
// 2. Mp4FlacRemuxer
// ---------------------------------------------------------------------------

struct Mp4FlacLayout {
    metadata_blocks: Vec<u8>,
    mdat_ranges: Vec<(u64, u64)>,
}

fn parse_flac_metadata_chain(payload: &[u8], start: usize) -> Option<Vec<u8>> {
    if start >= payload.len() || payload.len() - start < 4 {
        return None;
    }
    let mut cursor = start;
    let mut first = true;
    let mut last_block_start: Option<usize> = None;

    while cursor + 4 <= payload.len() {
        let first_byte = payload[cursor];
        let block_type = first_byte & 0x7F;
        let block_len = ((payload[cursor + 1] as usize) << 16)
            | ((payload[cursor + 2] as usize) << 8)
            | (payload[cursor + 3] as usize);

        if first && (block_type != STREAMINFO_TYPE || block_len != STREAMINFO_LENGTH) {
            return None;
        }
        if cursor + 4 + block_len > payload.len() {
            return None;
        }
        last_block_start = Some(cursor);
        first = false;
        cursor += 4 + block_len;
        if (first_byte & LAST_METADATA_BLOCK_FLAG) != 0 {
            break;
        }
    }

    let last_abs = last_block_start?;
    if first || cursor <= start {
        return None;
    }
    let mut blocks = payload[start..cursor].to_vec();
    let rel_last = last_abs - start;
    if let Some(b) = blocks.get_mut(rel_last) {
        *b |= LAST_METADATA_BLOCK_FLAG;
    }
    Some(blocks)
}

fn find_dfla_metadata_blocks(moov: &[u8]) -> Option<Vec<u8>> {
    let mut from = 0usize;
    while from + 4 <= moov.len() {
        let rel = moov[from..].windows(4).position(|w| w == b"dfLa")?;
        let tag_idx = from + rel;
        if tag_idx >= 4 {
            let box_start = tag_idx - 4;
            let declared = u32::from_be_bytes([
                moov[box_start],
                moov[box_start + 1],
                moov[box_start + 2],
                moov[box_start + 3],
            ]) as usize;
            let box_end = if declared >= 12 && box_start.saturating_add(declared) <= moov.len() {
                box_start + declared
            } else {
                moov.len()
            };
            let payload_start = tag_idx + 4;
            if payload_start < box_end {
                let payload = &moov[payload_start..box_end];
                if let Some(blocks) = parse_flac_metadata_chain(payload, 0) {
                    return Some(blocks);
                }
                if let Some(blocks) = parse_flac_metadata_chain(payload, 4) {
                    return Some(blocks);
                }
            }
        }
        from = tag_idx + 4;
    }
    None
}

fn read_mp4_flac_layout(path: &Path) -> Option<Mp4FlacLayout> {
    let meta = fs::metadata(path).ok()?;
    let file_len = meta.len();
    if !meta.is_file() || file_len == 0 {
        return None;
    }
    let mut f = crate::media_files::read(path).ok()?;
    let mut pos = 0u64;
    let mut metadata_blocks: Option<Vec<u8>> = None;
    let mut mdat_ranges = Vec::new();

    while pos.saturating_add(8) <= file_len {
        let Some(hdr) = read_mp4_box_header_at(&mut f, pos, file_len) else {
            break;
        };
        let payload_start = pos + hdr.header_size;
        let payload_size = hdr.box_size - hdr.header_size;
        match &hdr.kind {
            b"moov" => {
                if metadata_blocks.is_none() && (1..=MAX_MOOV_BYTES).contains(&payload_size) {
                    let mut moov = vec![0u8; payload_size as usize];
                    f.seek(SeekFrom::Start(payload_start)).ok()?;
                    f.read_exact(&mut moov).ok()?;
                    metadata_blocks = find_dfla_metadata_blocks(&moov);
                }
            }
            b"mdat" => {
                if payload_size > 0 {
                    mdat_ranges.push((payload_start, payload_size));
                }
            }
            _ => {}
        }
        pos += hdr.box_size;
    }

    Some(Mp4FlacLayout {
        metadata_blocks: metadata_blocks?,
        mdat_ranges,
    })
}

pub fn is_mp4_flac(path: &Path) -> bool {
    read_mp4_flac_layout(path).is_some()
}

pub fn remux_mp4_to_flac(input: &Path, output: &Path) -> bool {
    if !input.is_file() || input == output {
        return false;
    }
    if fs::metadata(output).map(|m| m.len() > 0).unwrap_or(false) {
        return false;
    }
    let Some(layout) = read_mp4_flac_layout(input) else {
        return false;
    };
    if layout.mdat_ranges.is_empty() {
        return false;
    }
    if let Some(parent) = output.parent() {
        if !parent.as_os_str().is_empty() && !parent.exists() && fs::create_dir_all(parent).is_err()
        {
            return false;
        }
    }

    let write_res = (|| -> std::io::Result<()> {
        let src = crate::media_files::read(input)?;
        let mut reader = BufReader::with_capacity(COPY_BUFFER, src);
        let dst = crate::media_files::create(output)?;
        let mut writer = BufWriter::with_capacity(COPY_BUFFER, dst);

        writer.write_all(b"fLaC")?;
        writer.write_all(&layout.metadata_blocks)?;

        let mut buf = vec![0u8; COPY_BUFFER];
        for &(offset, size) in &layout.mdat_ranges {
            reader.seek(SeekFrom::Start(offset))?;
            let mut remaining = size;
            while remaining > 0 {
                let want = (remaining as usize).min(buf.len());
                let read = reader.read(&mut buf[..want])?;
                if read == 0 {
                    return Err(std::io::Error::new(
                        std::io::ErrorKind::UnexpectedEof,
                        "truncated mdat while remuxing mp4 flac",
                    ));
                }
                writer.write_all(&buf[..read])?;
                remaining -= read as u64;
            }
        }
        writer.flush()?;
        writer.get_ref().sync_all()?;
        Ok(())
    })();

    if write_res.is_err() || fs::metadata(output).map(|m| m.len() == 0).unwrap_or(true) {
        let _ = fs::remove_file(output);
        return false;
    }
    true
}

// ---------------------------------------------------------------------------
// 3. WebmOpusRemuxer (pure EBML / Matroska -> Ogg Opus)
// ---------------------------------------------------------------------------

fn read_ebml_id_at<R: Read>(r: &mut R) -> std::io::Result<Option<u32>> {
    let mut b0 = [0u8; 1];
    match r.read_exact(&mut b0) {
        Ok(()) => {}
        Err(e) if e.kind() == std::io::ErrorKind::UnexpectedEof => return Ok(None),
        Err(e) => return Err(e),
    }
    let width = b0[0].leading_zeros() as usize + 1;
    if !(1..=4).contains(&width) {
        return Err(std::io::Error::new(
            std::io::ErrorKind::InvalidData,
            "invalid EBML element ID",
        ));
    }
    let mut raw = [0u8; 4];
    raw[0] = b0[0];
    if width > 1 {
        r.read_exact(&mut raw[1..width])?;
    }
    let mut id = 0u32;
    for &b in &raw[..width] {
        id = (id << 8) | (b as u32);
    }
    Ok(Some(id))
}

fn read_ebml_vint_value<R: Read>(r: &mut R, allow_unknown: bool) -> std::io::Result<Option<u64>> {
    let mut b0 = [0u8; 1];
    r.read_exact(&mut b0)?;
    let width = b0[0].leading_zeros() as usize + 1;
    if !(1..=8).contains(&width) {
        return Err(std::io::Error::new(
            std::io::ErrorKind::InvalidData,
            "invalid EBML VINT",
        ));
    }
    let mut raw = [0u8; 8];
    raw[0] = b0[0];
    if width > 1 {
        r.read_exact(&mut raw[1..width])?;
    }
    let mask = if width == 8 { 0u8 } else { (1u8 << (8 - width)) - 1 };
    let mut val = (raw[0] & mask) as u64;
    let mut all_ones = (raw[0] & mask) == mask;
    for &b in &raw[1..width] {
        val = (val << 8) | (b as u64);
        if b != 0xFF {
            all_ones = false;
        }
    }
    if all_ones && allow_unknown {
        Ok(None)
    } else {
        Ok(Some(val))
    }
}

fn slice_read_ebml_vint_id(slice: &[u8], pos: &mut usize) -> Option<u32> {
    let b0 = *slice.get(*pos)?;
    let width = b0.leading_zeros() as usize + 1;
    if !(1..=4).contains(&width) || *pos + width > slice.len() {
        return None;
    }
    let mut id = 0u32;
    for i in 0..width {
        id = (id << 8) | (slice[*pos + i] as u32);
    }
    *pos += width;
    Some(id)
}

fn slice_read_ebml_vint_num(slice: &[u8], pos: &mut usize) -> Option<u64> {
    let b0 = *slice.get(*pos)?;
    let width = b0.leading_zeros() as usize + 1;
    if !(1..=8).contains(&width) || *pos + width > slice.len() {
        return None;
    }
    let mask = if width == 8 { 0u8 } else { (1u8 << (8 - width)) - 1 };
    let mut val = (b0 & mask) as u64;
    for i in 1..width {
        val = (val << 8) | (slice[*pos + i] as u64);
    }
    *pos += width;
    Some(val)
}

fn slice_read_be_uint(bytes: &[u8]) -> u64 {
    let mut val = 0u64;
    for &b in bytes.iter().take(8) {
        val = (val << 8) | (b as u64);
    }
    val
}

fn slice_read_be_float(bytes: &[u8]) -> Option<f64> {
    match bytes.len() {
        4 => Some(f32::from_be_bytes(bytes.try_into().ok()?) as f64),
        8 => Some(f64::from_be_bytes(bytes.try_into().ok()?)),
        _ => None,
    }
}

fn opus_packet_duration_samples(packet: &[u8]) -> Option<u64> {
    let &toc = packet.first()?;
    let config = (toc >> 3) as usize;
    let samples_per_frame: u64 = if config < 12 {
        match config & 0x03 {
            0 => 480,
            1 => 960,
            2 => 1_920,
            _ => 2_880,
        }
    } else if config < 16 {
        if (config & 0x01) == 0 {
            480
        } else {
            960
        }
    } else {
        120u64 << (config & 0x03)
    };
    let frame_count: u64 = match toc & 0x03 {
        0 => 1,
        1 | 2 => 2,
        _ => (*packet.get(1)? & 0x3F) as u64,
    };
    if !(1..=48).contains(&frame_count) {
        return None;
    }
    let total = samples_per_frame.saturating_mul(frame_count);
    (120..=5_760).contains(&total).then_some(total)
}

fn parse_info_duration_us(info_bytes: &[u8]) -> u64 {
    let mut timecode_scale_ns: u64 = 1_000_000;
    let mut raw_duration: Option<f64> = None;
    let mut pos = 0usize;
    while pos < info_bytes.len() {
        let Some(eid) = slice_read_ebml_vint_id(info_bytes, &mut pos) else {
            break;
        };
        let Some(elen) = slice_read_ebml_vint_num(info_bytes, &mut pos) else {
            break;
        };
        let end = pos.saturating_add(elen as usize);
        if end > info_bytes.len() {
            break;
        }
        let body = &info_bytes[pos..end];
        match eid {
            0x2A_D7B1 => {
                let s = slice_read_be_uint(body);
                if s > 0 {
                    timecode_scale_ns = s;
                }
            }
            0x4489 => {
                raw_duration = slice_read_be_float(body);
            }
            _ => {}
        }
        pos = end;
    }
    match raw_duration {
        Some(d) if d.is_finite() && d > 0.0 => {
            ((d * timecode_scale_ns as f64) / 1_000.0).round().max(0.0) as u64
        }
        _ => 0,
    }
}

struct OpusTrackInfo {
    track_number: u64,
    opus_head: Vec<u8>,
}

fn parse_tracks_for_opus(tracks_bytes: &[u8]) -> Option<OpusTrackInfo> {
    let mut pos = 0usize;
    while pos < tracks_bytes.len() {
        let eid = slice_read_ebml_vint_id(tracks_bytes, &mut pos)?;
        let elen = slice_read_ebml_vint_num(tracks_bytes, &mut pos)? as usize;
        let end = pos.saturating_add(elen).min(tracks_bytes.len());
        if eid == 0xAE {
            // TrackEntry
            let entry = &tracks_bytes[pos..end];
            let mut ep = 0usize;
            let mut track_no: Option<u64> = None;
            let mut codec_id: Option<&str> = None;
            let mut codec_private: Option<&[u8]> = None;
            let mut has_content_encoding = false;

            while ep < entry.len() {
                let Some(fid) = slice_read_ebml_vint_id(entry, &mut ep) else {
                    break;
                };
                let Some(flen) = slice_read_ebml_vint_num(entry, &mut ep) else {
                    break;
                };
                let fend = ep.saturating_add(flen as usize);
                if fend > entry.len() {
                    break;
                }
                let fbody = &entry[ep..fend];
                match fid {
                    0xD7 => track_no = Some(slice_read_be_uint(fbody)),
                    0x86 => codec_id = std::str::from_utf8(fbody).ok(),
                    0x63A2 => codec_private = Some(fbody),
                    0x6D80 => has_content_encoding = true,
                    _ => {}
                }
                ep = fend;
            }

            if !has_content_encoding {
                if let (Some(num), Some(cid), Some(priv_bytes)) = (track_no, codec_id, codec_private)
                {
                    if cid.trim_end_matches('\0') == "A_OPUS"
                        && priv_bytes.starts_with(b"OpusHead")
                        && priv_bytes.len() >= 19
                    {
                        return Some(OpusTrackInfo {
                            track_number: num,
                            opus_head: priv_bytes.to_vec(),
                        });
                    }
                }
            }
        }
        pos = end;
    }
    None
}

fn extract_frames_from_block<'a>(block: &'a [u8], target_track_num: u64) -> Option<Vec<&'a [u8]>> {
    let mut pos = 0usize;
    let track_num = slice_read_ebml_vint_num(block, &mut pos)?;
    if track_num != target_track_num {
        return Some(Vec::new()); // Skip video/other track cleanly
    }
    // 2 bytes timecode + 1 byte flags
    if pos + 3 > block.len() {
        return None;
    }
    let flags = block[pos + 2];
    pos += 3;
    let lacing = (flags >> 1) & 0x03;

    match lacing {
        0 => {
            if pos >= block.len() {
                return Some(Vec::new());
            }
            Some(vec![&block[pos..]])
        }
        2 => {
            // Fixed-size lacing
            let num_frames = (*block.get(pos)? as usize) + 1;
            pos += 1;
            let rem = block.len().checked_sub(pos)?;
            if rem % num_frames != 0 {
                return None;
            }
            let frame_len = rem / num_frames;
            let mut frames = Vec::with_capacity(num_frames);
            for i in 0..num_frames {
                let s = pos + i * frame_len;
                frames.push(&block[s..s + frame_len]);
            }
            Some(frames)
        }
        1 => {
            // Xiph lacing
            let num_frames = (*block.get(pos)? as usize) + 1;
            pos += 1;
            let mut sizes = Vec::with_capacity(num_frames);
            for _ in 0..num_frames - 1 {
                let mut sz = 0usize;
                loop {
                    let b = *block.get(pos)?;
                    pos += 1;
                    sz = sz.checked_add(b as usize)?;
                    if b != 255 {
                        break;
                    }
                }
                sizes.push(sz);
            }
            let mut frames = Vec::with_capacity(num_frames);
            for sz in sizes {
                if pos.checked_add(sz)? > block.len() {
                    return None;
                }
                frames.push(&block[pos..pos + sz]);
                pos += sz;
            }
            frames.push(&block[pos..]);
            Some(frames)
        }
        3 => {
            // EBML lacing (signed offsets after first unsigned VINT)
            let num_frames = (*block.get(pos)? as usize) + 1;
            pos += 1;
            let first_sz = slice_read_ebml_vint_num(block, &mut pos)? as usize;
            let mut sizes = Vec::with_capacity(num_frames);
            sizes.push(first_sz);
            let mut prev = first_sz as i64;
            for _ in 1..num_frames - 1 {
                let b0 = *block.get(pos)?;
                let width = b0.leading_zeros() as usize + 1;
                if !(1..=8).contains(&width) || pos + width > block.len() {
                    return None;
                }
                let mask = if width == 8 { 0u8 } else { (1u8 << (8 - width)) - 1 };
                let mut raw = (b0 & mask) as u64;
                for i in 1..width {
                    raw = (raw << 8) | (block[pos + i] as u64);
                }
                pos += width;
                let bias = (1i64 << (7 * width - 1)) - 1;
                let delta = raw as i64 - bias;
                let next_sz = prev + delta;
                if next_sz < 0 {
                    return None;
                }
                prev = next_sz;
                sizes.push(next_sz as usize);
            }
            let mut frames = Vec::with_capacity(num_frames);
            for sz in sizes {
                if pos.checked_add(sz)? > block.len() {
                    return None;
                }
                frames.push(&block[pos..pos + sz]);
                pos += sz;
            }
            frames.push(&block[pos..]);
            Some(frames)
        }
        _ => None,
    }
}

fn empty_opus_tags_packet() -> Vec<u8> {
    let vendor = b"Neon Song";
    let mut out = Vec::with_capacity(16 + vendor.len());
    out.extend_from_slice(b"OpusTags");
    out.extend_from_slice(&(vendor.len() as u32).to_le_bytes());
    out.extend_from_slice(vendor);
    out.extend_from_slice(&0u32.to_le_bytes());
    out
}

fn packet_lacing_bytes(packet_len: usize) -> Vec<u8> {
    let full = packet_len / 255;
    let mut out = vec![255u8; full + 1];
    out[full] = (packet_len % 255) as u8;
    out
}

fn write_ogg_page_raw<W: Write>(
    writer: &mut W,
    header_type: u8,
    granule_pos: i64,
    serial: u32,
    seq: u32,
    lacing: &[u8],
    payload: &[u8],
) -> std::io::Result<()> {
    if lacing.len() > OGG_MAX_SEGMENTS {
        return Err(std::io::Error::new(
            std::io::ErrorKind::InvalidInput,
            "too many Ogg segments on page",
        ));
    }
    let mut page = Vec::with_capacity(27 + lacing.len() + payload.len());
    page.extend_from_slice(b"OggS");
    page.push(0);
    page.push(header_type);
    page.extend_from_slice(&granule_pos.to_le_bytes());
    page.extend_from_slice(&serial.to_le_bytes());
    page.extend_from_slice(&seq.to_le_bytes());
    page.extend_from_slice(&[0u8; 4]);
    page.push(lacing.len() as u8);
    page.extend_from_slice(lacing);
    page.extend_from_slice(payload);

    let crc = ogg_crc32(&page);
    page[22..26].copy_from_slice(&crc.to_le_bytes());
    writer.write_all(&page)
}

fn write_packet_page<W: Write>(
    writer: &mut W,
    packet: &[u8],
    header_type: u8,
    granule_pos: i64,
    serial: u32,
    seq: u32,
) -> std::io::Result<()> {
    let lacing = packet_lacing_bytes(packet.len());
    write_ogg_page_raw(writer, header_type, granule_pos, serial, seq, &lacing, packet)
}

pub fn remux_webm_to_opus(input_webm: &Path, output_opus: &Path) -> bool {
    if !input_webm.is_file() || input_webm == output_opus {
        return false;
    }
    if fs::metadata(output_opus).map(|m| m.len() > 0).unwrap_or(false) {
        return false;
    }
    let Ok(file_len) = fs::metadata(input_webm).map(|m| m.len()) else {
        return false;
    };
    if file_len < 16 {
        return false;
    }

    let Ok(src_file) = crate::media_files::read(input_webm) else {
        return false;
    };
    let mut reader = BufReader::with_capacity(COPY_BUFFER, src_file);

    // 1. Validate EBML Header + Segment
    let (seg_end, opus_track, declared_duration_us, first_cluster_pos) = (|| -> Option<(u64, OpusTrackInfo, u64, u64)> {
        let ebml_id = read_ebml_id_at(&mut reader).ok()??;
        if ebml_id != 0x1A45_DFA3 {
            return None;
        }
        let ebml_size = read_ebml_vint_value(&mut reader, false).ok()??;
        reader.seek(SeekFrom::Current(ebml_size as i64)).ok()?;

        let seg_id = read_ebml_id_at(&mut reader).ok()??;
        if seg_id != 0x1853_8067 {
            return None;
        }
        let seg_size_opt = read_ebml_vint_value(&mut reader, true).ok()?;
        let seg_start = reader.stream_position().ok()?;
        let seg_end = match seg_size_opt {
            Some(sz) => seg_start.saturating_add(sz).min(file_len),
            None => file_len,
        };

        let mut duration_us = 0u64;
        let mut opus_info: Option<OpusTrackInfo> = None;
        let mut first_cluster: Option<u64> = None;

        while reader.stream_position().ok()? < seg_end {
            let cur = reader.stream_position().ok()?;
            let Some(eid) = read_ebml_id_at(&mut reader).ok()? else {
                break;
            };
            let esize_opt = read_ebml_vint_value(&mut reader, true).ok()?;
            let payload_pos = reader.stream_position().ok()?;

            if eid == 0x1F43_B675 {
                // Cluster starts here
                first_cluster = Some(cur);
                break;
            }
            let esize = match esize_opt {
                Some(s) => s,
                None => break,
            };
            let next_pos = payload_pos.saturating_add(esize).min(seg_end);

            if eid == 0x1549_A966 && esize <= 256 * 1024 {
                let mut info_buf = vec![0u8; esize as usize];
                reader.read_exact(&mut info_buf).ok()?;
                duration_us = parse_info_duration_us(&info_buf);
            } else if eid == 0x1654_AE6B && esize <= MAX_WEBM_TRACKS_BYTES as u64 {
                let mut tracks_buf = vec![0u8; esize as usize];
                reader.read_exact(&mut tracks_buf).ok()?;
                opus_info = parse_tracks_for_opus(&tracks_buf);
            } else {
                reader.seek(SeekFrom::Start(next_pos)).ok()?;
            }
        }

        Some((seg_end, opus_info?, duration_us, first_cluster?))
    })()
    .unwrap_or_else(|| (0, OpusTrackInfo { track_number: 0, opus_head: Vec::new() }, 0, 0));

    if opus_track.opus_head.is_empty() || first_cluster_pos == 0 {
        return false;
    }

    if let Some(parent) = output_opus.parent() {
        if !parent.as_os_str().is_empty() && !parent.exists() && fs::create_dir_all(parent).is_err()
        {
            return false;
        }
    }

    let nanos = SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.subsec_nanos() as u64)
        .unwrap_or(1);
    let serial_raw = (file_len ^ nanos) as u32;
    let serial = if serial_raw == 0 { 1 } else { serial_raw };
    let pre_skip = u16::from_le_bytes([opus_track.opus_head[10], opus_track.opus_head[11]]) as u64;

    let remux_res = (|| -> std::io::Result<usize> {
        let dst = crate::media_files::create(output_opus)?;
        let mut writer = BufWriter::with_capacity(COPY_BUFFER, dst);

        struct OggOpusMuxer<W: Write> {
            writer: W,
            serial: u32,
            seq: u32,
            pre_skip: u64,
            declared_duration_us: u64,
            page_lacing: Vec<u8>,
            page_payload: Vec<u8>,
            total_samples: u64,
            prev_page_granule: u64,
            last_packet_samples: u64,
            packet_count: usize,
        }

        impl<W: Write> OggOpusMuxer<W> {
            fn flush_audio_page(&mut self, end_of_stream: bool) -> std::io::Result<()> {
                if self.page_lacing.is_empty() {
                    return Ok(());
                }
                let mut page_granule = self.total_samples;
                if end_of_stream && self.declared_duration_us > 0 {
                    let declared_end = self.pre_skip
                        + ((self.declared_duration_us * 48_000 + 500_000) / 1_000_000);
                    let earliest_valid = self
                        .total_samples
                        .saturating_sub(self.last_packet_samples)
                        .max(self.prev_page_granule);
                    if declared_end >= earliest_valid && declared_end <= self.total_samples {
                        page_granule = declared_end;
                    }
                }
                write_ogg_page_raw(
                    &mut self.writer,
                    if end_of_stream { 0x04 } else { 0x00 },
                    page_granule as i64,
                    self.serial,
                    self.seq,
                    &self.page_lacing,
                    &self.page_payload,
                )?;
                self.seq += 1;
                self.prev_page_granule = page_granule;
                self.page_lacing.clear();
                self.page_payload.clear();
                Ok(())
            }

            fn push_block(&mut self, block: &[u8], track_num: u64) -> std::io::Result<()> {
                let Some(frames) = extract_frames_from_block(block, track_num) else {
                    return Err(std::io::Error::new(
                        std::io::ErrorKind::InvalidData,
                        "malformed WebM block",
                    ));
                };
                for pkt in frames {
                    let Some(pkt_samples) = opus_packet_duration_samples(pkt) else {
                        return Err(std::io::Error::new(
                            std::io::ErrorKind::InvalidData,
                            "invalid Opus TOC in WebM packet",
                        ));
                    };
                    let pkt_lacing = packet_lacing_bytes(pkt.len());
                    if self.page_lacing.len() + pkt_lacing.len() > OGG_MAX_SEGMENTS
                        || self.page_payload.len() + pkt.len() > TARGET_PAGE_PAYLOAD
                    {
                        self.flush_audio_page(false)?;
                    }
                    self.page_lacing.extend_from_slice(&pkt_lacing);
                    self.page_payload.extend_from_slice(pkt);
                    self.total_samples += pkt_samples;
                    self.last_packet_samples = pkt_samples;
                    self.packet_count += 1;
                }
                Ok(())
            }
        }

        write_packet_page(&mut writer, &opus_track.opus_head, 0x02, 0, serial, 0)?;
        let tags_pkt = empty_opus_tags_packet();
        write_packet_page(&mut writer, &tags_pkt, 0x00, 0, serial, 1)?;

        let mut muxer = OggOpusMuxer {
            writer,
            serial,
            seq: 2,
            pre_skip,
            declared_duration_us,
            page_lacing: Vec::with_capacity(OGG_MAX_SEGMENTS),
            page_payload: Vec::with_capacity(TARGET_PAGE_PAYLOAD + 1024),
            total_samples: 0,
            prev_page_granule: 0,
            last_packet_samples: 0,
            packet_count: 0,
        };

        reader.seek(SeekFrom::Start(first_cluster_pos))?;
        let mut block_buf: Vec<u8> = Vec::new();

        while reader.stream_position()? < seg_end {
            let Some(cid) = read_ebml_id_at(&mut reader)? else {
                break;
            };
            let csize_opt = read_ebml_vint_value(&mut reader, true)?;
            let cpayload = reader.stream_position()?;
            if cid != 0x1F43_B675 {
                match csize_opt {
                    Some(sz) => {
                        reader.seek(SeekFrom::Start(cpayload.saturating_add(sz).min(seg_end)))?;
                        continue;
                    }
                    None => break,
                }
            }

            let cluster_end = match csize_opt {
                Some(sz) => cpayload.saturating_add(sz).min(seg_end),
                None => seg_end,
            };

            while reader.stream_position()? < cluster_end {
                let pos_before = reader.stream_position()?;
                let Some(eid) = read_ebml_id_at(&mut reader)? else {
                    break;
                };
                if csize_opt.is_none()
                    && (eid == 0x1F43_B675 || eid == 0x1C53_BB6B || eid == 0x1254_C367)
                {
                    reader.seek(SeekFrom::Start(pos_before))?;
                    break;
                }
                let esize_opt = read_ebml_vint_value(&mut reader, true)?;
                let epayload = reader.stream_position()?;
                let Some(esize) = esize_opt else {
                    break;
                };
                let next_el = epayload.saturating_add(esize).min(cluster_end);

                if eid == 0xA3 {
                    if esize > MAX_OPUS_PACKET_BYTES as u64 {
                        return Err(std::io::Error::new(
                            std::io::ErrorKind::InvalidData,
                            "SimpleBlock exceeds max packet size",
                        ));
                    }
                    block_buf.resize(esize as usize, 0);
                    reader.read_exact(&mut block_buf)?;
                    muxer.push_block(&block_buf, opus_track.track_number)?;
                } else if eid == 0xA0 {
                    while reader.stream_position()? < next_el {
                        let Some(gid) = read_ebml_id_at(&mut reader)? else {
                            break;
                        };
                        let Some(gsize) = read_ebml_vint_value(&mut reader, true)? else {
                            break;
                        };
                        let gpayload = reader.stream_position()?;
                        let gnext = gpayload.saturating_add(gsize).min(next_el);
                        if gid == 0xA1 && gsize <= MAX_OPUS_PACKET_BYTES as u64 {
                            block_buf.resize(gsize as usize, 0);
                            reader.read_exact(&mut block_buf)?;
                            muxer.push_block(&block_buf, opus_track.track_number)?;
                        } else {
                            reader.seek(SeekFrom::Start(gnext))?;
                        }
                    }
                } else {
                    reader.seek(SeekFrom::Start(next_el))?;
                }
            }
        }

        if muxer.packet_count == 0 {
            return Err(std::io::Error::new(
                std::io::ErrorKind::InvalidData,
                "WebM contains no Opus audio packets",
            ));
        }

        muxer.flush_audio_page(true)?;
        muxer.writer.flush()?;
        muxer.writer.get_ref().sync_all()?;
        Ok(muxer.packet_count)
    })();

    let valid = remux_res.is_ok()
        && fs::metadata(output_opus).map(|m| m.len() > 64).unwrap_or(false)
        && crate::media_files::read(output_opus)
            .and_then(|mut f| {
                let mut h = [0u8; 4];
                f.read_exact(&mut h)?;
                Ok(&h == b"OggS")
            })
            .unwrap_or(false);

    if !valid {
        let _ = fs::remove_file(output_opus);
    }
    valid
}

#[cfg(test)]
mod tests {
    use super::*;

    fn unique_dir(tag: &str) -> std::path::PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let d = std::env::temp_dir().join(format!("neonsong_remux_test_{}_{}", tag, nanos));
        let _ = fs::create_dir_all(&d);
        d
    }

    fn wrap(box_type: &[u8; 4], body: &[u8]) -> Vec<u8> {
        let sz = (8 + body.len()) as u32;
        let mut out = Vec::with_capacity(sz as usize);
        out.extend_from_slice(&sz.to_be_bytes());
        out.extend_from_slice(box_type);
        out.extend_from_slice(body);
        out
    }

    fn ebml_vint_minimal(val: u64) -> Vec<u8> {
        for w in 1..=8usize {
            let max_val = if w == 8 { (1u64 << 56) - 2 } else { (1u64 << (7 * w)) - 2 };
            if val <= max_val {
                let mut out = vec![0u8; w];
                let mut v = val;
                for idx in (0..w).rev() {
                    out[idx] = (v & 0xFF) as u8;
                    v >>= 8;
                }
                out[0] |= 1u8 << (8 - w);
                return out;
            }
        }
        vec![]
    }

    fn ebml_elem(id: &[u8], body: &[u8]) -> Vec<u8> {
        let sz = ebml_vint_minimal(body.len() as u64);
        let mut out = Vec::with_capacity(id.len() + sz.len() + body.len());
        out.extend_from_slice(id);
        out.extend_from_slice(&sz);
        out.extend_from_slice(body);
        out
    }

    #[test]
    fn mp4_encryption_scanner_distinguishes_clear_and_cenc() {
        let dir = unique_dir("enc");
        let clear_path = dir.join("clear.m4a");
        let ftyp = wrap(b"ftyp", b"isom\0\0\0\0");
        let moov = wrap(b"moov", &wrap(b"mvhd", &[0u8; 24]));
        // Put literal ASCII "senc" inside mdat payload — must NOT trigger false positive!
        let mdat = wrap(b"mdat", b"random_senc_payload_bytes");
        fs::write(&clear_path, [ftyp.clone(), moov.clone(), mdat.clone()].concat()).unwrap();
        assert!(!is_mp4_encrypted(&clear_path));

        let cenc_path = dir.join("cenc.m4a");
        let traf = wrap(b"traf", &wrap(b"senc", &[0u8; 16]));
        let moof = wrap(b"moof", &traf);
        fs::write(&cenc_path, [ftyp, moov, moof, mdat].concat()).unwrap();
        assert!(is_mp4_encrypted(&cenc_path));

        let truncated_path = dir.join("trunc.m4a");
        fs::write(&truncated_path, [0u8, 0, 0, 32, b'f', b't', b'y', b'p']).unwrap();
        assert!(is_mp4_encrypted(&truncated_path));

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn mp4_flac_remux_extracts_blocks_and_mdat_bit_exact() {
        let dir = unique_dir("flac_remux");
        let input = dir.join("in.m4a");
        let output = dir.join("out.flac");

        let mut dfla_payload = vec![0u8; 4]; // FullBox version + flags
        dfla_payload.push(0x00); // NOT marked last yet -> remuxer must set 0x80!
        dfla_payload.extend_from_slice(&[0x00, 0x00, 34]);
        dfla_payload.extend_from_slice(&[0x55u8; 34]);
        let dfla = wrap(b"dfLa", &dfla_payload);
        let moov = wrap(b"moov", &wrap(b"trak", &dfla));
        let mdat1 = wrap(b"mdat", &[1, 2, 3, 4]);
        let mdat2 = wrap(b"mdat", &[5, 6, 7, 8]);

        fs::write(&input, [wrap(b"ftyp", b"dash\0\0\0\0"), moov, mdat1, mdat2].concat()).unwrap();
        assert!(is_mp4_flac(&input));
        assert!(remux_mp4_to_flac(&input, &output));

        let out_bytes = fs::read(&output).unwrap();
        assert_eq!(&out_bytes[0..4], b"fLaC");
        assert_eq!(out_bytes[4], 0x80); // Last metadata block flag forced!
        assert_eq!(&out_bytes[8..42], &[0x55u8; 34]);
        assert_eq!(&out_bytes[42..], &[1, 2, 3, 4, 5, 6, 7, 8]);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn webm_opus_remux_produces_valid_ogg_stream() {
        let dir = unique_dir("webm_remux");
        let input = dir.join("in.webm");
        let output = dir.join("out.opus");

        let opus_head = b"OpusHead\x01\x02\x38\x01\x80\xBB\x00\x00\x00\x00\x00";
        let mut entry = Vec::new();
        entry.extend_from_slice(&ebml_elem(&[0xD7], &[1u8])); // TrackNumber = 1
        entry.extend_from_slice(&ebml_elem(&[0x86], b"A_OPUS")); // CodecID
        entry.extend_from_slice(&ebml_elem(&[0x63, 0xA2], opus_head)); // CodecPrivate
        let track_entry = ebml_elem(&[0xAE], &entry);
        let tracks = ebml_elem(&[0x16, 0x54, 0xAE, 0x6B], &track_entry);

        // Build SimpleBlock for track 1 (VINT 0x81), tc 0 (0,0), flags 0, 20ms mono opus TOC=0xFC frame
        let opus_pkt = [0xFCu8, 0x01, 0x02, 0x03];
        let mut sb1 = vec![0x81u8, 0x00, 0x00, 0x00];
        sb1.extend_from_slice(&opus_pkt);
        let mut sb2 = vec![0x81u8, 0x00, 0x14, 0x00];
        sb2.extend_from_slice(&opus_pkt);

        let mut cluster_body = Vec::new();
        cluster_body.extend_from_slice(&ebml_elem(&[0xE7], &[0u8]));
        cluster_body.extend_from_slice(&ebml_elem(&[0xA3], &sb1));
        cluster_body.extend_from_slice(&ebml_elem(&[0xA3], &sb2));
        let cluster = ebml_elem(&[0x1F, 0x43, 0xB6, 0x75], &cluster_body);

        let mut seg_body = Vec::new();
        seg_body.extend_from_slice(&tracks);
        seg_body.extend_from_slice(&cluster);
        let segment = ebml_elem(&[0x18, 0x53, 0x80, 0x67], &seg_body);
        let ebml_hdr = ebml_elem(&[0x1A, 0x45, 0xDF, 0xA3], &ebml_elem(&[0x42, 0x82], b"webm"));

        fs::write(&input, [ebml_hdr, segment].concat()).unwrap();
        assert!(remux_webm_to_opus(&input, &output));

        let out_bytes = fs::read(&output).unwrap();
        assert!(out_bytes.starts_with(b"OggS"));
        assert!(out_bytes.windows(8).any(|w| w == b"OpusHead"));
        assert!(out_bytes.windows(8).any(|w| w == b"OpusTags"));
        assert!(out_bytes.windows(4).any(|w| w == &opus_pkt));
        let _ = fs::remove_dir_all(&dir);
    }
}
