import test from "node:test";
import assert from "node:assert/strict";
import worker from "./worker.js";

test("authenticated TTS v2 rejects missing JARVIS session", async () => {
  const response = await worker.fetch(
    new Request("https://jarvis-ai-brain.test/tts/v2", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ text: "Hello" })
    }),
    {}
  );
  assert.equal(response.status, 401);
  const body = await response.json();
  assert.equal(body.success, false);
});
