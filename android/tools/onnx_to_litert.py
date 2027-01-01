"""Converts animevideov3 (the ONNX file the Windows app ships) to LiteRT models for Android.

One model per output scale: 2x, 3x and 4x. The network always works at 4x; Windows then averages its
output down to 2x or 3x. Every output pixel of that average comes from the 4x4 block of a single
input pixel, so it is a fixed mix of the last convolution's 48 channels. This script folds the mix
into that convolution's weights: same pixels, but a 2x tile leaves the GPU as 512x512 instead of
1024x1024. Nothing else about the network changes.

Layout is NHWC, RGB in [0, 1], one 256x256 tile. Weights are stored as float16.

Usage (Python 3.10+, `pip install tensorflow onnx onnxruntime`):
    python onnx_to_litert.py <animevideov3.onnx> <output folder>

The output goes to app/src/main/assets/models/ and is committed; rerun only to change the model. The
script checks each model against the ONNX file on a drawn test tile and fails above 1/255.
"""

import os
import sys

import numpy as np
import onnx
from onnx import numpy_helper

TILE = 256
MODEL_SCALE = 4
CHANNELS = 3

# What the finished graph may contain: all of it runs on the GPU. DEQUANTIZE only unpacks the
# float16 weights when the model loads; DELEGATE is the desktop interpreter's own node.
GPU_OPS = {"ADD", "CONCATENATION", "CONV_2D", "DELEGATE", "DEPTH_TO_SPACE", "DEQUANTIZE", "PRELU"}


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
    """The last convolution with the 4x -> scale average built in, ordered for DEPTH_TO_SPACE.

    PixelShuffle keeps the 16 sub-pixels of one colour together (c*16 + row*4 + col); LiteRT's
    DEPTH_TO_SPACE keeps the colours of one sub-pixel together (sub-pixel*3 + c).
    """
    mix = averaging(scale)
    w = weight.reshape(CHANNELS, MODEL_SCALE, MODEL_SCALE, *weight.shape[1:]).astype(np.float64)
    b = bias.reshape(CHANNELS, MODEL_SCALE, MODEL_SCALE).astype(np.float64)
    w = np.einsum("yr,xs,crsijk->yxcijk", mix, mix, w)
    b = np.einsum("yr,xs,crs->yxc", mix, mix, b)
    n = scale * scale * CHANNELS
    return w.reshape(n, *weight.shape[1:]).astype(np.float32), b.reshape(n).astype(np.float32)


def build(convs, slopes, scale):
    import tensorflow as tf

    def conv(x, weight, bias):
        # OIHW -> HWIO
        kernel = tf.constant(np.transpose(weight, (2, 3, 1, 0)))
        return tf.nn.bias_add(tf.nn.conv2d(x, kernel, strides=1, padding="SAME"), tf.constant(bias))

    def prelu(x, slope):
        # Written the way the converter recognises: this becomes one PRELU op, which GPUs run.
        return tf.nn.relu(x) + tf.constant(-slope.reshape(1, 1, -1)) * tf.nn.relu(-x)

    @tf.function(input_signature=[tf.TensorSpec([1, TILE, TILE, CHANNELS], tf.float32, name="input")])
    def run(x):
        y = x
        for (w, b), slope in zip(convs, slopes):
            y = prelu(conv(y, w, b), slope)
        y = conv(y, *fold_last(*convs[-1], scale))
        # The network adds a nearest-neighbour enlargement of the page: the same input pixel for
        # every sub-pixel, so it can be added before the sub-pixels are spread out.
        y = y + tf.concat([x] * (scale * scale), axis=-1)
        return {"output": tf.nn.depth_to_space(y, scale)}

    converter = tf.lite.TFLiteConverter.from_concrete_functions([run.get_concrete_function()])
    converter.optimizations = [tf.lite.Optimize.DEFAULT]
    converter.target_spec.supported_types = [tf.float16]
    return converter.convert()


def test_tile():
    """Lines, a screentone, a gradient and flat colour: what a page tile looks like."""
    y, x = np.mgrid[0:TILE, 0:TILE]
    tile = np.ones((TILE, TILE, CHANNELS), np.float32) * 0.94
    tile[(x + y) % 61 < 3] = 0.05
    tile[(np.hypot(x - 90, y - 90) % 40) < 2] = 0.1
    dots = (x > 150) & (y < 100) & (np.hypot(x % 6 - 3, y % 6 - 3) < 1.6)
    tile[dots] = 0.2
    band = y > 190
    tile[band] = np.stack([x / TILE, 0.4 + 0.3 * y / TILE, 1 - x / TILE], -1)[band]
    return tile.astype(np.float32)


def reference(onnx_path, tile, scale):
    """The ONNX model's 4x output, averaged down the way Windows does it."""
    import onnxruntime as ort

    session = ort.InferenceSession(onnx_path, providers=["CPUExecutionProvider"])
    out = session.run(None, {"input": tile.transpose(2, 0, 1)[None]})[0][0].transpose(1, 2, 0)
    mix = averaging(scale)
    blocks = out.reshape(TILE, MODEL_SCALE, TILE, MODEL_SCALE, CHANNELS)
    small = np.einsum("yr,xs,irjsc->iyjxc", mix, mix, blocks)
    return small.reshape(TILE * scale, TILE * scale, CHANNELS)


def run_litert(model, tile):
    from tensorflow import lite

    interpreter = lite.Interpreter(model_content=model)
    interpreter.allocate_tensors()
    interpreter.set_tensor(interpreter.get_input_details()[0]["index"], tile[None])
    interpreter.invoke()
    ops = sorted({d["op_name"] for d in interpreter._get_ops_details()})
    return interpreter.get_tensor(interpreter.get_output_details()[0]["index"])[0], ops


def main():
    onnx_path, out_dir = sys.argv[1], sys.argv[2]
    os.makedirs(out_dir, exist_ok=True)
    convs, slopes = read_weights(onnx_path)
    tile = test_tile()
    for scale in (2, 3, 4):
        model = build(convs, slopes, scale)
        got, ops = run_litert(model, tile)
        diff = np.abs(got - reference(onnx_path, tile, scale)).max()
        path = os.path.join(out_dir, f"animevideov3_x{scale}.tflite")
        print(f"{path}: {len(model)} bytes, {got.shape}, largest difference {diff:.6f}, ops {ops}")
        if not diff <= 1 / 255:  # also catches NaN
            raise SystemExit("Too far from the ONNX model")
        if unexpected := set(ops) - GPU_OPS:
            raise SystemExit(f"Not on the GPU's list: {sorted(unexpected)}")
        with open(path, "wb") as f:
            f.write(model)


if __name__ == "__main__":
    main()
