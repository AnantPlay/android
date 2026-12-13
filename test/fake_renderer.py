#!/usr/bin/env python3
"""A fake UPnP MediaRenderer for test/DlnaTest.java (the test's header used to point at an
unshipped scratchpad script; this is that renderer, in the repo next to fake_stalker.py).

It answers SSDP M-SEARCH on 239.255.255.250:1900 with a LOCATION, serves a device
description with AVTransport + RenderingControl, and implements the handful of SOAP
actions DlnaTest drives: SetAVTransportURI, Play, Pause, Stop, Seek, GetTransportInfo,
GetPositionInfo (a clock that advances while playing), GetVolume, SetVolume.

Usage: python3 test/fake_renderer.py [http-port]   (default 8912; prints READY when up)
"""
import re
import socket
import struct
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

SSDP_GROUP = "239.255.255.250"
SSDP_PORT = 1900
HTTP_PORT = int(sys.argv[1]) if len(sys.argv) > 1 else 8912

AVT = "urn:schemas-upnp-org:service:AVTransport:1"
RC = "urn:schemas-upnp-org:service:RenderingControl:1"

state = {
    "transport": "STOPPED",      # STOPPED | PLAYING | PAUSED_PLAYBACK
    "uri": "",
    "pos": 0.0,                  # seconds, advanced while PLAYING
    "updated": time.monotonic(),
    "volume": 20,
}


def pos_now():
    p = state["pos"]
    if state["transport"] == "PLAYING":
        p += time.monotonic() - state["updated"]
        state["updated"] = time.monotonic()
        state["pos"] = p
    return p


def set_pos(seconds):
    state["pos"] = float(seconds)
    state["updated"] = time.monotonic()


def clock(seconds):
    s = int(seconds)
    return "%d:%02d:%02d" % (s // 3600, (s % 3600) // 60, s % 60)


def parse_clock(text):
    m = re.match(r"(\d+):(\d{2}):(\d{2})(?:\.(\d+))?", text.strip())
    if not m:
        return 0.0
    return int(m.group(1)) * 3600 + int(m.group(2)) * 60 + int(m.group(3)) + (
        int(m.group(4)) / (10 ** len(m.group(4))) if m.group(4) else 0.0
    )


DESC = """<?xml version="1.0"?>
<root xmlns:dlna="urn:schemas-dlna-org:device-1-0">
 <specVersion><major>1</major><minor>0</minor></specVersion>
 <URLBase>http://127.0.0.1:%d/</URLBase>
 <device>
  <deviceType>urn:schemas-upnp-org:device:MediaRenderer:1</deviceType>
  <friendlyName>Test Renderer &amp; Co</friendlyName>
  <serviceList>
   <service>
    <serviceType>%s</serviceType>
    <serviceId>urn:upnp-org:serviceId:AVTransport</serviceId>
    <controlURL>/upnp/avt</controlURL>
    <eventSubURL>/upnp/avt/event</eventSubURL>
    <SCPDURL>/upnp/avt.xml</SCPDURL>
   </service>
   <service>
    <serviceType>%s</serviceType>
    <serviceId>urn:upnp-org:serviceId:RenderingControl</serviceId>
    <controlURL>/upnp/rc</controlURL>
    <eventSubURL>/upnp/rc/event</eventSubURL>
    <SCPDURL>/upnp/rc.xml</SCPDURL>
   </service>
  </serviceList>
 </device>
</root>
""" % (HTTP_PORT, AVT, RC)


def soap_response(service, action, inner):
    return (
        '<?xml version="1.0" encoding="utf-8"?>'
        '<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" '
        's:encodingStyle="http://schemas.xmlsoap.org/soap/encoding/">'
        "<s:Body><u:%sResponse xmlns:u=\"%s\">%s</u:%sResponse></s:Body></s:Envelope>"
        % (action, service, inner, action)
    ).encode("utf-8")


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *args):  # quiet
        pass

    def do_GET(self):
        if self.path.startswith("/desc.xml"):
            body = DESC.encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/xml; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)
        else:
            self.send_response(404)
            self.end_headers()

    def do_POST(self):
        length = int(self.headers.get("Content-Length", 0))
        body = self.rfile.read(length).decode("utf-8", "replace")
        action_hdr = self.headers.get("SOAPAction", "")
        action = action_hdr.split("#")[-1].strip('"')
        if self.path.startswith("/upnp/avt"):
            reply = self.avt(action, body)
        elif self.path.startswith("/upnp/rc"):
            reply = self.rc(action, body)
        else:
            self.send_response(404)
            self.end_headers()
            return
        self.send_response(200)
        self.send_header("Content-Type", 'text/xml; charset="utf-8"')
        self.send_header("Content-Length", str(len(reply)))
        self.end_headers()
        self.wfile.write(reply)

    def avt(self, action, body):
        if action == "SetAVTransportURI":
            m = re.search(r"<CurrentURI>(.*?)</CurrentURI>", body, re.S)
            state["uri"] = m.group(1) if m else ""
            return soap_response(AVT, action, "<CurrentTransportState>STOPPED</CurrentTransportState><CurrentTransportStatus>OK</CurrentTransportStatus><CurrentSpeed>1</CurrentSpeed>")
        if action == "Play":
            pos_now()
            state["transport"] = "PLAYING"
            state["updated"] = time.monotonic()
            return soap_response(AVT, action, "")
        if action == "Pause":
            pos_now()
            state["transport"] = "PAUSED_PLAYBACK"
            return soap_response(AVT, action, "")
        if action == "Stop":
            state["transport"] = "STOPPED"
            set_pos(0.0)
            return soap_response(AVT, action, "")
        if action == "Seek":
            m = re.search(r"<Target>(.*?)</Target>", body, re.S)
            set_pos(parse_clock(m.group(1)) if m else 0.0)
            return soap_response(AVT, action, "")
        if action == "GetTransportInfo":
            return soap_response(AVT, action,
                                 "<CurrentTransportState>%s</CurrentTransportState>"
                                 "<CurrentTransportStatus>OK</CurrentTransportStatus><CurrentSpeed>1</CurrentSpeed>"
                                 % state["transport"])
        if action == "GetPositionInfo":
            p = pos_now()
            return soap_response(AVT, action,
                                 "<Track>1</Track><TrackDuration>0:45:00</TrackDuration>"
                                 "<TrackMetaData>%s</TrackMetaData><TrackURI>%s</TrackURI>"
                                 "<RelTime>%s</RelTime><RelTimeSeconds>%.3f</RelTimeSeconds>"
                                 "<AbsoluteTime>0:00:00</AbsoluteTime>"
                                 % ("&lt;DIDL-Lite/&gt;", state["uri"], clock(p), p))
        return soap_response(AVT, action, "")

    def rc(self, action, body):
        if action == "GetVolume":
            return soap_response(RC, action, "<CurrentVolume>%d</CurrentVolume>" % state["volume"])
        if action == "SetVolume":
            m = re.search(r"<DesiredVolume>(\d+)</DesiredVolume>", body)
            if m:
                state["volume"] = max(0, min(100, int(m.group(1))))
            return soap_response(RC, action, "")
        return soap_response(RC, action, "")


def ssdp_listener():
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM, socket.IPPROTO_UDP)
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    try:
        sock.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEPORT, 1)
    except (AttributeError, OSError):
        pass
    sock.bind(("", SSDP_PORT))
    mreq = struct.pack("4sl", socket.inet_aton(SSDP_GROUP), socket.INADDR_ANY)
    try:
        sock.setsockopt(socket.IPPROTO_IP, socket.IP_ADD_MEMBERSHIP, mreq)
    except OSError as e:
        print("multicast join failed: %s" % e, flush=True)
    buf = bytearray(4096)
    while True:
        try:
            n, addr = sock.recvfrom_into(buf)
        except OSError:
            continue
        msg = bytes(buf[:n]).decode("utf-8", "replace")
        if msg.startswith("M-SEARCH") and "MediaRenderer" in msg:
            reply = (
                "HTTP/1.1 200 OK\r\n"
                "CACHE-CONTROL: max-age=1800\r\n"
                "DATE: Fri, 12 Dec 2026 00:00:00 GMT\r\n"
                "EXT:\r\n"
                "LOCATION: http://127.0.0.1:%d/desc.xml\r\n"
                "SERVER: FakeRenderer/1.0 UPnP/1.0 Test/1.0\r\n"
                "ST: urn:schemas-upnp-org:device:MediaRenderer:1\r\n"
                "USN: uuid:fake-renderer-1::urn:schemas-upnp-org:device:MediaRenderer:1\r\n"
                "\r\n" % HTTP_PORT
            ).encode("utf-8")
            try:
                sock.sendto(reply, addr)
            except OSError:
                pass


def main():
    httpd = ThreadingHTTPServer(("127.0.0.1", HTTP_PORT), Handler)
    threading.Thread(target=httpd.serve_forever, daemon=True).start()
    threading.Thread(target=ssdp_listener, daemon=True).start()
    print("READY http=127.0.0.1:%d ssdp=%s:%d" % (HTTP_PORT, SSDP_GROUP, SSDP_PORT), flush=True)
    try:
        while True:
            time.sleep(3600)
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
