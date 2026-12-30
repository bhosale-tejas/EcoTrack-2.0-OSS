"""Emit bounded, label-only Prometheus gauges for a private loopback collector."""
import json
import sys
import urllib.request
from time import monotonic

def sample(port):
    start=monotonic()
    try:
        url=f"http://127.0.0.1:{port}/actuator/health/readiness"
        with urllib.request.urlopen(url,timeout=3) as reply:
            up=int(json.loads(reply.read(65536))["status"]=="UP")
    except (ValueError,KeyError,OSError,TypeError):
        up=0
    return up,monotonic()-start

if __name__=="__main__":
    alarms=0
    for port in range(9080,9090):
        up,elapsed=sample(port)
        print(f'ecotrack_ready{{port="{port}"}} {up}')
        print(f'ecotrack_probe_seconds{{port="{port}"}} {elapsed:.3f}')
        if not up:
            print(f"ALERT readiness failed on management port {port}",file=sys.stderr)
            alarms+=1
    sys.exit(int(alarms>0))
