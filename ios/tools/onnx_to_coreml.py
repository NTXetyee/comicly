"""Converts animevideov3 (the ONNX file the Windows app ships) to Core ML models for iPhone and iPad.

One model per output scale: 2x, 3x and 4x. The network always works at 4x; Windows then averages its
output down to 2x or 3x. As on Android (android/tools/onnx_to_litert.py), that average is folded into the
last convolution's weights: same pixels, but a 2x tile comes out as 512x512 instead of 1024x1024.

Input and output are images (one 256x256 RGB tile, the enlarged tile), so the app hands over pixel
buffers and nothing is converted on the processor. Weights and arithmetic are float16, which the Neural
Engine needs.

Usage (Python 3.10+, `pip install coremltools onnx onnxruntime`; runs on Linux too):
    python onnx_to_coreml.py <animevideov3.onnx> <output folder>

The output goes to ios/Comicly/Resources/Models/ and is committed; rerun only to change the model. The
folded weights are checked here against the ONNX file; the models themselves run in tools/upscale-on-mac.
"""

import os
import shutil
import sys

import coremltools as ct
import numpy as np
import onnx
import onnxruntime as ort
from coremltools.converters.mil import Builder as mb
from onnx import TensorProto, helper, numpy_helper

TILE = 256
MODEL_SCALE = 4
CHANNELS = 3


def read_weights(path):
    """The convolutions and PReLU slopes in order, from the ONNX graph."""
    graph = onnx.load(path).graph
    values = {i.name: numpy_helper.to_array(i) for i in graph.initializer}
    convs, slopes = [], []
    for node in graph.node:
        if node.op_type == "Conv":
            convs.append((values[node.input[1]], values[node.input[2]]))
        elif node.op_type == "PRelu":
            slopes.append(values[node.input[1]].reshape(-1))
    if len(convs) != len(slopes) + 1:
        raise SystemExit(f"Unexpected graph: {len(convs)} convolutions, {len(slopes)} PReLUs")
    return convs, slopes


def averaging(scale):
    """scale x MODEL_SCALE: how much of each 4x pixel an output pixel covers (rows sum to 1)."""
    out = np.zeros((scale, MODEL_SCALE))
    step = MODEL_SCALE / scale
    for t in range(scale):
        for s in range(MODEL_SCALE):
            out[t, s] = max(0.0, min((t + 1) * step, s + 1) - max(t * step, s)) / step
    return out


def fold_last(weight, bias, scale):
    """The last convolution with the 4x -> scale average built in, in pixel shuffle's order (c, row, col)."""
    mix = averaging(scale)
    w = weight.reshape(CHANNELS, MODEL_SCALE, MODEL_SCALE, *weight.shape[1:]).astype(np.float64)
    b = bias.reshape(CHANNELS, MODEL_SCALE, MODEL_SCALE).astype(np.float64)
    w = np.einsum("yr,xs,crsijk->cyxijk", mix, mix, w)
    b = np.einsum("yr,xs,crs->cyx", mix, mix, b)
    n = scale * scale * CHANNELS
    return w.reshape(n, *weight.shape[1:]).astype(np.float32), b.reshape(n).astype(np.float32)


def build(convs, slopes, scale):
    @mb.program(input_specs=[mb.TensorSpec(shape=(1, CHANNELS, TILE, TILE))], opset_version=ct.target.iOS17)
    def network(tile):
        y = tile
        for (w, b), slope in zip(convs, slopes):
            y = mb.conv(x=y, weight=w, bias=b, pad_type="custom", pad=[1, 1, 1, 1])
            y = mb.prelu(x=y, alpha=slope.astype(np.float32))
        w, b = fold_last(*convs[-1], scale)
        y = mb.conv(x=y, weight=w, bias=b, pad_type="custom", pad=[1, 1, 1, 1])
        y = mb.pixel_shuffle(x=y, upscale_factor=scale)
        y = mb.add(x=y, y=mb.upsample_nearest_neighbor(x=tile, scale_factor_height=scale, scale_factor_width=scale))
        # To 0-255 for the image; half a step so that cutting off the fraction rounds.
        y = mb.add(x=mb.mul(x=y, y=np.float32(255)), y=np.float32(ROUNDING))
        return mb.clip(x=y, alpha=np.float32(0), beta=np.float32(255), name="enlarged")

    # ct.convert drops `outputs` for a network built here, without a word: the app would get numbers, not a picture.
    network.functions["main"].set_output_types([ct.ImageType(name="enlarged", color_layout=ct.colorlayout.RGB)])
    model = ct.convert(
        network,
        convert_to="mlprogram",
        minimum_deployment_target=ct.target.iOS17,
        compute_precision=ct.precision.FLOAT16,
        inputs=[ct.ImageType(name="tile", shape=(1, CHANNELS, TILE, TILE), scale=1 / 255, color_layout=ct.colorlayout.RGB)],
    )
    output = model.get_spec().description.output[0].type
    if output.WhichOneof("Type") != "imageType" or output.imageType.width != TILE * scale:
        raise SystemExit(f"{scale}x: the output is no picture: {output}")
    return model


# tools/upscale-on-mac compares with the original; Core ML rounds an image's values itself.
ROUNDING = 0.0


def check_folding(path, convs, scale):
    """Swaps the folded convolution into the ONNX graph and compares it with averaging the original's output."""
    model = onnx.load(path)
    graph = model.graph
    last = [n for n in graph.node if n.op_type == "Conv"][-1]
    w, b = fold_last(*convs[-1], scale)
    feature = last.input[0]
    probe = helper.make_model(
        helper.make_graph(
            [n for n in graph.node if n.output[0] in ancestors(graph, feature)]
            + [helper.make_node("Conv", [feature, "fw", "fb"], ["f"], pads=[1, 1, 1, 1]),
               helper.make_node("DepthToSpace", ["f"], ["out"], blocksize=scale, mode="CRD")],
            "folded", list(graph.input), [helper.make_tensor_value_info("out", TensorProto.FLOAT, None)],
            initializer=[*graph.initializer, numpy_helper.from_array(w, "fw"), numpy_helper.from_array(b, "fb")],
        ),
        opset_imports=model.opset_import,
    )
    probe.ir_version = model.ir_version
    x = np.random.default_rng(1).random((1, 3, 64, 64), np.float32)
    got = ort.InferenceSession(probe.SerializeToString(), providers=["CPUExecutionProvider"]).run(None, {"input": x})[0][0]
    got = got + x[0].repeat(scale, 1).repeat(scale, 2)
    full = ort.InferenceSession(path, providers=["CPUExecutionProvider"]).run(None, {"input": x})[0][0]
    mix = averaging(scale)
    want = np.einsum("yr,xs,cirjs->ciyjx", mix, mix, full.reshape(3, 64, 4, 64, 4)).reshape(3, 64 * scale, 64 * scale)
    return float(np.abs(got - want).max())


def ancestors(graph, name):
    made = {n.output[0]: n for n in graph.node}
    found, todo = set(), [name]
    while todo:
        n = todo.pop()
        if n in made and n not in found:
            found.add(n)
            todo += made[n].input
    return found


def main():
    path, out_dir = sys.argv[1], sys.argv[2]
    os.makedirs(out_dir, exist_ok=True)
    convs, slopes = read_weights(path)
    for scale in (2, 3, 4):
        diff = check_folding(path, convs, scale)
        if not diff <= 1 / 2550:
            raise SystemExit(f"{scale}x: the folded weights are off by {diff}")
        model = build(convs, slopes, scale)
        model.author = "Xintao Wang et al. (Real-ESRGAN), converted for Comicly"
        model.license = "BSD-3-Clause"
        model.short_description = f"Real-ESRGAN AnimeVideo v3, one 256 px tile enlarged {scale} times"
        target = os.path.join(out_dir, f"animevideov3_x{scale}.mlpackage")
        shutil.rmtree(target, ignore_errors=True)
        model.save(target)
        size = sum(os.path.getsize(os.path.join(d, f)) for d, _, fs in os.walk(target) for f in fs)
        ops = sorted({op.op_type for op in model._mil_program.functions["main"].operations if op.op_type != "const"})
        print(f"{target}: {size} bytes, folding off by {diff:.7f}, ops {ops}")


if __name__ == "__main__":
    main()
