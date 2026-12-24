//! Page files to pixels, with Windows' own codecs (WIC): the formats WinUI shows.

use windows::core::{w, Interface, Result, HSTRING};
use windows::Win32::Foundation::GENERIC_READ;
use windows::Win32::Graphics::Imaging::*;
use windows::Win32::System::Com::StructuredStorage::{PropVariantClear, PropVariantToUInt32, PROPVARIANT};
use windows::Win32::System::Com::*;

pub struct Pixels {
    pub width: u32,
    pub height: u32,
    /// Premultiplied BGRA, 4 bytes a pixel, no padding.
    pub data: Vec<u8>,
}

pub fn factory() -> Result<IWICImagingFactory> {
    unsafe { CoCreateInstance(&CLSID_WICImagingFactory, None, CLSCTX_INPROC_SERVER) }
}

pub fn from_memory(wic: &IWICImagingFactory, bytes: &[u8]) -> Result<Pixels> {
    unsafe {
        let stream = wic.CreateStream()?;
        stream.InitializeFromMemory(bytes)?;
        pixels(wic, &wic.CreateDecoderFromStream(&stream, std::ptr::null(), WICDecodeMetadataCacheOnDemand)?)
    }
}

pub fn from_file(wic: &IWICImagingFactory, path: &str) -> Result<Pixels> {
    unsafe {
        let decoder = wic.CreateDecoderFromFilename(&HSTRING::from(path), None, GENERIC_READ, WICDecodeMetadataCacheOnDemand)?;
        pixels(wic, &decoder)
    }
}

unsafe fn pixels(wic: &IWICImagingFactory, decoder: &IWICBitmapDecoder) -> Result<Pixels> {
    let frame = decoder.GetFrame(0)?;
    let mut source = WICConvertBitmapSource(&GUID_WICPixelFormat32bppPBGRA, &frame)?;
    let turn = orientation(&frame);
    if turn != WICBitmapTransformRotate0 {
        // Turning reads the page in another order than it decodes: decode it once first.
        let whole = wic.CreateBitmapFromSource(&source, WICBitmapCacheOnLoad)?;
        let rotator = wic.CreateBitmapFlipRotator()?;
        rotator.Initialize(&whole, turn)?;
        source = rotator.cast()?;
    }
    let (mut width, mut height) = (0, 0);
    source.GetSize(&mut width, &mut height)?;
    let mut data = vec![0u8; width as usize * height as usize * 4];
    source.CopyPixels(std::ptr::null(), width * 4, &mut data)?;
    Ok(Pixels { width, height, data })
}

/// A photo's "this side up" (EXIF 274), which BitmapImage follows too.
unsafe fn orientation(frame: &IWICBitmapFrameDecode) -> WICBitmapTransformOptions {
    let Ok(reader) = frame.GetMetadataQueryReader() else {
        return WICBitmapTransformRotate0;
    };
    let mut value = PROPVARIANT::default();
    let found = reader.GetMetadataByName(w!("/app1/ifd/{ushort=274}"), &mut value).is_ok();
    let code = if found { PropVariantToUInt32(&value).unwrap_or(1) } else { 1 };
    let _ = PropVariantClear(&mut value);
    match code {
        2 => WICBitmapTransformFlipHorizontal,
        3 => WICBitmapTransformRotate180,
        4 => WICBitmapTransformFlipVertical,
        5 => WICBitmapTransformOptions(WICBitmapTransformRotate270.0 | WICBitmapTransformFlipHorizontal.0),
        6 => WICBitmapTransformRotate90,
        7 => WICBitmapTransformOptions(WICBitmapTransformRotate90.0 | WICBitmapTransformFlipHorizontal.0),
        8 => WICBitmapTransformRotate270,
        _ => WICBitmapTransformRotate0,
    }
}
