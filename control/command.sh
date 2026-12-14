cd ~/gimajiw/telegram-live-streamer
export PYTHONPATH=$PWD/pylibs
python3 - <<'PY'
import json,sys
st=json.load(open("streamer-state.json"))
print(st)
if not st.get("running"): sys.exit(51)
from queue_builder import build_queue
q=build_queue(st.get("category","وثائقيات قصيرة"))
print("queue",len(q))
sys.exit(0 if q else 52)
PY
