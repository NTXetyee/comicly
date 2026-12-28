"""Exports Real-ESRGAN AnimeVideo v3 (SRVGGNetCompact) to ONNX for Comicly's Windows upscaler.

Architecture as in xinntao/Real-ESRGAN realesrgan/archs/srvgg_arch.py (BSD-3-Clause), written out
here so the export needs only torch. Input: NCHW float32 RGB in [0, 1]; output 4x, same range.

Run once with Python 3.12 and CPU torch, onnx, onnxruntime:
    python export_animevideov3.py realesr-animevideov3.pth ../Comicly/Assets/Models/animevideov3.onnx
The weights come from the v0.2.5.0 release of xinntao/Real-ESRGAN
(SHA-256 B8A8376811077954D82CA3FCF476F1AC3DA3E8A68A4F4D71363008000A18B75D). The script prints the
largest difference between PyTorch and the ONNX model on a random tile (about 1e-6).
"""
import sys
import torch
from torch import nn
import torch.nn.functional as F


class SRVGGNetCompact(nn.Module):
    def __init__(self, num_in_ch=3, num_out_ch=3, num_feat=64, num_conv=16, upscale=4):
        super().__init__()
        self.upscale = upscale
        self.body = nn.ModuleList()
        self.body.append(nn.Conv2d(num_in_ch, num_feat, 3, 1, 1))
        self.body.append(nn.PReLU(num_parameters=num_feat))
        for _ in range(num_conv):
            self.body.append(nn.Conv2d(num_feat, num_feat, 3, 1, 1))
            self.body.append(nn.PReLU(num_parameters=num_feat))
        self.body.append(nn.Conv2d(num_feat, num_out_ch * upscale * upscale, 3, 1, 1))
        self.upsampler = nn.PixelShuffle(upscale)

    def forward(self, x):
        out = x
        for layer in self.body:
            out = layer(out)
        out = self.upsampler(out)
        base = F.interpolate(x, scale_factor=self.upscale, mode="nearest")
        return out + base


def main(pth, onnx_path):
    state = torch.load(pth, map_location="cpu", weights_only=True)
    state = state.get("params", state)
    net = SRVGGNetCompact()
    net.load_state_dict(state, strict=True)
    net.eval()
    x = torch.rand(1, 3, 64, 64)
    torch.onnx.export(
        net, (x,), onnx_path, opset_version=17, dynamo=False,
        input_names=["input"], output_names=["output"],
        dynamic_axes={"input": {2: "h", 3: "w"}, "output": {2: "h4", 3: "w4"}},
    )
    with torch.no_grad():
        ref = net(x).numpy()
    import onnxruntime as ort
    got = ort.InferenceSession(onnx_path, providers=["CPUExecutionProvider"]).run(None, {"input": x.numpy()})[0]
    print("shape", got.shape, "max abs diff", float(abs(got - ref).max()))


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
