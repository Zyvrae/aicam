"""Copies the numbers of the YuNet face detector into app/src/main/assets/faces.bin. Needs the packages onnx and numpy.

Usage: face-weights.py yunet_s_640_640.onnx   (from github.com/ShiqiYu/libfacedetection.train, folder onnx)
"""
import hashlib, sys
import numpy as np
import onnx
from onnx import numpy_helper

path = sys.argv[1]
digest = hashlib.sha256(open(path, "rb").read()).hexdigest()
assert digest == "8f2383e4dd3cfbb4553ea8718107fc0423210dc964f9f4280604804ed2552fa4", "not the file we checked"
graph = onnx.load(path).graph
value = {i.name: numpy_helper.to_array(i) for i in graph.initializer}
parts = [value[name].ravel() for node in graph.node if node.op_type == "Conv" for name in node.input[1:3]]
np.concatenate(parts).astype("<f4").tofile("app/src/main/assets/faces.bin")
