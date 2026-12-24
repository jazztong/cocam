"""Edits public photos with DreamLite-mobile, at full precision and shrunk to what a phone could hold."""
import io
import pathlib
import time
import urllib.request

import torch
from PIL import Image, ImageOps

from diffusers import DreamLiteMobilePipeline

PLACES = ("https://raw.githubusercontent.com/calda/desktop-wallpapers/57879d4f4ada2993b1a7f61d15bc242a6a04374b/"
          "Desktop%20Wallpapers/")
PEOPLE = ("https://raw.githubusercontent.com/CMU-Perceptual-Computing-Lab/openpose/"
          "5c5d96523ef917bd30301245fdc8343937cae48d/examples/media/COCO_val2014_000000000")
JETSON = ("https://raw.githubusercontent.com/dusty-nv/jetson-inference/45da40a8f3c180191b269f57f736caaa025b8a69/"
          "data/images/")

SHOTS = [
    ("beach_person", PLACES + "Maya%20Bay.jpeg",
     "a woman standing on the sand on the left third of the picture, full body, relaxed pose, looking at the sea"),
    ("sunset_person", PLACES + "Kamole%20Park%20I.jpg",
     "a man standing on the right side, full body, walking and looking back at the camera"),
    ("path_person", JETSON + "trail_2.jpg",
     "a woman walking on the path toward the camera, full body, smiling, natural pose"),
    ("suit_pose", PEOPLE + "459.jpg",
     "the same person smiling with a relaxed pose and arms crossed"),
    ("sofa_closer", PEOPLE + "536.jpg",
     "the same people sitting closer together, all smiling at the camera"),
    ("square_sunset", PLACES + "Kotor%20I.jpeg",
     "warm golden hour light, and a couple standing at the bottom looking at the view"),
]

out = pathlib.Path(__file__).parent / "out"
out.mkdir(exist_ok=True)
log = open(out / "log.txt", "w")


def note(text):
    print(text, flush=True)
    log.write(text + "\n")
    log.flush()


def fetch(url):
    data = urllib.request.urlopen(url, timeout=60).read()
    image = ImageOps.exif_transpose(Image.open(io.BytesIO(data))).convert("RGB")
    return ImageOps.fit(image, (1024, 1024), Image.LANCZOS)


@torch.no_grad()
def shrink(module, bits, group=None):
    """Rounds the weights the way a phone build would store them. Returns the size in MB."""
    total = 0
    for part in module.modules():
        if not isinstance(part, (torch.nn.Linear, torch.nn.Conv2d, torch.nn.Embedding)):
            continue
        weight = part.weight.data
        flat = weight.float().reshape(weight.shape[0], -1)
        shape = flat.shape
        if group and shape[1] % group == 0:
            flat = flat.reshape(-1, group)
        top = 2 ** (bits - 1) - 1
        scale = flat.abs().amax(1, keepdim=True).clamp(min=1e-9) / top
        part.weight.data = ((flat / scale).round().clamp(-top - 1, top) * scale).reshape(weight.shape).to(weight.dtype)
        total += (weight.numel() * bits / 8 + scale.numel() * 2) / 1e6
    return total


photos = {name: fetch(url) for name, url, _ in SHOTS}
for name, photo in photos.items():
    photo.save(out / f"{name}_0_before.jpg", quality=88)

start = time.time()
pipe = DreamLiteMobilePipeline.from_pretrained(
    "carlofkl/DreamLite-mobile", revision="diffusers", torch_dtype=torch.float32)
pipe.set_progress_bar_config(disable=True)
note(f"loaded in {time.time() - start:.0f}s, on {torch.get_num_threads()} threads")
for name in ("text_encoder", "unet", "vae"):
    note(f"{name}: {sum(p.numel() for p in getattr(pipe, name).parameters()) / 1e6:.1f}M parameters")

spent = {}
for name in ("text_encoder", "unet"):
    part = getattr(pipe, name)
    part.register_forward_pre_hook(lambda *_, n=name: spent.__setitem__(n + "_start", time.time()))
    part.register_forward_hook(
        lambda *_, n=name: spent.__setitem__(n, spent.get(n, 0) + time.time() - spent[n + "_start"]))


def run(label, size=1024):
    for name, _, wish in SHOTS:
        spent.clear()
        start = time.time()
        picture = pipe(prompt=wish, image=photos[name].resize((size, size), Image.LANCZOS), num_inference_steps=4,
                       generator=torch.Generator().manual_seed(42)).images[0]
        picture.save(out / f"{name}_{label}.jpg", quality=88)
        note(f"{label} {name}: {time.time() - start:.0f}s, reading {spent.get('text_encoder', 0):.1f}s, "
             f"drawing {spent.get('unet', 0):.1f}s")


run("1_full")
note(f"text encoder at 4 bits: {shrink(pipe.text_encoder.model.language_model, 4, 64):.0f} MB, "
     f"its eyes at 8 bits: {shrink(pipe.text_encoder.model.visual, 8):.0f} MB")
note(f"unet at 8 bits: {shrink(pipe.unet, 8):.0f} MB")
run("2_small")
run("3_small_512", 512)

# The reader is most of the download. With a blank picture its answer only depends on the wish, so it could be prepared
# once and left off the phone.
read = pipe.encode_prompt
blank = Image.new("RGB", (512, 512), (128, 128, 128))
pipe.encode_prompt = lambda *args, **kwargs: read(*args, **{**kwargs, "image": blank})
run("4_no_reader")
