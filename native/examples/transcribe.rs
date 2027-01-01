//! Desktop check of the engine: `cargo run --release --example transcribe -- <model.tzf> <lang> <live|file> <file.wav>...`
//! WAV files must be 16 kHz mono 16-bit. Prints the text and the speed. Live mode re-decodes
//! as it goes and is only a few times faster than real time, so keep its files short.
//! WORDS="one,two" favours those words, as the personal dictionary does; SCORE changes how strongly.

use std::time::Instant;
use tinyasr::{DEFAULT_BEAM, Event, Files, Models, Session, Transcription, Word};

fn join(words: &[Word]) -> String {
    let mut s = String::new();
    for w in words {
        if !w.join && !s.is_empty() && !s.ends_with('\n') {
            s.push(' ');
        }
        s.push_str(&w.text);
    }
    s
}

fn main() {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let dir = concat!(env!("CARGO_MANIFEST_DIR"), "/../app/src/main/assets/models/");
    let read = |name: &str| std::fs::read(format!("{dir}{name}")).unwrap();
    let mut models = Models::load(Files { asr: &read(&args[0]), vad: &read("silero_vad.onnx") }).unwrap();
    models.set_para(Some(&read("tinypar.tpar"))).unwrap();
    println!("languages: {:?}", models.langs());
    let words = std::env::var("WORDS").unwrap_or_default();
    let words: Vec<&str> = words.split(',').filter(|w| !w.is_empty()).collect();
    let score: f32 = std::env::var("SCORE").ok().and_then(|s| s.parse().ok()).unwrap_or(0.0);
    for path in &args[3..] {
        let wav = std::fs::read(path).unwrap();
        let data = wav.windows(4).position(|w| w == b"data").unwrap() + 8;
        let pcm: Vec<f32> = wav[data..].chunks_exact(2).map(|b| i16::from_le_bytes([b[0], b[1]]) as f32 / 32768.0).collect();
        let seconds = pcm.len() as f32 / 16000.0;

        if args[2] == "live" {
            let t = Instant::now();
            let (mut live, mut partials) = (Vec::new(), 0);
            let mut session = Session::new(&models, &args[1], Default::default()).unwrap();
            session.set_context_phrases(&words, score);
            let mut take = |events: Vec<Event>| {
                for e in events {
                    match e {
                        Event::Commit(w) => live.extend(w),
                        Event::Replace(w) => live = w,
                        Event::Partial { .. } => partials += 1,
                        Event::Eou { .. } => {}
                    }
                }
            };
            pcm.chunks(1600).for_each(|c| take(session.push(c)));
            let end = Instant::now();
            take(session.finish());
            let finish = end.elapsed().as_secs_f32();
            let speed = seconds / t.elapsed().as_secs_f32();
            println!("{path}\n live ({speed:.0}x, {partials} updates, {finish:.1} s to finish): {}", join(&live));
            continue;
        }
        let t = Instant::now();
        let mut file = Transcription::new(&models, &args[1], DEFAULT_BEAM).unwrap();
        file.set_context_phrases(&words, score);
        file.push(&pcm);
        file.finish();
        let words: Vec<Word> = file.by_ref().flatten().collect();
        println!("{path}\n file ({:.0}x): {}", seconds / t.elapsed().as_secs_f32(), join(&words));
    }
}
