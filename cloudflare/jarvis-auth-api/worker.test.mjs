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
