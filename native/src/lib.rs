//! JNI bridge between `com.aitranscriber.app.engine.NativeAsr` and tinyasr.
//!
//! Handles are boxed pointers passed as `jlong`. The Kotlin side makes every call from one thread and frees each
//! handle exactly once. Live sessions and files keep their models alive themselves, so the order of frees is free.

pub mod json;

use std::panic::{AssertUnwindSafe, catch_unwind};
use std::ptr::null_mut;
use std::sync::Arc;

use jni::JNIEnv;
use jni::objects::{JByteBuffer, JClass, JFloatArray, JString};
use jni::sys::{jfloat, jint, jlong, jstring};
use tinyasr::{DEFAULT_BEAM, Files, Models, Options, Session, Transcription};

type Res<T> = Result<T, String>;

/// `inner` borrows from `models`; fields drop in order, so the borrower goes first.
struct Owned<T> {
    inner: T,
    _models: Arc<Models>,
}

type Live = Owned<Session<'static>>;
type File = Owned<Transcription<'static>>;

fn text(e: impl std::fmt::Display) -> String {
    e.to_string()
}

/// Runs `body`; an error or a panic becomes a pending Java RuntimeException and `fallback` is returned.
fn guard<T>(env: &mut JNIEnv, fallback: T, body: impl FnOnce(&mut JNIEnv) -> Res<T>) -> T {
    let result = catch_unwind(AssertUnwindSafe(|| body(env))).unwrap_or_else(|_| Err("speech engine crashed".into()));
    result.unwrap_or_else(|message| {
        if !env.exception_check().unwrap_or(false) {
            let _ = env.throw_new("java/lang/RuntimeException", message);
        }
        fallback
    })
}

fn buffer<'a>(env: &JNIEnv, b: &'a JByteBuffer) -> Res<&'a [u8]> {
    let ptr = env.get_direct_buffer_address(b).map_err(text)?;
    let len = env.get_direct_buffer_capacity(b).map_err(text)?;
    // SAFETY: a direct (memory-mapped) buffer, kept reachable by the caller for the length of the call.
    Ok(unsafe { std::slice::from_raw_parts(ptr, len) })
}

fn samples(env: &JNIEnv, pcm: &JFloatArray, n: jint) -> Res<Vec<f32>> {
    let mut out = vec![0.0; n.max(0) as usize];
    env.get_float_array_region(pcm, 0, &mut out).map_err(text)?;
    Ok(out)
}

/// SAFETY of the callers below: `handle` is 0 or came from the matching `new` and has not been freed.
unsafe fn borrow<'a, T>(handle: jlong) -> Res<&'a mut T> {
    unsafe { (handle as *mut T).as_mut() }.ok_or_else(|| "speech engine is closed".into())
}

/// How strongly the user's own words are favoured. Measured on names in four languages: tinyasr's default (1.3) misses
/// some of them; from 3 up, words turn up that nobody said.
const WORDS_SCORE: f32 = 2.0;

/// The user's words, one to a line.
fn phrases(words: &str) -> Vec<&str> {
    words.lines().filter(|w| !w.trim().is_empty()).collect()
}

fn boxed<T>(value: T) -> jlong {
    Box::into_raw(Box::new(value)) as jlong
}

unsafe fn free<T>(handle: jlong) {
    if handle != 0 {
        drop(unsafe { Box::from_raw(handle as *mut T) });
    }
}

/// The models behind `handle`, plus a reference to them that `Owned` keeps valid.
unsafe fn models(handle: jlong) -> Res<(Arc<Models>, &'static Models)> {
    let models = unsafe { borrow::<Arc<Models>>(handle)? }.clone();
    // SAFETY: the Arc stored next to the borrower keeps the allocation alive and in place.
    let forever: &'static Models = unsafe { &*Arc::as_ptr(&models) };
    Ok((models, forever))
}

/// The engine's threads belong on the phone's fastest cores: tinyasr's steps wait for their slowest thread, so big and
/// little cores should not be mixed.
#[cfg(any(target_os = "android", target_os = "linux"))]
mod cores {
    use std::fs::{read_dir, read_to_string};
    use std::sync::OnceLock;

    /// The fastest cores; empty if unknown.
    fn big() -> &'static [usize] {
        static BIG: OnceLock<Vec<usize>> = OnceLock::new();
        BIG.get_or_init(|| {
            let capacity: Vec<u32> = (0..)
                .map_while(|n| read_to_string(format!("/sys/devices/system/cpu/cpu{n}/cpu_capacity")).ok())
                .map(|s| s.trim().parse().unwrap_or(0))
                .collect();
            let max = capacity.iter().copied().max().unwrap_or(0);
            (0..capacity.len()).filter(|&n| max > 0 && capacity[n] * 10 >= max * 9).collect()
        })
    }

    /// How many threads to use.
    pub fn count() -> usize {
        big().len().max(1)
    }

    /// Puts the calling thread and tinyasr's workers on the fastest cores. To be repeated: Android forgets it when the
    /// app goes to the background and comes back. While Android keeps the app off those cores this does nothing.
    pub fn pin() {
        if big().is_empty() {
            return;
        }
        pin_thread(0);
        for task in read_dir("/proc/self/task").into_iter().flatten().flatten() {
            if read_to_string(task.path().join("comm")).is_ok_and(|name| name.trim() == "tinyasr") {
                if let Some(id) = task.file_name().to_str().and_then(|id| id.parse().ok()) {
                    pin_thread(id);
                }
            }
        }
    }

    /// `id` 0 is the calling thread.
    fn pin_thread(id: libc::pid_t) {
        // SAFETY: `set` is a plain bit set that outlives the call.
        unsafe {
            let mut set: libc::cpu_set_t = std::mem::zeroed();
            for &n in big() {
                libc::CPU_SET(n, &mut set);
            }
            libc::sched_setaffinity(id, size_of::<libc::cpu_set_t>(), &set);
        }
    }
}

#[cfg(not(any(target_os = "android", target_os = "linux")))]
mod cores {
    pub fn count() -> usize {
        1
    }

    pub fn pin() {}
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_aitranscriber_app_engine_NativeAsr_load(
    mut env: JNIEnv,
    _: JClass,
    asr: JByteBuffer,
    vad: JByteBuffer,
    paragraphs: JByteBuffer,
) -> jlong {
    guard(&mut env, 0, |env| {
        let mut models = Models::load(Files { asr: buffer(env, &asr)?, vad: buffer(env, &vad)? })?;
        models.set_para(Some(buffer(env, &paragraphs)?))?;
        // More than four threads gives nothing on phones and only heats them up.
        models.set_threads(cores::count().min(4));
        cores::pin();
        Ok(boxed(Arc::new(models)))
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_aitranscriber_app_engine_NativeAsr_free(_: JNIEnv, _: JClass, handle: jlong) {
    unsafe { free::<Arc<Models>>(handle) }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_aitranscriber_app_engine_NativeAsr_liveNew(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    lang: JString,
    words: JString,
) -> jlong {
    guard(&mut env, 0, |env| {
        let lang: String = env.get_string(&lang).map_err(text)?.into();
        let words: String = env.get_string(&words).map_err(text)?.into();
        let (owner, models) = unsafe { models(handle)? };
        let mut inner = Session::new(models, &lang, Options::default())?;
        inner.set_context_phrases(&phrases(&words), WORDS_SCORE);
        Ok(boxed::<Live>(Owned { inner, _models: owner }))
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_aitranscriber_app_engine_NativeAsr_livePush(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    pcm: JFloatArray,
    n: jint,
) -> jstring {
    guard(&mut env, null_mut(), |env| {
        let pcm = samples(env, &pcm, n)?;
        cores::pin();
        let events = unsafe { borrow::<Live>(handle)? }.inner.push(&pcm);
        Ok(env.new_string(json::events(&events)).map_err(text)?.into_raw())
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_aitranscriber_app_engine_NativeAsr_liveFinish(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
) -> jstring {
    guard(&mut env, null_mut(), |env| {
        let events = unsafe { borrow::<Live>(handle)? }.inner.finish();
        Ok(env.new_string(json::events(&events)).map_err(text)?.into_raw())
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_aitranscriber_app_engine_NativeAsr_liveFree(_: JNIEnv, _: JClass, handle: jlong) {
    unsafe { free::<Live>(handle) }
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_aitranscriber_app_engine_NativeAsr_fileNew(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    lang: JString,
    words: JString,
) -> jlong {
    guard(&mut env, 0, |env| {
        let lang: String = env.get_string(&lang).map_err(text)?.into();
        let words: String = env.get_string(&words).map_err(text)?.into();
        let (owner, models) = unsafe { models(handle)? };
        let mut inner = Transcription::new(models, &lang, DEFAULT_BEAM)?;
        inner.set_context_phrases(&phrases(&words), WORDS_SCORE);
        Ok(boxed::<File>(Owned { inner, _models: owner }))
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_aitranscriber_app_engine_NativeAsr_filePush(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    pcm: JFloatArray,
    n: jint,
) {
    guard(&mut env, (), |env| {
        let pcm = samples(env, &pcm, n)?;
        cores::pin();
        unsafe { borrow::<File>(handle)? }.inner.push(&pcm);
        Ok(())
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_aitranscriber_app_engine_NativeAsr_fileFinish(mut env: JNIEnv, _: JClass, handle: jlong) {
    guard(&mut env, (), |_| {
        unsafe { borrow::<File>(handle)? }.inner.finish();
        Ok(())
    })
}

/// The next recognized piece as a JSON array of words, or null when more audio is needed (or all of it is done).
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_aitranscriber_app_engine_NativeAsr_fileNext(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
) -> jstring {
    guard(&mut env, null_mut(), |env| match unsafe { borrow::<File>(handle)? }.inner.next() {
        Some(words) => Ok(env.new_string(json::words(&words)).map_err(text)?.into_raw()),
        None => Ok(null_mut()),
    })
}

/// Seconds of audio recognized so far.
#[unsafe(no_mangle)]
pub extern "system" fn Java_com_aitranscriber_app_engine_NativeAsr_filePosition(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
) -> jfloat {
    guard(&mut env, 0.0, |_| Ok(unsafe { borrow::<File>(handle)? }.inner.position()))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_com_aitranscriber_app_engine_NativeAsr_fileFree(_: JNIEnv, _: JClass, handle: jlong) {
    unsafe { free::<File>(handle) }
}
