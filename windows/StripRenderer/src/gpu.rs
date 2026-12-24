//! Direct3D 11: the device, page textures and drawing a frame.

use crate::view::Placed;
use std::sync::{Arc, Mutex};
use windows::core::{s, Interface, Result, PCSTR};
use windows::Win32::Foundation::{E_FAIL, HMODULE};
use windows::Win32::Graphics::Direct3D::Fxc::D3DCompile;
use windows::Win32::Graphics::Direct3D::*;
use windows::Win32::Graphics::Direct3D11::*;
use windows::Win32::Graphics::Dxgi::Common::*;
use windows::Win32::Graphics::Dxgi::*;

/// Rows of a page in one texture. A page is cut into bands so that uploading one never takes long and
/// webtoon pages taller than a texture can be (16384) still work.
const BAND: u32 = 512;
/// Rows a band shares with its neighbours, so filtering across the cut sees the same pixels.
const OVERLAP: u32 = 16;

#[derive(Clone)]
pub struct Device {
    pub device: ID3D11Device,
    pub software: bool,
}
// The D3D11 device is free-threaded; only the render thread uses its context.
unsafe impl Send for Device {}
unsafe impl Sync for Device {}

struct Band {
    view: ID3D11ShaderResourceView,
    /// First and last page row it draws, and the page row its texture starts at.
    from: u32,
    to: u32,
    first: u32,
    rows: u32,
}

/// A page's pixels on the graphics card.
pub struct PageTexture {
    pub width: u32,
    pub height: u32,
    bands: Vec<Band>,
}
unsafe impl Send for PageTexture {}
unsafe impl Sync for PageTexture {}

impl Device {
    /// The last strip's device if it still works, else a new one (which takes 100 ms).
    pub fn shared() -> Result<Device> {
        static LAST: Mutex<Option<Device>> = Mutex::new(None);
        let mut last = LAST.lock().unwrap_or_else(|e| e.into_inner());
        if let Some(device) = last.as_ref().filter(|d| unsafe { d.device.GetDeviceRemovedReason() }.is_ok()) {
            return Ok(device.clone());
        }
        let device = Device::new()?;
        *last = Some(device.clone());
        Ok(device)
    }

    /// The adapter that shows the desktop, which WinUI draws with too; Windows' software one if it can't.
    pub fn new() -> Result<Device> {
        for (kind, software) in [(D3D_DRIVER_TYPE_HARDWARE, false), (D3D_DRIVER_TYPE_WARP, true)] {
            let mut device = None;
            let made = unsafe {
                D3D11CreateDevice(
                    None,
                    kind,
                    HMODULE::default(),
                    D3D11_CREATE_DEVICE_BGRA_SUPPORT,
                    Some(&[D3D_FEATURE_LEVEL_11_1, D3D_FEATURE_LEVEL_11_0, D3D_FEATURE_LEVEL_10_1, D3D_FEATURE_LEVEL_10_0]),
                    D3D11_SDK_VERSION,
                    Some(&mut device),
                    None,
                    None,
                )
            };
            if let (Ok(()), Some(device)) = (made, device) {
                return Ok(Device { device, software });
            }
        }
        Err(E_FAIL.into())
    }

    /// Copies BGRA rows (premultiplied, or opaque) to the graphics card. Runs on a worker.
    pub fn upload(&self, pixels: &[u8], width: u32, height: u32, opaque: bool) -> Result<PageTexture> {
        let stride = width * 4;
        let mut bands = vec![];
        let mut from = 0;
        while from < height {
            let to = (from + BAND).min(height);
            let first = from.saturating_sub(OVERLAP);
            let rows = (to + OVERLAP).min(height) - first;
            let desc = D3D11_TEXTURE2D_DESC {
                Width: width,
                Height: rows,
                MipLevels: 1,
                ArraySize: 1,
                Format: if opaque { DXGI_FORMAT_B8G8R8X8_UNORM } else { DXGI_FORMAT_B8G8R8A8_UNORM },
                SampleDesc: DXGI_SAMPLE_DESC { Count: 1, Quality: 0 },
                Usage: D3D11_USAGE_IMMUTABLE,
                BindFlags: D3D11_BIND_SHADER_RESOURCE.0 as u32,
                CPUAccessFlags: 0,
                MiscFlags: 0,
            };
            let start = first as usize * stride as usize;
            let rows_data = &pixels[start..start + (rows as usize - 1) * stride as usize + width as usize * 4];
            let data = D3D11_SUBRESOURCE_DATA { pSysMem: rows_data.as_ptr().cast(), SysMemPitch: stride, SysMemSlicePitch: 0 };
            let (mut texture, mut view) = (None, None);
            unsafe {
                self.device.CreateTexture2D(&desc, Some(&data), Some(&mut texture))?;
                self.device.CreateShaderResourceView(texture.as_ref().ok_or(E_FAIL)?, None, Some(&mut view))?;
            }
            bands.push(Band { view: view.ok_or(E_FAIL)?, from, to, first, rows });
            from = to;
            // Drawing waits while a band is copied: leave it room in between.
            std::thread::sleep(std::time::Duration::from_millis(1));
        }
        Ok(PageTexture { width, height, bands })
    }
}

#[repr(C)]
struct Constants {
    rect: [f32; 4],
    origin: [f32; 2],
    step: [f32; 2],
    texel: [f32; 2],
    screen: [f32; 2],
}

#[derive(Clone, Copy, Debug)]
pub struct Refresh {
    pub next: u32,
    pub shown_at: u32,
    pub shown: u32,
}

/// Everything the render thread owns.
pub struct Painter {
    device: Device,
    context: ID3D11DeviceContext,
    pub chain: IDXGISwapChain2,
    target: Option<ID3D11RenderTargetView>,
    size: (u32, u32),
    vertex: ID3D11VertexShader,
    pixel: ID3D11PixelShader,
    constants: ID3D11Buffer,
    sampler: ID3D11SamplerState,
    blend: ID3D11BlendState,
}
unsafe impl Send for Painter {}

const CHAIN_FLAGS: DXGI_SWAP_CHAIN_FLAG = DXGI_SWAP_CHAIN_FLAG_FRAME_LATENCY_WAITABLE_OBJECT;

fn compile(entry: PCSTR, target: PCSTR) -> Result<ID3DBlob> {
    let source = include_str!("strip.hlsl");
    let mut code = None;
    unsafe {
        // 1 << 15: the highest optimization level.
        D3DCompile(source.as_ptr().cast(), source.len(), s!("strip.hlsl"), None, None, entry, target, 1 << 15, 0, &mut code, None)?;
    }
    code.ok_or(E_FAIL.into())
}

fn bytes(blob: &ID3DBlob) -> &[u8] {
    unsafe { std::slice::from_raw_parts(blob.GetBufferPointer().cast(), blob.GetBufferSize()) }
}

impl Painter {
    pub fn new(device: Device, width: u32, height: u32) -> Result<Painter> {
        unsafe {
            let d = &device.device;
            let factory: IDXGIFactory2 = d.cast::<IDXGIDevice>()?.GetAdapter()?.GetParent()?;
            let desc = DXGI_SWAP_CHAIN_DESC1 {
                Width: width.max(1),
                Height: height.max(1),
                Format: DXGI_FORMAT_B8G8R8A8_UNORM,
                SampleDesc: DXGI_SAMPLE_DESC { Count: 1, Quality: 0 },
                BufferUsage: DXGI_USAGE_RENDER_TARGET_OUTPUT,
                BufferCount: 4,
                Scaling: DXGI_SCALING_STRETCH,
                SwapEffect: DXGI_SWAP_EFFECT_FLIP_SEQUENTIAL,
                AlphaMode: DXGI_ALPHA_MODE_IGNORE,
                Flags: CHAIN_FLAGS.0 as u32,
                ..Default::default()
            };
            let chain: IDXGISwapChain2 = factory.CreateSwapChainForComposition(d, &desc, None)?.cast()?;
            // One frame in reserve: a frame that is late (the card is copying a page) isn't missed on screen.
            chain.SetMaximumFrameLatency(2)?;

            let (vs, ps) = (compile(s!("vs"), s!("vs_4_0"))?, compile(s!("ps"), s!("ps_4_0"))?);
            let (mut vertex, mut pixel, mut constants, mut sampler, mut blend, mut context) = (None, None, None, None, None, None);
            d.CreateVertexShader(bytes(&vs), None, Some(&mut vertex))?;
            d.CreatePixelShader(bytes(&ps), None, Some(&mut pixel))?;
            let buffer = D3D11_BUFFER_DESC {
                ByteWidth: size_of::<Constants>() as u32,
                Usage: D3D11_USAGE_DYNAMIC,
                BindFlags: D3D11_BIND_CONSTANT_BUFFER.0 as u32,
                CPUAccessFlags: D3D11_CPU_ACCESS_WRITE.0 as u32,
                ..Default::default()
            };
            d.CreateBuffer(&buffer, None, Some(&mut constants))?;
            let sampling = D3D11_SAMPLER_DESC {
                Filter: D3D11_FILTER_MIN_MAG_LINEAR_MIP_POINT,
                AddressU: D3D11_TEXTURE_ADDRESS_CLAMP,
                AddressV: D3D11_TEXTURE_ADDRESS_CLAMP,
                AddressW: D3D11_TEXTURE_ADDRESS_CLAMP,
                MaxLOD: f32::MAX,
                ..Default::default()
            };
            d.CreateSamplerState(&sampling, Some(&mut sampler))?;
            // Premultiplied: a page with transparent parts shows the reader's background.
            let mut over = D3D11_BLEND_DESC::default();
            over.RenderTarget[0] = D3D11_RENDER_TARGET_BLEND_DESC {
                BlendEnable: true.into(),
                SrcBlend: D3D11_BLEND_ONE,
                DestBlend: D3D11_BLEND_INV_SRC_ALPHA,
                BlendOp: D3D11_BLEND_OP_ADD,
                SrcBlendAlpha: D3D11_BLEND_ONE,
                DestBlendAlpha: D3D11_BLEND_INV_SRC_ALPHA,
                BlendOpAlpha: D3D11_BLEND_OP_ADD,
                RenderTargetWriteMask: D3D11_COLOR_WRITE_ENABLE_ALL.0 as u8,
            };
            d.CreateBlendState(&over, Some(&mut blend))?;
            context = d.GetImmediateContext().ok().or(context);
            Ok(Painter {
                context: context.ok_or(E_FAIL)?,
                chain,
                target: None,
                size: (width.max(1), height.max(1)),
                vertex: vertex.ok_or(E_FAIL)?,
                pixel: pixel.ok_or(E_FAIL)?,
                constants: constants.ok_or(E_FAIL)?,
                sampler: sampler.ok_or(E_FAIL)?,
                blend: blend.ok_or(E_FAIL)?,
                device,
            })
        }
    }

    /// The screen refresh a new frame can be shown at, at the earliest, and the last refresh and frame shown;
    /// Windows' own record. None right after a change of screen or size.
    pub fn next_refresh(&self) -> Option<Refresh> {
        let mut s = DXGI_FRAME_STATISTICS::default();
        unsafe { self.chain.GetFrameStatistics(&mut s) }.ok()?;
        (s.SyncRefreshCount > 0).then_some(Refresh { next: s.SyncRefreshCount + 1, shown_at: s.PresentRefreshCount, shown: s.PresentCount })
    }

    pub fn resize(&mut self, width: u32, height: u32, scale: f64) -> Result<()> {
        let size = (width.max(1), height.max(1));
        unsafe {
            if size != self.size {
                self.target = None;
                self.context.OMSetRenderTargets(None, None);
                self.context.Flush();
                self.chain.ResizeBuffers(0, size.0, size.1, DXGI_FORMAT_UNKNOWN, CHAIN_FLAGS)?;
                self.size = size;
            }
            // The panel stretches by the display scale; this undoes it, so a pixel stays a pixel.
            let back = (1.0 / scale) as f32;
            self.chain.SetMatrixTransform(&DXGI_MATRIX_3X2_F { _11: back, _22: back, ..Default::default() })
        }
    }

    pub fn draw(&mut self, background: [f32; 4], pages: &[(Placed, Arc<PageTexture>)]) -> Result<()> {
        unsafe {
            if self.target.is_none() {
                let buffer: ID3D11Texture2D = self.chain.GetBuffer(0)?;
                self.device.device.CreateRenderTargetView(&buffer, None, Some(&mut self.target))?;
            }
            let c = &self.context;
            let (width, height) = (self.size.0 as f32, self.size.1 as f32);
            c.OMSetRenderTargets(Some(std::slice::from_ref(&self.target)), None);
            c.ClearRenderTargetView(self.target.as_ref().ok_or(E_FAIL)?, &background);
            c.RSSetViewports(Some(&[D3D11_VIEWPORT { Width: width, Height: height, MaxDepth: 1.0, ..Default::default() }]));
            c.IASetPrimitiveTopology(D3D11_PRIMITIVE_TOPOLOGY_TRIANGLESTRIP);
            c.VSSetShader(&self.vertex, None);
            c.PSSetShader(&self.pixel, None);
            c.VSSetConstantBuffers(0, Some(&[Some(self.constants.clone())]));
            c.PSSetConstantBuffers(0, Some(&[Some(self.constants.clone())]));
            c.PSSetSamplers(0, Some(&[Some(self.sampler.clone())]));
            c.OMSetBlendState(&self.blend, None, u32::MAX);
            for (at, texture) in pages {
                let step = ((at.right - at.left) / texture.width as f64, (at.bottom - at.top) / texture.height as f64);
                for band in &texture.bands {
                    let (top, bottom) = (at.top + band.from as f64 * step.1, at.top + band.to as f64 * step.1);
                    if bottom <= 0.0 || top >= height as f64 || step.0 <= 0.0 || step.1 <= 0.0 {
                        continue;
                    }
                    let values = Constants {
                        rect: [at.left as f32, top as f32, at.right as f32, bottom as f32],
                        origin: [0.0, (band.from - band.first) as f32],
                        step: [(1.0 / step.0) as f32, (1.0 / step.1) as f32],
                        texel: [1.0 / texture.width as f32, 1.0 / band.rows as f32],
                        screen: [2.0 / width, 2.0 / height],
                    };
                    let mut mapped = D3D11_MAPPED_SUBRESOURCE::default();
                    c.Map(&self.constants, 0, D3D11_MAP_WRITE_DISCARD, 0, Some(&mut mapped))?;
                    mapped.pData.cast::<Constants>().write(values);
                    c.Unmap(&self.constants, 0);
                    c.PSSetShaderResources(0, Some(&[Some(band.view.clone())]));
                    c.Draw(4, 0);
                }
            }
            self.chain.Present(1, DXGI_PRESENT(0)).ok()
        }
    }
}
