"""Prepares the model for the phone's AI chip (Snapdragon 8 Elite) on this machine, to see what it refuses and
how much memory that takes. The prepared files hold the weights, so they are thrown away with the machine."""
import collections
import glob
import os
import resource
import subprocess
import sys
import time

import onnx
import onnxruntime as ort

from common import WORDS, model

if len(sys.argv) == 1:
    for way in ("whole", "mixed"):
        try:
            with open(f"/tmp/{way}.log", "w") as log:
                subprocess.run([sys.executable, __file__, way], timeout=1500, stdout=log, stderr=log)
        except subprocess.TimeoutExpired:
            print(way, "took more than 25 minutes", flush=True)
        print(f"==== {way}", flush=True)
        os.system(f"grep -aE '^RESULT' /tmp/{way}.log; echo ...; "
                  f"grep -aiE 'error|fail|not support|unsupported|reject' /tmp/{way}.log | cut -c1-400 | sort | uniq -c | sort -rn | head -40; "
                  f"echo ...; tail -n 15 /tmp/{way}.log | cut -c1-600")
        if way == "whole" and "RESULT done" in open("/tmp/whole.log", errors="replace").read():
            break
    sys.exit()

import onnxruntime_qnn as qnn

way = sys.argv[1]
print("RESULT onnxruntime", ort.__version__, "qnn", getattr(qnn, "__version__", "?"), flush=True)
ort.register_execution_provider_library("QNNExecutionProvider", qnn.get_library_path())
devices = [d for d in ort.get_ep_devices() if d.ep_name == "QNNExecutionProvider"]
print("RESULT devices", [(d.device.type, d.ep_metadata) for d in devices], flush=True)
options = ort.SessionOptions()
options.log_severity_level = 1
options.add_free_dimension_override_by_name("seq_len", WORDS)
options.add_provider_for_devices(devices[:1], {
    "backend_path": qnn.get_qnn_htp_path(),
    "soc_model": "69",
    "htp_arch": "79",
    "enable_htp_fp16_precision": "1",
    "htp_graph_finalization_optimization_mode": "2",
})
if way == "whole":
    options.add_session_config_entry("session.disable_cpu_ep_fallback", "1")
options.add_session_config_entry("ep.context_enable", "1")
options.add_session_config_entry("ep.context_file_path", f"/tmp/{way}_ctx.onnx")
options.add_session_config_entry("ep.context_embed_mode", "0")
start = time.time()
try:
    ort.InferenceSession(model(), options)
    print("RESULT done", flush=True)
except Exception as e:
    print("RESULT failed", str(e)[:1500], flush=True)
print(f"RESULT {time.time() - start:.0f}s, most memory {resource.getrusage(resource.RUSAGE_SELF).ru_maxrss / 1e6:.1f} GB")
for file in glob.glob(f"/tmp/{way}_ctx*"):
    print("RESULT", file, os.path.getsize(file) // 1_000_000, "MB")
if os.path.exists(f"/tmp/{way}_ctx.onnx"):
    graph = onnx.load(f"/tmp/{way}_ctx.onnx", load_external_data=False).graph
    print("RESULT nodes", collections.Counter(n.op_type for n in graph.node))
