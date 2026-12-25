import test from "node:test";
import assert from "node:assert/strict";
import worker from "./worker.js";

const deviceId = "123e4567-e89b-12d3-a456-426614174000";

function makeEnv({ authorized = false } = {}) {
  return {
    USERS_DB: {
      prepare(sql) {
        return {
          bind() {
            return {
              async first() {
                if (authorized && sql.includes("google_login_handoffs")) {
                  return { id_hash: "active-session" };
                }
                return null;
              },
              async run() {
                return { meta: { changes: 1 } };
              },
              async all() {
                return { results: [] };
              }
            };
          }
        };
      }
    }
  };
}

test("Google status rejects requests without a JARVIS session", async () => {
  const response = await worker.fetch(
    new Request("https://jarvis-auth-api.test/google/status?device_id=" + deviceId),
    makeEnv()
  );
  assert.equal(response.status, 401);
});

test("Google disconnect rejects requests without a JARVIS session", async () => {
  const response = await worker.fetch(
    new Request("https://jarvis-auth-api.test/google/disconnect?device_id=" + deviceId, { method: "DELETE" }),
    makeEnv()
  );
  assert.equal(response.status, 401);
});

test("Google status rejects an invalid JARVIS session", async () => {
  const response = await worker.fetch(
    new Request("https://jarvis-auth-api.test/google/status?device_id=" + deviceId, {
      headers: { Authorization: "Bearer invalid-session" }
    }),
    makeEnv()
  );
  assert.equal(response.status, 401);
});

test("Google status works with a session linked to the device", async () => {
  const response = await worker.fetch(
    new Request("https://jarvis-auth-api.test/google/status?device_id=" + deviceId, {
      headers: { Authorization: "Bearer valid-session" }
    }),
    makeEnv({ authorized: true })
  );
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.success, true);
  assert.equal(body.connected, false);
});

test("Google disconnect works with a session linked to the device", async () => {
  const response = await worker.fetch(
    new Request("https://jarvis-auth-api.test/google/disconnect?device_id=" + deviceId, {
      method: "DELETE",
      headers: { Authorization: "Bearer valid-session" }
    }),
    makeEnv({ authorized: true })
  );
  assert.equal(response.status, 200);
  const body = await response.json();
  assert.equal(body.success, true);
  assert.equal(body.connected, false);
});

test("repeated failed sign-ins are rate limited by client IP", async () => {
  const buckets = new Map();
  const env = {
    USERS_DB: {
      prepare(sql) {
        return {
          bind(...args) {
            return {
              async first() {
                if (sql.includes("FROM auth_rate_limits")) return buckets.get(args[0]) || null;
                if (sql.includes("FROM users")) return null;
                return null;
              },
              async run() {
                if (sql.startsWith("INSERT INTO auth_rate_limits")) {
                  buckets.set(args[0], {
                    attempts: args[1],
                    window_start: args[2],
                    blocked_until: args[3]
                  });
                } else if (sql.startsWith("DELETE FROM auth_rate_limits")) {
                  buckets.delete(args[0]);
                }
                return { meta: { changes: 1 } };
              },
              async all() { return { results: [] }; }
            };
          }
        };
      }
    }
  };

  for (let i = 0; i < 8; i++) {
    const response = await worker.fetch(
      new Request("https://jarvis-auth-api.test/auth/login", {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "CF-Connecting-IP": "203.0.113.10"
        },
        body: JSON.stringify({ email: "unknown@example.com", password: "wrong-password" })
      }),
      env
    );
    assert.equal(response.status, 401);
  }

  const blocked = await worker.fetch(
    new Request("https://jarvis-auth-api.test/auth/login", {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "CF-Connecting-IP": "203.0.113.10"
      },
      body: JSON.stringify({ email: "unknown@example.com", password: "wrong-password" })
    }),
    env
  );
  assert.equal(blocked.status, 429);
});

test("realtime session accepts an API key supplied by Android settings", async () => {
  const env = {
    USERS_DB: {
      prepare() {
        return {
          bind() {
            return {
              async first() {
                return { id: "user-1", email: "user@example.com", display_name: "JARVIS User" };
              }
            };
          }
        };
      }
    }
  };

  const originalFetch = globalThis.fetch;
  globalThis.fetch = async (url, options) => {
    assert.equal(String(url), "https://api.openai.com/v1/live/sessions");
    assert.equal(options.headers.Authorization, "Bearer test-openai-key");
    return new Response(JSON.stringify({
      session: { id: "session-1" },
      transport: { sdp: "answer-sdp" }
    }), { status: 200, headers: { "Content-Type": "application/json" } });
  };

  try {
    const response = await worker.fetch(
      new Request("https://jarvis-auth-api.test/live/session", {
        method: "POST",
        headers: {
          "Authorization": "Bearer valid-jarvis-session",
          "Content-Type": "application/json"
        },
        body: JSON.stringify({ sdp: "offer-sdp", openai_api_key: "test-openai-key" })
      }),
      env
    );
    assert.equal(response.status, 201);
    const body = await response.json();
    assert.equal(body.success, true);
    assert.equal(body.transport.sdp, "answer-sdp");
  } finally {
    globalThis.fetch = originalFetch;
  }
});
