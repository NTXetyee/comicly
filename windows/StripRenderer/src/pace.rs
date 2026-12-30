//! Windows' dynamic refresh rate: the screen rests at a low rate and goes up when a program asks for it. A program that
//! doesn't ask only sees every second refresh, and the rate changes under it whenever another one asks, which held a
//! scroll up. So while the strip moves it asks for the high rate, and follows the clock Windows has for this.
//! Only with that setting on; a screen with one fixed rate is paced by its own record of refreshes, as before.
//! The calls are looked up by name: they came with Windows 11.

use windows::core::{s, w, HRESULT, PCSTR};
use windows::Win32::Devices::Display::{
    GetDisplayConfigBufferSizes, QueryDisplayConfig, DISPLAYCONFIG_MODE_INFO, DISPLAYCONFIG_PATH_INFO, QDC_ONLY_ACTIVE_PATHS,
    QDC_VIRTUAL_REFRESH_RATE_AWARE,
};
use windows::Win32::Foundation::{ERROR_SUCCESS, HANDLE};
use windows::Win32::System::LibraryLoader::{GetProcAddress, LoadLibraryExW, LOAD_LIBRARY_SEARCH_SYSTEM32};
use windows::Win32::System::Threading::Sleep;

/// wingdi.h: a screen whose rate goes up on request.
const DISPLAYCONFIG_PATH_BOOST_REFRESH_RATE: u32 = 0x10;

#[repr(C)]
#[derive(Default)]
struct FrameStats {
    start: u64,
    target: u64,
    period: u64,
}

type Boost = unsafe extern "system" fn(i32) -> HRESULT;
type Wait = unsafe extern "system" fn(u32, *const HANDLE, u32) -> u32;
type FrameId = unsafe extern "system" fn(i32, *mut u64) -> HRESULT;
type Statistics = unsafe extern "system" fn(u64, *mut FrameStats, u32, *mut std::ffi::c_void, *mut u32) -> HRESULT;

pub struct Pace {
    boost: Boost,
    wait: Wait,
    frame_id: FrameId,
    stats: Statistics,
    held: bool,
}

/// When the frame Windows puts together next will show, and for how long. In ticks of the performance counter.
#[derive(Clone, Copy, Debug)]
pub struct Beat {
    pub shows: u64,
    pub period: u64,
}

impl Pace {
    /// None before Windows 11.
    pub fn new() -> Option<Pace> {
        if std::env::var_os("COMICLY_STRIP_PACE").is_some_and(|v| v == "off") {
            return None; // To compare.
        }
        unsafe {
            let dcomp = LoadLibraryExW(w!("dcomp.dll"), None, LOAD_LIBRARY_SEARCH_SYSTEM32).ok()?;
            let find = |name: PCSTR| GetProcAddress(dcomp, name).map(|f| f as *const std::ffi::c_void);
            Some(Pace {
                boost: std::mem::transmute::<*const std::ffi::c_void, Boost>(find(s!("DCompositionBoostCompositorClock"))?),
                wait: std::mem::transmute::<*const std::ffi::c_void, Wait>(find(s!("DCompositionWaitForCompositorClock"))?),
                frame_id: std::mem::transmute::<*const std::ffi::c_void, FrameId>(find(s!("DCompositionGetFrameId"))?),
                stats: std::mem::transmute::<*const std::ffi::c_void, Statistics>(find(s!("DCompositionGetStatistics"))?),
                held: false,
            })
        }
    }

    pub fn held(&self) -> bool {
        self.held
    }

    /// Asks for the high rate when a screen has one to go up to. True when it is asked for.
    pub fn hold(&mut self) -> bool {
        self.held = self.held || (dynamic() && unsafe { (self.boost)(1) }.is_ok());
        self.held
    }

    pub fn release(&mut self) {
        if std::mem::take(&mut self.held) {
            let _ = unsafe { (self.boost)(0) };
        }
    }

    /// Sleeps until Windows starts the next frame. None when it doesn't say (the screen is off).
    pub fn next(&self) -> Option<Beat> {
        unsafe {
            if (self.wait)(0, std::ptr::null(), 100) != 0 {
                Sleep(8);
                return None;
            }
            let (mut id, mut s) = (0, FrameStats::default());
            (self.frame_id)(0, &mut id).ok().ok()?;
            (self.stats)(id, &mut s, 0, std::ptr::null_mut(), std::ptr::null_mut()).ok().ok()?;
            (s.target > 0 && s.period > 0).then_some(Beat { shows: s.target, period: s.period })
        }
    }
}

impl Drop for Pace {
    fn drop(&mut self) {
        self.release();
    }
}

/// Whether a screen in use has the dynamic refresh rate on.
fn dynamic() -> bool {
    let flags = QDC_ONLY_ACTIVE_PATHS | QDC_VIRTUAL_REFRESH_RATE_AWARE;
    let (mut paths, mut modes) = (0, 0);
    unsafe {
        if GetDisplayConfigBufferSizes(flags, &mut paths, &mut modes) != ERROR_SUCCESS {
            return false;
        }
        let mut path = vec![DISPLAYCONFIG_PATH_INFO::default(); paths as usize];
        let mut mode = vec![DISPLAYCONFIG_MODE_INFO::default(); modes as usize];
        QueryDisplayConfig(flags, &mut paths, path.as_mut_ptr(), &mut modes, mode.as_mut_ptr(), None) == ERROR_SUCCESS
            && path.iter().take(paths as usize).any(|p| p.flags & DISPLAYCONFIG_PATH_BOOST_REFRESH_RATE != 0)
    }
}
