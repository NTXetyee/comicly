//! The strip itself: a render thread that moves and draws, and workers that decode and upload pages.
//! The app's UI thread only leaves messages here; nothing it does can hold up a frame.

use crate::decode::{self, Pixels};
use crate::gpu::{Device, PageTexture, Painter, Refresh};
use crate::pace::{Beat, Pace};
use crate::view::{Placed, View};
use std::collections::{HashMap, HashSet, VecDeque};
use std::sync::mpsc::{Receiver, Sender};
use std::sync::{Arc, Condvar, Mutex, MutexGuard};
use std::thread::JoinHandle;
use windows::core::{Error, Result, HSTRING};
use windows::Win32::Foundation::*;
use windows::Win32::Graphics::Dwm::{DwmGetCompositionTimingInfo, DWM_TIMING_INFO};
use windows::Win32::System::Com::{CoInitializeEx, COINIT_MULTITHREADED};
use windows::Win32::System::Memory::*;
use windows::Win32::System::Performance::{QueryPerformanceCounter, QueryPerformanceFrequency};
use windows::Win32::System::Threading::*;

/// What the app hears back, on any thread.
#[repr(i32)]
#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Event {
    /// A page is ready to draw: key, version, width, height.
    Loaded = 0,
    /// A page couldn't be read: key, version.
    Failed = 1,
    /// The graphics card went away (driver update, sleep): make a new strip.
    Lost = 2,
}

pub type Listener = Box<dyn Fn(Event, u64, bool, u32, u32) + Send + Sync>;

pub enum Source {
    Memory(Vec<u8>),
    File(String),
    /// Opaque BGRA rows in shared memory, from the upscaling process.
    Shared {
        memory: SharedMemory,
        width: u32,
        height: u32,
    },
}

pub struct SharedMemory(HANDLE);
unsafe impl Send for SharedMemory {}

impl SharedMemory {
    /// Opens it at once, so the other process may let go of it afterwards.
    pub fn open(name: &str) -> Result<SharedMemory> {
        unsafe { Ok(SharedMemory(OpenFileMappingW(FILE_MAP_READ.0, false, &HSTRING::from(name))?)) }
    }

    fn read<T>(&self, length: usize, use_it: impl FnOnce(&[u8]) -> Result<T>) -> Result<T> {
        unsafe {
            let view = MapViewOfFile(self.0, FILE_MAP_READ, 0, 0, length);
            if view.Value.is_null() {
                return Err(Error::from_thread());
            }
            let result = use_it(std::slice::from_raw_parts(view.Value.cast(), length));
            let _ = UnmapViewOfFile(view);
            result
        }
    }
}

impl Drop for SharedMemory {
    fn drop(&mut self) {
        unsafe {
            let _ = CloseHandle(self.0);
        }
    }
}

struct Job {
    key: u64,
    upscaled: bool,
    source: Source,
}

#[derive(Default)]
struct Slot {
    original: Option<Arc<PageTexture>>,
    upscaled: Option<Arc<PageTexture>>,
}

/// Frames while the strip moved, since they were last read.
#[repr(C)]
#[derive(Clone, Copy, Default, Debug)]
pub struct Stats {
    pub frames: u32,
    /// Screen refreshes that showed the frame before once more, by Windows' own record.
    pub missed: u32,
    pub worst_ms: f32,
    pub refresh_ms: f32,
    /// Megabytes of pages on the graphics card.
    pub loaded_mb: u32,
}

struct State {
    view: View,
    background: [f32; 4],
    slots: HashMap<u64, Slot>,
    wanted: HashSet<(u64, bool)>,
    resized: bool,
    dirty: bool,
    quit: bool,
    stats: Stats,
}

struct Shared {
    state: Mutex<State>,
    jobs: Mutex<VecDeque<Job>>,
    work: Condvar,
    wake: HANDLE,
    device: Device,
    listener: Listener,
    /// Pages no longer needed, freed by a thread of their own.
    done_with: Mutex<Sender<Arc<PageTexture>>>,
}
unsafe impl Send for Shared {}
unsafe impl Sync for Shared {}

impl Drop for Shared {
    fn drop(&mut self) {
        unsafe {
            let _ = CloseHandle(self.wake);
        }
    }
}

impl Shared {
    fn free(&self, pages: impl IntoIterator<Item = Arc<PageTexture>>) {
        let to = lock(&self.done_with);
        for page in pages {
            let _ = to.send(page);
        }
    }
}

/// Ends when the strip and its workers are gone.
fn free_pages(pages: Receiver<Arc<PageTexture>>) {
    for mut page in pages {
        // The frame being drawn may still hold it.
        loop {
            match Arc::try_unwrap(page) {
                Ok(page) => break page.free_slowly(),
                Err(still) => page = still,
            }
            std::thread::sleep(std::time::Duration::from_millis(5));
        }
    }
}

fn lock<T>(m: &Mutex<T>) -> MutexGuard<'_, T> {
    m.lock().unwrap_or_else(|e| e.into_inner())
}

pub struct Strip {
    shared: Arc<Shared>,
    pub chain: windows::Win32::Graphics::Dxgi::IDXGISwapChain2,
    render: Option<JoinHandle<()>>,
}

const WORKERS: usize = 2;
/// After this long without a frame the strip is at rest.
const REST_MS: u32 = 1500;

impl Strip {
    pub fn new(listener: Listener) -> Result<Strip> {
        let device = Device::shared()?;
        let painter = Painter::new(device.clone(), 1, 1)?;
        let (done_with, unused) = std::sync::mpsc::channel();
        let _ = std::thread::Builder::new().name("strip free".into()).spawn(move || free_pages(unused));
        let shared = Arc::new(Shared {
            done_with: Mutex::new(done_with),
            state: Mutex::new(State {
                view: View::default(),
                background: [0.0, 0.0, 0.0, 1.0],
                slots: HashMap::new(),
                wanted: HashSet::new(),
                resized: false,
                dirty: false,
                quit: false,
                stats: Stats::default(),
            }),
            jobs: Mutex::new(VecDeque::new()),
            work: Condvar::new(),
            wake: unsafe { CreateEventW(None, false, false, None)? },
            device,
            listener,
        });
        let chain = painter.chain.clone();
        let mine = shared.clone();
        let render = std::thread::Builder::new()
            .name("strip render".into())
            .spawn(move || render(&mine, painter))
            .map_err(|_| Error::from(E_FAIL))?;
        for _ in 0..WORKERS {
            // They hold the strip's parts until the job in hand is done, so closing never waits for one.
            let mine = shared.clone();
            let _ = std::thread::Builder::new().name("strip pages".into()).spawn(move || load_pages(&mine));
        }
        Ok(Strip { shared, chain, render: Some(render) })
    }

    /// Changes something and draws the result.
    fn change<T>(&self, change: impl FnOnce(&mut State) -> T) -> T {
        let mut state = lock(&self.shared.state);
        let result = change(&mut state);
        state.dirty = true;
        drop(state);
        unsafe {
            let _ = SetEvent(self.shared.wake);
        }
        result
    }

    pub fn software(&self) -> bool {
        self.shared.device.software
    }

    pub fn resize(&self, width: f64, height: f64, scale: f64) {
        self.change(|s| {
            (s.view.width, s.view.height, s.view.scale) = (width, height, scale);
            s.resized = true;
        });
    }

    pub fn background(&self, color: [f32; 4]) {
        self.change(|s| s.background = color);
    }

    pub fn view<T>(&self, change: impl FnOnce(&mut View) -> T) -> T {
        self.change(|s| change(&mut s.view))
    }

    /// Where it is now: x, y, zoom and whether it is moving by itself.
    pub fn position(&self) -> (f64, f64, f64, bool) {
        let s = lock(&self.shared.state);
        (s.view.x, s.view.y, s.view.zoom, s.view.moving())
    }

    /// Whether it slides on after a drag, fast enough to see.
    pub fn gliding(&self) -> bool {
        lock(&self.shared.state).view.gliding()
    }

    /// Decodes and uploads a page in the background. The page on screen keeps what it shows until then.
    pub fn load(&self, key: u64, upscaled: bool, source: Source, first: bool) {
        lock(&self.shared.state).wanted.insert((key, upscaled));
        let mut jobs = lock(&self.shared.jobs);
        let job = Job { key, upscaled, source };
        if first {
            jobs.push_front(job);
        } else {
            jobs.push_back(job);
        }
        self.shared.work.notify_one();
    }

    pub fn drop_page(&self, key: u64, upscaled: bool) {
        let old = self.change(|s| {
            s.wanted.remove(&(key, upscaled));
            let slot = s.slots.get_mut(&key)?;
            let old = if upscaled { slot.upscaled.take() } else { slot.original.take() };
            if slot.original.is_none() && slot.upscaled.is_none() {
                s.slots.remove(&key);
            }
            old
        });
        self.shared.free(old);
    }

    pub fn clear(&self) {
        lock(&self.shared.jobs).clear();
        let old = self.change(|s| {
            s.wanted.clear();
            std::mem::take(&mut s.slots)
        });
        self.shared.free(old.into_values().flat_map(|s| [s.original, s.upscaled]).flatten());
    }

    pub fn take_stats(&self) -> Stats {
        let loaded_mb = (crate::gpu::LOADED.load(std::sync::atomic::Ordering::Relaxed) >> 20) as u32;
        Stats { loaded_mb, ..std::mem::take(&mut lock(&self.shared.state).stats) }
    }
}

impl Drop for Strip {
    fn drop(&mut self) {
        self.clear();
        self.change(|s| s.quit = true);
        self.shared.work.notify_all();
        if let Some(render) = self.render.take() {
            let _ = render.join();
        }
    }
}

fn load_pages(shared: &Shared) {
    unsafe {
        let _ = CoInitializeEx(None, COINIT_MULTITHREADED);
        let _ = SetThreadPriority(GetCurrentThread(), THREAD_PRIORITY_BELOW_NORMAL);
    }
    let Ok(wic) = decode::factory() else {
        return;
    };
    loop {
        let job = {
            let mut jobs = lock(&shared.jobs);
            loop {
                if lock(&shared.state).quit {
                    return;
                }
                match jobs.pop_front() {
                    Some(job) => break job,
                    None => jobs = shared.work.wait(jobs).unwrap_or_else(|e| e.into_inner()),
                }
            }
        };
        let wanted = |s: &State| s.wanted.contains(&(job.key, job.upscaled));
        if !wanted(&lock(&shared.state)) {
            continue; // Scrolled past before its turn.
        }
        let up = |p: Pixels| shared.device.upload(&p.data, p.width, p.height, false);
        let texture = match &job.source {
            Source::Memory(bytes) => decode::from_memory(&wic, bytes).and_then(up),
            Source::File(path) => decode::from_file(&wic, path).and_then(up),
            Source::Shared { memory, width, height } => {
                memory.read(*width as usize * *height as usize * 4, |pixels| shared.device.upload(pixels, *width, *height, true))
            }
        };
        match texture {
            Ok(texture) => {
                let (width, height) = (texture.width, texture.height);
                let mut state = lock(&shared.state);
                if !wanted(&state) {
                    continue;
                }
                let slot = state.slots.entry(job.key).or_default();
                let place = if job.upscaled { &mut slot.upscaled } else { &mut slot.original };
                let old = place.replace(Arc::new(texture));
                state.dirty = true;
                drop(state);
                shared.free(old);
                unsafe {
                    let _ = SetEvent(shared.wake);
                }
                (shared.listener)(Event::Loaded, job.key, job.upscaled, width, height);
            }
            Err(e) => (shared.listener)(Event::Failed, job.key, job.upscaled, e.code().0 as u32, 0),
        }
    }
}

struct Clock {
    frequency: f64,
    /// Seconds between screen refreshes.
    period: f64,
}

impl Clock {
    fn new() -> Clock {
        let mut f = 0;
        unsafe {
            let _ = QueryPerformanceFrequency(&mut f);
        }
        let mut clock = Clock { frequency: f as f64, period: 1.0 / 60.0 };
        clock.measure();
        clock
    }

    fn now(&self) -> f64 {
        let mut t = 0;
        unsafe {
            let _ = QueryPerformanceCounter(&mut t);
        }
        t as f64 / self.frequency
    }

    fn measure(&mut self) {
        let mut info = DWM_TIMING_INFO { cbSize: size_of::<DWM_TIMING_INFO>() as u32, ..Default::default() };
        if unsafe { DwmGetCompositionTimingInfo(HWND::default(), &mut info) }.is_ok() && info.qpcRefreshPeriod > 0 {
            self.period = info.qpcRefreshPeriod as f64 / self.frequency;
        }
    }
}

/// Diagnostic: with COMICLY_STRIP_TRACE=<file>, where every frame was drawn, written whenever the strip rests:
/// seconds, x, y, zoom, and the page in the middle of the window with its lower edge in pixels.
struct Trace {
    file: std::ffi::OsString,
    lines: String,
}

impl Trace {
    fn new() -> Option<Self> {
        std::env::var_os("COMICLY_STRIP_TRACE").map(|file| Trace { file, lines: String::new() })
    }

    fn add(&mut self, at: f64, view: &View) {
        let middle = view.height * view.scale / 2.0;
        let page = view.placed(0.0).into_iter().find(|p| p.top <= middle && p.bottom > middle);
        let (key, edge) = page.map_or((0, 0.0), |p| (p.key as u32, p.bottom));
        self.lines += &format!("{at:.5} {:.3} {:.3} {:.5} {key} {edge:.2}\n", view.x, view.y, view.zoom);
    }

    fn save(&mut self) {
        use std::io::Write;
        if !self.lines.is_empty() {
            if let Ok(mut file) = std::fs::OpenOptions::new().create(true).append(true).open(&self.file) {
                let _ = file.write_all(std::mem::take(&mut self.lines).as_bytes());
            }
        }
    }
}

/// How long the high refresh rate is kept after a motion. Between two turns of the wheel it mustn't go down and up
/// again: every change costs the screen a few refreshes.
const HOLD_MS: u32 = 2000;

fn render(shared: &Shared, mut painter: Painter) {
    let ready = unsafe {
        let _ = SetThreadPriority(GetCurrentThread(), THREAD_PRIORITY_HIGHEST);
        painter.chain.GetFrameLatencyWaitableObject()
    };
    let mut clock = Clock::new();
    let mut pace = Pace::new();
    let mut last: Option<Moved> = None;
    let mut trace = Trace::new();
    loop {
        // Nothing to draw: sleep until there is, using no power.
        let idle = {
            let s = lock(&shared.state);
            if s.quit {
                break;
            }
            !s.dirty && !s.view.moving()
        };
        if idle {
            last = None;
            if let Some(t) = trace.as_mut() {
                t.save();
            }
            if let Some(p) = pace.as_mut().filter(|p| p.held()) {
                if unsafe { WaitForSingleObject(shared.wake, HOLD_MS) } == WAIT_TIMEOUT {
                    p.release();
                }
                continue;
            }
            unsafe {
                if WaitForSingleObject(shared.wake, REST_MS) == WAIT_TIMEOUT {
                    painter.trim();
                    WaitForSingleObject(shared.wake, INFINITE);
                }
            }
            continue;
        }
        let moving = lock(&shared.state).view.moving();
        // With a dynamic refresh rate, Windows' own clock for it; else this chain's record of the refreshes.
        let dynamic = moving && pace.as_mut().is_some_and(|p| p.hold());
        let (beat, screen) = match &pace {
            Some(p) if dynamic => (Some(p.next()), None),
            _ => {
                unsafe { WaitForSingleObjectEx(ready, 1000, false) };
                (None, painter.next_refresh())
            }
        };
        let frame = next_frame(&mut lock(&shared.state), &mut clock, &mut last, screen, beat);
        if let Some(t) = trace.as_mut() {
            t.add(clock.now(), &lock(&shared.state).view);
        }
        let (width, height, scale) = frame.size;
        let pixels = |v: f64| (v * scale).round() as u32;
        let drawn = if frame.resized { painter.resize(pixels(width), pixels(height), scale) } else { Ok(()) }
            .and_then(|_| painter.draw(frame.background, &frame.pages, !dynamic));
        if drawn.is_err() {
            (shared.listener)(Event::Lost, 0, false, 0, 0);
            break;
        }
    }
    unsafe {
        let _ = CloseHandle(ready);
    }
}

struct Frame {
    size: (f64, f64, f64),
    resized: bool,
    background: [f32; 4],
    pages: Vec<(Placed, Arc<PageTexture>)>,
}

/// What the last frame of a motion left behind.
struct Moved {
    at: f64,
    /// The refresh it was meant for.
    refresh: Option<u32>,
    seen: Option<Refresh>,
    /// The last frame handed over before the motion began. Until a newer one shows, Windows' record is from then.
    stood: Option<u32>,
    beat: Option<Beat>,
}

/// Moves the strip on and says what to draw. The state is only locked for this, not while drawing.
fn next_frame(
    state: &mut State,
    clock: &mut Clock,
    last: &mut Option<Moved>,
    screen: Option<Refresh>,
    beat: Option<Option<Beat>>,
) -> Frame {
    let now = clock.now();
    if let (true, Some(beat)) = (state.view.moving(), beat) {
        // To where it is when the frame shows, so a change of rate doesn't change the speed.
        let period = beat.map_or(clock.period, |b| b.period as f64 / clock.frequency);
        let dt = match (last.as_ref(), beat) {
            // While the rate goes up, Windows can name an old time for a frame: then this thread's own count.
            (Some(Moved { beat: Some(a), at, .. }), Some(b))
                if b.shows > a.shows && ((b.shows - a.shows) as f64 / clock.frequency - (now - at)).abs() < 0.03 =>
            {
                (b.shows - a.shows) as f64 / clock.frequency
            }
            (Some(before), _) => now - before.at,
            (None, _) => period,
        };
        state.view.advance(dt.min(0.1));
        if let Some(before) = last.as_ref() {
            state.stats.frames += 1;
            state.stats.worst_ms = state.stats.worst_ms.max(((now - before.at) * 1000.0) as f32);
            state.stats.missed += ((dt / period).round() as u32).saturating_sub(1).min(1000);
        }
        state.stats.refresh_ms = (period * 1000.0) as f32;
        *last = Some(Moved { at: now, refresh: None, seen: None, stood: None, beat });
    } else if state.view.moving() {
        if last.is_none() {
            clock.measure();
        }
        let stood = last.as_ref().map_or(screen.map(|s| s.presented), |l| l.stood);
        let screen = screen.filter(|s| stood.is_some_and(|stood| s.shown > stood));
        // Whole refreshes, each frame for the one after the last frame's: the motion follows the screen, not
        // the moment this thread got to run. Only when frames were missed does it skip ahead.
        let (steps, refresh) = match (last.as_ref(), screen) {
            (Some(Moved { refresh: Some(before), .. }), Some(screen)) => {
                let target = screen.next.max(before.wrapping_add(1));
                (target.wrapping_sub(*before) as f64, Some(target))
            }
            (Some(before), _) => (((now - before.at) / clock.period).round().max(1.0), screen.map(|s| s.next)),
            (None, _) => (1.0, screen.map(|s| s.next)),
        };
        state.view.advance((steps * clock.period).min(0.1));
        if let Some(before) = last.as_ref() {
            state.stats.frames += 1;
            state.stats.worst_ms = state.stats.worst_ms.max(((now - before.at) * 1000.0) as f32);
            state.stats.missed += match (before.seen, screen) {
                (Some(a), Some(b)) => b.shown_at.wrapping_sub(a.shown_at).saturating_sub(b.shown.wrapping_sub(a.shown)).min(1000),
                _ => 0, // The screen is only waking up.
            };
        }
        state.stats.refresh_ms = (clock.period * 1000.0) as f32;
        *last = Some(Moved { at: now, refresh, seen: screen, stood, beat: None });
    } else {
        *last = None;
    }
    state.dirty = false;
    let slots = &state.slots;
    Frame {
        size: (state.view.width, state.view.height, state.view.scale),
        resized: std::mem::take(&mut state.resized),
        background: state.background,
        pages: state
            .view
            .placed(0.0)
            .into_iter()
            .filter_map(|p| {
                let slot = slots.get(&p.key)?;
                Some((p, slot.upscaled.clone().or_else(|| slot.original.clone())?))
            })
            .collect(),
    }
}
