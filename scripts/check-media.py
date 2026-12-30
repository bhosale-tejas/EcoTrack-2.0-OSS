"""Local synthetic transport probes after the focused Maven build (Linux, JDK 21, OpenSSL)."""
from hashlib import sha256
from http.server import BaseHTTPRequestHandler, HTTPServer
from pathlib import Path
from socketserver import StreamRequestHandler, TCPServer
from tempfile import TemporaryDirectory
from threading import Thread
import hmac
import os
import ssl
import subprocess
import xml.etree.ElementTree as ET

objects = {}
operations = []


class Storage(BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def handle_object(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", "0")))
        stamp = self.headers["x-amz-date"]
        digest = sha256(body).hexdigest()
        assert self.headers["x-amz-content-sha256"] == digest
        assert self.path.startswith("/fixture/identity/")
        headers = f"host:{self.headers['Host']}\nx-amz-content-sha256:{digest}\nx-amz-date:{stamp}\n"
        signed = "host;x-amz-content-sha256;x-amz-date"
        canonical = "\n".join([self.command, self.path, "", headers, signed, digest])
        parts = [stamp[:8], "local", "s3", "aws4_request"]
        scope = "/".join(parts)
        string = "\n".join(["AWS4-HMAC-SHA256", stamp, scope, sha256(canonical.encode()).hexdigest()])
        key = b"AWS4synthetic"
        for part in parts:
            key = hmac.digest(key, part.encode(), "sha256")
        signature = hmac.digest(key, string.encode(), "sha256").hex()
        assert self.headers["Authorization"] == (
            f"AWS4-HMAC-SHA256 Credential=fixture/{scope}, SignedHeaders={signed}, Signature={signature}"
        )
        operations.append(self.command)
        status, reply = 200, b""
        if self.command == "PUT":
            objects[self.path] = body
        elif self.command == "DELETE":
            objects.pop(self.path, None)
            status = 204
        elif self.path in objects:
            reply = objects[self.path]
        else:
            status = 404
        self.send_response(status)
        self.send_header("Content-Length", str(len(reply)))
        self.end_headers()
        self.wfile.write(reply)

    do_GET = do_PUT = do_DELETE = handle_object


class Scanner(StreamRequestHandler):
    def handle(self):
        self.connection.settimeout(3)
        assert self.rfile.read(10) == b"zINSTREAM\0"
        data = bytearray()
        while size := int.from_bytes(self.rfile.read(4), "big"):
            data.extend(self.rfile.read(size))
        # Only accept the exact synthetic PDF produced in this temporary directory.
        if data == Path(tmp, "fixture.pdf").read_bytes():
            self.wfile.write(b"stream: OK\0")


def run(*args, **kwargs):
    subprocess.run(args, cwd=tmp, check=True, timeout=30, **kwargs)


report = next(Path("services/identity-service/target/surefire-reports").glob("TEST-*PolicyTest.xml"))
cp = ET.parse(report).find(".//property[@name='java.class.path']").get("value")
with TemporaryDirectory() as tmp, HTTPServer(("127.0.0.1", 0), Storage) as store, TCPServer(("127.0.0.1", 0), Scanner) as scanner:
    run("openssl", "req", "-x509", "-newkey", "rsa:2048", "-nodes", "-days", "1",
        "-subj", "/CN=localhost", "-addext", "subjectAltName=IP:127.0.0.1",
        "-keyout", "key.pem", "-out", "cert.pem", stderr=subprocess.DEVNULL)
    run("keytool", "-importcert", "-noprompt", "-keystore", "fixture.p12",
        "-storepass", "synthetic", "-file", "cert.pem")
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.load_cert_chain(Path(tmp,"cert.pem"), Path(tmp,"key.pem"))
    store.socket = tls.wrap_socket(store.socket, server_side=True)
    for server in (store, scanner):
        Thread(target=server.serve_forever, daemon=True).start()
    Path(tmp,"StorageProbe.java").write_text("""
package org.ecotrack.media;
public class StorageProbe {
 public static void main(String[] args)throws Exception{
  var store=new S3(args[0],"fixture","identity","local","fixture","synthetic");
  String key=java.util.UUID.randomUUID()+".private";
  byte[] data={1,2,3};
  store.put(key,data);
  if(!java.util.Arrays.equals(data,store.get(key)))throw new AssertionError();
  store.delete(key);
  try{store.get(key);throw new AssertionError();}catch(java.io.IOException missing){}
 }
}""")
    Path(tmp,"ReviewProbe.java").write_text("""
package org.ecotrack.identity;
public class ReviewProbe {
 public static void main(String[] args)throws Exception{
  try(var doc=new org.apache.pdfbox.pdmodel.PDDocument()){
   doc.addPage(new org.apache.pdfbox.pdmodel.PDPage());
   doc.save("fixture.pdf");
  }
  var bytes=java.nio.file.Files.readAllBytes(java.nio.file.Path.of("fixture.pdf"));
  var png=Documents.render(bytes,"application/pdf",1);
  if(javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(png))==null)throw new AssertionError();
  try{Documents.render(bytes,"application/pdf",2);throw new AssertionError();}
  catch(IllegalArgumentException expected){}
 }
}""")
    run("javac", "-cp", cp, "-d", ".", "StorageProbe.java", "ReviewProbe.java")
    run("java", "-cp", "." + os.pathsep + cp, "-Djavax.net.ssl.trustStore=fixture.p12",
        "-Djavax.net.ssl.trustStorePassword=synthetic", "org.ecotrack.media.StorageProbe",
        f"https://127.0.0.1:{store.server_port}")
    assert operations == ["PUT", "GET", "DELETE", "GET"] and not objects
    run("java", "-cp", "." + os.pathsep + cp, "org.ecotrack.identity.ReviewProbe",
        env=dict(os.environ, MEDIA_SCAN="clamd", MEDIA_CLAMD_PORT=str(scanner.server_address[1])))
    for server in (store, scanner):
        server.shutdown()
    print("Local signed storage round trip, missing object and scanned PDF page checks passed")
