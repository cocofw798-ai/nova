"""A mouth for the practice phone: it keeps a quiet room going on the emulator's microphone and plays say.wav into it whenever that file shows up."""
import sys, os, time, glob, wave, random, struct, subprocess, tempfile
sdk = os.environ.get("ANDROID_HOME") or os.environ["ANDROID_SDK_ROOT"]
proto = glob.glob(sdk + "/emulator/lib/emulator_controller.proto")[0]
out = tempfile.mkdtemp(); subprocess.check_call([sys.executable, "-m", "grpc_tools.protoc", "-I", os.path.dirname(proto), "--python_out=" + out, "--grpc_python_out=" + out, os.path.basename(proto)])
sys.path.insert(0, out)
import grpc, emulator_controller_pb2 as pb, emulator_controller_pb2_grpc as rpc
RATE, STEP = 16000, 320 * 15
fmt = pb.AudioFormat(samplingRate=RATE, channels=pb.AudioFormat.Mono, format=pb.AudioFormat.AUD_FMT_S16)
# How it's fed: "stream" is one long stream, "fresh" starts a new one for every sentence, as the microphone may have been closed in between.
HOW = os.environ.get("MIC", "stream"); print("microphone:", HOW, flush=True)
if "live" in HOW: fmt.mode = pb.AudioFormat.MODE_REAL_TIME
def room(n): return struct.pack("<%dh" % n, *(random.randint(-25, 25) for _ in range(n)))
def sound():
    said = b""; t = time.time(); first = True
    while True:
        if not said and os.path.exists("say.wav"):
            if "fresh" in HOW and not first: return
            time.sleep(0.05); w = wave.open("say.wav"); said = w.readframes(w.getnframes()); w.close(); os.remove("say.wav"); print("saying", len(said) // 2 / RATE, "s", flush=True)
        part, said = said[:STEP * 2], said[STEP * 2:]
        part += room(STEP - len(part) // 2)
        yield pb.AudioPacket(format=fmt, timestamp=int(time.time() * 1e6), audio=part)
        first = False; t += STEP / RATE; time.sleep(max(0, t - time.time()))
while True:
    try:
        meta = []
        rpc.EmulatorControllerStub(grpc.insecure_channel("localhost:8554")).injectAudio(sound(), metadata=meta); print("stream ended", flush=True)
    except Exception as e: print("again:", str(e)[:300].replace("\n", " "), flush=True)
    time.sleep(0.2 if "fresh" in HOW else 2)
