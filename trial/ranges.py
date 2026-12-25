"""Finds values that half precision can't hold, because the AI chip computes everything in it."""
import onnx
import onnxruntime as ort
from onnx import TensorProto, helper

from common import describe, feed, model
from pieces import cut

known = feed()
found = []
for file in cut(model(), 12, "/tmp/pieces"):
    proto = onnx.load(file, load_external_data=False)
    graph = proto.graph
    results = [o.name for o in graph.output]
    types = {v.name: v.type.tensor_type.elem_type for v in [*graph.value_info, *graph.output]}
    nodes, names = [], {}
    for node in graph.node:
        nodes.append(node)
        for out in node.output:
            if types.get(out) in (TensorProto.FLOAT, TensorProto.FLOAT16):
                nodes += [helper.make_node("Cast", [out], [out + "/f"], to=TensorProto.FLOAT),
                          helper.make_node("Abs", [out + "/f"], [out + "/a"]),
                          helper.make_node("ReduceMax", [out + "/a"], [out + "/m"], keepdims=0)]
                graph.output.append(helper.make_tensor_value_info(out + "/m", TensorProto.FLOAT, []))
                names[out + "/m"] = (node.op_type, "half" if types[out] == TensorProto.FLOAT16 else "full", node.name)
    del graph.node[:]
    graph.node.extend(nodes)
    onnx.save(proto, file)
    options = ort.SessionOptions()
    options.graph_optimization_level = ort.GraphOptimizationLevel.ORT_DISABLE_ALL
    options.log_severity_level = 3
    session = ort.InferenceSession(file, options, providers=["CPUExecutionProvider"])
    wanted = [*results, *names]
    values = dict(zip(wanted, session.run(wanted, {i.name: known[i.name] for i in session.get_inputs()})))
    known.update((n, values[n]) for n in results)
    found += [(float(values[n]), *names[n]) for n in names]
print("result", describe(known[results[0]]))
found.sort(reverse=True)
print("over the limit:", sum(not v <= 65504 for v, *_ in found), "of", len(found))
for value, *what in found[:40]:
    print(f"{value:.4g}", *what)
