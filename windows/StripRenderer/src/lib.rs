//! The long strip, drawn on the GPU by its own thread (W9.2).
//!
//! WinUI answers large bitmaps with garbage collections that stop the app's window, and moves a
//! ScrollViewer from that same thread. Here the pages never enter WinUI: this library decodes them,
//! keeps them as textures and draws and scrolls the strip into a swap chain, which WinUI only places.
//! The C interface below is what `Services/GpuStrip.cs` calls.

pub mod decode;
pub mod glide;
pub mod gpu;
mod pace;
pub mod shrink;
pub mod strip;
pub mod view;

use std::ffi::c_void;
use std::panic::{catch_unwind, AssertUnwindSafe};
use strip::{SharedMemory, Source, Stats, Strip};
use view::Page;
use windows::core::{IUnknown, Interface, HRESULT};
use windows::Win32::Foundation::{E_FAIL, S_OK};

/// microsoft.ui.xaml.media.dxinterop.h
#[allow(non_snake_case)]
mod panel {
    use std::ffi::c_void;
    use windows::core::{interface, IUnknown, IUnknown_Vtbl, HRESULT};

    #[interface("63AAD0B8-7C24-40FF-85A8-640D944CC325")]
    pub unsafe trait ISwapChainPanelNative: IUnknown {
        pub fn SetSwapChain(&self, chain: *mut c_void) -> HRESULT;
    }
}
use panel::ISwapChainPanelNative;

type Callback = extern "C" fn(context: isize, event: i32, key: u64, upscaled: i32, a: u32, b: u32);

/// A bug here must not take the app down with it.
fn guard<T>(or: T, f: impl FnOnce() -> T) -> T {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or(or)
}

unsafe fn text(utf16: *const u16, length: i32) -> String {
    String::from_utf16_lossy(std::slice::from_raw_parts(utf16, length.max(0) as usize))
}

/// Null when there is no way to draw at all.
#[no_mangle]
pub extern "C" fn strip_create(callback: Callback, context: isize) -> *mut Strip {
    guard(std::ptr::null_mut(), || {
        let listener =
            Box::new(move |event: strip::Event, key, upscaled, a, b| callback(context, event as i32, key, upscaled as i32, a, b));
        Strip::new(listener).map_or(std::ptr::null_mut(), |s| Box::into_raw(Box::new(s)))
    })
}

/// # Safety
/// `strip` comes from `strip_create` and isn't used afterwards. A page being decoded may still report once.
#[no_mangle]
pub unsafe extern "C" fn strip_destroy(strip: *mut Strip) {
    if !strip.is_null() {
        guard((), || drop(Box::from_raw(strip)));
    }
}

/// Shows the strip in a SwapChainPanel (its IUnknown). On the UI thread.
/// # Safety
/// `strip` is alive and `panel` a valid COM pointer.
#[no_mangle]
pub unsafe extern "C" fn strip_attach(strip: &Strip, panel: *mut c_void) -> HRESULT {
    place(panel, strip.chain.as_raw())
}

/// Takes the strip out of its panel, before `strip_destroy`. On the UI thread.
/// # Safety
/// `panel` is a valid COM pointer.
#[no_mangle]
pub unsafe extern "C" fn strip_detach(panel: *mut c_void) -> HRESULT {
    place(panel, std::ptr::null_mut())
}

unsafe fn place(panel: *mut c_void, chain: *mut c_void) -> HRESULT {
    guard(E_FAIL, || match IUnknown::from_raw_borrowed(&panel).map(|p| p.cast::<ISwapChainPanelNative>()) {
        Some(Ok(native)) => native.SetSwapChain(chain),
        Some(Err(e)) => e.code(),
        None => E_FAIL,
    })
}

#[no_mangle]
pub extern "C" fn strip_software(strip: &Strip) -> i32 {
    strip.software() as i32
}

#[no_mangle]
pub extern "C" fn strip_resize(strip: &Strip, width: f64, height: f64, scale: f64) {
    guard((), || strip.resize(width, height, scale));
}

#[no_mangle]
pub extern "C" fn strip_background(strip: &Strip, red: f32, green: f32, blue: f32) {
    guard((), || strip.background([red, green, blue, 1.0]));
}

/// # Safety
/// `pages` points to `count` pages.
#[no_mangle]
pub unsafe extern "C" fn strip_pages(strip: &Strip, pages: *const CPage, count: i32, width: f64, height: f64, shift: f64) {
    guard((), || {
        let pages = if count > 0 { std::slice::from_raw_parts(pages, count as usize) } else { &[] };
        let pages = pages.iter().map(|p| Page { key: p.key, top: p.top, height: p.height }).collect();
        strip.view(|v| v.set_pages(pages, width, height, shift));
    });
}

#[repr(C)]
pub struct CPage {
    key: u64,
    top: f64,
    height: f64,
}

#[no_mangle]
pub extern "C" fn strip_jump(strip: &Strip, x: f64, y: f64, zoom: f64) {
    guard((), || strip.view(|v| v.jump(x, y, zoom)));
}

#[no_mangle]
pub extern "C" fn strip_scroll_by(strip: &Strip, by: f64) {
    guard((), || strip.view(|v| v.scroll_by(by)));
}

#[no_mangle]
pub extern "C" fn strip_speed(strip: &Strip, x: f64, y: f64) {
    guard((), || strip.view(|v| v.set_speed(x, y)));
}

#[no_mangle]
pub extern "C" fn strip_stop(strip: &Strip) {
    guard((), || strip.view(|v| v.stop()));
}

/// The viewer above has moved here (a trackpad, a finger, the scroll bar): the strip comes after it, evenly.
#[no_mangle]
pub extern "C" fn strip_follow(strip: &Strip, x: f64, y: f64, zoom: f64) {
    guard((), || strip.view(|v| v.follow(x, y, zoom)));
}

/// Slides on at this speed after a drag, ever slower.
#[no_mangle]
pub extern "C" fn strip_glide(strip: &Strip, x: f64, y: f64) {
    guard((), || strip.view(|v| v.glide(x, y)));
}

/// The same slide for a view the strip doesn't draw: how far it has come after `t` seconds. Returns how long it
/// takes in all, 0 when it doesn't move.
#[no_mangle]
pub extern "C" fn strip_glide_path(vx: f64, vy: f64, t: f64, x: &mut f64, y: &mut f64) -> f64 {
    let way = glide::Glide::new(vx, vy);
    (*x, *y) = way.map_or((0.0, 0.0), |w| w.at(t));
    way.map_or(0.0, |w| w.seconds)
}

/// Where the strip is now; returns 1 while it moves by itself, 2 while it slides on after a drag.
#[no_mangle]
pub extern "C" fn strip_position(strip: &Strip, x: &mut f64, y: &mut f64, zoom: &mut f64) -> i32 {
    guard(0, || {
        let moving;
        (*x, *y, *zoom, moving) = strip.position();
        moving as i32 + strip.gliding() as i32
    })
}

/// # Safety
/// `bytes` points to `length` bytes; they are copied.
#[no_mangle]
pub unsafe extern "C" fn strip_load_memory(strip: &Strip, key: u64, upscaled: i32, first: i32, bytes: *const u8, length: i32) {
    guard((), || {
        let bytes = std::slice::from_raw_parts(bytes, length.max(0) as usize).to_vec();
        strip.load(key, upscaled != 0, Source::Memory(bytes), first != 0);
    });
}

/// # Safety
/// `path` points to `length` UTF-16 units.
#[no_mangle]
pub unsafe extern "C" fn strip_load_file(strip: &Strip, key: u64, upscaled: i32, first: i32, path: *const u16, length: i32) {
    guard((), || strip.load(key, upscaled != 0, Source::File(text(path, length)), first != 0));
}

/// Opaque BGRA rows in named shared memory, opened before this returns.
/// # Safety
/// `name` points to `length` UTF-16 units.
#[no_mangle]
pub unsafe extern "C" fn strip_load_shared(
    strip: &Strip,
    key: u64,
    upscaled: i32,
    first: i32,
    name: *const u16,
    length: i32,
    width: u32,
    height: u32,
) -> HRESULT {
    guard(E_FAIL, || match SharedMemory::open(&text(name, length)) {
        Ok(memory) => {
            strip.load(key, upscaled != 0, Source::Shared { memory, width, height }, first != 0);
            S_OK
        }
        Err(e) => e.code(),
    })
}

#[no_mangle]
pub extern "C" fn strip_drop(strip: &Strip, key: u64, upscaled: i32) {
    guard((), || strip.drop_page(key, upscaled != 0));
}

#[no_mangle]
pub extern "C" fn strip_clear(strip: &Strip) {
    guard((), || strip.clear());
}

#[no_mangle]
pub extern "C" fn strip_stats(strip: &Strip, stats: &mut Stats) {
    guard((), || *stats = strip.take_stats());
}
