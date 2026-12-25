"""Prepares the model in pieces for the phone's AI chip (Snapdragon 8 Elite) on this machine, to see how much memory that takes,
and runs them in Qualcomm's simulator. The prepared files hold the weights, so they are thrown away with the machine."""
import os
import pickle
import shutil
import subprocess
import sys
import time

import numpy as np
import onnxruntime as ort

from common import describe, feed, model, picture
from pieces import PROCESSOR, cut


def most_memory():
    """In GB, of this program alone. The usual getrusage starts from the most that the program before it needed."""
    with open("/proc/self/status") as status:
        return next(int(line.split()[1]) for line in status if line.startswith("VmHWM")) / 1e6


def closeness(a, b):
    a, b = a.astype(np.float64), b.astype(np.float64)
    return f"off by {np.sqrt(np.mean((a - b) ** 2)) / (b.std() + 1e-9):.4f} of the spread, broken {int((~np.isfinite(a)).sum())}"


if not sys.argv[1].endswith(".onnx"):  # How many pieces, and which one to simulate if any.
    folder = "/tmp/pieces"
    if sys.argv[1] == "vae":
        files = [shutil.copy(model(f"vae_{half}_fp16.onnx"), f"/tmp/{half}.onnx") for half in ("encoder", "decoder")]
        known = {"image": picture()}
    else:
        files = cut(model(), int(sys.argv[1]), folder)
        known = feed()
    options = ort.SessionOptions()
    options.log_severity_level = 3
    for number, file in enumerate(files):
        session = ort.InferenceSession(file, options, providers=["CPUExecutionProvider"])
        inputs = {i.name: known[i.name] for i in session.get_inputs()}
        outputs = dict(zip([o.name for o in session.get_outputs()], session.run(None, inputs)))
        known.update(outputs)
        known["latent"] = list(outputs.values())[0]
        with open(f"{file}.values", "wb") as values:
            pickle.dump((inputs, outputs), values)
    print("all pieces on the processor", describe(list(outputs.values())[0]), flush=True)
    files = [file for file in files if PROCESSOR not in file]
    works = [(file, "prepare") for file in files]
    if len(sys.argv) == 3:
        works = [(files[int(sys.argv[2])], work) for work in ("prepare", "run")]
    for file, work in works:
        try:
            done = subprocess.run([sys.executable, __file__, file, work], timeout=1200, capture_output=True, text=True, errors="replace")
            print("\n".join(l[:900] for l in done.stdout.splitlines() if l.startswith("RESULT")) or done.stderr[-1500:], flush=True)
        except subprocess.TimeoutExpired:
            print(os.path.basename(file), work, "took more than 20 minutes", flush=True)
    sys.exit()

import onnxruntime_qnn as qnn

file, work = sys.argv[1:]
kept = file.replace(".onnx", "_ctx.onnx")
ort.register_execution_provider_library("QNNExecutionProvider", qnn.get_library_path())
devices = [d for d in ort.get_ep_devices() if d.ep_name == "QNNExecutionProvider"]
options = ort.SessionOptions()
options.log_severity_level = 3
options.add_provider_for_devices(devices[:1], {
    "backend_path": qnn.get_qnn_htp_path(),
    "soc_model": "69",
    "htp_arch": "79",
    "enable_htp_fp16_precision": "1",
    "htp_graph_finalization_optimization_mode": os.environ.get("MODE", "1"),
    "enable_htp_graph_splitting": "1",
})
options.add_session_config_entry("session.disable_cpu_ep_fallback", "1")
if work == "prepare":
    options.add_session_config_entry("ep.context_enable", "1")
    options.add_session_config_entry("ep.context_file_path", kept)
    options.add_session_config_entry("ep.context_embed_mode", "0")
name = os.path.basename(file)
start = time.time()
try:
    session = ort.InferenceSession(file if work == "prepare" else kept, options)
    took = f"{time.time() - start:.0f}s"
    if work == "run":
        with open(f"{file}.values", "rb") as values:
            inputs, outputs = pickle.load(values)
        start = time.time()
        found = session.run(list(outputs), inputs)
        took += f", simulated in {time.time() - start:.0f}s: " + "; ".join(closeness(a, b) for a, b in zip(found, outputs.values()))
    print("RESULT", name, work, took, f"most memory {most_memory():.2f} GB", flush=True)
except Exception as e:
    print("RESULT", name, work, "failed", str(e)[:800].replace("\n", " "), flush=True)
