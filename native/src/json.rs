//! Recognition results as JSON, the same shapes as tinyasr's own C API.

use std::fmt::Write;

use tinyasr::{Event, Word};

fn string(s: &str, out: &mut String) {
    out.push('"');
    for c in s.chars() {
        match c {
            '"' => out.push_str("\\\""),
            '\\' => out.push_str("\\\\"),
            '\n' => out.push_str("\\n"),
            c if (c as u32) < 0x20 => _ = write!(out, "\\u{:04x}", c as u32),
            c => out.push(c),
        }
    }
    out.push('"');
}

fn seconds(v: f32) -> f32 {
    if v.is_finite() { v } else { 0.0 }
}

fn put_words(words: &[Word], out: &mut String) {
    out.push('[');
    for (i, w) in words.iter().enumerate() {
        out.push_str(if i > 0 { ",{\"text\":" } else { "{\"text\":" });
        string(&w.text, out);
        _ = write!(out, ",\"start\":{:.2},\"end\":{:.2},\"join\":{}}}", seconds(w.start), seconds(w.end), w.join);
    }
    out.push(']');
}

pub fn words(words: &[Word]) -> String {
    let mut out = String::new();
    put_words(words, &mut out);
    out
}

pub fn events(events: &[Event]) -> String {
    let mut out = String::from("[");
    // end-of-turn readings are diagnostics: the app has no use for them
    for (i, e) in events.iter().filter(|e| !matches!(e, Event::Eou { .. })).enumerate() {
        if i > 0 {
            out.push(',');
        }
        match e {
            Event::Commit(w) => {
                out.push_str("{\"type\":\"commit\",\"words\":");
                put_words(w, &mut out);
            }
            Event::Replace(w) => {
                out.push_str("{\"type\":\"replace\",\"words\":");
                put_words(w, &mut out);
            }
            Event::Partial { open, tail } => {
                out.push_str("{\"type\":\"partial\",\"open\":");
                put_words(open, &mut out);
                out.push_str(",\"tail\":");
                put_words(tail, &mut out);
            }
            Event::Eou { .. } => unreachable!(),
        }
        out.push('}');
    }
    out.push(']');
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn escapes_text_and_skips_diagnostics() {
        let word = Word { text: "a\"\\\n\t".into(), start: 0.0, end: 1.236, join: true };
        let got = events(&[Event::Eou { at: 1.0, p: 0.5 }, Event::Commit(vec![word])]);
        assert_eq!(
            got,
            r#"[{"type":"commit","words":[{"text":"a\"\\\n\u0009","start":0.00,"end":1.24,"join":true}]}]"#
        );
    }
}
