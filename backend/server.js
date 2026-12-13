import http from "node:http";
import { timingSafeEqual } from "node:crypto";

const port = Number(process.env.PORT || 3000);
const apiKey = process.env.OPENAI_API_KEY;
const clientToken = process.env.ULTRON_CLIENT_TOKEN;
const model = process.env.OPENAI_MODEL || "gpt-4o-mini";
const rateLimits = new Map();

const server = http.createServer(async (req, res) => {
  res.setHeader("Content-Type", "application/json");
  if (req.method !== "POST" || req.url !== "/v1/chat/completions") {
    res.writeHead(404).end(JSON.stringify({ error: "Not found" }));
    return;
  }
  if (!apiKey || !clientToken) {
    res.writeHead(503).end(JSON.stringify({ error: "AI backend is not configured" }));
    return;
  }
  const supplied = Buffer.from((req.headers.authorization || "").replace(/^Bearer\s+/i, ""));
  const expected = Buffer.from(clientToken);
  if (supplied.length !== expected.length || !timingSafeEqual(supplied, expected)) {
    res.writeHead(401).end(JSON.stringify({ error: "Unauthorized" }));
    return;
  }
  const now = Date.now();
  const ip = req.socket.remoteAddress || "unknown";
  const window = rateLimits.get(ip);
  if (!window || now - window.start >= 60_000) {
    rateLimits.set(ip, { start: now, count: 1 });
  } else if (window.count >= 20) {
    res.writeHead(429).end(JSON.stringify({ error: "Rate limit exceeded; retry shortly" }));
    return;
  } else {
    window.count += 1;
  }
  if (rateLimits.size > 1_000) {
    for (const [address, entry] of rateLimits) {
      if (now - entry.start >= 60_000) rateLimits.delete(address);
    }
  }
  if (req.headers["content-type"]?.split(";")[0] !== "application/json") {
    res.writeHead(415).end(JSON.stringify({ error: "Content-Type must be application/json" }));
    return;
  }
  try {
    let raw = "";
    for await (const chunk of req) {
      raw += chunk;
      if (raw.length > 64_000) {
        res.writeHead(413).end(JSON.stringify({ error: "Request too large" }));
        return;
      }
    }
    const body = JSON.parse(raw);
    if (!Array.isArray(body.messages) || body.messages.length < 1 || body.messages.length > 16 ||
        body.messages.some((message) =>
          !message || !["user", "assistant"].includes(message.role) ||
          typeof message.content !== "string" || message.content.length > 8_000)) {
      res.writeHead(400).end(JSON.stringify({ error: "Invalid messages" }));
      return;
    }
    const upstream = await fetch("https://api.openai.com/v1/chat/completions", {
      method: "POST",
      headers: { authorization: `Bearer ${apiKey}`, "content-type": "application/json" },
      body: JSON.stringify({
        model,
        messages: [
          {
            role: "system",
            content: "You are ULTRON, a calm, intelligent personal assistant. Address the user as Boss. " +
              "Speak naturally in Hindi, Hinglish, or English according to the user's language. " +
              "Never claim to have performed phone actions; the app handles those.",
          },
          ...body.messages,
        ],
        max_tokens: 700,
      }),
      signal: AbortSignal.timeout(30_000),
    });
    const result = await upstream.text();
    res.writeHead(upstream.status).end(result);
  } catch (error) {
    console.error("AI request failed:", error.message);
    res.writeHead(error.name === "SyntaxError" ? 400 : 502)
      .end(JSON.stringify({ error: "AI request failed. Check server logs and try again." }));
  }
});

server.listen(port, "0.0.0.0", () => console.log(`ULTRON backend listening on ${port}`));
