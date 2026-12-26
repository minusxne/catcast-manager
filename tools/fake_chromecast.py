#!/usr/bin/env python3
"""A pretend first-generation Chromecast, for trying the app without resetting a real one.

    python3 tools/fake_chromecast.py [--fresh] [--address 10.0.2.2]

Serves the setup API on :8008 and just enough of Cast on :8009. --fresh starts it in setup mode, where joining
"home" takes the password "hunter22". The Android emulator sees this computer as 10.0.2.2; to stand in for the
setup address too (rootable image): adb root && adb shell iptables -t nat -A OUTPUT -p tcp -d 192.168.255.249
--dport 8008 -j DNAT --to-destination 10.0.2.2:8008
Needs the `cryptography` package.
"""
import argparse, base64, datetime, json, os, socketserver, ssl, struct, tempfile, threading
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization as ser
from cryptography.hazmat.primitives.asymmetric import padding, rsa

args = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
args.add_argument("--fresh", action="store_true")
args.add_argument("--address", default="10.0.2.2")
args = args.parse_args()

key = rsa.generate_private_key(65537, 2048)
# PKCS#1, not X.509: this is what the real thing sends
public = base64.b64encode(key.public_key().public_bytes(ser.Encoding.DER, ser.PublicFormat.PKCS1)).decode()
NETWORKS = [dict(ssid="home", bssid="02:00:00:00:00:01", signal_level=-48, wpa_auth=7, wpa_cipher=4),
            dict(ssid="Neighbours", bssid="02:00:00:00:00:02", signal_level=-79, wpa_auth=7, wpa_cipher=4),
            dict(ssid="Cafe downstairs", bssid="02:00:00:00:00:03", signal_level=-70, wpa_auth=0, wpa_cipher=0)]
state = {}


def reset(fresh):
    state.update(name="Chromecast1234" if fresh else "Living room", ssid=None if fresh else "home", pending=None,
                 settings=dict(locale="en-US", time_format=1), opt_in=dict(opencast=False, stats=True, hdmi_prefer_50hz=False))


def info(sections):
    on = state["ssid"] is not None
    if not sections:
        return dict(name=state["name"], build_version="159268", cast_build_revision="1.36.159268", public_key=public,
                    mac_address="02:00:00:00:12:34", connected=on, ip_address=args.address if on else "", ssid=state["ssid"] or "",
                    signal_level=-48, locale=state["settings"]["locale"], time_format=state["settings"]["time_format"])
    return dict(name=state["name"], settings=state["settings"], opt_in=state["opt_in"], build_info=dict(cast_build_revision="1.36.159268"),
                device_info=dict(mac_address="02:00:00:00:12:34", model_name="Chromecast", uptime=93784.5, public_key=public),
                net=dict(ip_address=args.address, online=on), wifi=dict(ssid=state["ssid"] or "", signal_level=-48, wpa_id=0))


class Setup(BaseHTTPRequestHandler):
    def reply(self, body=None, status=200):
        data = b"" if body is None else json.dumps(body).encode()
        self.send_response(status); self.send_header("Content-Length", str(len(data))); self.end_headers(); self.wfile.write(data)

    def do_GET(self):
        path, _, query = self.path.removeprefix("/setup/").partition("?")
        self.reply({"eureka_info": lambda: info("params=" in query), "scan_results": lambda: NETWORKS,
                    "configured_networks": lambda: [dict(NETWORKS[0], wpa_id=0)] if state["ssid"] else [],
                    "supported_locales": lambda: [dict(locale=l, display_string=d) for l, d in (("de", "German - Deutsch"), ("en-US", "English (United States)"), ("ro", "Romanian - română"))],
                    "supported_timezones": lambda: [dict(timezone=t, display_string=d, offset=0) for t, d in (("Europe/London", "Greenwich Mean Time (London)"), ("Europe/Bucharest", "Eastern European Standard Time (Bucharest)"))],
                    }.get(path, lambda: None)())

    def do_POST(self):
        path = self.path.removeprefix("/setup/")
        body = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))) or b"{}")
        print("POST", path, json.dumps(body)[:200], flush=True)
        if path == "set_eureka_info":
            state["name"] = body.get("name", state["name"])
            for part in ("settings", "opt_in"): state[part].update(body.get(part, {}))
        elif path == "connect_wifi":
            password = key.decrypt(base64.b64decode(body["enc_passwd"]), padding.PKCS1v15()).decode() if body["enc_passwd"] else ""
            good = body["wpa_auth"] == 0 or password == "hunter22"
            print("  password", "right" if good else "wrong", flush=True)
            state["pending"] = body["ssid"] if good else None
        elif path == "save_wifi":
            if state["pending"]: threading.Timer(3, lambda: state.update(ssid=state["pending"])).start()
        elif path == "forget_wifi": state["ssid"] = None
        elif path == "reboot":
            if body.get("params") == "fdr": reset(True)
        elif path != "scan_wifi": return self.reply(status=404)
        self.reply()

    def log_message(self, *_): pass


tv = dict(level=0.4, muted=False, app="YouTube")


class Cast(socketserver.StreamRequestHandler):
    def handle(self):
        def text(n, s): b = s.encode(); return bytes([n << 3 | 2]) + (bytes([len(b)]) if len(b) < 128 else bytes([len(b) & 127 | 128, len(b) >> 7])) + b
        def send(ns, body):
            m = b"\x08\x00" + text(2, "receiver-0") + text(3, "sender-manager") + text(4, ns) + b"\x28\x00" + text(6, json.dumps(body))
            self.wfile.write(struct.pack(">I", len(m)) + m)
        while head := self.rfile.read(4):
            raw = self.rfile.read(struct.unpack(">I", head)[0])
            body = json.loads(raw[raw.index(b"{"):])
            kind = body["type"]
            if kind == "PING": send("urn:x-cast:com.google.cast.tp.heartbeat", {"type": "PONG"}); continue
            if kind == "CONNECT": continue
            print("CAST", json.dumps(body), flush=True)
            if kind == "SET_VOLUME": tv.update(body["volume"])
            if kind == "STOP": tv["app"] = None
            apps = [dict(appId="1", displayName=tv["app"], statusText="Cat videos, 10 hours", sessionId="s")] if tv["app"] else []
            send("urn:x-cast:com.google.cast.receiver", dict(type="RECEIVER_STATUS", requestId=body["requestId"], status=dict(
                applications=apps, volume=dict(level=tv["level"], muted=tv["muted"], controlType="attenuation"))))


class CastServer(socketserver.ThreadingTCPServer):
    allow_reuse_address = daemon_threads = True
    def handle_error(self, *_): pass


def tls():
    name = x509.Name([x509.NameAttribute(x509.NameOID.COMMON_NAME, "fake")])
    now = datetime.datetime.now(datetime.timezone.utc)
    cert = (x509.CertificateBuilder().subject_name(name).issuer_name(name).public_key(key.public_key()).serial_number(1)
            .not_valid_before(now - datetime.timedelta(1)).not_valid_after(now + datetime.timedelta(30)).sign(key, hashes.SHA256()))
    context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    with tempfile.TemporaryDirectory() as d:
        path = os.path.join(d, "pem")
        with open(path, "wb") as f:
            f.write(key.private_bytes(ser.Encoding.PEM, ser.PrivateFormat.PKCS8, ser.NoEncryption()) + cert.public_bytes(ser.Encoding.PEM))
        context.load_cert_chain(path)
    return context


reset(args.fresh)
cast = CastServer(("127.0.0.1", 8009), Cast)
cast.socket = tls().wrap_socket(cast.socket, server_side=True)
threading.Thread(target=cast.serve_forever, daemon=True).start()
print("in setup mode" if args.fresh else "on the network", flush=True)
ThreadingHTTPServer(("127.0.0.1", 8008), Setup).serve_forever()
