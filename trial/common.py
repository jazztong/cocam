import numpy as np
from huggingface_hub import hf_hub_download

WORDS = 64


def model(name="unet_fp16.onnx"):
    return hf_hub_download("dror201031/DreamLite-mobile-ONNX-WebGPU", name,
                           revision="0f70bf088c34483139b7d2ec59e0cb8447658e05")


def feed(wish="man_right", size=1024):
    """What the app gives the model in its first step, with noise in place of the photo."""
    rng = np.random.default_rng(1)
    wish = np.fromfile(f"picturetest/src/main/assets/wishes/{wish}.f16", np.float16).reshape(-1, 2048)
    words = np.zeros((1, WORDS, 2048), np.float16)
    words[0, :len(wish)] = wish
    return {
        "sample": rng.standard_normal((1, 4, size // 8, size // 4)).astype(np.float16),
        "timestep": np.array([1000], np.float16),
        "encoder_hidden_states": words,
        "encoder_attention_mask": (np.arange(WORDS) < len(wish)).astype(np.float16)[None],
        "time_ids": np.array([[1024, 1024]], np.float16),
    }


def describe(values):
    values = values.astype(np.float32)
    return f"mean {values.mean():.4f} spread {values.std():.4f} broken {int((~np.isfinite(values)).sum())} " \
           f"some {np.round(values[0, 0, 5::40, 7::80].ravel(), 3).tolist()}"


def picture(size=1024):
    """Something like a photo: a soft sky, a horizon and some fine structure."""
    y, x = np.mgrid[0:size, 0:size] / size
    layers = [np.where(y < .5, .7 - y * shade, .2 * shade + .2 * np.sin(90 * x * (1 + y)) * np.cos(70 * y)) for shade in (.3, .5, .9)]
    return np.stack(layers)[None].astype(np.float16)
