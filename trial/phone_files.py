"""Prepares what the test app needs, and checks that the ready-made ONNX files draw what the original draws."""
import collections
import hashlib
import io
import pathlib
import time
import urllib.request

import numpy as np
import onnx
import onnxruntime as ort
import torch
from diffusers import DreamLiteMobilePipeline
from huggingface_hub import HfApi, hf_hub_download
from PIL import Image, ImageOps

REPO = "dror201031/DreamLite-mobile-ONNX-WebGPU"
FILES = ["unet_fp16.onnx", "vae_encoder_fp16.onnx", "vae_decoder_fp16.onnx"]
PHOTO = ("https://raw.githubusercontent.com/calda/desktop-wallpapers/57879d4f4ada2993b1a7f61d15bc242a6a04374b/"
         "Desktop%20Wallpapers/Kamole%20Park%20I.jpg")
WISHES = {
    "woman_left": "a woman in everyday clothes standing on the left third of the picture, full body, relaxed natural "
                  "pose, looking at the view",
    "man_right": "a man in everyday clothes standing on the right third of the picture, full body, walking and looking "
                 "back at the camera",
    "woman_middle": "a woman in everyday clothes walking toward the camera in the middle of the picture, full body, "
                    "smiling, natural pose",
}
out = pathlib.Path(__file__).parent / "out"
out.mkdir(exist_ok=True)
log = open(out / "phone_log.txt", "w")


def note(*parts):
    text = " ".join(map(str, parts))
    print(text, flush=True)
    log.write(text + "\n")
    log.flush()


revision = HfApi().model_info(REPO).sha
note("revision", revision)
paths = {}
for name in FILES:
    paths[name] = hf_hub_download(REPO, name, revision=revision)
    data = pathlib.Path(paths[name]).read_bytes()
    note(name, len(data), hashlib.sha256(data).hexdigest())
    model = onnx.load_from_string(data)
    note("  opset", [(o.domain, o.version) for o in model.opset_import])
    for kind in ("input", "output"):
        for value in getattr(model.graph, kind):
            shape = [d.dim_param or d.dim_value for d in value.type.tensor_type.shape.dim]
            note("  ", kind, value.name, value.type.tensor_type.elem_type, shape)
    note("  ops", dict(collections.Counter(n.op_type for n in model.graph.node).most_common()))
    del model, data

pipe = DreamLiteMobilePipeline.from_pretrained(
    "carlofkl/DreamLite-mobile", revision="diffusers", torch_dtype=torch.float32)
photo = ImageOps.fit(Image.open(io.BytesIO(urllib.request.urlopen(PHOTO).read())).convert("RGB"), (1024, 1024),
                     Image.LANCZOS)
blank = Image.new("RGB", (512, 512), (128, 128, 128))
embeds = {}
with torch.no_grad():
    for name, wish in WISHES.items():
        text = ("[Edit]: A diptych with two side-by-side images of the same scene. "
                f"Compared to the right side, the left one has {wish}")
        embeds[name], mask = pipe.encode_prompt("edit", [text], "cpu", torch.float32, image=blank)
        note(name, tuple(embeds[name].shape), "all used", bool(mask.all()))
        embeds[name][0].numpy().astype("<f2").tofile(out / f"{name}.f16")
# Its layers are no longer needed, and take most of the memory.
pipe.text_encoder.model.language_model.layers = torch.nn.ModuleList()
pipe.text_encoder.model.visual.blocks = torch.nn.ModuleList()

# Watch the original draw, to learn the exact inputs of every step.
calls = []
pipe.unet.register_forward_hook(
    lambda m, a, k, o: calls.append((a, k, o[0].detach().clone())), with_kwargs=True)
pipe.encode_prompt = lambda *a, **k: (embeds["man_right"], torch.ones(embeds["man_right"].shape[:2], dtype=torch.long))
original = pipe(prompt="x", image=photo, num_inference_steps=4, generator=torch.Generator().manual_seed(42)).images[0]
original.save(out / "phone_original.jpg", quality=90)
note("sigmas", pipe.scheduler.sigmas.tolist(), "timesteps", pipe.scheduler.timesteps.tolist())
args, kwargs, reference = calls[0]
note("call args", [getattr(a, "shape", a) for a in args])
for key, value in kwargs.items():
    note("  ", key, {k: v.tolist() for k, v in value.items()} if isinstance(value, dict) else getattr(value, "shape", value))
torch.save({"args": args, "kwargs": kwargs, "reference": reference}, "/tmp/call.pt")

unet = ort.InferenceSession(paths[FILES[0]], providers=["CPUExecutionProvider"])
known = {"timestep": kwargs.get("timestep"), "encoder_hidden_states": kwargs.get("encoder_hidden_states"),
         "encoder_attention_mask": kwargs.get("encoder_attention_mask"),
         "time_ids": (kwargs.get("added_cond_kwargs") or {}).get("time_ids")}
types = {"tensor(float16)": np.float16, "tensor(float)": np.float32, "tensor(int64)": np.int64,
         "tensor(bool)": np.bool_}


def pad(v):
    """The phone's chip wants one fixed length, so the app fills up to 320 words that the mask hides."""
    return torch.cat([v, torch.zeros((v.shape[0], 320 - v.shape[1], *v.shape[2:]), dtype=v.dtype)], dim=1)


def feed(call_args, call_kwargs):
    fed = {}
    for i in unet.get_inputs():
        low = i.name.lower()
        if "mask" in low:
            v = pad(call_kwargs["encoder_attention_mask"])
        elif "time_id" in low:
            v = call_kwargs["added_cond_kwargs"]["time_ids"]
        elif "step" in low:
            v = call_kwargs.get("timestep", call_args[1] if len(call_args) > 1 else None)
        elif "encoder" in low or "text" in low or "prompt" in low or "context" in low:
            v = pad(call_kwargs["encoder_hidden_states"])
        else:
            v = call_args[0]
        v = v.numpy().astype(types[i.type])
        fed[i.name] = v.reshape(()) if len(i.shape) == 0 else v
    return fed


start = time.time()
drawn = unet.run(None, feed(args, kwargs))[0].astype(np.float32)
note("unet step", round(time.time() - start, 1), "s, shape", drawn.shape, "difference",
     float(np.abs(drawn - reference.numpy()).mean()), "of", float(reference.abs().mean()))
encoder = ort.InferenceSession(paths[FILES[1]], providers=["CPUExecutionProvider"])
pixels = (np.asarray(photo, dtype=np.float32) / 127.5 - 1).transpose(2, 0, 1)[None]
latent = encoder.run(None, {encoder.get_inputs()[0].name: pixels.astype(types[encoder.get_inputs()[0].type])})[0]
seen = args[0].numpy()[..., 128:]
note("encoder", latent.shape, "difference", float(np.abs(latent - seen).mean()), "of", float(np.abs(seen).mean()))

# The whole way, as the app does it.
sigmas = pipe.scheduler.sigmas.numpy()
x = args[0].numpy()[..., :128]
for step in range(4):
    call = {**kwargs, "timestep": torch.tensor([sigmas[step] * 1000])}
    model_input = torch.from_numpy(np.concatenate([x, latent.astype(np.float32)], axis=3))
    x = x + (sigmas[step + 1] - sigmas[step]) * unet.run(None, feed((model_input,), call))[0].astype(np.float32)[..., :128]
decoder = ort.InferenceSession(paths[FILES[2]], providers=["CPUExecutionProvider"])
image = decoder.run(None, {decoder.get_inputs()[0].name: x.astype(types[decoder.get_inputs()[0].type])})[0][0]
note("decoder range", float(image.min()), float(image.max()))
picture = Image.fromarray(((image.astype(np.float32).transpose(1, 2, 0) / 2 + 0.5).clip(0, 1) * 255).astype(np.uint8))
picture.save(out / "phone_onnx.jpg", quality=90)
note("picture difference", float(np.abs(np.asarray(picture, float) - np.asarray(original, float)).mean()), "of 255")
