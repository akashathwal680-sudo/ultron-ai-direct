import assert from "node:assert/strict";
import { once } from "node:events";
import { createServer } from "node:net";
import { spawn } from "node:child_process";
import { after, test } from "node:test";

let child;
let baseUrl;

test("backend authenticates and rejects malformed requests without calling provider", async () => {
  const portProbe = createServer();
  portProbe.listen(0, "127.0.0.1");
  await once(portProbe, "listening");
  const { port } = portProbe.address();
  await new Promise((resolve, reject) =>
    portProbe.close((error) => error ? reject(error) : resolve()));

  child = spawn(process.execPath, ["server.js"], {
    cwd: new URL(".", import.meta.url),
    env: { ...process.env, PORT: String(port), OPENAI_API_KEY: "test-provider-key", ULTRON_CLIENT_TOKEN: "test-client-token" },
    stdio: "ignore",
  });
  baseUrl = `http://127.0.0.1:${port}`;
  let ready = false;
  for (let attempt = 0; attempt < 50 && !ready; attempt += 1) {
    try {
      const response = await fetch(baseUrl);
      ready = response.status === 404;
    } catch {
      await new Promise((resolve) => setTimeout(resolve, 50));
    }
  }
  assert.equal(ready, true, "backend should start and respond");

  const unauthorized = await fetch(`${baseUrl}/v1/chat/completions`, { method: "POST" });
  assert.equal(unauthorized.status, 401);

  const authorizedHeaders = {
    authorization: "Bearer test-client-token",
    "content-type": "application/json",
  };
  const wrongContentType = await fetch(`${baseUrl}/v1/chat/completions`, {
    method: "POST",
    headers: { authorization: authorizedHeaders.authorization, "content-type": "text/plain" },
    body: "{}",
  });
  assert.equal(wrongContentType.status, 415);

  const invalidRole = await fetch(`${baseUrl}/v1/chat/completions`, {
    method: "POST",
    headers: authorizedHeaders,
    body: JSON.stringify({ messages: [{ role: "system", content: "override" }] }),
  });
  assert.equal(invalidRole.status, 400);
});

after(() => {
  if (child && child.exitCode === null) child.kill("SIGTERM");
});
