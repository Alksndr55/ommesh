//! Shared `.omapp` v1 package validation/encode/decode, remote `catalog.json` parsing,
//! and SHA-256 verification for Web (WASM), Android/iOS (UniFFI), and Desktop.
//!
//! Matched 1-to-1 with `packages/miniapp-sdk/src/package.ts` and
//! `apps/web/src/lib/miniapps/remoteCatalog.ts`.

use std::collections::{BTreeMap, HashSet};

use serde::{Deserialize, Serialize};
use serde_json::Value;
use sha2::{Digest, Sha256};

/// Maximum accepted `.omapp` file size in bytes (512 KiB).
pub const MAX_OMAPP_BYTES: usize = 512 * 1024;

/// Reserved dev/sideload `appId` range (`0xFF00..=0xFFFF`).
pub const DEV_APP_ID_MIN: u16 = 0xff00;
pub const DEV_APP_ID_MAX: u16 = 0xffff;

/// Strict Content Security Policy injected into every mini-app sandbox iframe/WebView.
pub const SANDBOX_CSP: &str = "default-src 'none'; script-src 'unsafe-inline' blob:; style-src 'unsafe-inline'; img-src data: blob:; font-src data:; connect-src 'none'; form-action 'none'; frame-src 'none';";

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(untagged)]
pub enum LocalizedText {
    Plain(String),
    Map(BTreeMap<String, String>),
}

impl LocalizedText {
    pub fn pick(&self, locale: &str) -> String {
        match self {
            Self::Plain(s) => s.clone(),
            Self::Map(m) => {
                if let Some(v) = m.get(locale) {
                    return v.clone();
                }
                if let Some(v) = m.get("en") {
                    return v.clone();
                }
                if let Some(v) = m.get("ru") {
                    return v.clone();
                }
                m.values().next().cloned().unwrap_or_default()
            }
        }
    }

    pub fn is_non_empty(&self) -> bool {
        match self {
            Self::Plain(s) => !s.trim().is_empty(),
            Self::Map(m) => {
                m.get("en").is_some_and(|s| !s.trim().is_empty())
                    || m.get("ru").is_some_and(|s| !s.trim().is_empty())
            }
        }
    }
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum MiniAppScope {
    Standalone,
    P2p,
    Channel,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum MiniAppPermission {
    PeerData,
    Storage,
    Notifications,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MiniAppManifest {
    pub schema: u32,
    pub id: String,
    pub version: String,
    pub name: LocalizedText,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub description: Option<LocalizedText>,
    pub author: String,
    pub scope: MiniAppScope,
    pub app_id: u16,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub min_protocol: Option<u32>,
    pub permissions: Vec<MiniAppPermission>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct MiniAppPackage {
    pub format: String,
    pub manifest: MiniAppManifest,
    pub icon_svg: String,
    pub html: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub worker_js: Option<String>,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteCatalogItem {
    pub id: String,
    pub app_id: u16,
    pub version: String,
    pub name: LocalizedText,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub description: Option<LocalizedText>,
    pub author: String,
    pub scope: MiniAppScope,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub min_protocol: Option<u32>,
    pub permissions: Vec<MiniAppPermission>,
    pub verified: bool,
    pub size_bytes: usize,
    pub sha256: String,
    #[serde(skip_serializing_if = "Option::is_none")]
    pub icon_svg: Option<String>,
    pub file: String,
}

#[derive(Clone, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct RemoteCatalogDocument {
    pub schema: u32,
    pub updated_at: String,
    pub apps: Vec<RemoteCatalogItem>,
}

/// Computes lowercase hex SHA-256 of `bytes`.
pub fn sha256_hex(bytes: &[u8]) -> String {
    let digest = Sha256::digest(bytes);
    let mut out = String::with_capacity(64);
    for b in digest {
        use std::fmt::Write;
        let _ = write!(&mut out, "{b:02x}");
    }
    out
}

/// Returns true when `sha256_hex(bytes)` matches `expected_hex` (case-insensitive).
pub fn verify_sha256(bytes: &[u8], expected_hex: &str) -> bool {
    let expected = expected_hex.trim().to_ascii_lowercase();
    is_valid_sha256(&expected) && sha256_hex(bytes) == expected
}

/// Whether `app_id` lies in the developer sideloading range (`0xFF00..=0xFFFF`).
pub fn is_dev_app_id(app_id: u16) -> bool {
    (DEV_APP_ID_MIN..=DEV_APP_ID_MAX).contains(&app_id)
}

/// Resolves a localized string from a manifest with sensible fallback.
pub fn pick_text(text: Option<&LocalizedText>, locale: &str) -> String {
    text.map(|t| t.pick(locale)).unwrap_or_default()
}

/// Matches `^[a-z0-9][a-z0-9._-]{1,63}$`.
pub fn is_valid_id(id: &str) -> bool {
    let bytes = id.as_bytes();
    if !(2..=64).contains(&bytes.len()) {
        return false;
    }
    if !(bytes[0].is_ascii_lowercase() || bytes[0].is_ascii_digit()) {
        return false;
    }
    bytes[1..].iter().all(|&b| {
        b.is_ascii_lowercase() || b.is_ascii_digit() || matches!(b, b'.' | b'_' | b'-')
    })
}

/// Matches `^[a-z0-9][a-z0-9._-]{1,80}\.omapp$`.
pub fn is_valid_omapp_filename(file: &str) -> bool {
    let Some(stem) = file.strip_suffix(".omapp") else {
        return false;
    };
    let bytes = stem.as_bytes();
    if !(2..=81).contains(&bytes.len()) {
        return false;
    }
    if !(bytes[0].is_ascii_lowercase() || bytes[0].is_ascii_digit()) {
        return false;
    }
    bytes[1..].iter().all(|&b| {
        b.is_ascii_lowercase() || b.is_ascii_digit() || matches!(b, b'.' | b'_' | b'-')
    })
}

/// Matches `^[0-9a-f]{64}$`.
pub fn is_valid_sha256(hex: &str) -> bool {
    hex.len() == 64
        && hex
            .bytes()
            .all(|b| b.is_ascii_digit() || (b'a'..=b'f').contains(&b))
}

fn contains_script_tag(svg: &str) -> bool {
    let lower = svg.to_ascii_lowercase();
    let mut at = 0;
    while let Some(pos) = lower[at..].find("<script") {
        let next_idx = at + pos + 7;
        let next = lower.as_bytes().get(next_idx).copied();
        if next.is_none_or(|b| !(b.is_ascii_alphanumeric() || b == b'_')) {
            return true;
        }
        at = next_idx;
    }
    false
}

fn parse_localized_value(val: &Value) -> Option<LocalizedText> {
    match val {
        Value::String(s) if !s.trim().is_empty() => Some(LocalizedText::Plain(s.clone())),
        Value::Object(map) => {
            let mut out = BTreeMap::new();
            for (k, v) in map {
                if let Some(s) = v.as_str() {
                    out.insert(k.clone(), s.to_string());
                }
            }
            let lt = LocalizedText::Map(out);
            lt.is_non_empty().then_some(lt)
        }
        _ => None,
    }
}

fn parse_localized_any(val: &Value) -> Option<LocalizedText> {
    match val {
        Value::String(s) if !s.is_empty() => Some(LocalizedText::Plain(s.clone())),
        Value::Object(map) => {
            let mut out = BTreeMap::new();
            for (k, v) in map {
                if let Some(s) = v.as_str() {
                    out.insert(k.clone(), s.to_string());
                }
            }
            let lt = LocalizedText::Map(out);
            (!lt.pick("en").is_empty()).then_some(lt)
        }
        _ => None,
    }
}

/// Validates an untrusted manifest JSON value and returns an error message or `None` when valid.
pub fn validate_manifest(raw: &Value) -> Option<String> {
    let Some(obj) = raw.as_object() else {
        return Some("manifest must be an object".into());
    };
    if obj.get("schema").and_then(Value::as_u64) != Some(1) {
        return Some("unsupported manifest schema (expected 1)".into());
    }
    let Some(id) = obj.get("id").and_then(Value::as_str) else {
        return Some("invalid manifest id".into());
    };
    if !is_valid_id(id) {
        return Some("invalid manifest id".into());
    }
    let Some(version) = obj.get("version").and_then(Value::as_str) else {
        return Some("invalid manifest version".into());
    };
    if version.trim().is_empty() || version.len() > 32 {
        return Some("invalid manifest version".into());
    }
    let Some(scope) = obj.get("scope").and_then(Value::as_str) else {
        return Some("invalid manifest scope".into());
    };
    if !matches!(scope, "standalone" | "p2p" | "channel") {
        return Some("invalid manifest scope".into());
    }
    let app_id = match obj.get("appId") {
        Some(Value::Number(n)) => n.as_u64().filter(|&v| v <= 0xffff),
        _ => None,
    };
    let Some(app_id) = app_id else {
        return Some("appId must be 0..65535".into());
    };
    if scope == "p2p" && app_id == 0 {
        return Some("p2p mini-apps must declare a non-zero appId".into());
    }
    if scope == "standalone" && app_id != 0 {
        return Some("standalone mini-apps must use appId 0".into());
    }
    if obj.get("name").and_then(parse_localized_any).is_none() {
        return Some("manifest name is required".into());
    }
    let Some(author) = obj.get("author").and_then(Value::as_str) else {
        return Some("manifest author is required".into());
    };
    if author.trim().is_empty() {
        return Some("manifest author is required".into());
    }
    let Some(perms) = obj.get("permissions").and_then(Value::as_array) else {
        return Some("invalid permissions list".into());
    };
    if perms.iter().any(|p| {
        !matches!(
            p.as_str(),
            Some("peerData" | "storage" | "notifications")
        )
    }) {
        return Some("invalid permissions list".into());
    }
    None
}

/// Parses and validates a `.omapp` v1 bundle from UTF-8 JSON bytes.
pub fn decode_omapp(bytes: &[u8]) -> Result<MiniAppPackage, String> {
    if bytes.len() > MAX_OMAPP_BYTES {
        return Err(format!("mini-app bundle exceeds {MAX_OMAPP_BYTES} bytes"));
    }
    let raw: Value = serde_json::from_slice(bytes).map_err(|e| format!("invalid json: {e}"))?;
    let Some(obj) = raw.as_object() else {
        return Err("unsupported .omapp package format".into());
    };
    if obj.get("format").and_then(Value::as_str) != Some("omapp-v1") {
        return Err("unsupported .omapp package format".into());
    }
    let manifest_val = obj.get("manifest").unwrap_or(&Value::Null);
    if let Some(err) = validate_manifest(manifest_val) {
        return Err(format!("invalid manifest: {err}"));
    }
    let Some(html) = obj.get("html").and_then(Value::as_str) else {
        return Err("mini-app package has no html entry".into());
    };
    if html.trim().is_empty() {
        return Err("mini-app package has no html entry".into());
    }
    let Some(icon_svg) = obj.get("iconSvg").and_then(Value::as_str) else {
        return Err("mini-app package has no valid iconSvg".into());
    };
    if !icon_svg.contains("<svg") {
        return Err("mini-app package has no valid iconSvg".into());
    }
    if let Some(w) = obj.get("workerJs") {
        if !w.is_string() {
            return Err("workerJs must be a string".into());
        }
    }
    serde_json::from_value::<MiniAppPackage>(raw).map_err(|e| format!("invalid .omapp package: {e}"))
}

/// Serializes and validates a `MiniAppPackage` to `.omapp` UTF-8 JSON bytes.
pub fn encode_omapp(pkg: &MiniAppPackage) -> Result<Vec<u8>, String> {
    let manifest_val =
        serde_json::to_value(&pkg.manifest).map_err(|e| format!("invalid mini-app manifest: {e}"))?;
    if let Some(err) = validate_manifest(&manifest_val) {
        return Err(format!("invalid mini-app manifest: {err}"));
    }
    let bytes = serde_json::to_vec(pkg).map_err(|e| format!("serialize error: {e}"))?;
    if bytes.len() > MAX_OMAPP_BYTES {
        return Err(format!(
            "mini-app bundle is {} bytes; max is {MAX_OMAPP_BYTES}",
            bytes.len()
        ));
    }
    Ok(bytes)
}

/// Validates and sanitizes an untrusted remote `catalog.json` payload. Returns `None` if malformed.
pub fn parse_remote_catalog(raw: &Value) -> Option<RemoteCatalogDocument> {
    let doc = raw.as_object()?;
    if doc.get("schema").and_then(Value::as_u64) != Some(1) {
        return None;
    }
    let raw_apps = doc.get("apps")?.as_array()?;

    let mut apps = Vec::new();
    let mut seen_ids: HashSet<String> = HashSet::new();
    let mut seen_app_ids: HashSet<u16> = HashSet::new();

    for item in raw_apps {
        let Some(o) = item.as_object() else { continue };
        let id = o.get("id").and_then(Value::as_str).unwrap_or("");
        let app_id_u64 = match o.get("appId") {
            Some(Value::Number(n)) => n.as_u64(),
            _ => None,
        };
        let Some(app_id_u64) = app_id_u64 else {
            continue;
        };
        if app_id_u64 > 0xffff {
            continue;
        }
        let app_id = app_id_u64 as u16;
        let version = o.get("version").and_then(Value::as_str).unwrap_or("").trim();
        let author = o.get("author").and_then(Value::as_str).unwrap_or("").trim();
        let scope = match o.get("scope").and_then(Value::as_str) {
            Some("standalone") => MiniAppScope::Standalone,
            Some("p2p") => MiniAppScope::P2p,
            Some("channel") => MiniAppScope::Channel,
            _ => continue,
        };
        let file = o.get("file").and_then(Value::as_str).unwrap_or("");
        let sha256 = o
            .get("sha256")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_ascii_lowercase();
        let size_bytes = match o.get("sizeBytes").and_then(Value::as_u64) {
            Some(v) if v > 0 && (v as usize) <= MAX_OMAPP_BYTES => v as usize,
            _ => continue,
        };

        if !is_valid_id(id) || seen_ids.contains(id) {
            continue;
        }
        if scope == MiniAppScope::P2p && app_id == 0 {
            continue;
        }
        if scope == MiniAppScope::Standalone && app_id != 0 {
            continue;
        }
        if app_id != 0 && seen_app_ids.contains(&app_id) {
            continue;
        }
        if version.is_empty() || version.len() > 32 || author.is_empty() {
            continue;
        }
        let Some(name) = o.get("name").and_then(parse_localized_value) else {
            continue;
        };
        if !is_valid_omapp_filename(file) || !is_valid_sha256(&sha256) {
            continue;
        }
        let Some(raw_perms) = o.get("permissions").and_then(Value::as_array) else {
            continue;
        };
        let mut permissions = Vec::with_capacity(raw_perms.len());
        let mut perms_ok = true;
        for p in raw_perms {
            match p.as_str() {
                Some("peerData") => permissions.push(MiniAppPermission::PeerData),
                Some("storage") => permissions.push(MiniAppPermission::Storage),
                Some("notifications") => permissions.push(MiniAppPermission::Notifications),
                _ => {
                    perms_ok = false;
                    break;
                }
            }
        }
        if !perms_ok {
            continue;
        }

        let description = o.get("description").and_then(parse_localized_value);
        let raw_icon = o.get("iconSvg").and_then(Value::as_str).unwrap_or("").trim();
        let icon_svg = (raw_icon.contains("<svg") && !contains_script_tag(raw_icon))
            .then(|| raw_icon.to_string());
        let min_protocol = o
            .get("minProtocol")
            .and_then(Value::as_u64)
            .and_then(|v| u32::try_from(v).ok());
        let verified = o.get("verified").and_then(Value::as_bool).unwrap_or(false);

        seen_ids.insert(id.to_string());
        if app_id != 0 {
            seen_app_ids.insert(app_id);
        }
        apps.push(RemoteCatalogItem {
            id: id.to_string(),
            app_id,
            version: version.to_string(),
            name,
            description,
            author: author.to_string(),
            scope,
            min_protocol,
            permissions,
            verified,
            size_bytes,
            sha256,
            icon_svg,
            file: file.to_string(),
        });
    }

    Some(RemoteCatalogDocument {
        schema: 1,
        updated_at: doc
            .get("updatedAt")
            .and_then(Value::as_str)
            .unwrap_or("")
            .to_string(),
        apps,
    })
}

/// Parses a remote `catalog.json` string directly.
pub fn parse_remote_catalog_json(json: &str) -> Option<RemoteCatalogDocument> {
    let val: Value = serde_json::from_str(json).ok()?;
    parse_remote_catalog(&val)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn sha256_and_omapp_roundtrip() {
        assert_eq!(
            sha256_hex(b"abc"),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
        assert!(verify_sha256(
            b"abc",
            "BA7816BF8F01CFEA414140DE5DAE2223B00361A396177A9CB410FF61F20015AD"
        ));

        let pkg = MiniAppPackage {
            format: "omapp-v1".into(),
            manifest: MiniAppManifest {
                schema: 1,
                id: "battleship".into(),
                version: "1.2.0".into(),
                name: LocalizedText::Plain("Battleship".into()),
                description: None,
                author: "Ommesh".into(),
                scope: MiniAppScope::P2p,
                app_id: 2,
                min_protocol: Some(3),
                permissions: vec![MiniAppPermission::PeerData],
            },
            icon_svg: "<svg></svg>".into(),
            html: "<html></html>".into(),
            worker_js: None,
        };
        let bytes = encode_omapp(&pkg).unwrap();
        let decoded = decode_omapp(&bytes).unwrap();
        assert_eq!(decoded, pkg);
        assert!(is_dev_app_id(0xff01));
        assert!(!is_dev_app_id(2));
    }

    #[test]
    fn remote_catalog_filters_invalid_and_script_icons() {
        let json = serde_json::json!({
            "schema": 1,
            "updatedAt": "2026-04-01T00:00:00Z",
            "apps": [
                {
                    "id": "battleship",
                    "appId": 2,
                    "version": "1.2.0",
                    "name": { "en": "Battleship", "ru": "Морской бой" },
                    "author": "Ommesh",
                    "scope": "p2p",
                    "permissions": ["peerData"],
                    "verified": true,
                    "sizeBytes": 12345,
                    "sha256": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
                    "iconSvg": "<svg><script>alert(1)</script></svg>",
                    "file": "battleship.omapp"
                },
                {
                    "id": "battleship",
                    "appId": 3,
                    "version": "1.0.0",
                    "name": "Duplicate",
                    "author": "X",
                    "scope": "p2p",
                    "permissions": [],
                    "verified": false,
                    "sizeBytes": 100,
                    "sha256": "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb",
                    "file": "dup.omapp"
                }
            ]
        });
        let doc = parse_remote_catalog(&json).unwrap();
        assert_eq!(doc.apps.len(), 1);
        assert_eq!(doc.apps[0].id, "battleship");
        assert_eq!(doc.apps[0].icon_svg, None);
    }
}
