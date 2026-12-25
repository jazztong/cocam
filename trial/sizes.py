"""Draws the same picture smaller or in fewer steps, to see how far the quality holds. Photos without people only."""
import pathlib
import sys
import time

import numpy as np
import onnx
import onnxruntime as ort
from PIL import Image

from common import WORDS, feed, model
from pieces import resize
from samples import photo

SCENES = {
    "beach": ("Maya%20Bay.jpeg", "woman_left"),
    "sunset": ("Kamole%20Park%20I.jpg", "man_right"),
    "bay": ("Kotor%20I.jpeg", "woman_middle"),
}
# Size, steps, how strongly the early steps are stretched (3.157 is what the original does at 1024), the size it is told.
WAYS = {
    "1024_4": (1024, 4, 3.157, 1024),
    "1024_2": (1024, 2, 3.157, 1024),
    "1024_1": (1024, 1, 3.157, 1024),
    "768_4": (768, 4, 3.157, 768),
    "768_3": (768, 3, 3.157, 768),
    "768_2": (768, 2, 3.157, 768),
    "768_2_told": (768, 2, 3.157, 1024),
    "640_3": (640, 3, 3.157, 640),
    "640_2": (640, 2, 3.157, 640),
    "640_2_told": (640, 2, 3.157, 1024),
}


def resized(name, size, scale):
    """The model for another picture size. Shapes inside follow from the shapes that go in, if it was exported well."""
    proto = onnx.load(model(name))
    if name.startswith("unet"):
        resize(proto, size)
    for value in [*proto.graph.input, *proto.graph.output]:
        dims = value.type.tensor_type.shape.dim
        if len(dims) == 4:
            dims[2].dim_value = size // scale(value.name)
            dims[3].dim_value = size // scale(value.name) * (2 if name.startswith("unet") else 1)
    del proto.graph.value_info[:]
    path = f"/tmp/{size}_{name}"
    onnx.save(proto, path)
    options = ort.SessionOptions()
    options.log_severity_level = 3
    options.add_free_dimension_override_by_name("seq_len", WORDS)
    return ort.InferenceSession(path, options, providers=["CPUExecutionProvider"])


scene = sys.argv[1]
WAYS = {name: way for name, way in WAYS.items() if str(way[0]) in sys.argv[2:]}
file, wish = SCENES[scene]
out = pathlib.Path("trial/out")
out.mkdir(exist_ok=True)
sessions = {}
largest = photo(file, 1024)
for way, (size, steps, stretch, told) in WAYS.items():
    try:
        if size not in sessions:
            sessions.clear()
            sessions[size] = [
                resized("unet_fp16.onnx", size, lambda n: 8),
                resized("vae_encoder_fp16.onnx", size, lambda n: 1 if n == "image" else 8),
                resized("vae_decoder_fp16.onnx", size, lambda n: 8 if n == "latent" else 1),
            ]
        unet, encoder, decoder = sessions[size]
        before = largest.resize((size, size), Image.LANCZOS)
        if size == 1024:
            before.save(out / f"{scene}_0.jpg", quality=88)
        pixels = np.asarray(before, np.float32).transpose(2, 0, 1)[None] / 127.5 - 1
        seen = encoder.run(None, {"image": pixels.astype(np.float16)})[0]
        drawn = np.random.default_rng(11).standard_normal(seen.shape).astype(np.float32)
        given = feed(wish)
        given["time_ids"] = np.array([[told, told]], np.float16)  # 1024 is best for every size.
        even = np.append(1 - np.arange(steps) / steps, 0)
        sigmas = stretch * even / (1 + (stretch - 1) * even)
        start = time.time()
        for now, then in zip(sigmas, sigmas[1:]):
            given["sample"] = np.concatenate([drawn.astype(np.float16), seen], 3)
            given["timestep"] = np.array([now * 1000], np.float16)
            drawn += (then - now) * unet.run(None, given)[0][..., :size // 8].astype(np.float32)
        took = time.time() - start
        picture = decoder.run(None, {"latent": drawn.astype(np.float16)})[0][0].astype(np.float32)
        picture = ((picture / 2 + .5).clip(0, 1) * 255).astype(np.uint8).transpose(1, 2, 0)
        Image.fromarray(picture).save(out / f"{scene}_{way}.jpg", quality=90)
        print(way, np.round(sigmas, 3).tolist(), f"{took:.0f}s", flush=True)
    except Exception as e:
        print(way, "FAILED", str(e)[:600], flush=True)
