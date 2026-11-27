//! Byte-stream framing of the USB serial and TCP links.
//!
//! App -> radio: `'<'`, length as two little-endian bytes, payload.
//! Radio -> app: `'>'`, the same.

use crate::bytes::ProtocolError;
use crate::codes::MAX_FRAME_SIZE;

const APP_TO_RADIO: u8 = 0x3c; // '<'
const RADIO_TO_APP: u8 = 0x3e; // '>'
const PARTIAL_FRAME_TIMEOUT_MS: i64 = 1000;

pub fn frame_for_stream(payload: &[u8]) -> Result<Vec<u8>, ProtocolError> {
    if payload.len() > MAX_FRAME_SIZE {
        return Err(ProtocolError(format!(
            "frame of {} bytes exceeds the radio's {MAX_FRAME_SIZE}",
            payload.len()
        )));
    }
    let mut out = Vec::with_capacity(3 + payload.len());
    out.push(APP_TO_RADIO);
    out.push((payload.len() & 0xff) as u8);
    out.push((payload.len() >> 8) as u8);
    out.extend_from_slice(payload);
    Ok(out)
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
enum State {
    Idle,
    Len1,
    Len2,
    Body,
}

#[derive(Clone, Debug)]
pub struct StreamFrameDecoder {
    state: State,
    length: usize,
    body: Vec<u8>,
    last_chunk_at: i64,
}

impl Default for StreamFrameDecoder {
    fn default() -> Self {
        Self::new()
    }
}

impl StreamFrameDecoder {
    pub fn new() -> Self {
        Self {
            state: State::Idle,
            length: 0,
            body: Vec::new(),
            last_chunk_at: 0,
        }
    }

    /// Feeds a chunk and returns every complete frame it finished.
    pub fn push(&mut self, chunk: &[u8], now_ms: i64) -> Vec<Vec<u8>> {
        if chunk.is_empty() {
            return Vec::new();
        }
        if self.state != State::Idle && now_ms - self.last_chunk_at >= PARTIAL_FRAME_TIMEOUT_MS {
            self.reset();
        }
        self.last_chunk_at = now_ms;
        let mut frames = Vec::new();
        for &byte in chunk {
            match self.state {
                State::Idle => {
                    if byte == RADIO_TO_APP {
                        self.state = State::Len1;
                    }
                }
                State::Len1 => {
                    self.length = byte as usize;
                    self.state = State::Len2;
                }
                State::Len2 => {
                    self.length |= (byte as usize) << 8;
                    if self.length == 0 || self.length > MAX_FRAME_SIZE {
                        if (self.length & 0xff) == RADIO_TO_APP as usize {
                            self.length = byte as usize;
                            self.state = State::Len2;
                        } else {
                            self.state = if byte == RADIO_TO_APP {
                                State::Len1
                            } else {
                                State::Idle
                            };
                        }
                    } else {
                        self.body = Vec::with_capacity(self.length);
                        self.state = State::Body;
                    }
                }
                State::Body => {
                    self.body.push(byte);
                    if self.body.len() >= self.length {
                        frames.push(std::mem::take(&mut self.body));
                        self.state = State::Idle;
                    }
                }
            }
        }
        frames
    }

    pub fn reset(&mut self) {
        self.state = State::Idle;
        self.body.clear();
    }
}
