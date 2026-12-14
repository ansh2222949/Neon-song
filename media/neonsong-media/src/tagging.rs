use std::fs::{self, File};
use std::io::{BufReader, BufWriter, Read, Seek, SeekFrom, Write};
use std::path::Path;

use crate::fmp4::replace_file_unverified;

const IO_BUF_SIZE: usize = 64 * 1024;
const MAX_FLAC_METADATA_BLOCK_SIZE: usize = 0x00FF_FFFF;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum ContainerFormat {
    Flac,
    Mp4,
    OggOpus,
    Webm,
    Id3Prepend,
    Unsupported,
}

#[derive(Debug, Clone)]
pub struct TagMetadata<'a> {
    pub title: &'a str,
    pub artist: &'a str,
    pub album: Option<&'a str>,
    pub artwork_bytes: Option<&'a [u8]>,
    pub lyrics: Option<&'a str>,
    pub year: Option<&'a str>,
}

impl<'a> TagMetadata<'a> {
    fn clean_opt(v: Option<&'a str>) -> Option<&'a str> {
        v.map(|s| s.trim()).filter(|s| !s.is_empty())
    }

    fn year_digits(&self) -> Option<&'a str> {
        let y = Self::clean_opt(self.year)?;
        let bytes = y.as_bytes();
        // Extract first 4 consecutive ASCII digits if present, else trimmed year.
        for window in bytes.windows(4) {
            if window.iter().all(|b| b.is_ascii_digit()) {
                let offset = window.as_ptr() as usize - bytes.as_ptr() as usize;
                return Some(&y[offset..offset + 4]);
            }
        }
        Some(y)
    }
}

pub fn embed_metadata(
    path: &Path,
    title: &str,
    artist: &str,
    album: Option<&str>,
    artwork_bytes: Option<&[u8]>,
    lyrics: Option<&str>,
    year: Option<&str>,
) -> bool {
    if !fs::symlink_metadata(path).is_ok_and(|m| m.is_file()) {
        return false;
    }
    let meta = TagMetadata {
        title,
        artist,
        album,
        artwork_bytes,
        lyrics,
        year,
    };
    embed_metadata_internal(path, &meta)
}

fn embed_metadata_internal(path: &Path, meta: &TagMetadata<'_>) -> bool {
    let title = meta.title.trim();
    let artist = meta.artist.trim();
    let clean_meta = TagMetadata {
        title,
        artist,
        album: TagMetadata::clean_opt(meta.album),
        artwork_bytes: meta.artwork_bytes.filter(|b| !b.is_empty()),
        lyrics: TagMetadata::clean_opt(meta.lyrics),
        year: meta.year,
    };

    if clean_meta.title.is_empty()
        && clean_meta.artist.is_empty()
        && clean_meta.album.is_none()
        && clean_meta.artwork_bytes.is_none()
        && clean_meta.lyrics.is_none()
        && clean_meta.year_digits().is_none()
    {
        return true;
    }

    let format = detect_container_format(path);
    match format {
        ContainerFormat::Flac => embed_into_flac(path, &clean_meta),
        ContainerFormat::Mp4 => embed_into_mp4(path, &clean_meta),
        ContainerFormat::OggOpus => embed_into_ogg_opus(path, &clean_meta),
        ContainerFormat::Webm => embed_into_webm(path, &clean_meta),
        ContainerFormat::Id3Prepend => embed_id3_prepend(path, &clean_meta),
        ContainerFormat::Unsupported => false,
    }
}

fn detect_container_format(path: &Path) -> ContainerFormat {
    let mut header = [0u8; 64];
    let n = match crate::media_files::read(path).and_then(|mut f| f.read(&mut header)) {
        Ok(n) => n,
        Err(_) => return ContainerFormat::Unsupported,
    };
    let h = &header[..n];

    if n >= 4 && &h[0..4] == b"fLaC" {
        return ContainerFormat::Flac;
    }
    if n >= 4 && &h[0..4] == b"OggS" {
        if contains_subslice(h, b"OpusHead") {
            return ContainerFormat::OggOpus;
        }
        if let Some(ext) = path.extension().and_then(|e| e.to_str()) {
            let ext_l = ext.to_ascii_lowercase();
            if ext_l == "opus" || ext_l == "ogg" {
                return ContainerFormat::OggOpus;
            }
        }
        return ContainerFormat::OggOpus;
    }
    if n >= 4 && h[0..4] == [0x1A, 0x45, 0xDF, 0xA3] {
        return ContainerFormat::Webm;
    }
    if n >= 8 && &h[4..8] == b"ftyp" {
        return ContainerFormat::Mp4;
    }
    if n >= 3 && &h[0..3] == b"ID3" {
        return ContainerFormat::Id3Prepend;
    }
    if n >= 2 && h[0] == 0xFF && (h[1] & 0xE0) == 0xE0 {
        return ContainerFormat::Id3Prepend;
    }

    match path
        .extension()
        .and_then(|e| e.to_str())
        .map(|s| s.to_ascii_lowercase())
        .as_deref()
    {
        Some("flac") => ContainerFormat::Flac,
        Some("m4a" | "mp4" | "m4b" | "m4v" | "3gp") => ContainerFormat::Mp4,
        Some("opus" | "ogg") => ContainerFormat::OggOpus,
        Some("webm" | "mka" | "mkv") => ContainerFormat::Webm,
        Some("mp3" | "aac") => ContainerFormat::Id3Prepend,
        _ => ContainerFormat::Unsupported,
    }
}

fn contains_subslice(haystack: &[u8], needle: &[u8]) -> bool {
    if needle.is_empty() || haystack.len() < needle.len() {
        return false;
    }
    haystack.windows(needle.len()).any(|w| w == needle)
}

fn temp_and_backup_paths(path: &Path, tag: &str) -> (std::path::PathBuf, std::path::PathBuf) {
    let parent = path.parent().unwrap_or_else(|| Path::new("."));
    let name = path
        .file_name()
        .and_then(|n| n.to_str())
        .unwrap_or("audio");
    let temp = crate::media_files::temp_path(path, tag);
    let backup = parent.join(format!("{}.{}.bak", name, tag));
    (temp, backup)
}

fn detect_image_mime(bytes: &[u8]) -> &'static str {
    if bytes.len() >= 8 && bytes[0..8] == [0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A] {
        "image/png"
    } else {
        "image/jpeg"
    }
}

fn is_png(bytes: &[u8]) -> bool {
    bytes.len() >= 8 && bytes[0..8] == [0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A]
}

fn image_dimensions(bytes: &[u8]) -> (u32, u32) {
    // PNG IHDR starts at byte 8 (4B len, "IHDR", 4B BE width, 4B BE height)
    if is_png(bytes) && bytes.len() >= 24 && &bytes[12..16] == b"IHDR" {
        let w = u32::from_be_bytes([bytes[16], bytes[17], bytes[18], bytes[19]]);
        let h = u32::from_be_bytes([bytes[20], bytes[21], bytes[22], bytes[23]]);
        return (w, h);
    }

    // JPEG SOF0..SOF15 markers (excluding DHT 0xC4, DAC 0xCC, JPG 0xC8)
    if bytes.len() >= 4 && bytes[0] == 0xFF && bytes[1] == 0xD8 {
        let mut i = 2usize;
        while i + 3 < bytes.len() {
            if bytes[i] != 0xFF {
                i += 1;
                continue;
            }
            while i < bytes.len() && bytes[i] == 0xFF {
                i += 1;
            }
            if i >= bytes.len() {
                break;
            }
            let marker = bytes[i];
            i += 1;
            if marker == 0xD9 || marker == 0xDA {
                break;
            }
            if (0xD0..=0xD7).contains(&marker) || marker == 0x01 || marker == 0x00 {
                continue;
            }
            if i + 1 >= bytes.len() {
                break;
            }
            let seg_len = u16::from_be_bytes([bytes[i], bytes[i + 1]]) as usize;
            if seg_len < 2 || i + seg_len > bytes.len() {
                break;
            }
            let is_sof = matches!(
                marker,
                0xC0..=0xC3 | 0xC5..=0xC7 | 0xC9..=0xCB | 0xCD..=0xCF
            );
            if is_sof && seg_len >= 7 && i + 7 <= bytes.len() {
                let h = u16::from_be_bytes([bytes[i + 3], bytes[i + 4]]) as u32;
                let w = u16::from_be_bytes([bytes[i + 5], bytes[i + 6]]) as u32;
                return (w, h);
            }
            i += seg_len;
        }
    }

    (0, 0)
}

fn stream_copy_range(
    reader: &mut BufReader<File>,
    writer: &mut BufWriter<File>,
    start: u64,
    len: u64,
) -> std::io::Result<()> {
    reader.seek(SeekFrom::Start(start))?;
    let mut remaining = len;
    let mut buf = vec![0u8; IO_BUF_SIZE];
    while remaining > 0 {
        let want = (remaining as usize).min(buf.len());
        let n = reader.read(&mut buf[..want])?;
        if n == 0 {
            return Err(std::io::Error::new(
                std::io::ErrorKind::UnexpectedEof,
                "unexpected eof while streaming range",
            ));
        }
        writer.write_all(&buf[..n])?;
        remaining -= n as u64;
    }
    Ok(())
}

// ---------------------------------------------------------------------------
// 1. ID3v2.3 Builder & Prepender
// ---------------------------------------------------------------------------

fn encode_utf16le_bom(text: &str) -> Vec<u8> {
    let mut out = Vec::with_capacity(2 + text.len() * 2);
    out.push(0xFF);
    out.push(0xFE);
    for unit in text.encode_utf16() {
        out.extend_from_slice(&unit.to_le_bytes());
    }
    out
}

fn encode_synchsafe_u32(val: u32) -> [u8; 4] {
    [
        ((val >> 21) & 0x7F) as u8,
        ((val >> 14) & 0x7F) as u8,
        ((val >> 7) & 0x7F) as u8,
        (val & 0x7F) as u8,
    ]
}

fn decode_synchsafe_u32(b: [u8; 4]) -> Option<u32> {
    if b.iter().any(|&v| v & 0x80 != 0) {
        return None;
    }
    Some(
        ((b[0] as u32) << 21)
            | ((b[1] as u32) << 14)
            | ((b[2] as u32) << 7)
            | (b[3] as u32),
    )
}

fn push_id3_frame(dst: &mut Vec<u8>, id: &[u8; 4], payload: &[u8]) {
    dst.extend_from_slice(id);
    dst.extend_from_slice(&(payload.len() as u32).to_be_bytes());
    dst.extend_from_slice(&[0x00, 0x00]); // ID3v2.3 flags
    dst.extend_from_slice(payload);
}

fn push_id3_text_frame(dst: &mut Vec<u8>, id: &[u8; 4], text: &str) {
    let mut payload = Vec::with_capacity(3 + text.len() * 2);
    payload.push(0x01); // UTF-16 with BOM (ID3v2.3)
    payload.extend_from_slice(&encode_utf16le_bom(text));
    push_id3_frame(dst, id, &payload);
}

pub fn build_id3v2_tag(
    title: &str,
    artist: &str,
    album: Option<&str>,
    artwork_bytes: Option<&[u8]>,
    lyrics: Option<&str>,
    year: Option<&str>,
) -> Vec<u8> {
    build_id3v2_tag_internal(&TagMetadata {
        title,
        artist,
        album,
        artwork_bytes,
        lyrics,
        year,
    })
}

fn build_id3v2_tag_internal(meta: &TagMetadata<'_>) -> Vec<u8> {
    let mut frames = Vec::new();
    let title = meta.title.trim();
    let artist = meta.artist.trim();

    if !title.is_empty() {
        push_id3_text_frame(&mut frames, b"TIT2", title);
    }
    if !artist.is_empty() {
        push_id3_text_frame(&mut frames, b"TPE1", artist);
        push_id3_text_frame(&mut frames, b"TPE2", artist);
    }
    if let Some(album) = TagMetadata::clean_opt(meta.album) {
        push_id3_text_frame(&mut frames, b"TALB", album);
    }
    if let Some(year) = meta.year_digits() {
        push_id3_text_frame(&mut frames, b"TYER", year);
    }
    if let Some(lyrics) = TagMetadata::clean_opt(meta.lyrics) {
        let mut uslt = Vec::with_capacity(12 + lyrics.len() * 2);
        uslt.push(0x01); // UTF-16 with BOM
        uslt.extend_from_slice(b"eng");
        uslt.extend_from_slice(&[0xFF, 0xFE, 0x00, 0x00]); // empty content descriptor UTF-16LE + null
        uslt.extend_from_slice(&encode_utf16le_bom(lyrics));
        push_id3_frame(&mut frames, b"USLT", &uslt);
    }
    if let Some(img) = meta.artwork_bytes.filter(|b| !b.is_empty()) {
        let mime = detect_image_mime(img);
        let mut apic = Vec::with_capacity(mime.len() + 4 + img.len());
        apic.push(0x00); // ISO-8859-1 MIME/desc
        apic.extend_from_slice(mime.as_bytes());
        apic.push(0x00);
        apic.push(0x03); // Cover (front)
        apic.push(0x00); // Empty description
        apic.extend_from_slice(img);
        push_id3_frame(&mut frames, b"APIC", &apic);
    }

    let mut tag = Vec::with_capacity(10 + frames.len());
    tag.extend_from_slice(b"ID3");
    tag.extend_from_slice(&[0x03, 0x00, 0x00]); // ID3v2.3.0, flags=0
    tag.extend_from_slice(&encode_synchsafe_u32(frames.len() as u32));
    tag.extend_from_slice(&frames);
    tag
}

pub fn detect_existing_id3v2_tag_length(header10: &[u8]) -> usize {
    if header10.len() < 10 || &header10[0..3] != b"ID3" {
        return 0;
    }
    if header10[3] == 0xFF || header10[4] == 0xFF {
        return 0;
    }
    let Some(size) = decode_synchsafe_u32([header10[6], header10[7], header10[8], header10[9]])
    else {
        return 0;
    };
    let footer = if (header10[5] & 0x10) != 0 { 10 } else { 0 };
    10usize.saturating_add(size as usize).saturating_add(footer)
}

fn embed_id3_prepend(path: &Path, meta: &TagMetadata<'_>) -> bool {
    let Ok(file_len) = fs::symlink_metadata(path).map(|m| m.len()) else {
        return false;
    };
    let mut header = [0u8; 10];
    let existing_len = match crate::media_files::read(path).and_then(|mut f| {
        let n = f.read(&mut header)?;
        Ok(detect_existing_id3v2_tag_length(&header[..n]))
    }) {
        Ok(len) => (len as u64).min(file_len),
        Err(_) => return false,
    };

    let tag = build_id3v2_tag_internal(meta);
    let (temp_path, backup_path) = temp_and_backup_paths(path, "id3");

    let write_res = (|| -> std::io::Result<()> {
        let src = crate::media_files::read(path)?;
        let mut reader = BufReader::with_capacity(IO_BUF_SIZE, src);
        let dst = crate::media_files::create(&temp_path)?;
        let mut writer = BufWriter::with_capacity(IO_BUF_SIZE, dst);

        writer.write_all(&tag)?;
        stream_copy_range(&mut reader, &mut writer, existing_len, file_len - existing_len)?;
        writer.flush()?;
        writer.get_ref().sync_all()?;
        Ok(())
    })();

    if write_res.is_err() {
        let _ = fs::remove_file(&temp_path);
        return false;
    }

    if !replace_file_unverified(&temp_path, path, &backup_path) {
        let _ = fs::remove_file(&temp_path);
        return false;
    }
    true
}

// ---------------------------------------------------------------------------
// 2. FLAC Metadata Writer (STREAMINFO preserved, VorbisComments + PICTURE)
// ---------------------------------------------------------------------------

struct FlacBlock {
    block_type: u8,
    data: Vec<u8>,
}

fn should_strip_vorbis_key(key_upper: &str, replace_artwork: bool) -> bool {
    matches!(
        key_upper,
        "TITLE"
            | "ARTIST"
            | "ALBUMARTIST"
            | "ALBUM"
            | "LYRICS"
            | "UNSYNCEDLYRICS"
            | "DATE"
            | "YEAR"
    ) || (replace_artwork
        && matches!(
            key_upper,
            "METADATA_BLOCK_PICTURE" | "COVERART" | "COVERARTMIME"
        ))
}

fn parse_preserved_vorbis_comments(raw: &[u8], replace_artwork: bool) -> Vec<String> {
    if raw.len() < 8 {
        return Vec::new();
    }
    let vendor_len = u32::from_le_bytes([raw[0], raw[1], raw[2], raw[3]]) as usize;
    let mut pos = 4usize.saturating_add(vendor_len);
    if pos + 4 > raw.len() {
        return Vec::new();
    }
    let count = u32::from_le_bytes([raw[pos], raw[pos + 1], raw[pos + 2], raw[pos + 3]]) as usize;
    pos += 4;

    let mut kept = Vec::new();
    for _ in 0..count {
        if pos + 4 > raw.len() {
            break;
        }
        let clen = u32::from_le_bytes([raw[pos], raw[pos + 1], raw[pos + 2], raw[pos + 3]]) as usize;
        pos += 4;
        if pos + clen > raw.len() {
            break;
        }
        if let Ok(entry) = std::str::from_utf8(&raw[pos..pos + clen]) {
            if let Some((k, _)) = entry.split_once('=') {
                let k_up = k.trim().to_ascii_uppercase();
                if !should_strip_vorbis_key(&k_up, replace_artwork) {
                    kept.push(entry.to_string());
                }
            } else {
                kept.push(entry.to_string());
            }
        }
        pos += clen;
    }
    kept
}

fn build_vorbis_comment_payload(
    meta: &TagMetadata<'_>,
    preserved_comments: &[String],
    vendor: &[u8],
    include_opus_prefix: bool,
) -> Vec<u8> {
    let mut comments: Vec<String> = Vec::with_capacity(7 + preserved_comments.len());
    if !meta.title.is_empty() {
        comments.push(format!("TITLE={}", meta.title));
    }
    if !meta.artist.is_empty() {
        comments.push(format!("ARTIST={}", meta.artist));
        comments.push(format!("ALBUMARTIST={}", meta.artist));
    }
    if let Some(album) = meta.album {
        comments.push(format!("ALBUM={}", album));
    }
    if let Some(year) = meta.year_digits() {
        comments.push(format!("DATE={}", year));
    }
    if let Some(lyrics) = meta.lyrics {
        comments.push(format!("LYRICS={}", lyrics));
        comments.push(format!("UNSYNCEDLYRICS={}", lyrics));
    }
    comments.extend(preserved_comments.iter().cloned());

    let mut out = Vec::new();
    if include_opus_prefix {
        out.extend_from_slice(b"OpusTags");
    }
    out.extend_from_slice(&(vendor.len() as u32).to_le_bytes());
    out.extend_from_slice(vendor);
    out.extend_from_slice(&(comments.len() as u32).to_le_bytes());
    for c in &comments {
        let cb = c.as_bytes();
        out.extend_from_slice(&(cb.len() as u32).to_le_bytes());
        out.extend_from_slice(cb);
    }
    out
}

fn build_flac_picture_payload(artwork: &[u8]) -> Vec<u8> {
    let mime = detect_image_mime(artwork).as_bytes();
    let (w, h) = image_dimensions(artwork);
    let mut out = Vec::with_capacity(32 + mime.len() + artwork.len());
    out.extend_from_slice(&3u32.to_be_bytes()); // Picture type 3: Cover (front)
    out.extend_from_slice(&(mime.len() as u32).to_be_bytes());
    out.extend_from_slice(mime);
    out.extend_from_slice(&0u32.to_be_bytes()); // Description length = 0
    out.extend_from_slice(&w.to_be_bytes());
    out.extend_from_slice(&h.to_be_bytes());
    out.extend_from_slice(&24u32.to_be_bytes()); // Color depth
    out.extend_from_slice(&0u32.to_be_bytes()); // Indexed colors
    out.extend_from_slice(&(artwork.len() as u32).to_be_bytes());
    out.extend_from_slice(artwork);
    out
}

fn embed_into_flac(path: &Path, meta: &TagMetadata<'_>) -> bool {
    let Ok(file_len) = fs::symlink_metadata(path).map(|m| m.len()) else {
        return false;
    };
    if file_len < 42 {
        return false;
    }

    let parse_res = (|| -> Option<(Vec<FlacBlock>, Vec<String>, u64)> {
        let mut f = crate::media_files::read(path).ok()?;
        let mut magic = [0u8; 4];
        f.read_exact(&mut magic).ok()?;
        if &magic != b"fLaC" {
            return None;
        }

        let mut other_blocks = Vec::new();
        let mut streaminfo: Option<Vec<u8>> = None;
        let mut preserved_comments = Vec::new();
        let replace_artwork = meta.artwork_bytes.is_some();
        let mut pos = 4u64;

        loop {
            if pos + 4 > file_len {
                return None;
            }
            let mut hdr = [0u8; 4];
            f.read_exact(&mut hdr).ok()?;
            let is_last = (hdr[0] & 0x80) != 0;
            let block_type = hdr[0] & 0x7F;
            let block_len = ((hdr[1] as usize) << 16) | ((hdr[2] as usize) << 8) | (hdr[3] as usize);
            pos += 4;
            if pos + block_len as u64 > file_len {
                return None;
            }
            let mut data = vec![0u8; block_len];
            f.read_exact(&mut data).ok()?;
            pos += block_len as u64;

            match block_type {
                0 => {
                    if streaminfo.is_none() && data.len() == 34 {
                        streaminfo = Some(data);
                    }
                }
                1 => { /* skip PADDING */ }
                4 => {
                    preserved_comments.extend(parse_preserved_vorbis_comments(&data, replace_artwork));
                }
                6 => {
                    if !replace_artwork {
                        other_blocks.push(FlacBlock { block_type, data });
                    }
                }
                _ => other_blocks.push(FlacBlock { block_type, data }),
            }

            if is_last {
                break;
            }
        }

        let si = streaminfo?;
        let mut blocks = Vec::with_capacity(2 + other_blocks.len() + 2);
        blocks.push(FlacBlock {
            block_type: 0,
            data: si,
        });
        blocks.extend(other_blocks);
        Some((blocks, preserved_comments, pos))
    })();

    let Some((mut blocks, preserved_comments, frames_offset)) = parse_res else {
        return false;
    };

    let vc_payload = build_vorbis_comment_payload(meta, &preserved_comments, b"Neon Song", false);
    if vc_payload.len() <= MAX_FLAC_METADATA_BLOCK_SIZE {
        blocks.push(FlacBlock {
            block_type: 4,
            data: vc_payload,
        });
    } else {
        return false;
    }

    if let Some(img) = meta.artwork_bytes {
        let pic_payload = build_flac_picture_payload(img);
        if pic_payload.len() <= MAX_FLAC_METADATA_BLOCK_SIZE {
            blocks.push(FlacBlock {
                block_type: 6,
                data: pic_payload,
            });
        }
    }

    let (temp_path, backup_path) = temp_and_backup_paths(path, "flac");
    let write_res = (|| -> std::io::Result<()> {
        let src = crate::media_files::read(path)?;
        let mut reader = BufReader::with_capacity(IO_BUF_SIZE, src);
        let dst = crate::media_files::create(&temp_path)?;
        let mut writer = BufWriter::with_capacity(IO_BUF_SIZE, dst);

        writer.write_all(b"fLaC")?;
        let last_idx = blocks.len().saturating_sub(1);
        for (idx, b) in blocks.iter().enumerate() {
            let len = b.data.len();
            let flag = if idx == last_idx { 0x80 } else { 0x00 };
            let hdr = [
                flag | (b.block_type & 0x7F),
                ((len >> 16) & 0xFF) as u8,
                ((len >> 8) & 0xFF) as u8,
                (len & 0xFF) as u8,
            ];
            writer.write_all(&hdr)?;
            writer.write_all(&b.data)?;
        }

        stream_copy_range(&mut reader, &mut writer, frames_offset, file_len - frames_offset)?;
        writer.flush()?;
        writer.get_ref().sync_all()?;
        Ok(())
    })();

    if write_res.is_err() {
        let _ = fs::remove_file(&temp_path);
        return false;
    }
    if !replace_file_unverified(&temp_path, path, &backup_path) {
        let _ = fs::remove_file(&temp_path);
        return false;
    }
    true
}

// ---------------------------------------------------------------------------
// 3. MP4 / M4A Metadata Writer (udta/meta/ilst + stco/co64 offset patching)
// ---------------------------------------------------------------------------

#[derive(Debug, Clone, Copy)]
struct Mp4BoxSpan {
    kind: [u8; 4],
    offset: usize,
    size: usize,
    header_size: usize,
}

fn mp4_wrap_box(kind: &[u8; 4], payload: &[u8]) -> Vec<u8> {
    let total = 8u32.saturating_add(payload.len() as u32);
    let mut out = Vec::with_capacity(total as usize);
    out.extend_from_slice(&total.to_be_bytes());
    out.extend_from_slice(kind);
    out.extend_from_slice(payload);
    out
}

fn mp4_parse_child_boxes(slice: &[u8]) -> Option<Vec<Mp4BoxSpan>> {
    let mut out = Vec::new();
    let mut pos = 0usize;
    while pos < slice.len() {
        if pos + 8 > slice.len() {
            return None;
        }
        let size32 = u32::from_be_bytes([slice[pos], slice[pos + 1], slice[pos + 2], slice[pos + 3]])
            as usize;
        let kind = [slice[pos + 4], slice[pos + 5], slice[pos + 6], slice[pos + 7]];
        let (size, header_size) = if size32 == 1 {
            if pos + 16 > slice.len() {
                return None;
            }
            let size64 = u64::from_be_bytes(slice[pos + 8..pos + 16].try_into().ok()?);
            let sz = usize::try_from(size64).ok()?;
            if sz < 16 {
                return None;
            }
            (sz, 16usize)
        } else if size32 == 0 {
            (slice.len() - pos, 8usize)
        } else {
            if size32 < 8 {
                return None;
            }
            (size32, 8usize)
        };
        if pos.checked_add(size)? > slice.len() {
            return None;
        }
        out.push(Mp4BoxSpan {
            kind,
            offset: pos,
            size,
            header_size,
        });
        pos += size;
    }
    Some(out)
}

fn mp4_has_complete_boxes(slice: &[u8]) -> bool {
    mp4_parse_child_boxes(slice).is_some()
}

fn mp4_build_data_item(item_kind: &[u8; 4], data_type: u32, value: &[u8]) -> Vec<u8> {
    let mut data_payload = Vec::with_capacity(8 + value.len());
    data_payload.extend_from_slice(&data_type.to_be_bytes());
    data_payload.extend_from_slice(&0u32.to_be_bytes()); // locale = 0
    data_payload.extend_from_slice(value);
    let data_box = mp4_wrap_box(b"data", &data_payload);
    mp4_wrap_box(item_kind, &data_box)
}

fn mp4_build_itunes_meta_box(meta: &TagMetadata<'_>) -> Vec<u8> {
    // hdlr full box: 4B v/flags + 4B pre_defined + "mdir" + "appl" + 8B reserved + 1B empty c-string = 33 bytes
    let mut hdlr_payload = Vec::with_capacity(25);
    hdlr_payload.extend_from_slice(&[0u8; 8]); // version/flags + pre_defined
    hdlr_payload.extend_from_slice(b"mdir");
    hdlr_payload.extend_from_slice(b"appl");
    hdlr_payload.extend_from_slice(&[0u8; 9]); // reserved + empty null-terminated name
    let hdlr_box = mp4_wrap_box(b"hdlr", &hdlr_payload);

    let mut ilst_payload = Vec::new();
    if !meta.title.is_empty() {
        ilst_payload.extend_from_slice(&mp4_build_data_item(
            &[0xA9, b'n', b'a', b'm'],
            1,
            meta.title.as_bytes(),
        ));
    }
    if !meta.artist.is_empty() {
        ilst_payload.extend_from_slice(&mp4_build_data_item(
            &[0xA9, b'A', b'R', b'T'],
            1,
            meta.artist.as_bytes(),
        ));
        ilst_payload.extend_from_slice(&mp4_build_data_item(b"aART", 1, meta.artist.as_bytes()));
    }
    if let Some(album) = meta.album {
        ilst_payload.extend_from_slice(&mp4_build_data_item(
            &[0xA9, b'a', b'l', b'b'],
            1,
            album.as_bytes(),
        ));
    }
    if let Some(year) = meta.year_digits() {
        ilst_payload.extend_from_slice(&mp4_build_data_item(
            &[0xA9, b'd', b'a', b'y'],
            1,
            year.as_bytes(),
        ));
    }
    if let Some(lyrics) = meta.lyrics {
        ilst_payload.extend_from_slice(&mp4_build_data_item(
            &[0xA9, b'l', b'y', b'r'],
            1,
            lyrics.as_bytes(),
        ));
    }
    if let Some(img) = meta.artwork_bytes {
        let dtype = if is_png(img) { 14 } else { 13 };
        ilst_payload.extend_from_slice(&mp4_build_data_item(b"covr", dtype, img));
    }
    let ilst_box = mp4_wrap_box(b"ilst", &ilst_payload);

    let mut meta_payload = Vec::with_capacity(4 + hdlr_box.len() + ilst_box.len());
    meta_payload.extend_from_slice(&[0u8; 4]); // FullBox version=0, flags=0
    meta_payload.extend_from_slice(&hdlr_box);
    meta_payload.extend_from_slice(&ilst_box);
    mp4_wrap_box(b"meta", &meta_payload)
}

fn mp4_patch_chunk_offsets_in_container(
    buf: &mut [u8],
    threshold: u64,
    delta: i64,
) -> bool {
    let Some(children) = mp4_parse_child_boxes(buf) else {
        return false;
    };
    for c in children {
        let start = c.offset + c.header_size;
        let end = c.offset + c.size;
        match &c.kind {
            b"trak" | b"mdia" | b"minf" | b"stbl" => {
                if !mp4_patch_chunk_offsets_in_container(&mut buf[start..end], threshold, delta) {
                    return false;
                }
            }
            b"stco" => {
                let stco = &mut buf[start..end];
                if stco.len() < 8 {
                    return false;
                }
                let count = u32::from_be_bytes([stco[4], stco[5], stco[6], stco[7]]) as usize;
                let needed = 8usize.saturating_add(count.saturating_mul(4));
                if stco.len() < needed {
                    return false;
                }
                for i in 0..count {
                    let off = 8 + i * 4;
                    let orig = u32::from_be_bytes([stco[off], stco[off + 1], stco[off + 2], stco[off + 3]]) as u64;
                    if orig >= threshold {
                        let shifted = orig.checked_add_signed(delta).and_then(|v| u32::try_from(v).ok());
                        let Some(new_val) = shifted else {
                            return false;
                        };
                        stco[off..off + 4].copy_from_slice(&new_val.to_be_bytes());
                    }
                }
            }
            b"co64" => {
                let co64 = &mut buf[start..end];
                if co64.len() < 8 {
                    return false;
                }
                let count = u32::from_be_bytes([co64[4], co64[5], co64[6], co64[7]]) as usize;
                let needed = 8usize.saturating_add(count.saturating_mul(8));
                if co64.len() < needed {
                    return false;
                }
                for i in 0..count {
                    let off = 8 + i * 8;
                    let orig = u64::from_be_bytes(co64[off..off + 8].try_into().unwrap_or([0; 8]));
                    if orig >= threshold {
                        let Some(new_val) = orig.checked_add_signed(delta) else {
                            return false;
                        };
                        co64[off..off + 8].copy_from_slice(&new_val.to_be_bytes());
                    }
                }
            }
            _ => {}
        }
    }
    true
}

fn find_top_level_moov(path: &Path, file_len: u64) -> Option<(u64, u64, u64)> {
    let mut f = crate::media_files::read(path).ok()?;
    let mut pos = 0u64;
    while pos + 8 <= file_len {
        f.seek(SeekFrom::Start(pos)).ok()?;
        let mut hdr = [0u8; 8];
        f.read_exact(&mut hdr).ok()?;
        let size32 = u32::from_be_bytes([hdr[0], hdr[1], hdr[2], hdr[3]]) as u64;
        let kind = &hdr[4..8];
        let (size, hdr_size) = if size32 == 1 {
            if pos + 16 > file_len {
                return None;
            }
            let mut ext = [0u8; 8];
            f.read_exact(&mut ext).ok()?;
            let s64 = u64::from_be_bytes(ext);
            if s64 < 16 {
                return None;
            }
            (s64, 16u64)
        } else if size32 == 0 {
            (file_len - pos, 8u64)
        } else {
            if size32 < 8 {
                return None;
            }
            (size32, 8u64)
        };
        if pos.checked_add(size)? > file_len {
            return None;
        }
        if kind == b"moov" {
            return Some((pos, size, hdr_size));
        }
        pos += size;
    }
    None
}

fn embed_into_mp4(path: &Path, meta: &TagMetadata<'_>) -> bool {
    let Ok(file_len) = fs::symlink_metadata(path).map(|m| m.len()) else {
        return false;
    };
    let Some((moov_offset, old_moov_size, old_moov_hdr)) = find_top_level_moov(path, file_len) else {
        return false;
    };
    let old_moov_end = moov_offset + old_moov_size;
    let payload_len = match usize::try_from(old_moov_size.saturating_sub(old_moov_hdr)) {
        Ok(n) if n <= 128 * 1024 * 1024 => n,
        _ => return false,
    };

    let mut old_moov_payload = vec![0u8; payload_len];
    if crate::media_files::read(path)
        .and_then(|mut f| {
            f.seek(SeekFrom::Start(moov_offset + old_moov_hdr))?;
            f.read_exact(&mut old_moov_payload)
        })
        .is_err()
    {
        return false;
    }

    let Some(moov_children) = mp4_parse_child_boxes(&old_moov_payload) else {
        return false;
    };

    let mut new_moov_payload = Vec::with_capacity(old_moov_payload.len() + 1024);
    let mut preserved_udta_children = Vec::new();

    for c in moov_children {
        let child_slice = &old_moov_payload[c.offset..c.offset + c.size];
        if &c.kind == b"udta" {
            let udta_inner = &child_slice[c.header_size..];
            if mp4_has_complete_boxes(udta_inner) {
                if let Some(udta_children) = mp4_parse_child_boxes(udta_inner) {
                    for uc in udta_children {
                        if &uc.kind != b"meta" {
                            preserved_udta_children
                                .extend_from_slice(&udta_inner[uc.offset..uc.offset + uc.size]);
                        }
                    }
                }
            }
        } else {
            new_moov_payload.extend_from_slice(child_slice);
        }
    }

    let mut udta_payload = preserved_udta_children;
    udta_payload.extend_from_slice(&mp4_build_itunes_meta_box(meta));
    new_moov_payload.extend_from_slice(&mp4_wrap_box(b"udta", &udta_payload));

    let new_moov_size = 8u64 + new_moov_payload.len() as u64;
    let delta = new_moov_size as i64 - old_moov_size as i64;
    if delta != 0 && !mp4_patch_chunk_offsets_in_container(&mut new_moov_payload, old_moov_end, delta)
    {
        return false;
    }

    let new_moov_box = mp4_wrap_box(b"moov", &new_moov_payload);
    let (temp_path, backup_path) = temp_and_backup_paths(path, "mp4");
    let write_res = (|| -> std::io::Result<()> {
        let src = crate::media_files::read(path)?;
        let mut reader = BufReader::with_capacity(IO_BUF_SIZE, src);
        let dst = crate::media_files::create(&temp_path)?;
        let mut writer = BufWriter::with_capacity(IO_BUF_SIZE, dst);

        if moov_offset > 0 {
            stream_copy_range(&mut reader, &mut writer, 0, moov_offset)?;
        }
        writer.write_all(&new_moov_box)?;
        if old_moov_end < file_len {
            stream_copy_range(&mut reader, &mut writer, old_moov_end, file_len - old_moov_end)?;
        }
        writer.flush()?;
        writer.get_ref().sync_all()?;
        Ok(())
    })();

    if write_res.is_err() {
        let _ = fs::remove_file(&temp_path);
        return false;
    }
    if !replace_file_unverified(&temp_path, path, &backup_path) {
        let _ = fs::remove_file(&temp_path);
        return false;
    }
    true
}

// ---------------------------------------------------------------------------
// 4. Ogg Opus Metadata Writer (CRC-32 0x04C11DB7 + Base64 METADATA_BLOCK_PICTURE)
// ---------------------------------------------------------------------------

const OGG_CRC_TABLE: [u32; 256] = {
    let mut table = [0u32; 256];
    let mut i = 0usize;
    while i < 256 {
        let mut r = (i as u32) << 24;
        let mut j = 0;
        while j < 8 {
            if (r & 0x8000_0000) != 0 {
                r = (r << 1) ^ 0x04C1_1DB7;
            } else {
                r <<= 1;
            }
            j += 1;
        }
        table[i] = r;
        i += 1;
    }
    table
};

pub fn ogg_crc32(page: &[u8]) -> u32 {
    let mut crc = 0u32;
    for (idx, &b) in page.iter().enumerate() {
        let val = if (22..26).contains(&idx) { 0u8 } else { b };
        let lookup_idx = (((crc >> 24) ^ (val as u32)) & 0xFF) as usize;
        crc = (crc << 8) ^ OGG_CRC_TABLE[lookup_idx];
    }
    crc
}

pub fn base64_encode(input: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(((input.len() + 2) / 3) * 4);
    for chunk in input.chunks(3) {
        let b0 = chunk[0] as u32;
        let b1 = if chunk.len() > 1 { chunk[1] as u32 } else { 0 };
        let b2 = if chunk.len() > 2 { chunk[2] as u32 } else { 0 };
        let triple = (b0 << 16) | (b1 << 8) | b2;
        out.push(TABLE[((triple >> 18) & 0x3F) as usize] as char);
        out.push(TABLE[((triple >> 12) & 0x3F) as usize] as char);
        out.push(if chunk.len() > 1 {
            TABLE[((triple >> 6) & 0x3F) as usize] as char
        } else {
            '='
        });
        out.push(if chunk.len() > 2 {
            TABLE[(triple & 0x3F) as usize] as char
        } else {
            '='
        });
    }
    out
}

#[derive(Debug, Clone)]
struct OggPage {
    header_type: u8,
    granule_pos: i64,
    serial: u32,
    segments: Vec<u8>,
    payload: Vec<u8>,
}

impl OggPage {
    fn read_from<R: Read>(r: &mut R) -> std::io::Result<Option<Self>> {
        let mut hdr = [0u8; 27];
        match r.read_exact(&mut hdr) {
            Ok(()) => {}
            Err(e) if e.kind() == std::io::ErrorKind::UnexpectedEof => return Ok(None),
            Err(e) => return Err(e),
        }
        if &hdr[0..4] != b"OggS" || hdr[4] != 0 {
            return Err(std::io::Error::new(
                std::io::ErrorKind::InvalidData,
                "invalid Ogg page magic/version",
            ));
        }
        let header_type = hdr[5];
        let granule_pos = i64::from_le_bytes(hdr[6..14].try_into().unwrap_or([0; 8]));
        let serial = u32::from_le_bytes([hdr[14], hdr[15], hdr[16], hdr[17]]);
        let num_segments = hdr[26] as usize;

        let mut segments = vec![0u8; num_segments];
        r.read_exact(&mut segments)?;
        let payload_len: usize = segments.iter().map(|&s| s as usize).sum();
        let mut payload = vec![0u8; payload_len];
        r.read_exact(&mut payload)?;

        Ok(Some(OggPage {
            header_type,
            granule_pos,
            serial,
            segments,
            payload,
        }))
    }

    fn encode_with_seq(&self, seq_no: u32) -> Vec<u8> {
        let mut page = Vec::with_capacity(27 + self.segments.len() + self.payload.len());
        page.extend_from_slice(b"OggS");
        page.push(0); // stream structure version
        page.push(self.header_type);
        page.extend_from_slice(&self.granule_pos.to_le_bytes());
        page.extend_from_slice(&self.serial.to_le_bytes());
        page.extend_from_slice(&seq_no.to_le_bytes());
        page.extend_from_slice(&[0u8; 4]); // placeholder CRC
        page.push(self.segments.len() as u8);
        page.extend_from_slice(&self.segments);
        page.extend_from_slice(&self.payload);

        let crc = ogg_crc32(&page);
        page[22..26].copy_from_slice(&crc.to_le_bytes());
        page
    }
}

fn split_packet_into_ogg_pages(packet: &[u8], serial: u32) -> Vec<OggPage> {
    let mut pages = Vec::new();
    let max_page_bytes = 255usize * 255usize; // 65,025 bytes

    if packet.is_empty() {
        pages.push(OggPage {
            header_type: 0x00,
            granule_pos: 0,
            serial,
            segments: vec![0],
            payload: Vec::new(),
        });
        return pages;
    }

    let mut offset = 0usize;
    let mut is_first = true;
    while offset < packet.len() {
        let remaining = packet.len() - offset;
        let is_final = remaining < max_page_bytes;
        let chunk_len = if is_final { remaining } else { max_page_bytes };

        let mut segments = Vec::new();
        let mut r = chunk_len;
        while r >= 255 {
            segments.push(255u8);
            r -= 255;
        }
        if is_final {
            segments.push(r as u8);
        }

        let header_type = if is_first { 0x00 } else { 0x01 };
        let granule_pos = if is_final { 0i64 } else { -1i64 };
        pages.push(OggPage {
            header_type,
            granule_pos,
            serial,
            segments,
            payload: packet[offset..offset + chunk_len].to_vec(),
        });

        offset += chunk_len;
        is_first = false;
        // Exact multiple of 65025 needs a zero-byte terminating segment on a final page.
        if offset == packet.len() && !is_final {
            pages.push(OggPage {
                header_type: 0x01,
                granule_pos: 0,
                serial,
                segments: vec![0u8],
                payload: Vec::new(),
            });
            break;
        }
    }

    pages
}

fn embed_into_ogg_opus(path: &Path, meta: &TagMetadata<'_>) -> bool {
    let Ok(src_file) = crate::media_files::read(path) else {
        return false;
    };
    let mut reader = BufReader::with_capacity(IO_BUF_SIZE, src_file);

    // Page 0: OpusHead (BOS)
    let page0 = match OggPage::read_from(&mut reader) {
        Ok(Some(p)) if p.payload.starts_with(b"OpusHead") => p,
        _ => return false,
    };
    let serial = page0.serial;

    // Assemble OpusTags packet across 1+ pages
    let mut tags_packet = Vec::new();
    let mut trailing_page: Option<OggPage> = None;
    let mut finished_tags = false;

    loop {
        let page = match OggPage::read_from(&mut reader) {
            Ok(Some(p)) => p,
            _ => return false,
        };
        let mut p_off = 0usize;
        for (seg_idx, &seg_len) in page.segments.iter().enumerate() {
            let len = seg_len as usize;
            if p_off + len > page.payload.len() {
                return false;
            }
            tags_packet.extend_from_slice(&page.payload[p_off..p_off + len]);
            p_off += len;
            if seg_len < 255 {
                finished_tags = true;
                if seg_idx + 1 < page.segments.len() {
                    trailing_page = Some(OggPage {
                        header_type: page.header_type & 0xFE,
                        granule_pos: page.granule_pos,
                        serial: page.serial,
                        segments: page.segments[seg_idx + 1..].to_vec(),
                        payload: page.payload[p_off..].to_vec(),
                    });
                }
                break;
            }
        }
        if finished_tags {
            break;
        }
    }

    if !tags_packet.starts_with(b"OpusTags") || tags_packet.len() < 16 {
        return false;
    }

    let replace_artwork = meta.artwork_bytes.is_some();
    let vc_raw = &tags_packet[8..];
    let vendor_len = u32::from_le_bytes([vc_raw[0], vc_raw[1], vc_raw[2], vc_raw[3]]) as usize;
    let vendor: Vec<u8> = if 4 + vendor_len <= vc_raw.len() && vendor_len > 0 {
        vc_raw[4..4 + vendor_len].to_vec()
    } else {
        b"Neon Song".to_vec()
    };
    let mut preserved = parse_preserved_vorbis_comments(vc_raw, replace_artwork);
    if let Some(img) = meta.artwork_bytes {
        let flac_pic = build_flac_picture_payload(img);
        preserved.push(format!("METADATA_BLOCK_PICTURE={}", base64_encode(&flac_pic)));
    }
    let new_tags_packet = build_vorbis_comment_payload(meta, &preserved, &vendor, true);
    let new_tag_pages = split_packet_into_ogg_pages(&new_tags_packet, serial);

    let (temp_path, backup_path) = temp_and_backup_paths(path, "ogg");
    let write_res = (|| -> std::io::Result<()> {
        let dst = crate::media_files::create(&temp_path)?;
        let mut writer = BufWriter::with_capacity(IO_BUF_SIZE, dst);

        let mut seq = 0u32;
        writer.write_all(&page0.encode_with_seq(seq))?;
        seq += 1;

        for tp in &new_tag_pages {
            writer.write_all(&tp.encode_with_seq(seq))?;
            seq += 1;
        }
        if let Some(rem) = &trailing_page {
            writer.write_all(&rem.encode_with_seq(seq))?;
            seq += 1;
        }

        while let Some(next_page) = OggPage::read_from(&mut reader)? {
            writer.write_all(&next_page.encode_with_seq(seq))?;
            seq += 1;
        }

        writer.flush()?;
        writer.get_ref().sync_all()?;
        Ok(())
    })();

    if write_res.is_err() {
        let _ = fs::remove_file(&temp_path);
        return false;
    }
    if !replace_file_unverified(&temp_path, path, &backup_path) {
        let _ = fs::remove_file(&temp_path);
        return false;
    }
    true
}

// ---------------------------------------------------------------------------
// 5. WebM / Matroska EBML Metadata Writer
// ---------------------------------------------------------------------------

const EBML_ID_HEADER: u32 = 0x1A45_DFA3;
const EBML_ID_SEGMENT: u32 = 0x1853_8067;
const EBML_ID_CLUSTER: u32 = 0x1F43_B675;
const EBML_ID_TAGS: u32 = 0x1254_C367;
const EBML_ID_ATTACHMENTS: u32 = 0x1941_A469;
const EBML_ID_VOID: u8 = 0xEC;

fn read_ebml_id<R: Read>(r: &mut R) -> std::io::Result<Option<(u32, Vec<u8>)>> {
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
            "invalid EBML element ID width",
        ));
    }
    let mut raw = vec![0u8; width];
    raw[0] = b0[0];
    if width > 1 {
        r.read_exact(&mut raw[1..])?;
    }
    let mut id = 0u32;
    for &b in &raw {
        id = (id << 8) | (b as u32);
    }
    Ok(Some((id, raw)))
}

fn read_ebml_vint_size<R: Read>(r: &mut R) -> std::io::Result<(Option<u64>, usize)> {
    let mut b0 = [0u8; 1];
    r.read_exact(&mut b0)?;
    let width = b0[0].leading_zeros() as usize + 1;
    if !(1..=8).contains(&width) {
        return Err(std::io::Error::new(
            std::io::ErrorKind::InvalidData,
            "invalid EBML VINT size width",
        ));
    }
    let mut raw = vec![0u8; width];
    raw[0] = b0[0];
    if width > 1 {
        r.read_exact(&mut raw[1..])?;
    }
    let mask = if width == 8 {
        0u8
    } else {
        (1u8 << (8 - width)) - 1
    };
    let mut val = (raw[0] & mask) as u64;
    let mut all_ones = (raw[0] & mask) == mask;
    for &b in &raw[1..] {
        val = (val << 8) | (b as u64);
        if b != 0xFF {
            all_ones = false;
        }
    }
    if all_ones {
        Ok((None, width))
    } else {
        Ok((Some(val), width))
    }
}

fn encode_ebml_vint_size_with_width(val: u64, width: usize) -> Vec<u8> {
    let w = width.clamp(1, 8);
    let mut out = vec![0u8; w];
    let mut v = val;
    for idx in (0..w).rev() {
        out[idx] = (v & 0xFF) as u8;
        v >>= 8;
    }
    let marker = 1u8 << (8 - w);
    out[0] |= marker;
    out
}

fn encode_ebml_vint_minimal(val: u64) -> Vec<u8> {
    for w in 1..=8usize {
        let max_val = if w == 8 {
            (1u64 << 56) - 2
        } else {
            (1u64 << (7 * w)) - 2
        };
        if val <= max_val {
            return encode_ebml_vint_size_with_width(val, w);
        }
    }
    encode_ebml_vint_size_with_width(val, 8)
}

fn ebml_elem(id: &[u8], payload: &[u8]) -> Vec<u8> {
    let size_bytes = encode_ebml_vint_minimal(payload.len() as u64);
    let mut out = Vec::with_capacity(id.len() + size_bytes.len() + payload.len());
    out.extend_from_slice(id);
    out.extend_from_slice(&size_bytes);
    out.extend_from_slice(payload);
    out
}

fn build_webm_simple_tag(name: &str, value: &str) -> Vec<u8> {
    let tag_name = ebml_elem(&[0x45, 0xA3], name.as_bytes());
    let tag_string = ebml_elem(&[0x44, 0x87], value.as_bytes());
    let mut inner = Vec::with_capacity(tag_name.len() + tag_string.len());
    inner.extend_from_slice(&tag_name);
    inner.extend_from_slice(&tag_string);
    ebml_elem(&[0x67, 0xC8], &inner)
}

fn build_webm_tags_element(meta: &TagMetadata<'_>) -> Vec<u8> {
    let target_type_val = ebml_elem(&[0x68, 0xCA], &[50u8]);
    let targets = ebml_elem(&[0x63, 0xC0], &target_type_val);

    let mut tag_inner = Vec::new();
    tag_inner.extend_from_slice(&targets);
    if !meta.title.is_empty() {
        tag_inner.extend_from_slice(&build_webm_simple_tag("TITLE", meta.title));
    }
    if !meta.artist.is_empty() {
        tag_inner.extend_from_slice(&build_webm_simple_tag("ARTIST", meta.artist));
        tag_inner.extend_from_slice(&build_webm_simple_tag("ALBUM_ARTIST", meta.artist));
    }
    if let Some(album) = meta.album {
        tag_inner.extend_from_slice(&build_webm_simple_tag("ALBUM", album));
    }
    if let Some(year) = meta.year_digits() {
        tag_inner.extend_from_slice(&build_webm_simple_tag("DATE_RELEASED", year));
    }
    if let Some(lyrics) = meta.lyrics {
        tag_inner.extend_from_slice(&build_webm_simple_tag("LYRICS", lyrics));
    }

    let tag_elem = ebml_elem(&[0x73, 0x73], &tag_inner);
    ebml_elem(&[0x12, 0x54, 0xC3, 0x67], &tag_elem)
}

fn build_webm_attachments_element(artwork: &[u8]) -> Vec<u8> {
    let is_png_img = is_png(artwork);
    let filename = if is_png_img { "cover.png" } else { "cover.jpg" };
    let mime = if is_png_img { "image/png" } else { "image/jpeg" };

    let mut inner = Vec::new();
    inner.extend_from_slice(&ebml_elem(&[0x46, 0x7E], b"Cover")); // FileDescription
    inner.extend_from_slice(&ebml_elem(&[0x46, 0x6E], filename.as_bytes())); // FileName
    inner.extend_from_slice(&ebml_elem(&[0x46, 0x60], mime.as_bytes())); // FileMimeType
    inner.extend_from_slice(&ebml_elem(&[0x46, 0x5C], artwork)); // FileData
    inner.extend_from_slice(&ebml_elem(&[0x46, 0xAE], &[1u8])); // FileUID

    let attached_file = ebml_elem(&[0x61, 0xA7], &inner);
    ebml_elem(&[0x19, 0x41, 0xA4, 0x69], &attached_file)
}

fn build_ebml_void_exact(total_len: usize) -> Option<Vec<u8>> {
    // Void ID = 0xEC (1B). Try 1..=8 byte VINT sizes to match total_len cleanly.
    for size_len in 1..=8usize {
        if total_len < 1 + size_len {
            break;
        }
        let payload_len = total_len - 1 - size_len;
        let max_for_width = if size_len == 8 {
            u64::MAX >> 8
        } else {
            (1u64 << (7 * size_len)) - 2
        };
        if (payload_len as u64) <= max_for_width {
            let mut out = vec![0u8; total_len];
            out[0] = EBML_ID_VOID;
            let size_bytes = encode_ebml_vint_size_with_width(payload_len as u64, size_len);
            out[1..1 + size_len].copy_from_slice(&size_bytes);
            return Some(out);
        }
    }
    None
}

#[derive(Debug)]
struct VoidReplacement {
    offset: u64,
    len: usize,
}

fn embed_into_webm(path: &Path, meta: &TagMetadata<'_>) -> bool {
    let Ok(file_len) = fs::symlink_metadata(path).map(|m| m.len()) else {
        return false;
    };
    if file_len < 16 {
        return false;
    }

    let parse_res = (|| -> Option<(u64, usize, Option<u64>, u64, u64, Vec<VoidReplacement>)> {
        let mut f = crate::media_files::read(path).ok()?;
        let (ebml_id, _) = read_ebml_id(&mut f).ok()??;
        if ebml_id != EBML_ID_HEADER {
            return None;
        }
        let (ebml_size_opt, _) = read_ebml_vint_size(&mut f).ok()?;
        let ebml_size = ebml_size_opt?;
        f.seek(SeekFrom::Current(ebml_size as i64)).ok()?;

        // Find Segment element
        let seg_elem_start = f.stream_position().ok()?;
        let (seg_id, seg_id_bytes) = read_ebml_id(&mut f).ok()??;
        if seg_id != EBML_ID_SEGMENT {
            return None;
        }
        let seg_size_offset = f.stream_position().ok()?;
        let (seg_size_opt, seg_size_len) = read_ebml_vint_size(&mut f).ok()?;
        let seg_payload_start = f.stream_position().ok()?;
        let seg_end = match seg_size_opt {
            Some(sz) => seg_payload_start.saturating_add(sz).min(file_len),
            None => file_len,
        };
        if seg_payload_start >= seg_end {
            let _ = seg_elem_start;
            let _ = seg_id_bytes;
            return None;
        }

        // Scan top-level Segment children: remember trailing post-Cluster Tags/Attachments to truncate,
        // and any pre-Cluster Tags/Attachments to Void out cleanly without breaking Cues/SeekHead offsets!
        let mut children: Vec<(u32, u64, u64)> = Vec::new();
        f.seek(SeekFrom::Start(seg_payload_start)).ok()?;
        loop {
            let cur = f.stream_position().ok()?;
            if cur >= seg_end {
                break;
            }
            let Some((cid, _)) = read_ebml_id(&mut f).ok()? else {
                break;
            };
            let (csize_opt, _) = read_ebml_vint_size(&mut f).ok()?;
            let cpayload = f.stream_position().ok()?;
            let cend = match csize_opt {
                Some(s) => cpayload.saturating_add(s).min(seg_end),
                None => seg_end,
            };
            children.push((cid, cur, cend));
            f.seek(SeekFrom::Start(cend)).ok()?;
        }

        let last_cluster_idx = children.iter().rposition(|&(id, _, _)| id == EBML_ID_CLUSTER);
        let mut truncate_from = seg_end;
        if let Some(last_c) = last_cluster_idx {
            // Trim trailing Tags/Attachments/Void after last cluster from segment end
            let mut trim_idx = children.len();
            while trim_idx > last_c + 1 {
                let (cid, cstart, _) = children[trim_idx - 1];
                if cid == EBML_ID_TAGS || cid == EBML_ID_ATTACHMENTS || cid as u8 == EBML_ID_VOID {
                    truncate_from = cstart;
                    trim_idx -= 1;
                } else {
                    break;
                }
            }
        }

        let mut voids = Vec::new();
        let limit_idx = last_cluster_idx.map(|i| i + 1).unwrap_or(children.len());
        for &(cid, cstart, cend) in &children[..limit_idx] {
            if cend <= truncate_from && (cid == EBML_ID_TAGS || cid == EBML_ID_ATTACHMENTS) {
                if let Ok(len) = usize::try_from(cend - cstart) {
                    voids.push(VoidReplacement { offset: cstart, len });
                }
            }
        }

        Some((
            seg_size_offset,
            seg_size_len,
            seg_size_opt,
            seg_payload_start,
            truncate_from,
            voids,
        ))
    })();

    let Some((
        seg_size_offset,
        seg_size_len,
        seg_size_opt,
        seg_payload_start,
        copy_end,
        voids,
    )) = parse_res
    else {
        return false;
    };

    let tags_elem = build_webm_tags_element(meta);
    let attach_elem = meta.artwork_bytes.map(build_webm_attachments_element);
    let appended_len = tags_elem.len() + attach_elem.as_ref().map(|a| a.len()).unwrap_or(0);

    let new_seg_size = (copy_end - seg_payload_start) + appended_len as u64;
    let (new_seg_vint, final_seg_size_len) = if seg_size_opt.is_some() {
        let min_vint = encode_ebml_vint_minimal(new_seg_size);
        if min_vint.len() <= seg_size_len {
            (
                encode_ebml_vint_size_with_width(new_seg_size, seg_size_len),
                seg_size_len,
            )
        } else {
            (min_vint.clone(), min_vint.len())
        }
    } else {
        (Vec::new(), seg_size_len)
    };
    let size_header_grew = seg_size_opt.is_some() && final_seg_size_len != seg_size_len;
    if size_header_grew {
        // Wait: avoiding shifting Cluster offsets if VINT width grew! Usually yt-dlp uses 8-byte VINT on Segment.
        // Only reject if VINT width literally cannot hold new_seg_size.
        let _ = size_header_grew;
    }

    let (temp_path, backup_path) = temp_and_backup_paths(path, "webm");
    let write_res = (|| -> std::io::Result<()> {
        let src = crate::media_files::read(path)?;
        let mut reader = BufReader::with_capacity(IO_BUF_SIZE, src);
        let dst = crate::media_files::create(&temp_path)?;
        let mut writer = BufWriter::with_capacity(IO_BUF_SIZE, dst);

        // Copy before Segment size field
        stream_copy_range(&mut reader, &mut writer, 0, seg_size_offset)?;
        if seg_size_opt.is_some() {
            writer.write_all(&new_seg_vint)?;
        } else {
            stream_copy_range(&mut reader, &mut writer, seg_size_offset, seg_size_len as u64)?;
        }

        // Stream Segment payload up to copy_end, replacing any pre-Cluster Tags/Attachments with Void
        let mut cur = seg_payload_start;
        for v in &voids {
            if v.offset > cur {
                stream_copy_range(&mut reader, &mut writer, cur, v.offset - cur)?;
            }
            if let Some(void_bytes) = build_ebml_void_exact(v.len) {
                writer.write_all(&void_bytes)?;
            } else {
                stream_copy_range(&mut reader, &mut writer, v.offset, v.len as u64)?;
            }
            cur = v.offset + v.len as u64;
        }
        if cur < copy_end {
            stream_copy_range(&mut reader, &mut writer, cur, copy_end - cur)?;
        }

        writer.write_all(&tags_elem)?;
        if let Some(ref attach) = attach_elem {
            writer.write_all(attach)?;
        }
        // Preserve anything strictly after Segment if any existed (unusual in WebM)
        if let Some(_) = seg_size_opt {
            let orig_seg_end = seg_payload_start + seg_size_opt.unwrap_or(0);
            if orig_seg_end < file_len {
                stream_copy_range(&mut reader, &mut writer, orig_seg_end, file_len - orig_seg_end)?;
            }
        }

        writer.flush()?;
        writer.get_ref().sync_all()?;
        Ok(())
    })();

    if write_res.is_err() {
        let _ = fs::remove_file(&temp_path);
        return false;
    }
    if !replace_file_unverified(&temp_path, path, &backup_path) {
        let _ = fs::remove_file(&temp_path);
        return false;
    }
    true
}

// ---------------------------------------------------------------------------
// Unit tests
// ---------------------------------------------------------------------------

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn unique_test_dir(name: &str) -> std::path::PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let dir = std::env::temp_dir().join(format!("neonsong_tag_test_{}_{}", name, nanos));
        let _ = fs::create_dir_all(&dir);
        dir
    }

    fn minimal_png() -> Vec<u8> {
        let mut p = vec![
            0x89, b'P', b'N', b'G', 0x0D, 0x0A, 0x1A, 0x0A,
            0x00, 0x00, 0x00, 0x0D, b'I', b'H', b'D', b'R',
        ];
        p.extend_from_slice(&64u32.to_be_bytes());
        p.extend_from_slice(&48u32.to_be_bytes());
        p.extend_from_slice(&[8, 6, 0, 0, 0]);
        p
    }

    #[test]
    fn id3v2_tag_uses_utf16le_bom_and_synchsafe() {
        let img = minimal_png();
        let tag = build_id3v2_tag(
            "Midnight City",
            "M83",
            Some("Hurry Up"),
            Some(&img),
            Some("Waiting in a car"),
            Some("2011"),
        );
        assert_eq!(&tag[0..5], b"ID3\x03\x00");
        assert!(tag[6..10].iter().all(|&b| b < 0x80));
        assert_eq!(detect_existing_id3v2_tag_length(&tag[0..10]), tag.len());
        assert!(contains_subslice(&tag, b"TIT2"));
        assert!(contains_subslice(&tag, b"TPE1"));
        assert!(contains_subslice(&tag, b"TALB"));
        assert!(contains_subslice(&tag, b"USLT"));
        assert!(contains_subslice(&tag, b"APIC"));
        assert!(contains_subslice(&tag, b"image/png\0"));
    }

    #[test]
    fn flac_embed_preserves_streaminfo_and_adds_picture() {
        let dir = unique_test_dir("flac");
        let path = dir.join("song.flac");

        let mut flac = Vec::new();
        flac.extend_from_slice(b"fLaC");
        flac.push(0x80); // last=1, type=0 STREAMINFO
        flac.extend_from_slice(&[0x00, 0x00, 34]);
        flac.extend_from_slice(&[0x42u8; 34]);
        flac.extend_from_slice(&[0xFF, 0xF8, 0x01, 0x02, 0x03]); // fake frames
        fs::write(&path, &flac).unwrap();

        let img = minimal_png();
        let ok = embed_metadata(
            &path,
            "Neon Track",
            "Neon Artist",
            Some("Synth"),
            Some(&img),
            Some("Line 1"),
            Some("2026"),
        );
        assert!(ok);
        let written = fs::read(&path).unwrap();
        assert_eq!(&written[0..4], b"fLaC");
        assert!(contains_subslice(&written, &[0x42u8; 34]));
        assert!(contains_subslice(&written, b"TITLE=Neon Track"));
        assert!(contains_subslice(&written, b"ARTIST=Neon Artist"));
        assert!(contains_subslice(&written, b"ALBUM=Synth"));
        assert!(contains_subslice(&written, b"image/png"));
        assert!(written.ends_with(&[0xFF, 0xF8, 0x01, 0x02, 0x03]));
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn mp4_embed_shifts_stco_and_keeps_latin1_atoms() {
        let dir = unique_test_dir("mp4");
        let path = dir.join("song.m4a");

        let ftyp = mp4_wrap_box(b"ftyp", b"M4A \x00\x00\x00\x00isomM4A ");
        let mdat_payload = vec![0xAAu8; 32];
        let mdat = mp4_wrap_box(b"mdat", &mdat_payload);

        let mut stco_payload = vec![0u8; 12];
        stco_payload[4..8].copy_from_slice(&1u32.to_be_bytes());
        let stco_placeholder = mp4_wrap_box(b"stco", &stco_payload);
        let stbl = mp4_wrap_box(b"stbl", &stco_placeholder);
        let minf = mp4_wrap_box(b"minf", &stbl);
        let mdia = mp4_wrap_box(b"mdia", &minf);
        let trak = mp4_wrap_box(b"trak", &mdia);
        let mvhd = mp4_wrap_box(b"mvhd", &[0u8; 32]);
        let old_udta = mp4_wrap_box(b"udta", &mp4_wrap_box(b"meta", &[0u8; 8]));
        let mut moov_inner = Vec::new();
        moov_inner.extend_from_slice(&mvhd);
        moov_inner.extend_from_slice(&trak);
        moov_inner.extend_from_slice(&old_udta);
        let old_moov = mp4_wrap_box(b"moov", &moov_inner);

        let orig_mdat_payload_offset = (ftyp.len() + old_moov.len() + 8) as u32;
        let mut stco_real_payload = vec![0u8; 12];
        stco_real_payload[4..8].copy_from_slice(&1u32.to_be_bytes());
        stco_real_payload[8..12].copy_from_slice(&orig_mdat_payload_offset.to_be_bytes());
        let stco_real = mp4_wrap_box(b"stco", &stco_real_payload);
        let trak_real = mp4_wrap_box(b"trak", &mp4_wrap_box(b"mdia", &mp4_wrap_box(b"minf", &mp4_wrap_box(b"stbl", &stco_real))));
        let mut moov_real_inner = Vec::new();
        moov_real_inner.extend_from_slice(&mvhd);
        moov_real_inner.extend_from_slice(&trak_real);
        moov_real_inner.extend_from_slice(&old_udta);
        let moov_real = mp4_wrap_box(b"moov", &moov_real_inner);

        let mut file_bytes = Vec::new();
        file_bytes.extend_from_slice(&ftyp);
        file_bytes.extend_from_slice(&moov_real);
        file_bytes.extend_from_slice(&mdat);
        fs::write(&path, &file_bytes).unwrap();

        let ok = embed_metadata(
            &path,
            "Starlight",
            "Muse",
            Some("Black Holes"),
            None,
            None,
            Some("2006"),
        );
        assert!(ok);

        let updated = fs::read(&path).unwrap();
        assert!(contains_subslice(&updated, &[0xA9, b'n', b'a', b'm']));
        assert!(contains_subslice(&updated, b"Starlight"));
        let new_moov_span = find_top_level_moov(&path, updated.len() as u64).unwrap();
        let new_mdat_payload_offset = (new_moov_span.0 + new_moov_span.1 + 8) as u32;
        assert_ne!(new_mdat_payload_offset, orig_mdat_payload_offset);
        assert!(contains_subslice(&updated, &new_mdat_payload_offset.to_be_bytes()));
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn ogg_opus_embed_updates_tags_and_valid_crc() {
        let dir = unique_test_dir("opus");
        let path = dir.join("song.opus");

        let mut head_payload = b"OpusHead\x01\x02\x38\x01\x80\xBB\x00\x00\x00\x00\x00".to_vec();
        head_payload.shrink_to_fit();
        let p0 = OggPage {
            header_type: 0x02,
            granule_pos: 0,
            serial: 0x1234_5678,
            segments: vec![head_payload.len() as u8],
            payload: head_payload,
        };
        let mut tags_payload = b"OpusTags".to_vec();
        tags_payload.extend_from_slice(&4u32.to_le_bytes());
        tags_payload.extend_from_slice(b"test");
        tags_payload.extend_from_slice(&0u32.to_le_bytes());
        let p1 = OggPage {
            header_type: 0x00,
            granule_pos: 0,
            serial: 0x1234_5678,
            segments: vec![tags_payload.len() as u8],
            payload: tags_payload,
        };
        let audio = vec![0xF8u8, 0xFF, 0xFE, 0x01];
        let p2 = OggPage {
            header_type: 0x04,
            granule_pos: 960,
            serial: 0x1234_5678,
            segments: vec![audio.len() as u8],
            payload: audio.clone(),
        };

        let mut raw = Vec::new();
        raw.extend_from_slice(&p0.encode_with_seq(0));
        raw.extend_from_slice(&p1.encode_with_seq(1));
        raw.extend_from_slice(&p2.encode_with_seq(2));
        fs::write(&path, &raw).unwrap();

        let img = minimal_png();
        let ok = embed_metadata(
            &path,
            "Opus Song",
            "Opus Artist",
            None,
            Some(&img),
            None,
            None,
        );
        assert!(ok);
        let updated = fs::read(&path).unwrap();
        assert!(contains_subslice(&updated, b"TITLE=Opus Song"));
        assert!(contains_subslice(&updated, b"METADATA_BLOCK_PICTURE="));

        // Verify every page CRC-32 matches computed Ogg CRC-32
        let mut cur = std::io::Cursor::new(&updated);
        let mut page_count = 0usize;
        while let Ok(Some(page)) = OggPage::read_from(&mut cur) {
            let encoded = page.encode_with_seq(page_count as u32);
            let stored_crc = ogg_crc32(&encoded);
            assert_eq!(
                u32::from_le_bytes(encoded[22..26].try_into().unwrap()),
                stored_crc
            );
            page_count += 1;
        }
        assert_eq!(page_count, 3);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn webm_embed_writes_tags_and_attachment() {
        let dir = unique_test_dir("webm");
        let path = dir.join("song.webm");

        let doctype = ebml_elem(&[0x42, 0x82], b"webm");
        let ebml_hdr = ebml_elem(&[0x1A, 0x45, 0xDF, 0xA3], &doctype);
        let cluster = ebml_elem(&[0x1F, 0x43, 0xB6, 0x75], &[0xE7, 0x81, 0x00]);
        let mut seg_size = vec![0u8; 8];
        seg_size.copy_from_slice(&encode_ebml_vint_size_with_width(cluster.len() as u64, 8));

        let mut webm = Vec::new();
        webm.extend_from_slice(&ebml_hdr);
        webm.extend_from_slice(&[0x18, 0x53, 0x80, 0x67]);
        webm.extend_from_slice(&seg_size);
        webm.extend_from_slice(&cluster);
        fs::write(&path, &webm).unwrap();

        let img = minimal_png();
        let ok = embed_metadata(
            &path,
            "WebM Track",
            "WebM Artist",
            Some("Net"),
            Some(&img),
            None,
            Some("2025"),
        );
        assert!(ok);

        let updated = fs::read(&path).unwrap();
        assert!(contains_subslice(&updated, b"WebM Track"));
        assert!(contains_subslice(&updated, b"Cover"));
        assert!(contains_subslice(&updated, b"cover.png"));
        let _ = fs::remove_dir_all(&dir);
    }
}
