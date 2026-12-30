//! Scrolls in bursts with rests between them, and says what the screen's refresh rate does meanwhile: with Windows'
//! dynamic refresh rate it drops at rest and rises again when something moves.
//!   cargo run --release --example refresh -- <folder of pages> [bursts] [rest ms] [mouse] [boost] [flip]
//! "mouse" moves the mouse a little while it scrolls, as a hand on the wheel does. "boost" asks Windows for the high rate
//! while it scrolls, "flip" asks for it and gives it back every 400 ms, as other programs do.
use comicly_strip::strip::{Source, Strip};
use comicly_strip::view::Page;
use std::sync::mpsc;
use std::time::{Duration, Instant};
use windows::core::{w, Interface, Result};
use windows::Win32::Foundation::*;
use windows::Win32::Graphics::DirectComposition::*;
use windows::Win32::Graphics::Dwm::{DwmGetCompositionTimingInfo, DWM_TIMING_INFO};
use windows::Win32::Graphics::Dxgi::{IDXGIDevice, DXGI_FRAME_STATISTICS};
use windows::Win32::System::LibraryLoader::GetModuleHandleW;
use windows::Win32::System::Performance::{QueryPerformanceCounter, QueryPerformanceFrequency};
use windows::Win32::UI::WindowsAndMessaging::*;

unsafe extern "system" fn proc(h: HWND, m: u32, w: WPARAM, l: LPARAM) -> LRESULT {
    DefWindowProcW(h, m, w, l)
}

unsafe fn pump() {
    let mut m = MSG::default();
    while PeekMessageW(&mut m, None, 0, 0, PM_REMOVE).as_bool() {
        DispatchMessageW(&m);
    }
}

fn main() -> Result<()> {
    let args: Vec<String> = std::env::args().collect();
    let bursts: usize = args.get(2).map_or(5, |a| a.parse().unwrap());
    let rest: u64 = args.get(3).map_or(3000, |a| a.parse().unwrap());
    let ready = true;
    let has = |what: &str| args.iter().any(|a| a == what);
    let (mouse, boost, flip) = (has("mouse"), has("boost"), has("flip"));
    let mut files: Vec<_> = std::fs::read_dir(&args[1]).unwrap().map(|f| f.unwrap().path().to_string_lossy().to_string()).collect();
    files.sort();
    unsafe {
        let _ = SetProcessDPIAware();
        let instance = GetModuleHandleW(None)?.into();
        let class = WNDCLASSW { lpfnWndProc: Some(proc), hInstance: instance, lpszClassName: w!("strip"), ..Default::default() };
        RegisterClassW(&class);
        let window = CreateWindowExW(
            WS_EX_NOREDIRECTIONBITMAP | WS_EX_TOPMOST,
            w!("strip"),
            w!("Comicly refresh rate test"),
            WS_OVERLAPPEDWINDOW | WS_VISIBLE,
            0,
            0,
            1700,
            1300,
            None,
            None,
            Some(instance),
            None,
        )?;
        let mut size = RECT::default();
        GetClientRect(window, &mut size)?;

        let started = Instant::now();
        let (tell, events) = mpsc::channel();
        let strip = Strip::new(Box::new(move |e, key, _, a, b| {
            let _ = tell.send((e, key, a, b, Instant::now()));
        }))?;
        println!(
            "card: {}",
            String::from_utf16_lossy(&strip.chain.GetDevice::<IDXGIDevice>()?.GetAdapter()?.GetDesc()?.Description).trim_end_matches('\0')
        );
        println!("device ready in {:.0} ms, software: {}", started.elapsed().as_secs_f64() * 1000.0, strip.software());
        let device: IDCompositionDevice = DCompositionCreateDevice(None::<&IDXGIDevice>)?;
        let target = device.CreateTargetForHwnd(window, true)?;
        let visual = device.CreateVisual()?;
        visual.SetContent(&strip.chain.cast::<windows::core::IUnknown>()?)?;
        target.SetRoot(&visual)?;
        device.Commit()?;

        strip.resize(size.right as f64, size.bottom as f64, 1.0);
        // The reader's own proportions: 1350 px wide pages, 96-pixel lines at 150 %.
        let (width, height) = (1350.0, 1350.0 * 1.43);
        let count = 40;
        strip.view(|v| {
            v.set_pages((0..count).map(|i| Page { key: i, top: i as f64 * height, height }).collect(), width, height * count as f64, 0.0)
        });
        strip.load(0, false, Source::File(files[0].clone()), true);
        strip.load(1, false, Source::File(files[1 % files.len()].clone()), false);
        if ready {
            for i in 2..count {
                strip.load(i, false, Source::File(files[i as usize % files.len()].clone()), false);
            }
            let mut loaded = 0;
            while loaded < count - 2 && events.recv_timeout(Duration::from_secs(20)).is_ok() {
                loaded += 1;
            }
        }
        std::thread::sleep(Duration::from_millis(600));
        while events.try_recv().is_ok() {}
        strip.take_stats();

        // What the screen does meanwhile, twice a millisecond.
        let chain = strip.chain.clone();
        let mut f = 0;
        QueryPerformanceFrequency(&mut f)?;
        let qpc = |t: i64| t as f64 / f as f64;
        for burst in 0..bursts {
            let calm = Instant::now() + Duration::from_millis(rest);
            while Instant::now() < calm {
                pump();
                std::thread::sleep(Duration::from_millis(10));
            }
            strip.take_stats();
            let from = strip.position().1;
            if boost {
                let _ = DCompositionBoostCompositorClock(true);
            }
            // The screen's own beat, apart from what is drawn.
            let output = chain.GetDevice::<IDXGIDevice>()?.GetAdapter()?.EnumOutputs(0)?;
            let done = std::sync::Arc::new(std::sync::atomic::AtomicBool::new(false));
            let beat = {
                struct Send_(windows::Win32::Graphics::Dxgi::IDXGIOutput);
                unsafe impl Send for Send_ {}
                let (output, done) = (Send_(output), done.clone());
                std::thread::spawn(move || {
                    let output = output;
                    let (mut gaps, mut last, start) = (vec![], Instant::now(), Instant::now());
                    let mut n = 0;
                    while !done.load(std::sync::atomic::Ordering::Relaxed) && output.0.WaitForVBlank().is_ok() {
                        let gap = last.elapsed().as_secs_f64() * 1000.0;
                        last = Instant::now();
                        n += 1;
                        if gap > 25.0 {
                            gaps.push(((start.elapsed().as_secs_f64() * 1000.0).round(), gap.round()));
                        }
                    }
                    (n, gaps)
                })
            };
            let mut nudge = 0;
            let mut flips = 0;
            let begin = Instant::now();
            let (mut sent, mut rates, mut seen, mut slow) = (0, vec![], None::<(u32, i64, f64)>, vec![]);
            while begin.elapsed() < Duration::from_millis(2600) {
                let ms = begin.elapsed().as_secs_f64() * 1000.0;
                if sent < 16 && ms >= sent as f64 * 120.0 {
                    strip.view(|v| v.scroll_by(if burst % 2 == 0 { 216.0 } else { -216.0 }));
                    sent += 1;
                }
                if mouse && ms >= nudge as f64 * 40.0 && ms < 1950.0 {
                    let _ = SetCursorPos(600 + nudge % 2, 600);
                    nudge += 1;
                }
                if flip && ms >= 200.0 + flips as f64 * 400.0 && flips < 6 {
                    let _ = DCompositionBoostCompositorClock(flips % 2 == 0);
                    flips += 1;
                }
                pump();
                let mut info = DWM_TIMING_INFO { cbSize: size_of::<DWM_TIMING_INFO>() as u32, ..Default::default() };
                if DwmGetCompositionTimingInfo(HWND::default(), &mut info).is_ok() {
                    let period = (qpc(info.qpcRefreshPeriod as i64) * 100_000.0).round() / 100.0;
                    if rates.last().is_none_or(|(_, p): &(f64, f64)| (p - period).abs() > 0.3) {
                        rates.push((ms.round(), period));
                    }
                }
                let mut s = DXGI_FRAME_STATISTICS::default();
                if chain.GetFrameStatistics(&mut s).is_ok() && seen.is_none_or(|(c, ..)| c != s.PresentCount) {
                    let mut now = 0;
                    QueryPerformanceCounter(&mut now)?;
                    if let Some((_, before, at)) = seen {
                        let gap = qpc(s.SyncQPCTime - before) * 1000.0;
                        if gap > 40.0 {
                            slow.push((at.round(), gap.round()));
                        }
                    }
                    seen = Some((s.PresentCount, s.SyncQPCTime, ms));
                }
                std::thread::sleep(Duration::from_micros(500));
            }
            done.store(true, std::sync::atomic::Ordering::Relaxed);
            if boost {
                let _ = DCompositionBoostCompositorClock(false);
            }
            let (beats, stops) = beat.join().unwrap();
            println!("   screen refreshes: {beats}, pauses (at ms, for ms): {stops:?}");
            let s = strip.take_stats();
            println!(
                "burst {burst}: {} frames, assumed {:.2} ms a refresh, longest between frames {:.0} ms, missed {}, moved {:.0} of 3456",
                s.frames,
                s.refresh_ms,
                s.worst_ms,
                s.missed,
                (strip.position().1 - from).abs()
            );
            println!("   Windows' rate (at ms, ms a refresh): {rates:?}");
            println!("   nothing new on screen (at ms, for ms): {slow:?}");
        }
        let closing = Instant::now();
        drop(strip);
        println!("closed in {:.0} ms", closing.elapsed().as_secs_f64() * 1000.0);
    }
    Ok(())
}
