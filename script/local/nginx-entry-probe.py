"""HTTP-only upstream for isolated Nginx transport acceptance; never a business service."""
from http.server import BaseHTTPRequestHandler,ThreadingHTTPServer
import json
import time

class Handler(BaseHTTPRequestHandler):
    protocol_version='HTTP/1.1'
    def log_message(self,*args):pass
    def do_GET(self):
        if self.path.split('?')[0] in ('/agui/run','/api/chat-assistant/messages/stream','/api/realtime/changes'):
            self.send_response(200);self.send_header('Content-Type','text/event-stream');self.send_header('Connection','close');self.end_headers()
            self.wfile.write(b'data: first\n\n');self.wfile.flush();time.sleep(1.2);self.wfile.write(b'data: last\n\n');self.wfile.flush();self.close_connection=True;return
        data=json.dumps({'path':self.path,'headers':dict(self.headers)}).encode()
        self.send_response(503 if self.path=='/api/error' else 200);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(data)));self.end_headers();self.wfile.write(data)

ThreadingHTTPServer(('0.0.0.0',8080),Handler).serve_forever()
