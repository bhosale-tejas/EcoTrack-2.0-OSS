// Local Compose preview. No generic upstream proxy or credential forwarding.
import { createServer } from "node:http";
import { readFile } from "node:fs/promises";
const types = { js: "text/javascript", css: "text/css", html: "text/html" };
createServer(async (req, res) => {
  res.setHeader("X-Content-Type-Options", "nosniff");
  if (req.method !== "GET") return res.writeHead(405).end();
  const path = req.url;
  if (path === "/api/foundation/ping") {
    try {
      const r = await fetch("http://gateway:8080/api/foundation/ping", {
        signal: AbortSignal.timeout(4500),
      });
      if (!r.ok) throw Error();
      const body = await r.text();
      return res
        .writeHead(200, {
          "Content-Type": "application/json",
          "Cache-Control": "no-store",
          "X-Correlation-ID": r.headers.get("X-Correlation-ID") || "",
        })
        .end(body);
    } catch {
      return res.writeHead(503).end();
    }
  }
  const file = ["/", "/citizen", "/worker", "/seller", "/admin"].includes(path)
    ? "/index.html"
    : path;
  if (file !== "/index.html" && !/^\/assets\/[\w-]+\.(js|css)$/.test(file))
    return res.writeHead(404).end();
  try {
    const body = await readFile("dist" + file);
    res
      .writeHead(200, { "Content-Type": types[file.split(".").pop()] })
      .end(body);
  } catch {
    res.writeHead(404).end();
  }
}).listen(5173, "0.0.0.0");
