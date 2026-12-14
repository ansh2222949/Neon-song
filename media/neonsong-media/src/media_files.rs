use std::fs::File;
use std::io;
use std::path::{Path, PathBuf};

// Keep temporary files in the anchored directory. Never reuse a predictable
// per-track temp filename when two jobs are working on the same download.
pub(crate) fn temp_path(path: &Path, tag: &str) -> PathBuf {
    use std::sync::atomic::{AtomicU64, Ordering};
    use std::time::{SystemTime, UNIX_EPOCH};
    static SERIAL: AtomicU64 = AtomicU64::new(0);
    let time = SystemTime::now().duration_since(UNIX_EPOCH).unwrap_or_default().as_nanos();
    let seq = SERIAL.fetch_add(1, Ordering::Relaxed);
    path.with_file_name(format!(".neon-{tag}-{time}-{seq}.tmp"))
}

pub(crate) fn read(path: &Path) -> io::Result<File> {
    open(path, false, false)
}

pub(crate) fn edit(path: &Path) -> io::Result<File> {
    open(path, true, false)
}

pub(crate) fn create(path: &Path) -> io::Result<File> {
    open(path, true, true)
}

#[cfg(not(target_os = "android"))]
fn open(path: &Path, write: bool, create: bool) -> io::Result<File> {
    let file = std::fs::OpenOptions::new().read(!create).write(write).create_new(create).open(path)?;
    regular(file)
}

fn regular(file: File) -> io::Result<File> {
    if file.metadata()?.is_file() {
        Ok(file)
    } else {
        Err(io::ErrorKind::InvalidInput.into())
    }
}

#[cfg(target_os = "android")]
fn open(path: &Path, write: bool, create: bool) -> io::Result<File> {
    use std::ffi::CString;
    use std::os::fd::FromRawFd;

    // Only paths synthesized by the JNI wrappers are accepted: a pinned read
    // descriptor or exactly one leaf relative to a pinned directory descriptor.
    let invalid = || io::Error::from(io::ErrorKind::InvalidInput);
    let mut components = path.strip_prefix("/proc/self/fd").map_err(|_| invalid())?.iter();
    let fd = components.next().and_then(|s| s.to_str()).and_then(|s| s.parse::<i32>().ok())
        .filter(|n| *n >= 0).ok_or_else(invalid)?;
    let Some(leaf) = components.next() else {
        if write || create {
            return Err(invalid());
        }
        return regular(File::open(format!("/proc/self/fd/{fd}"))?);
    };
    let name = leaf.to_str().filter(|s| crate::media_leaf(s)).ok_or_else(invalid)?;
    if components.next().is_some() {
        return Err(invalid());
    }
    let name = CString::new(name).map_err(|_| invalid())?;
    let access = if create {
        libc::O_WRONLY | libc::O_CREAT | libc::O_EXCL
    } else if write {
        libc::O_RDWR
    } else {
        libc::O_RDONLY
    };
    let flags = access | libc::O_NOFOLLOW | libc::O_NONBLOCK | libc::O_CLOEXEC | libc::O_LARGEFILE;
    // SAFETY: The JVM keeps the directory open for this synchronous call.
    // name is a live C string. openat returns a new owned descriptor on success.
    let opened = unsafe { libc::openat(fd, name.as_ptr(), flags, 0o600_u32) };
    if opened < 0 {
        return Err(io::Error::last_os_error());
    }
    // SAFETY: Ownership of the fresh descriptor transfers exactly once to File.
    regular(unsafe { File::from_raw_fd(opened) })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn exclusive_creation_preserves_existing_files() {
        let path = temp_path(&std::env::temp_dir().join("track"), "test");
        std::fs::write(&path, b"keep").unwrap();
        assert!(create(&path).is_err());
        assert_eq!(std::fs::read(&path).unwrap(), b"keep");
        std::fs::remove_file(path).unwrap();
    }
}
