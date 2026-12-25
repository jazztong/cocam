"""Finds values that half precision can't hold, because the AI chip computes everything in it."""
import collections

import numpy as np
import onnx
import onnxruntime as ort
from onnx import TensorProto, helper

from common import WORDS, describe, feed, model

path = model()
proto = onnx.load(path)
# The weights stay out of this, or the machine runs out of memory.
light = onnx.ModelProto()
light.opset_import.extend(proto.opset_import)
light.ir_version = proto.ir_version
light.graph.name = "light"
light.graph.node.extend(proto.graph.node)
light.graph.input.extend(proto.graph.input)
light.graph.output.extend(proto.graph.output)
for weight in proto.graph.initializer:
    if weight.ByteSize() < 1000:
        light.graph.initializer.append(weight)
    else:
        light.graph.input.append(helper.make_tensor_value_info(weight.name, weight.data_type, weight.dims))
types = {v.name: v.type.tensor_type.elem_type for v in onnx.shape_inference.infer_shapes(light).graph.value_info}
del light
names = {}
for node in list(proto.graph.node):
    if node.op_type in ("Pow", "ReduceMean", "ReduceSum", "MatMul", "Mul", "Add", "Conv", "Div", "Gemm", "Softmax"):
        out = node.output[0]
        if types.get(out) not in (TensorProto.FLOAT, TensorProto.FLOAT16):
            continue
        proto.graph.node.extend([
            helper.make_node("Cast", [out], [out + "/f"], to=TensorProto.FLOAT),
            helper.make_node("Abs", [out + "/f"], [out + "/a"]),
            helper.make_node("ReduceMax", [out + "/a"], [out + "/m"], keepdims=0)])
        proto.graph.output.append(helper.make_tensor_value_info(out + "/m", TensorProto.FLOAT, []))
        names[out + "/m"] = (node.op_type, node.name, types[out])
print("kinds", collections.Counter(n.op_type for n in proto.graph.node).most_common(12))
print("casts", collections.Counter((a.i, "to") for n in proto.graph.node if n.op_type == "Cast" for a in n.attribute))
onnx.save(proto, "/tmp/ranges.onnx")
del proto
options = ort.SessionOptions()
options.add_free_dimension_override_by_name("seq_len", WORDS)
options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_DISABLE_ALL
session = ort.InferenceSession("/tmp/ranges.onnx", options, providers=["CPUExecutionProvider"])
wanted = [session.get_outputs()[0].name, *names]
values = session.run(wanted, feed())
print("reference", describe(values[0]))
found = sorted(((float(v), *names[n]) for n, v in zip(wanted[1:], values[1:])), reverse=True)
print("over the limit:", sum(v > 65504 for v, *_ in found), "of", len(found))
for value, *what in found[:40]:
    print(f"{value:.4g}", *what)
