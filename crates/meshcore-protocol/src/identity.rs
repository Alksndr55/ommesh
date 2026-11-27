//! Radio identity keys (orlp/ed25519 64-byte expanded private keys).

use curve25519_dalek::{EdwardsPoint, Scalar};
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha512};

use crate::bytes::ProtocolError;

#[derive(Clone, Copy, Debug, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub enum PrivateKeyFault {
    Shape,
    Prefix,
}

/// The public key of a 64-byte MeshCore private key (`ed25519_derive_pub`).
pub fn public_key_of(private_key: &[u8]) -> Result<[u8; 32], ProtocolError> {
    if private_key.len() != 64 {
        return Err(ProtocolError(format!(
            "a private key is 64 bytes, got {}",
            private_key.len()
        )));
    }
    let mut scalar_bytes = [0u8; 32];
    scalar_bytes.copy_from_slice(&private_key[..32]);
    let scalar = Scalar::from_bytes_mod_order(scalar_bytes);
    Ok(EdwardsPoint::mul_base(&scalar).compress().to_bytes())
}

/// Deterministic signature of `message` with a 64-byte orlp/ed25519 private key.
pub fn sign_with(private_key: &[u8], message: &[u8]) -> Result<[u8; 64], ProtocolError> {
    if private_key.len() != 64 {
        return Err(ProtocolError(format!(
            "a private key is 64 bytes, got {}",
            private_key.len()
        )));
    }
    let pub_key = public_key_of(private_key)?;

    let mut r_hasher = Sha512::new();
    r_hasher.update(&private_key[32..64]);
    r_hasher.update(message);
    let r_digest: [u8; 64] = r_hasher.finalize().into();
    let r = Scalar::from_bytes_mod_order_wide(&r_digest);

    let point = EdwardsPoint::mul_base(&r).compress().to_bytes();

    let mut k_hasher = Sha512::new();
    k_hasher.update(point);
    k_hasher.update(pub_key);
    k_hasher.update(message);
    let k_digest: [u8; 64] = k_hasher.finalize().into();
    let k = Scalar::from_bytes_mod_order_wide(&k_digest);

    let mut a_bytes = [0u8; 32];
    a_bytes.copy_from_slice(&private_key[..32]);
    let a = Scalar::from_bytes_mod_order(a_bytes);
    let s = r + k * a;

    let mut out = [0u8; 64];
    out[..32].copy_from_slice(&point);
    out[32..64].copy_from_slice(s.as_bytes());
    Ok(out)
}

/// Validates a 64-byte private key as `LocalIdentity::validatePrivateKey` does.
pub fn private_key_fault(private_key: &[u8]) -> Option<PrivateKeyFault> {
    if private_key.len() != 64 {
        return Some(PrivateKeyFault::Shape);
    }
    let first = private_key[0];
    let last = private_key[31];
    if (first & 7) != 0 || (last & 0x80) != 0 || (last & 0x40) == 0 {
        return Some(PrivateKeyFault::Shape);
    }
    let lead = public_key_of(private_key).ok()?[0];
    if lead == 0x00 || lead == 0xff {
        Some(PrivateKeyFault::Prefix)
    } else {
        None
    }
}
