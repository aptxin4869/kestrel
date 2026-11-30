import { createServer } from "node:http";
import { appendFileSync, writeFileSync } from "node:fs";

const [captureFile, portFile] = process.argv.slice(2);
if (!captureFile || !portFile) throw new Error("capture and port paths are required");

const server = createServer(async (request, response) => {
  if (request.method === "GET" && request.url === "/health") {
    response.writeHead(200).end("ok");
    return;
  }
  if (request.method !== "POST" || !/^\/bottest-token\/sendMessage$/.test(request.url ?? "")) {
    response.writeHead(404).end();
    return;
  }
  let body = "";
  for await (const chunk of request) body += chunk;
  try {
    const payload = JSON.parse(body);
    appendFileSync(captureFile, JSON.stringify(payload) + "\n", { mode: 0o600 });
    response.writeHead(200, { "Content-Type": "application/json" }).end('{"ok":true,"result":{}}');
  } catch {
    response.writeHead(400).end();
  }
});
server.listen(0, "0.0.0.0", () => writeFileSync(portFile, String(server.address().port), { mode: 0o600 }));
