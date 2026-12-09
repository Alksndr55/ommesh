//! Migration of the first Android session DB: read the committed SQLite snapshot,
//! including its WAL, instead of moving a DB and its sidecars one at a time.
use rusqlite::{Connection, OpenFlags, OptionalExtension};
use std::fs;
use std::path::Path;

fn read_only(path: &Path) -> rusqlite::Result<Connection> {
    Connection::open_with_flags(path, OpenFlags::SQLITE_OPEN_READ_ONLY)
}

/// No Session constructor here: it would initialize or upgrade an unreadable source.
#[uniffi::export]
fn legacy_session_owner(source: String) -> Option<String> {
    let c = read_only(Path::new(&source)).ok()?;
    for (table, sql) in [
        ("session_meta", "SELECT meta_json FROM session_meta WHERE id=1"),
        ("session_state", "SELECT snapshot_json FROM session_state WHERE id=1"),
    ] {
        let exists: bool = c.query_row("SELECT EXISTS(SELECT 1 FROM sqlite_master WHERE type='table' AND name=?1)", [table], |r| r.get(0)).ok()?;
        if !exists { continue; }
        let raw: Option<String> = c.query_row(sql, [], |r| r.get(0)).optional().ok()?;
        let Some(raw) = raw else { continue };
        let json: serde_json::Value = serde_json::from_str(&raw).ok()?;
        if let Some(key) = json.pointer("/selfInfo/publicKey").and_then(|v| v.as_str()) {
            return (key.len() == 64 && key.bytes().all(|c| c.is_ascii_hexdigit()))
                .then(|| key.to_ascii_lowercase());
        }
    }
    None
}

/// Caller owns 'stage', a fresh, empty file in the destination directory. The source
/// must have no application writers; readers may keep WAL data uncheckpointed.
#[uniffi::export]
fn publish_legacy_session_copy(source: String, stage: String, destination: String) -> bool {
    publish(Path::new(&source), Path::new(&stage), Path::new(&destination)).is_ok()
}

fn publish(source: &Path, stage: &Path, dest: &Path) -> Result<(), Box<dyn std::error::Error>> {
    if stage.parent() != dest.parent() || stage == dest || fs::metadata(stage)?.len() != 0 ||
        dest.try_exists()? {
        return Err("destination is not fresh".into());
    }
    for suffix in ["-wal", "-shm", "-journal"] {
        let mut path = dest.as_os_str().to_os_string();
        path.push(suffix);
        if Path::new(&path).try_exists()? { return Err("target has existing sidecars".into()); }
    }
    let source = read_only(source)?;
    // VACUUM INTO is a consistent, standalone copy of a committed transaction,
    // including WAL pages. Message order is the declared INTEGER PRIMARY KEY (seq).
    source.execute("VACUUM INTO ?1", [stage.to_str().ok_or("invalid path")?])?;
    {
        let verified = read_only(stage)?;
        let check: String = verified.query_row("PRAGMA quick_check", [], |r| r.get(0))?;
        if check != "ok" { return Err("snapshot failed integrity check".into()); }
    }
    fs::OpenOptions::new().read(true).write(true).open(stage)?.sync_all()?;
    // No-replace publication on the same filesystem; stale or competing targets
    // are never overwritten. On any failure Kotlin retains the legacy source.
    fs::hard_link(stage, dest)?;
    #[cfg(unix)]
    {
        let parent = fs::File::open(dest.parent().ok_or("missing directory")?);
        if let Err(e) = parent.and_then(|f| f.sync_all()) {
            fs::remove_file(dest)?;
            return Err(e.into());
        }
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn published_copy_includes_live_wal_and_never_replaces_existing_file() {
        let dir = crate::store::scratch("legacy-session-copy");
        fs::create_dir(&dir).unwrap();
        let base = Path::new(&dir);
        let source = base.join("old.db");
        let primary = Connection::open(&source).unwrap();
        primary.execute_batch("PRAGMA journal_mode=WAL; PRAGMA wal_autocheckpoint=0; CREATE TABLE messages(seq INTEGER PRIMARY KEY, text TEXT); INSERT INTO messages VALUES(17,'demo');").unwrap();
        assert!(base.join("old.db-wal").is_file());
        let target = base.join("new.db");
        let stage = base.join("stage");
        fs::File::create(&stage).unwrap();
        publish(&source, &stage, &target).unwrap();
        let row: String = read_only(&target).unwrap().query_row("SELECT text FROM messages WHERE seq=17", [], |r| r.get(0)).unwrap();
        assert_eq!(row, "demo");
        let other_stage = base.join("other-stage");
        fs::File::create(&other_stage).unwrap();
        assert!(publish(&source, &other_stage, &target).is_err());
        assert_eq!(read_only(&source).unwrap().query_row("SELECT count(*) FROM messages", [], |r| r.get::<_, i64>(0)).unwrap(), 1);
    }
}
