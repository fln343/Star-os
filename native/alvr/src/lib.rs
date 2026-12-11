//! Star OS bridge to the ALVR client core (ALVR is MIT licensed; this file is our own code).
//!
//! Threads:
//! - `create`, `resume`, `pause`, `destroy`, `send*` may run on any thread (`pause` and `destroy`
//!   block until the connection has closed, so never call them on the UI thread).
//! - Everything named `gl*` and `pollEvent` runs on Star OS's GL thread. ALVR draws with its own
//!   EGL context (wgpu); the eye pictures reach ours through hardware buffers (one EGLImage in each
//!   context), and our context is made current again after every ALVR call, even after a panic.
//!
//! Nothing here saves frames, and no network traffic goes anywhere but the user's own PC.

#![allow(clippy::missing_safety_doc)]

use alvr_client_core::{
    video_decoder::{self, VideoDecoderConfig, VideoDecoderSource},
    ClientCapabilities, ClientCoreContext, ClientCoreEvent,
};
use alvr_common::{
    glam::{Quat, UVec2, Vec3},
    ButtonType, DeviceMotion, Fov, Pose, ViewParams, BUTTON_INFO, HAND_LEFT_ID, HAND_RIGHT_ID,
    HEAD_ID, QUEST_CONTROLLER_PROFILE_ID,
};
use alvr_graphics::{
    compute_target_view_resolution, GraphicsContext, LobbyRenderer, LobbyViewParams,
    StreamRenderer, StreamViewParams,
};
use alvr_packets::{ButtonEntry, ButtonValue, FaceData, StreamConfig};
use alvr_session::{CodecType, FoveatedEncodingConfig, MediacodecProperty, UpscalingConfig};
use glow::HasContext;
use jni::{
    objects::{JClass, JFloatArray, JIntArray, JObject},
    sys::{jboolean, jfloat, jint, jlong, jstring, JNI_FALSE, JNI_TRUE},
    JNIEnv,
};
use std::{
    cell::RefCell,
    ffi::{c_char, c_void, CString},
    panic::{catch_unwind, AssertUnwindSafe},
    ptr,
    rc::Rc,
    sync::{Arc, Mutex, Once},
    time::Duration,
};

// ---------------------------------------------------------------------------------------------
// Native platform calls (NDK, API 26+).

#[repr(C)]
struct AHardwareBufferDesc {
    width: u32,
    height: u32,
    layers: u32,
    format: u32,
    usage: u64,
    stride: u32,
    rfu0: u32,
    rfu1: u64,
}

const AHB_FORMAT_R8G8B8A8_UNORM: u32 = 1;
const AHB_USAGE_GPU_SAMPLED_IMAGE: u64 = 1 << 8;
const AHB_USAGE_GPU_COLOR_OUTPUT: u64 = 1 << 9;

#[link(name = "android")]
extern "C" {
    fn AHardwareBuffer_allocate(desc: *const AHardwareBufferDesc, out: *mut *mut c_void) -> i32;
    fn AHardwareBuffer_release(buffer: *mut c_void);
}

type EglDisplay = *mut c_void;
type EglSurface = *mut c_void;
type EglContext = *mut c_void;
type EglImage = *mut c_void;

const EGL_DRAW: i32 = 0x3059;
const EGL_READ: i32 = 0x305A;
const EGL_NONE: i32 = 0x3038;
const EGL_TRUE: i32 = 1;
const EGL_IMAGE_PRESERVED_KHR: i32 = 0x30D2;
const EGL_NATIVE_BUFFER_ANDROID: u32 = 0x3140;
const GL_TEXTURE_2D: u32 = 0x0DE1;
const GL_TEXTURE_MIN_FILTER: u32 = 0x2801;
const GL_TEXTURE_MAG_FILTER: u32 = 0x2800;
const GL_TEXTURE_WRAP_S: u32 = 0x2802;
const GL_TEXTURE_WRAP_T: u32 = 0x2803;
const GL_LINEAR: i32 = 0x2601;
const GL_CLAMP_TO_EDGE: i32 = 0x812F;
const GL_RGBA8: u32 = 0x8058;

#[link(name = "EGL")]
extern "C" {
    fn eglGetCurrentDisplay() -> EglDisplay;
    fn eglGetCurrentContext() -> EglContext;
    fn eglGetCurrentSurface(which: i32) -> EglSurface;
    fn eglMakeCurrent(d: EglDisplay, draw: EglSurface, read: EglSurface, c: EglContext) -> u32;
    fn eglGetProcAddress(name: *const c_char) -> *const c_void;
}

#[link(name = "GLESv2")]
extern "C" {
    fn glBindTexture(target: u32, texture: u32);
    fn glTexParameteri(target: u32, name: u32, value: i32);
}

type CreateImageFn =
    unsafe extern "C" fn(EglDisplay, EglContext, u32, *mut c_void, *const i32) -> EglImage;
type DestroyImageFn = unsafe extern "C" fn(EglDisplay, EglImage) -> u32;
type ClientBufferFn = unsafe extern "C" fn(*const c_void) -> *mut c_void;
type ImageTargetFn = unsafe extern "C" fn(u32, EglImage);

struct EglExt {
    create_image: CreateImageFn,
    destroy_image: DestroyImageFn,
    client_buffer: ClientBufferFn,
    image_target: ImageTargetFn,
}

fn egl_ext() -> Option<EglExt> {
    unsafe fn load(name: &str) -> *const c_void {
        let c = CString::new(name).unwrap();
        eglGetProcAddress(c.as_ptr())
    }
    unsafe {
        let a = load("eglCreateImageKHR");
        let b = load("eglDestroyImageKHR");
        let c = load("eglGetNativeClientBufferANDROID");
        let d = load("glEGLImageTargetTexture2DOES");
        if a.is_null() || b.is_null() || c.is_null() || d.is_null() {
            return None;
        }
        Some(EglExt {
            create_image: std::mem::transmute::<*const c_void, CreateImageFn>(a),
            destroy_image: std::mem::transmute::<*const c_void, DestroyImageFn>(b),
            client_buffer: std::mem::transmute::<*const c_void, ClientBufferFn>(c),
            image_target: std::mem::transmute::<*const c_void, ImageTargetFn>(d),
        })
    }
}

/// Star OS's EGL binding at the moment of the call; made current again when dropped, so ALVR
/// (which binds its own context, or none) never leaves the GL thread without ours.
struct OurContext {
    display: EglDisplay,
    draw: EglSurface,
    read: EglSurface,
    context: EglContext,
}

impl OurContext {
    fn save() -> Self {
        unsafe {
            Self {
                display: eglGetCurrentDisplay(),
                draw: eglGetCurrentSurface(EGL_DRAW),
                read: eglGetCurrentSurface(EGL_READ),
                context: eglGetCurrentContext(),
            }
        }
    }
}

impl Drop for OurContext {
    fn drop(&mut self) {
        if !self.display.is_null() {
            unsafe { eglMakeCurrent(self.display, self.draw, self.read, self.context) };
        }
    }
}

// ---------------------------------------------------------------------------------------------
// One eye picture shared by both contexts.

struct EyeImage {
    buffer: *mut c_void,
    alvr_image: EglImage,
    our_image: EglImage,
    our_display: EglDisplay,
    alvr_texture: Option<glow::NativeTexture>,
}

struct Eyes {
    images: Vec<EyeImage>,
    size: UVec2,
}

impl Eyes {
    /// Call with ALVR's context current; `our` is Star OS's binding.
    unsafe fn new(gfx: &GraphicsContext, ext: &EglExt, our: &OurContext, size: UVec2) -> Option<Self> {
        let mut eyes = Eyes { images: Vec::new(), size };
        for _ in 0..2 {
            let desc = AHardwareBufferDesc {
                width: size.x,
                height: size.y,
                layers: 1,
                format: AHB_FORMAT_R8G8B8A8_UNORM,
                usage: AHB_USAGE_GPU_SAMPLED_IMAGE | AHB_USAGE_GPU_COLOR_OUTPUT,
                stride: 0,
                rfu0: 0,
                rfu1: 0,
            };
            let mut buffer = ptr::null_mut();
            if AHardwareBuffer_allocate(&desc, &mut buffer) != 0 || buffer.is_null() {
                failed("AHardwareBuffer_allocate");
                eyes.release(gfx, ext);
                return None;
            }
            let client = (ext.client_buffer)(buffer);
            let attribs = [EGL_IMAGE_PRESERVED_KHR, EGL_TRUE, EGL_NONE];
            let mut image = EyeImage {
                buffer,
                alvr_image: (ext.create_image)(
                    gfx.egl_display.as_ptr(),
                    ptr::null_mut(),
                    EGL_NATIVE_BUFFER_ANDROID,
                    client,
                    attribs.as_ptr(),
                ),
                our_image: (ext.create_image)(
                    our.display,
                    ptr::null_mut(),
                    EGL_NATIVE_BUFFER_ANDROID,
                    client,
                    attribs.as_ptr(),
                ),
                our_display: our.display,
                alvr_texture: None,
            };
            let gl = &gfx.gl_context;
            image.alvr_texture = gl.create_texture().ok();
            let ok = !image.alvr_image.is_null() && !image.our_image.is_null();
            let texture = image.alvr_texture;
            let alvr_image = image.alvr_image;
            eyes.images.push(image);
            let Some(texture) = texture.filter(|_| ok) else {
                failed(if alvr_image.is_null() {
                    "eglCreateImage (ALVR context)"
                } else if !ok {
                    "eglCreateImage (Star OS context)"
                } else {
                    "glCreateTexture"
                });
                eyes.release(gfx, ext);
                return None;
            };
            gl.bind_texture(glow::TEXTURE_2D, Some(texture));
            (ext.image_target)(GL_TEXTURE_2D, alvr_image);
            gl.tex_parameter_i32(glow::TEXTURE_2D, glow::TEXTURE_MIN_FILTER, glow::LINEAR as i32);
            gl.tex_parameter_i32(glow::TEXTURE_2D, glow::TEXTURE_MAG_FILTER, glow::LINEAR as i32);
            gl.bind_texture(glow::TEXTURE_2D, None);
        }
        Some(eyes)
    }

    fn alvr_textures(&self) -> [Vec<u32>; 2] {
        let id = |i: usize| self.images[i].alvr_texture.map_or(0, |t| t.0.get());
        [vec![id(0)], vec![id(1)]]
    }

    /// Our context must be current. Points Star OS's textures at the two pictures.
    unsafe fn attach(&self, ext: &EglExt, textures: [u32; 2]) {
        for (image, texture) in self.images.iter().zip(textures) {
            glBindTexture(GL_TEXTURE_2D, texture);
            (ext.image_target)(GL_TEXTURE_2D, image.our_image);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        }
        glBindTexture(GL_TEXTURE_2D, 0);
    }

    /// Call with ALVR's context current.
    unsafe fn release(self, gfx: &GraphicsContext, ext: &EglExt) {
        for image in self.images {
            if let Some(t) = image.alvr_texture {
                gfx.gl_context.delete_texture(t);
            }
            if !image.alvr_image.is_null() {
                (ext.destroy_image)(gfx.egl_display.as_ptr(), image.alvr_image);
            }
            if !image.our_image.is_null() {
                (ext.destroy_image)(image.our_display, image.our_image);
            }
            AHardwareBuffer_release(image.buffer);
        }
    }
}

// ---------------------------------------------------------------------------------------------
// State.

static CORE: Mutex<Option<Arc<ClientCoreContext>>> = Mutex::new(None);
static CONTEXT_ONCE: Once = Once::new();
static LOG_ONCE: Once = Once::new();

/// What the PC asked for when the stream started.
#[derive(Clone)]
struct StreamSettings {
    view_resolution: UVec2,
    refresh_rate: f32,
    foveation: Option<FoveatedEncodingConfig>,
    upscaling: Option<UpscalingConfig>,
    full_range: bool,
    encoding_gamma: f32,
    force_software_decoder: bool,
    max_buffering_frames: f32,
    buffering_history_weight: f32,
    decoder_options: Vec<(String, MediacodecProperty)>,
}

impl StreamSettings {
    fn new(config: &StreamConfig) -> Self {
        let video = &config.settings.video;
        let n = &config.negotiated_config;
        Self {
            view_resolution: n.view_resolution,
            refresh_rate: n.refresh_rate_hint,
            foveation: n
                .enable_foveated_encoding
                .then(|| video.foveated_encoding.as_option().cloned())
                .flatten(),
            upscaling: video.upscaling.as_option().cloned(),
            full_range: n.use_full_range,
            encoding_gamma: n.encoding_gamma,
            force_software_decoder: video.force_software_decoder,
            max_buffering_frames: video.max_buffering_frames,
            buffering_history_weight: video.buffering_history_weight,
            decoder_options: video.mediacodec_extra_options.clone(),
        }
    }
}

/// Our eye views as last sent (local to the head): used as the output of the reprojection.
static OUR_VIEWS: Mutex<Option<[ViewParams; 2]>> = Mutex::new(None);

#[derive(Default)]
struct GlState {
    ext: Option<Rc<EglExt>>,
    gfx: Option<Rc<GraphicsContext>>,
    eyes: Option<Eyes>,
    stream: Option<StreamRenderer>,
    lobby: Option<LobbyRenderer>,
    settings: Option<StreamSettings>,
    decoder: Option<(VideoDecoderConfig, VideoDecoderSource)>,
    last_input: Option<[ViewParams; 2]>,
}

thread_local! {
    static GL: RefCell<GlState> = RefCell::new(GlState::default());
}

fn core() -> Option<Arc<ClientCoreContext>> {
    CORE.lock().ok().and_then(|c| c.clone())
}

fn guard<T>(fallback: T, f: impl FnOnce() -> T) -> T {
    catch_unwind(AssertUnwindSafe(f)).unwrap_or_else(|e| {
        let what = e
            .downcast_ref::<&str>()
            .map(|s| (*s).to_owned())
            .or_else(|| e.downcast_ref::<String>().cloned())
            .unwrap_or_default();
        failed(&format!("panic: {what}"));
        fallback
    })
}

/// Why the last picture call failed, for Star OS's log and its error message.
static LAST_FAILURE: Mutex<String> = Mutex::new(String::new());

fn failed(why: &str) -> bool {
    if let Ok(mut f) = LAST_FAILURE.lock() {
        *f = why.to_owned();
    }
    false
}

fn pose(v: &[f32]) -> Pose {
    Pose {
        orientation: Quat::from_xyzw(v[0], v[1], v[2], v[3]).normalize(),
        position: Vec3::new(v[4], v[5], v[6]),
    }
}

fn still(pose: Pose) -> DeviceMotion {
    DeviceMotion { pose, linear_velocity: Vec3::ZERO, angular_velocity: Vec3::ZERO }
}

/// Buttons Star OS can press, in the order the Kotlin side numbers them (`AlvrNative.Button`).
const BUTTONS: [&str; 26] = [
    alvr_common::LEFT_X_CLICK_PATH,
    alvr_common::LEFT_X_TOUCH_PATH,
    alvr_common::LEFT_Y_CLICK_PATH,
    alvr_common::LEFT_Y_TOUCH_PATH,
    alvr_common::LEFT_MENU_CLICK_PATH,
    alvr_common::LEFT_SQUEEZE_VALUE_PATH,
    alvr_common::LEFT_TRIGGER_VALUE_PATH,
    alvr_common::LEFT_TRIGGER_TOUCH_PATH,
    alvr_common::LEFT_THUMBSTICK_X_PATH,
    alvr_common::LEFT_THUMBSTICK_Y_PATH,
    alvr_common::LEFT_THUMBSTICK_CLICK_PATH,
    alvr_common::LEFT_THUMBSTICK_TOUCH_PATH,
    alvr_common::LEFT_THUMBREST_TOUCH_PATH,
    alvr_common::RIGHT_A_CLICK_PATH,
    alvr_common::RIGHT_A_TOUCH_PATH,
    alvr_common::RIGHT_B_CLICK_PATH,
    alvr_common::RIGHT_B_TOUCH_PATH,
    alvr_common::RIGHT_SYSTEM_CLICK_PATH,
    alvr_common::RIGHT_SQUEEZE_VALUE_PATH,
    alvr_common::RIGHT_TRIGGER_VALUE_PATH,
    alvr_common::RIGHT_TRIGGER_TOUCH_PATH,
    alvr_common::RIGHT_THUMBSTICK_X_PATH,
    alvr_common::RIGHT_THUMBSTICK_Y_PATH,
    alvr_common::RIGHT_THUMBSTICK_CLICK_PATH,
    alvr_common::RIGHT_THUMBSTICK_TOUCH_PATH,
    alvr_common::RIGHT_THUMBREST_TOUCH_PATH,
];

// ---------------------------------------------------------------------------------------------
// Connection (any thread).

#[no_mangle]
pub extern "system" fn Java_com_staros_vr_stream_AlvrNative_create(
    env: JNIEnv,
    _: JClass,
    context: JObject,
    eye_width: jint,
    eye_height: jint,
    refresh_rates: JFloatArray,
    logs: jboolean,
) -> jboolean {
    let made = guard(None, || {
        // ALVR reaches Android through this context. Star OS passes a wrapper of the application
        // context whose requestPermissions does nothing, so ALVR never asks for the microphone.
        let vm = env.get_java_vm().ok()?;
        let global = env.new_global_ref(&context).ok()?;
        CONTEXT_ONCE.call_once(|| unsafe {
            ndk_context::initialize_android_context(
                vm.get_java_vm_pointer().cast(),
                global.as_obj().as_raw().cast(),
            );
            std::mem::forget(global);
        });
        if logs != 0 {
            LOG_ONCE.call_once(alvr_client_core::init_logging);
        }
        let n = env.get_array_length(&refresh_rates).ok()?.max(0) as usize;
        let mut rates = vec![0f32; n];
        env.get_float_array_region(&refresh_rates, 0, &mut rates).ok()?;
        if rates.is_empty() {
            rates.push(60.0);
        }
        let mut lock = CORE.lock().ok()?;
        if lock.is_none() {
            let capabilities = ClientCapabilities {
                default_view_resolution: UVec2::new(
                    eye_width.max(256) as u32,
                    eye_height.max(256) as u32,
                ),
                refresh_rates: rates,
                foveated_encoding: true,
                encoder_high_profile: true,
                encoder_10_bits: false,
                encoder_av1: false,
                prefer_10bit: false,
                prefer_full_range: true,
                preferred_encoding_gamma: 1.0,
                prefer_hdr: false,
            };
            *lock = Some(Arc::new(ClientCoreContext::new(capabilities)));
        }
        Some(())
    });
    if made.is_some() { JNI_TRUE } else { JNI_FALSE }
}

#[no_mangle]
pub extern "system" fn Java_com_staros_vr_stream_AlvrNative_resume(_: JNIEnv, _: JClass) {
    guard((), || {
        if let Some(c) = core() {
            c.resume();
        }
    })
}

/// Blocks until the connection has closed.
#[no_mangle]
pub extern "system" fn Java_com_staros_vr_stream_AlvrNative_pause(_: JNIEnv, _: JClass) {
    guard((), || {
        if let Some(c) = core() {
            c.pause();
        }
    })
}

/// Blocks until ALVR's threads have ended.
#[no_mangle]
pub extern "system" fn Java_com_staros_vr_stream_AlvrNative_destroy(_: JNIEnv, _: JClass) {
    guard((), || {
        let taken = CORE.lock().ok().and_then(|mut c| c.take());
        drop(taken);
    })
}

/// Tangent extents per eye (left, right, down, up; all positive) and the eye distance in metres.
#[no_mangle]
pub extern "system" fn Java_com_staros_vr_stream_AlvrNative_sendViews(
    env: JNIEnv,
    _: JClass,
    tangents: JFloatArray,
    ipd: jfloat,
) {
    guard((), || {
        let mut t = [0f32; 8];
        if env.get_float_array_region(&tangents, 0, &mut t).is_err() {
            return;
        }
        let view = |e: usize, x: f32| ViewParams {
            pose: Pose { orientation: Quat::IDENTITY, position: Vec3::new(x, 0.0, 0.0) },
            fov: Fov {
                left: -t[e * 4].atan(),
                right: t[e * 4 + 1].atan(),
                down: -t[e * 4 + 2].atan(),
                up: t[e * 4 + 3].atan(),
            },
        };
        let views = [view(0, -ipd / 2.0), view(1, ipd / 2.0)];
        if let Ok(mut v) = OUR_VIEWS.lock() {
            *v = Some(views);
        }
        if let Some(c) = core() {
            c.send_view_params(views);
        }
    })
}

/// `poses`: head, left controller, right controller; each x y z w (rotation) then x y z (metres,
/// standing space: floor at y = 0). `hands`: bit 0 left is tracked, bit 1 right is tracked.
#[no_mangle]
pub extern "system" fn Java_com_staros_vr_stream_AlvrNative_sendTracking(
    env: JNIEnv,
    _: JClass,
    time_ns: jlong,
    poses: JFloatArray,
    hands: jint,
) {
    guard((), || {
        let Some(c) = core() else { return };
        let mut p = [0f32; 21];
        if env.get_float_array_region(&poses, 0, &mut p).is_err() {
            return;
        }
        let mut motions = vec![(*HEAD_ID, still(pose(&p[0..7])))];
        if hands & 1 != 0 {
            motions.push((*HAND_LEFT_ID, still(pose(&p[7..14]))));
        }
        if hands & 2 != 0 {
            motions.push((*HAND_RIGHT_ID, still(pose(&p[14..21]))));
        }
        c.send_tracking(
            Duration::from_nanos(time_ns.max(0) as u64),
            motions,
            [None, None],
            FaceData::default(),
        );
    })
}

/// `ids` index [BUTTONS]; click and touch buttons are pressed when the value is above 0.5.
#[no_mangle]
pub extern "system" fn Java_com_staros_vr_stream_AlvrNative_sendButtons(
    env: JNIEnv,
    _: JClass,
    ids: JIntArray,
    values: JFloatArray,
) {
    guard((), || {
        let Some(c) = core() else { return };
        let n = env.get_array_length(&ids).unwrap_or(0).max(0) as usize;
        let mut i = vec![0i32; n];
        let mut v = vec![0f32; n];
        if env.get_int_array_region(&ids, 0, &mut i).is_err()
            || env.get_float_array_region(&values, 0, &mut v).is_err()
        {
            return;
        }
        let entries = i
            .iter()
            .zip(v)
            .filter_map(|(&id, value)| {
                let path = *BUTTONS.get(usize::try_from(id).ok()?)?;
                let path_id = alvr_common::hash_string(path);
                let scalar = matches!(BUTTON_INFO.get(&path_id)?.button_type, ButtonType::Scalar);
                Some(ButtonEntry {
                    path_id,
                    value: if scalar {
                        ButtonValue::Scalar(value)
                    } else {
                        ButtonValue::Binary(value > 0.5)
                    },
                })
            })
            .collect::<Vec<_>>();
        if !entries.is_empty() {
            c.send_buttons(entries);
        }
    })
}

// ---------------------------------------------------------------------------------------------
// GL thread.

fn codec_name(codec: CodecType) -> &'static str {
    match codec {
        CodecType::H264 => "h264",
        CodecType::Hevc => "hevc",
        CodecType::AV1 => "av1",
    }
}

/// Starts the video decoder for what the PC sends. Returns the codec when this phone cannot.
fn start_decoder(
    g: &mut GlState,
    c: &Arc<ClientCoreContext>,
    codec: CodecType,
    config_nal: Vec<u8>,
) -> Option<CodecType> {
    let s = g.settings.clone()?;
    let config = VideoDecoderConfig {
        codec,
        force_software_decoder: s.force_software_decoder,
        max_buffering_frames: s.max_buffering_frames,
        buffering_history_weight: s.buffering_history_weight,
        options: s.decoder_options,
        config_buffer: config_nal,
    };
    if g.decoder.as_ref().is_some_and(|(old, _)| *old == config) {
        return None;
    }
    let report = Arc::clone(c);
    let made = catch_unwind(AssertUnwindSafe(|| {
        video_decoder::create_decoder(config.clone(), move |r| match r {
            Ok(t) => report.report_frame_decoded(t),
            Err(e) => report.report_fatal_decoder_error(&e.to_string()),
        })
    }));
    match made {
        Ok((mut sink, source)) => {
            g.decoder = Some((config, source));
            c.set_decoder_input_callback(Box::new(move |t, nal| sink.push_nal(t, nal)));
            None
        }
        Err(_) => Some(codec),
    }
}

/// Next event for Star OS, or null:
/// `hud\n<text>`, `start\n<width>\n<height>\n<fps>`, `stop`, `decoder-error\n<codec>`,
/// `haptics\n<0 left | 1 right>\n<milliseconds>\n<amplitude 0..1>`.
#[no_mangle]
pub extern "system" fn Java_com_staros_vr_stream_AlvrNative_pollEvent(
    env: JNIEnv,
    _: JClass,
) -> jstring {
    let text = guard(None, || {
        let c = core()?;
        loop {
            match c.poll_event()? {
                ClientCoreEvent::UpdateHudMessage(message) => {
                    return Some(format!("hud\n{message}"))
                }
                ClientCoreEvent::StreamingStarted(config) => {
                    let settings = StreamSettings::new(&config);
                    c.send_active_interaction_profile(*HAND_LEFT_ID, *QUEST_CONTROLLER_PROFILE_ID);
                    c.send_active_interaction_profile(*HAND_RIGHT_ID, *QUEST_CONTROLLER_PROFILE_ID);
                    if let Some(v) = OUR_VIEWS.lock().ok().and_then(|v| *v) {
                        c.send_view_params(v);
                    }
                    let target = compute_target_view_resolution(
                        settings.view_resolution,
                        &settings.upscaling,
                    );
                    let event =
                        format!("start\n{}\n{}\n{}", target.x, target.y, settings.refresh_rate);
                    GL.with(|g| {
                        let mut g = g.borrow_mut();
                        g.settings = Some(settings);
                        g.decoder = None;
                        g.last_input = None;
                    });
                    return Some(event);
                }
                ClientCoreEvent::StreamingStopped => {
                    GL.with(|g| {
                        let mut g = g.borrow_mut();
                        g.decoder = None;
                        g.last_input = None;
                    });
                    return Some("stop".into());
                }
                ClientCoreEvent::DecoderConfig { codec, config_nal } => {
                    let failed = GL.with(|g| start_decoder(&mut g.borrow_mut(), &c, codec, config_nal));
                    if let Some(codec) = failed {
                        c.report_fatal_decoder_error("decoder could not start");
                        return Some(format!("decoder-error\n{}", codec_name(codec)));
                    }
                }
                ClientCoreEvent::Haptics {
                    device_id,
                    duration,
                    amplitude,
                    ..
                } => {
                    let side = u8::from(device_id == *HAND_RIGHT_ID);
                    let ms = duration.as_millis().min(2000);
                    return Some(format!("haptics\n{side}\n{ms}\n{}", amplitude.clamp(0.0, 1.0)));
                }
                ClientCoreEvent::RealTimeConfig(_) => {}
            }
        }
    });
    match text {
        Some(t) => env.new_string(t).map(|s| s.into_raw()).unwrap_or(ptr::null_mut()),
        None => ptr::null_mut(),
    }
}

/// ALVR's context, made once per GL thread.
fn graphics(g: &mut GlState) -> Option<(Rc<GraphicsContext>, Rc<EglExt>)> {
    if g.ext.is_none() {
        let Some(ext) = egl_ext() else {
            failed("EGL image extensions missing");
            return None;
        };
        g.ext = Some(Rc::new(ext));
    }
    if g.gfx.is_none() {
        g.gfx = Some(Rc::new(GraphicsContext::new_gl()));
    }
    Some((Rc::clone(g.gfx.as_ref()?), Rc::clone(g.ext.as_ref()?)))
}

fn drop_pictures(g: &mut GlState) {
    g.stream = None;
    g.lobby = None;
    if let (Some(eyes), Some(gfx), Some(ext)) = (g.eyes.take(), g.gfx.clone(), g.ext.clone()) {
        gfx.make_current();
        unsafe { eyes.release(&gfx, &ext) };
    }
}

fn read_textures(env: &JNIEnv, textures: &JIntArray) -> Option<[u32; 2]> {
    let mut t = [0i32; 2];
    env.get_int_array_region(textures, 0, &mut t).ok()?;
    Some([t[0] as u32, t[1] as u32])
}

/// Makes the eye pictures for the stream that just started and points `textures` (two Star OS
/// texture names) at them. Returns false when this phone's GPU cannot share them.
#[no_mangle]
pub extern "system" fn Java_com_staros_vr_stream_AlvrNative_glStart(
    env: JNIEnv,
    _: JClass,
    textures: JIntArray,
) -> jboolean {
    let ours = OurContext::save();
    let ok = guard(false, || {
        let Some(t) = read_textures(&env, &textures) else { return failed("textures") };
        GL.with(|g| {
            let mut g = g.borrow_mut();
            let Some(s) = g.settings.clone() else { return failed("no stream settings") };
            drop_pictures(&mut g);
            let Some((gfx, ext)) = graphics(&mut g) else { return false };
            let target = compute_target_view_resolution(s.view_resolution, &s.upscaling);
            gfx.make_current();
            let Some(eyes) = (unsafe { Eyes::new(&gfx, &ext, &ours, target) }) else {
                return false;
            };
            let renderer = StreamRenderer::new(
                Rc::clone(&gfx),
                s.view_resolution,
                target,
                eyes.alvr_textures(),
                GL_RGBA8,
                s.foveation.clone(),
                false, // our eye buffers hold gamma-encoded colour, like the video itself
                s.full_range,
                s.encoding_gamma,
                s.upscaling.clone(),
            );
            unsafe {
                eglMakeCurrent(ours.display, ours.draw, ours.read, ours.context);
                eyes.attach(&ext, t);
            }
            g.eyes = Some(eyes);
            g.stream = Some(renderer);
            true
        })
    });
    drop(ours);
    if ok { JNI_TRUE } else { JNI_FALSE }
}

fn views_at(head: Pose, local: [ViewParams; 2]) -> [ViewParams; 2] {
    [
        ViewParams { pose: head * local[0].pose, fov: local[0].fov },
        ViewParams { pose: head * local[1].pose, fov: local[1].fov },
    ]
}

/// Draws the newest decoded frame (or the last one again, turned to where the head is now) into
/// the eye pictures. `head`: x y z w x y z, standing space. Returns 0 nothing to show yet,
/// 1 the last frame again, 2 a new frame.
#[no_mangle]
pub extern "system" fn Java_com_staros_vr_stream_AlvrNative_glRender(
    env: JNIEnv,
    _: JClass,
    head: JFloatArray,
) -> jint {
    let _ours = OurContext::save();
    guard(0, || {
        let mut h = [0f32; 7];
        if env.get_float_array_region(&head, 0, &mut h).is_err() {
            return 0;
        }
        let Some(c) = core() else { return 0 };
        let Some(local) = OUR_VIEWS.lock().ok().and_then(|v| *v) else { return 0 };
        GL.with(|g| {
            let mut g = g.borrow_mut();
            let frame = g.decoder.as_mut().and_then(|(_, source)| source.get_frame());
            let (buffer, timestamp) = match frame {
                Some((t, b)) => {
                    g.last_input = Some(c.report_compositor_start(t));
                    (b, Some(t))
                }
                None => (ptr::null_mut(), None),
            };
            let Some(input) = g.last_input else { return 0 };
            let (Some(renderer), Some(gfx)) = (g.stream.as_ref(), g.gfx.as_ref()) else {
                return 0;
            };
            let output = views_at(pose(&h), local);
            unsafe {
                renderer.render(
                    buffer,
                    [
                        StreamViewParams {
                            swapchain_index: 0,
                            input_view_params: input[0],
                            output_view_params: output[0],
                        },
                        StreamViewParams {
                            swapchain_index: 0,
                            input_view_params: input[1],
                            output_view_params: output[1],
                        },
                    ],
                    None,
                );
                gfx.make_current();
                gfx.gl_context.finish();
            }
            match timestamp {
                Some(t) => {
                    c.report_submit(t, Duration::ZERO);
                    2
                }
                None => 1,
            }
        })
    })
}

/// Frees the eye pictures (the stream stopped). The Star OS textures stay; the caller deletes them.
#[no_mangle]
pub extern "system" fn Java_com_staros_vr_stream_AlvrNative_glStop(_: JNIEnv, _: JClass) {
    let _ours = OurContext::save();
    guard((), || GL.with(|g| drop_pictures(&mut g.borrow_mut())))
}

/// Frees everything ALVR made on this GL thread, its context included.
#[no_mangle]
pub extern "system" fn Java_com_staros_vr_stream_AlvrNative_glRelease(_: JNIEnv, _: JClass) {
    let _ours = OurContext::save();
    guard((), || {
        GL.with(|g| {
            let mut g = g.borrow_mut();
            drop_pictures(&mut g);
            g.decoder = None;
            g.settings = None;
            g.last_input = None;
            g.gfx = None;
        })
    })
}

/// Self-check of the picture path without a PC: ALVR draws its waiting room into the shared eye
/// pictures. `head` as in glRender. Returns false if any step fails.
#[no_mangle]
pub extern "system" fn Java_com_staros_vr_stream_AlvrNative_glSelfTest(
    env: JNIEnv,
    _: JClass,
    textures: JIntArray,
    width: jint,
    height: jint,
    head: JFloatArray,
) -> jboolean {
    let ours = OurContext::save();
    let ok = guard(false, || {
        let Some(t) = read_textures(&env, &textures) else { return failed("textures") };
        let mut h = [0f32; 7];
        if env.get_float_array_region(&head, 0, &mut h).is_err() {
            return failed("head");
        }
        let Some(local) = OUR_VIEWS.lock().ok().and_then(|v| *v) else { return failed("no views") };
        GL.with(|g| {
            let mut g = g.borrow_mut();
            let size = UVec2::new(width.max(16) as u32, height.max(16) as u32);
            if g.lobby.is_none() || g.eyes.as_ref().map(|e| e.size) != Some(size) {
                drop_pictures(&mut g);
                let Some((gfx, ext)) = graphics(&mut g) else { return false };
                gfx.make_current();
                let Some(eyes) = (unsafe { Eyes::new(&gfx, &ext, &ours, size) }) else {
                    return false;
                };
                let lobby =
                    LobbyRenderer::new(Rc::clone(&gfx), size, eyes.alvr_textures(), "Star OS");
                unsafe {
                    eglMakeCurrent(ours.display, ours.draw, ours.read, ours.context);
                    eyes.attach(&ext, t);
                }
                g.eyes = Some(eyes);
                g.lobby = Some(lobby);
            }
            let (Some(lobby), Some(gfx)) = (g.lobby.as_ref(), g.gfx.as_ref()) else {
                return failed("no lobby");
            };
            let v = views_at(pose(&h), local);
            lobby.render(
                [
                    LobbyViewParams { swapchain_index: 0, pose: v[0].pose, fov: v[0].fov },
                    LobbyViewParams { swapchain_index: 0, pose: v[1].pose, fov: v[1].fov },
                ],
                [(None, None), (None, None)],
                None,
                None,
                None,
                true,
                false,
            );
            unsafe {
                gfx.make_current();
                gfx.gl_context.finish();
            }
            true
        })
    });
    drop(ours);
    if ok { JNI_TRUE } else { JNI_FALSE }
}

/// Why the last failed picture call failed (empty if none did).
#[no_mangle]
pub extern "system" fn Java_com_staros_vr_stream_AlvrNative_lastFailure(
    env: JNIEnv,
    _: JClass,
) -> jstring {
    let text = LAST_FAILURE.lock().map(|f| f.clone()).unwrap_or_default();
    env.new_string(text).map(|s| s.into_raw()).unwrap_or(ptr::null_mut())
}
