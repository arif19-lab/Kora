"""Brain + tool test for the new Blood tool layer (see / find / do).
The brain only sees tool results (like an LLM does) and picks the next tool call.
Old-style baseline uses raw Kora MCP tools one by one (screen_look, press, ...)."""
import json, os, subprocess, sys, time, urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
EXE = os.path.join(HERE, "kora_tools.exe")
TOKEN = os.environ.get("KORA_TOKEN", "kora_mcp_c4bc30d660df4631a7fbed2f")
URL = "http://127.0.0.1:8765/mcp"
LOG = []


def tool(cmd, arg=""):
    env = dict(os.environ, KORA_TOKEN=TOKEN, KORA_CMD=cmd, KORA_ARG=arg)
    t0 = time.time()
    p = subprocess.run([EXE], env=env, capture_output=True, text=True, cwd=HERE, timeout=60)
    ms = int((time.time() - t0) * 1000)
    out = p.stdout.strip()
    res = parse(out)
    res["_ms"] = ms
    LOG.append({"kind": "call", "tool": cmd, "arg": arg, "out": out, "ms": ms})
    print("  -> %s(%s)  [%d ms]" % (cmd, arg, ms))
    for line in out.splitlines():
        print("       " + line[:170])
    return res


def parse(out):
    r = {"can_tap": [], "blocked": []}
    for line in out.splitlines():
        if line.startswith("can_tap: "):
            v = line[len("can_tap: "):].strip()
            r["can_tap"] = [] if v == "-" else [x.strip() for x in v.split(" | ")]
        elif line.startswith("blocked: "):
            v = line[len("blocked: "):].strip()
            r["blocked"] = [] if v == "-" else [x.strip() for x in v.split(" | ")]
        elif "=" in line:
            k, v = line.split("=", 1)
            r[k.strip()] = v.strip()
    return r


def raw_call(name, args=None):
    body = json.dumps({"jsonrpc": "2.0", "id": 1, "method": "tools/call",
                       "params": {"name": name, "arguments": args or {}}}).encode()
    req = urllib.request.Request(URL, data=body, headers={
        "Authorization": "Bearer " + TOKEN, "Content-Type": "application/json",
        "Accept": "application/json, text/event-stream"})
    t0 = time.time()
    with urllib.request.urlopen(req, timeout=60) as r:
        env = json.loads(r.read().decode("utf-8", "replace"))
    ms = int((time.time() - t0) * 1000)
    txt = env["result"]["content"][0]["text"]
    try:
        d = json.loads(txt)
    except Exception:
        d = {}
    return d, ms


def baseline_mission1():
    """Old way: the model calls Kora's raw tools one by one for the same job."""
    print("\n=== OLD WAY (raw Kora tools, one call per action, no LLM time counted) ===")
    steps = [
        ("open_app", {"name": "Settings"}),
        ("screen_look", {}),
        ("press", {"number": "Display & brightness"}),
        ("screen_look", {}),
        ("press", {"number": "Back"}),
        ("screen_look", {}),
        ("system_action", {"action": "home"}),
    ]
    t0 = time.time()
    total_ms = 0
    for name, args in steps:
        d, ms = raw_call(name, args)
        total_ms += ms
        print("  -> %s %s  [%d ms] ok=%s" % (name, json.dumps(args)[:40], ms, d.get("ok")))
    print("OLD WAY: %d tool calls, %.2f s total" % (len(steps), total_ms / 1000.0))


def mission(name, goal, app, target, tab=None):
    print("\n=== %s ===" % name)
    print("  GOAL: " + goal)
    n0 = len([x for x in LOG if x["kind"] == "call"])
    t0 = time.time()
    child = None
    back_ok = True
    r = tool("see")
    if app and app.lower() not in r.get("app", "").lower():
        r = tool("do", "open=" + app)
    if target:
        label = None
        if target in r["can_tap"]:
            label = target
        else:
            f = tool("find", target)
            if f.get("found") == "true":
                label = f.get("label")
        if not label:
            print("  RESULT: FAIL - target not found")
            tool("do", "home")
            return
        r = tool("do", "press=" + label)
        if r.get("ok") != "true":
            print("  RESULT: FAIL - press failed")
            tool("do", "home")
            return
        child = list(r["can_tap"])
        r = tool("do", "back")
        back_ok = r.get("ok") == "true"
    else:
        if tab:
            cur = r["can_tap"]
            already = any("no alarms" in x.lower() or "ring once" in x.lower() for x in cur)
            match = [x for x in cur if x.lower() == tab.lower()]
            if match and not already:
                r = tool("do", "press=" + match[0])
        child = list(r["can_tap"])
    tool("do", "home")
    calls = len([x for x in LOG if x["kind"] == "call"]) - n0
    total = time.time() - t0
    print("  ANSWER from screen: %d items -> %s" % (len(child), " | ".join(child[:8])))
    print("  RESULT: %d tool calls, %.2f s, back_ok=%s" % (calls, total, back_ok))


def main():
    baseline_mission1()
    mission("MISSION 1",
            "Settings খুলে Display & brightness পেজে গিয়ে সেখানে কী কী অপশন আছে দেখো, তারপর ফিরে এসো",
            "Settings", "Display & brightness")
    mission("MISSION 2",
            "Settings-এ গিয়ে About device পেজ খুলে কী আছে বলো, তারপর ফিরে এসো",
            "Settings", "About device")
    mission("MISSION 3",
            "Clock খুলে দেখো এখন কোনো alarm আছে কি না",
            "Clock", None, tab="Alarm")
    calls = [x for x in LOG if x["kind"] == "call"]
    print("\nTOTAL new-tool calls: %d, total time %.2f s" % (len(calls), sum(c["ms"] for c in calls) / 1000.0))
    with open(os.path.join(HERE, "brain_test_log.json"), "w", encoding="utf-8") as f:
        json.dump(LOG, f, ensure_ascii=False, indent=1)


if __name__ == "__main__":
    main()
