// SPDX-License-Identifier: GPL-3.0-only
mod pty;

use pty::Pty;
use std::collections::VecDeque;
use std::ffi::{CStr, c_char, c_int, c_void};
use std::{io, ptr, slice};

const PENDING_LIMIT: usize = 256 * 1024;

unsafe extern "C" {
    fn vireo_vt_new(cols: u16, rows: u16, output: *mut c_void) -> *mut c_void;
    fn vireo_vt_free(vt: *mut c_void);
    fn vireo_vt_feed(vt: *mut c_void, bytes: *const u8, length: usize);
    fn vireo_vt_resize(vt: *mut c_void, cols: u16, rows: u16, width: u32, height: u32) -> bool;
    fn vireo_vt_key(vt: *mut c_void, android_key: c_int, modifiers: u16) -> bool;
}

struct Vt {
    terminal: *mut c_void,
    // An opaque pointer shared with the synchronous C callbacks.
    output: *mut Output,
}

impl Drop for Vt {
    fn drop(&mut self) {
        unsafe {
            vireo_vt_free(self.terminal);
            drop(Box::from_raw(self.output));
        }
    }
}

struct Output {
    bytes: VecDeque<u8>,
    overflow: bool,
}

impl Output {
    fn push(&mut self, bytes: &[u8]) {
        if bytes.len() > PENDING_LIMIT - self.bytes.len() {
            self.overflow = true;
        } else {
            self.bytes.extend(bytes);
        }
    }
}

struct Session {
    pty: Pty,
    vt: Vt,
}

fn dimensions(cols: u16, rows: u16, width: u16, height: u16) -> libc::winsize {
    libc::winsize {
        ws_col: cols,
        ws_row: rows,
        ws_xpixel: cols.saturating_mul(width),
        ws_ypixel: rows.saturating_mul(height),
    }
}

fn errno(error: io::Error) -> c_int {
    -error.raw_os_error().unwrap_or(libc::EIO)
}

#[unsafe(no_mangle)]
unsafe extern "C" fn vireo_start(
    cols: u16,
    rows: u16,
    width: u16,
    height: u16,
    home: *const c_char,
    cwd: *const c_char,
    handle: *mut *mut Session,
) -> c_int {
    let output = Box::into_raw(Box::new(Output {
        bytes: VecDeque::new(),
        overflow: false,
    }));
    let terminal = unsafe { vireo_vt_new(cols, rows, output.cast()) };
    if terminal.is_null() {
        drop(unsafe { Box::from_raw(output) });
        return -libc::ENOMEM;
    }
    let vt = Vt { terminal, output };
    if !unsafe { vireo_vt_resize(vt.terminal, cols, rows, width.into(), height.into()) } {
        return -libc::EIO;
    }
    let pty = match Pty::spawn(
        dimensions(cols, rows, width, height),
        unsafe { CStr::from_ptr(home) },
        unsafe { CStr::from_ptr(cwd) },
    ) {
        Ok(pty) => pty,
        Err(error) => return errno(error),
    };
    unsafe { *handle = Box::into_raw(Box::new(Session { pty, vt })) };
    0
}

#[unsafe(no_mangle)]
unsafe extern "C" fn vireo_output(output: *mut Output, data: *const u8, length: usize) {
    if length != 0 {
        unsafe { (*output).push(slice::from_raw_parts(data, length)) };
    }
}

#[unsafe(no_mangle)]
unsafe extern "C" fn vireo_send(session: *mut Session, data: *const u8, length: usize) {
    unsafe { vireo_output((*session).vt.output, data, length) };
}

#[unsafe(no_mangle)]
unsafe extern "C" fn vireo_key(session: *const Session, key: c_int, modifiers: u16) -> bool {
    // The encoder can call back into the separate Output allocation.
    unsafe { vireo_vt_key((*session).vt.terminal, key, modifiers) }
}

#[unsafe(no_mangle)]
unsafe extern "C" fn vireo_resize(
    session: *mut Session,
    cols: u16,
    rows: u16,
    width: u16,
    height: u16,
) -> c_int {
    let fd = unsafe { &(*session).pty };
    if let Err(error) = fd.resize(dimensions(cols, rows, width, height)) {
        return errno(error);
    }
    if unsafe {
        vireo_vt_resize(
            (*session).vt.terminal,
            cols,
            rows,
            width.into(),
            height.into(),
        )
    } {
        0
    } else {
        -libc::EIO
    }
}

#[unsafe(no_mangle)]
unsafe extern "C" fn vireo_pump(session: *mut Session) -> c_int {
    // Keep borrows of Output out of the VT calls, which can enqueue replies.
    let output = unsafe { &mut *(*session).vt.output };
    let pty = unsafe { &mut *ptr::addr_of_mut!((*session).pty) };
    if output.overflow {
        return -libc::ENOBUFS;
    }
    let pending = output.bytes.make_contiguous();
    if !pending.is_empty() {
        match pty.write(pending) {
            Ok(count) => {
                output.bytes.drain(..count);
            }
            Err(error) if retryable(&error) => {}
            Err(error) if error.raw_os_error() == Some(libc::EIO) => {}
            Err(error) => return errno(error),
        }
    }

    let mut bytes = [0; 8192];
    let mut changed = false;
    for _ in 0..4 {
        match pty.read(&mut bytes) {
            Ok(0) => return if changed { 3 } else { 2 },
            Ok(count) => {
                unsafe { vireo_vt_feed((*session).vt.terminal, bytes.as_ptr(), count) };
                changed = true;
            }
            Err(error) if error.kind() == io::ErrorKind::WouldBlock => break,
            Err(error) if retryable(&error) => continue,
            Err(error) => return errno(error),
        }
    }
    c_int::from(changed)
}

fn retryable(error: &io::Error) -> bool {
    matches!(
        error.kind(),
        io::ErrorKind::WouldBlock | io::ErrorKind::Interrupted
    )
}

#[unsafe(no_mangle)]
unsafe extern "C" fn vireo_terminal(session: *const Session) -> *mut c_void {
    unsafe { (*session).vt.terminal }
}

#[unsafe(no_mangle)]
unsafe extern "C" fn vireo_close(session: *mut Session) {
    drop(unsafe { Box::from_raw(session) });
}
