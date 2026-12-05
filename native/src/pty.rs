// SPDX-License-Identifier: GPL-3.0-only
use std::io::{self, Read, Write};
use std::os::fd::{AsRawFd, FromRawFd, OwnedFd};
use std::{fs::File, ptr, thread, time::Duration};

pub(super) struct Pty {
    master: Option<File>,
    child: libc::pid_t,
}

impl Pty {
    pub fn pid(&self) -> libc::pid_t {
        self.child
    }

    pub fn fd(&self) -> libc::c_int {
        self.master.as_ref().unwrap().as_raw_fd()
    }

    pub fn spawn(
        size: libc::winsize,
        home: &std::ffi::CStr,
        cwd: &std::ffi::CStr,
    ) -> io::Result<Self> {
        // Prepare all memory before forking the Android runtime. The child only calls
        // async-signal-safe functions before exec, and the pipe reports exec errors.
        let home_env = [b"HOME=", home.to_bytes_with_nul()].concat();
        // mksh reads $ENV instead of /system/etc/mkshrc; Vireo's rc sets a short prompt.
        let rc_env = [b"ENV=", home.to_bytes(), b"/.config/vireo/shellrc\0"].concat();
        let args = [c"/system/bin/sh".as_ptr(), c"-i".as_ptr(), ptr::null()];
        let env = [
            c"PATH=/system/bin:/system/xbin".as_ptr(),
            c"TERM=xterm-256color".as_ptr(),
            c"COLORTERM=truecolor".as_ptr(),
            c"PS1=vireo$ ".as_ptr(),
            home_env.as_ptr().cast(),
            rc_env.as_ptr().cast(),
            ptr::null(),
        ];
        let mut pipe = [-1; 2];
        if unsafe { libc::pipe2(pipe.as_mut_ptr(), libc::O_CLOEXEC) } < 0 {
            return Err(io::Error::last_os_error());
        }
        let mut exec_read = File::from(unsafe { OwnedFd::from_raw_fd(pipe[0]) });
        let exec_write = unsafe { OwnedFd::from_raw_fd(pipe[1]) };
        let mut fd = -1;
        let child = unsafe { libc::forkpty(&mut fd, ptr::null_mut(), ptr::null(), &size) };
        if child < 0 {
            return Err(io::Error::last_os_error());
        }
        if child == 0 {
            unsafe {
                libc::close(pipe[0]);
                if libc::chdir(cwd.as_ptr()) == 0 {
                    libc::execve(args[0], args.as_ptr(), env.as_ptr());
                }
                let errno = *libc::__errno();
                libc::write(pipe[1], (&raw const errno).cast(), size_of::<libc::c_int>());
                libc::_exit(127);
            }
        }

        drop(exec_write);
        let mut pty = Self {
            master: Some(unsafe { File::from_raw_fd(fd) }),
            child,
        };
        // Set CLOEXEC before executing any further work in the parent.
        if unsafe { libc::fcntl(fd, libc::F_SETFD, libc::FD_CLOEXEC) } < 0
            || unsafe { libc::fcntl(fd, libc::F_SETFL, libc::O_NONBLOCK) } < 0
        {
            return Err(io::Error::last_os_error());
        }
        let mut errno = [0; size_of::<libc::c_int>()];
        let count = loop {
            match exec_read.read(&mut errno) {
                Err(error) if error.kind() == io::ErrorKind::Interrupted => continue,
                result => break result?,
            }
        };
        if count == errno.len() {
            return Err(io::Error::from_raw_os_error(libc::c_int::from_ne_bytes(
                errno,
            )));
        }
        if count != 0 {
            return Err(io::ErrorKind::InvalidData.into());
        }
        pty.enable_utf8()?;
        Ok(pty)
    }

    fn enable_utf8(&mut self) -> io::Result<()> {
        let fd = self.master.as_ref().unwrap().as_raw_fd();
        let mut settings = std::mem::MaybeUninit::uninit();
        if unsafe { libc::tcgetattr(fd, settings.as_mut_ptr()) } == 0 {
            let mut settings = unsafe { settings.assume_init() };
            settings.c_iflag |= libc::IUTF8;
            if unsafe { libc::tcsetattr(fd, libc::TCSANOW, &settings) } == 0 {
                return Ok(());
            }
        }
        let error = io::Error::last_os_error();
        // The child can exit before the parent reaches this call.
        if error.raw_os_error() == Some(libc::EIO) {
            Ok(())
        } else {
            Err(error)
        }
    }

    pub fn resize(&self, size: libc::winsize) -> io::Result<()> {
        let fd = self.master.as_ref().unwrap().as_raw_fd();
        if unsafe { libc::ioctl(fd, libc::TIOCSWINSZ as _, &size) } < 0 {
            return Err(io::Error::last_os_error());
        }
        Ok(())
    }

    pub fn read(&mut self, buffer: &mut [u8]) -> io::Result<usize> {
        match self.master.as_mut().unwrap().read(buffer) {
            Err(error) if error.raw_os_error() == Some(libc::EIO) => Ok(0),
            result => result,
        }
    }

    pub fn write(&mut self, data: &[u8]) -> io::Result<usize> {
        self.master.as_mut().unwrap().write(data)
    }

    fn reaped(&self, flags: libc::c_int) -> bool {
        loop {
            let result = unsafe { libc::waitpid(self.child, ptr::null_mut(), flags) };
            if result < 0 && io::Error::last_os_error().kind() == io::ErrorKind::Interrupted {
                continue;
            }
            return result != 0;
        }
    }
}

impl Drop for Pty {
    fn drop(&mut self) {
        // Closing the master hangs up the controlling terminal and its foreground group.
        drop(self.master.take());
        for _ in 0..10 {
            if self.reaped(libc::WNOHANG) {
                return;
            }
            thread::sleep(Duration::from_millis(10));
        }
        unsafe { libc::kill(self.child, libc::SIGKILL) };
        self.reaped(0);
    }
}
