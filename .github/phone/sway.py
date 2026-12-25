"""Moves the virtual phone the way the tests ask, through the emulator's own controls."""
import glob, math, os, subprocess, sys, threading, time
import grpc, grpc_tools
from grpc_tools import protoc

lib = os.path.join(os.environ["ANDROID_HOME"], "emulator", "lib")
os.makedirs("/tmp/pb", exist_ok=True)
known = os.path.join(os.path.dirname(grpc_tools.__file__), "_proto")
protoc.main(["", f"-I{lib}", f"-I{known}", "--python_out=/tmp/pb", "--grpc_python_out=/tmp/pb", f"{lib}/emulator_controller.proto"])
sys.path.insert(0, "/tmp/pb")
import emulator_controller_pb2 as pb
import emulator_controller_pb2_grpc as rpc

phone = rpc.EmulatorControllerStub(grpc.insecure_channel("localhost:8554"))
pose = "still"

def ask():
    global pose
    while True:
        said = subprocess.run(["adb", "shell", "getprop", "debug.pose"], capture_output=True, text=True).stdout.strip()
        if said and said != pose:
            pose = said
            print("pose", pose, flush=True)
        time.sleep(0.3)

threading.Thread(target=ask, daemon=True).start()
failed = 0
while True:
    t = time.time()
    x = y = z = 0.0
    if pose == "sway":
        y = 2.0 * math.sin(2 * math.pi * 1.1 * t)
    elif pose == "tilt":
        z = 12.0
    try:
        phone.setPhysicalModel(pb.PhysicalModelValue(target=pb.PhysicalModelValue.ROTATION, value=pb.ParameterValue(data=[x, y, z])))
    except grpc.RpcError as e:
        failed += 1
        if failed < 5:
            print("could not move the phone:", e.code(), e.details(), flush=True)
    time.sleep(0.02)
