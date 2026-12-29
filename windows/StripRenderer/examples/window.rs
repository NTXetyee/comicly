//! A window with nothing but the strip, to measure it: wheel notches as the reader's scroll test sends them, pages
//! being "upscaled" (decoded and uploaded at 2x) all the while, and a UI thread that freezes on purpose.
//!   cargo run --release --example window -- <folder of upscaled pages> [notches] [freeze ms] [ready]
//! With "ready" every page is on the graphics card before the scroll begins, so what else costs frames shows.
use comicly_strip::strip::{Event, Source, Strip};
use comicly_strip::view::Page;
use std::sync::mpsc;
use std::time::{Duration, Instant};
use windows::core::{w, Interface, Result};
use windows::Win32::Foundation::*;
use windows::Win32::Graphics::DirectComposition::*;
use windows::Win32::Graphics::Dxgi::IDXGIDevice;
use windows::Win32::System::LibraryLoader::GetModuleHandleW;
use windows::Win32::UI::WindowsAndMessaging::*;

unsafe extern "system" fn proc(h: HWND, m: u32, w: WPARAM, l: LPARAM) -> LRESULT {
    DefWindowProcW(h, m, w, l)
}

fn main() -> Result<()> {
    let args: Vec<String> = std::env::args().collect();
    let notches: usize = args.get(2).map_or(60, |a| a.parse().unwrap());
    let freeze: u64 = args.get(3).map_or(30, |a| a.parse().unwrap());
    let ready = args.get(4).is_some_and(|a| a == "ready");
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
            w!("Comicly strip test"),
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
        println!("card: {}", String::from_utf16_lossy(&strip.chain.GetDevice::<IDXGIDevice>()?.GetAdapter()?.GetDesc()?.Description).trim_end_matches('\0'));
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

        let mut asked = if ready { count } else { 1 };
        let mut loads = vec![];
        let mut sent = std::collections::HashMap::new();
        let begin = Instant::now();
        for i in 0..notches {
            strip.view(|v| v.scroll_by(216.0));
            let page = (strip.position().1 / height) as u64;
            // Two pages ahead, one at a time, as the upscaler delivers them; old ones go.
            while asked < (page + 3).min(count - 1) {
                asked += 1;
                sent.insert(asked, Instant::now());
                strip.load(asked, true, Source::File(files[asked as usize % files.len()].clone()), false);
                if asked >= 5 {
                    strip.drop_page(asked - 5, true);
                    strip.drop_page(asked - 5, false);
                }
            }
            // What a garbage collection does to the app's UI thread.
            if i % 5 == 4 {
                std::thread::sleep(Duration::from_millis(freeze));
            }
            let until = begin + Duration::from_millis(140 * (i as u64 + 1));
            while Instant::now() < until {
                let mut m = MSG::default();
                while PeekMessageW(&mut m, None, 0, 0, PM_REMOVE).as_bool() {
                    DispatchMessageW(&m);
                }
                std::thread::sleep(Duration::from_millis(2));
            }
            for (e, key, a, b, at) in events.try_iter() {
                if e == Event::Loaded {
                    loads.push(sent.get(&key).map_or(0.0, |s| (at - *s).as_secs_f64() * 1000.0));
                } else {
                    println!("event {e:?} {key} {a:x} {b}");
                }
            }
        }
        std::thread::sleep(Duration::from_millis(700));
        let s = strip.take_stats();
        println!(
            "moving: {} frames at {:.2} ms, missed refreshes: {}, longest frame {:.1} ms",
            s.frames, s.refresh_ms, s.missed, s.worst_ms
        );
        println!(
            "pages shown while scrolling: {} (decode and upload {:.0} ms on average)",
            loads.len(),
            loads.iter().sum::<f64>() / loads.len().max(1) as f64
        );
        let closing = Instant::now();
        drop(strip);
        println!("closed in {:.0} ms", closing.elapsed().as_secs_f64() * 1000.0);
    }
    Ok(())
}
