#!/usr/bin/env python3
"""Opaque fixed-destination control TCP relay. Never terminates TLS or logs payloads.
Only deployment-owned control HTTPS is routed; this is not a VPN/open proxy.
"""
import collections,ipaddress,os,select,socket,socketserver,threading,time
TARGET=str(ipaddress.ip_address(os.environ.get('GRAPHITE_CONTROL_TARGET','195.82.146.67')))
TARGET_PORT=int(os.environ.get('GRAPHITE_CONTROL_PORT','56002'))
LISTEN_PORT=int(os.environ.get('GRAPHITE_RELAY_PORT','56102'))
MAX_CONNECTIONS=64
class Relay(socketserver.ThreadingMixIn,socketserver.TCPServer):
    allow_reuse_address=True;daemon_threads=True;request_queue_size=128
    def __init__(self,*args,**kwargs):
        self.gate=threading.BoundedSemaphore(MAX_CONNECTIONS);self.lock=threading.Lock();self.attempts={}
        super().__init__(*args,**kwargs)
    def process_request(self,request,address):
        with self.lock:
            now=time.monotonic()
            if len(self.attempts)>4096:self.attempts={k:v for k,v in self.attempts.items()if v and v[-1]>now-60}
            q=self.attempts.setdefault(address[0],collections.deque())
            while q and q[0]<now-60:q.popleft()
            allowed=len(q)<60
            if allowed:q.append(now)
        if not allowed or not self.gate.acquire(False):self.shutdown_request(request);return
        try:super().process_request(request,address)
        except BaseException:self.gate.release();raise
    def process_request_thread(self,request,address):
        try:super().process_request_thread(request,address)
        finally:self.gate.release()
    def handle_error(self,request,client_address):pass
class Handler(socketserver.BaseRequestHandler):
    def handle(self):
        try:
            with socket.create_connection((TARGET,TARGET_PORT),timeout=10)as upstream:
                self.request.settimeout(10);upstream.settimeout(10)
                for stream in(self.request,upstream):stream.setsockopt(socket.IPPROTO_TCP,socket.TCP_NODELAY,1)
                last=time.monotonic()
                while time.monotonic()-last<180:
                    ready,_,_=select.select([self.request,upstream],[],[],5)
                    for stream in ready:
                        data=stream.recv(65536)
                        if not data:return
                        (upstream if stream is self.request else self.request).sendall(data);last=time.monotonic()
        except OSError:pass
if __name__=='__main__':
    with Relay(('0.0.0.0',LISTEN_PORT),Handler)as service:service.serve_forever(.5)
