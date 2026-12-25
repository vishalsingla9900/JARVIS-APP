from pathlib import Path
import sqlite3

root = Path(__file__).resolve().parent
db = sqlite3.connect(":memory:")
db.execute("PRAGMA foreign_keys = ON")

migrations = sorted((root / "migrations").glob("*.sql"))
assert migrations, "No D1 migrations found"

for _ in range(2):
    for migration in migrations:
        db.executescript(migration.read_text(encoding="utf-8"))

tables = {
    row[0]
    for row in db.execute("SELECT name FROM sqlite_master WHERE type='table'")
}
required = {
    "users",
    "sessions",
    "user_profiles",
    "verified_emails",
    "email_challenges",
    "auth_rate_limits",
    "google_oauth_states",
    "google_connections",
    "google_login_handoffs",
    "conversation_sessions",
    "conversation_messages",
}
missing = required - tables
assert not missing, f"Missing tables after migrations: {sorted(missing)}"

db.execute(
    "INSERT INTO users(id,email,display_name,password_hash,password_salt,created_at,updated_at) "
    "VALUES(?,?,?,?,?,?,?)",
    ("user-1", "test@example.com", "Test", "", "", 1, 1),
)
db.execute(
    "INSERT INTO sessions(id_hash,user_id,created_at,expires_at,last_seen_at) "
    "VALUES(?,?,?,?,?)",
    ("session-1", "user-1", 1, 999, 1),
)
db.execute(
    "INSERT INTO conversation_sessions(id,user_id,created_at,updated_at) "
    "VALUES(?,?,?,?)",
    ("chat-1", "user-1", 1, 1),
)
db.execute(
    "INSERT INTO conversation_messages(id,session_id,user_id,sequence,role,content,created_at) "
    "VALUES(?,?,?,?,?,?,?)",
    ("message-1", "chat-1", "user-1", 0, "user", "hello", 1),
)
assert db.execute("SELECT COUNT(*) FROM conversation_messages").fetchone()[0] == 1

db.execute("DELETE FROM users WHERE id='user-1'")
assert db.execute("SELECT COUNT(*) FROM sessions").fetchone()[0] == 0
assert db.execute("SELECT COUNT(*) FROM conversation_sessions").fetchone()[0] == 0
assert db.execute("SELECT COUNT(*) FROM conversation_messages").fetchone()[0] == 0

print("D1 migration checks passed: schema, idempotence, and foreign-key cascades.")
